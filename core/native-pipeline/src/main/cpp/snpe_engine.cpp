#include "native_pipeline.hpp"
#include <chrono>
#include <cstring>

namespace gt7pro::pipeline {

SnpeCameraPipeline::SnpeCameraPipeline(int32_t width, int32_t height, const std::string& dlcPath)
    : width_(width), height_(height), dlcPath_(dlcPath) {}

SnpeCameraPipeline::~SnpeCameraPipeline() {
    stop();
    if (imageReader_) {
        AImageReader_delete(imageReader_);
        imageReader_ = nullptr;
    }
    if (outputWindow_) {
        ANativeWindow_release(outputWindow_);
        outputWindow_ = nullptr;
    }
}

bool SnpeCameraPipeline::initForBenchmark() {
    auto container = zdl::DlContainer::IDlContainer::open(dlcPath_);
    if (!container) return false;

    zdl::DlSystem::RuntimeList runtimeList;
    runtimeList.add(zdl::DlSystem::Runtime_t::DSP);
    runtimeList.add(zdl::DlSystem::Runtime_t::GPU_FLOAT16);

    zdl::SNPE::SNPEBuilder builder(container.get());
    snpe_ = builder.setOutputLayers({})
                   .setRuntimeProcessorOrder(runtimeList)
                   .setUseUserSuppliedBuffers(true)
                   .setPerformanceProfile(zdl::DlSystem::PerformanceProfile_t::BURST)
                   .build();
    if (!snpe_) return false;

    auto& factory = zdl::SNPE::SNPEFactory::getUserBufferFactory();
    const auto inputNames = snpe_->getInputTensorNames();
    const auto outputNames = snpe_->getOutputTensorNames();

    const size_t tensorBytes = static_cast<size_t>(width_) * height_ * 3;
    inputStaging_.resize(tensorBytes);
    outputStaging_.resize(tensorBytes);

    zdl::DlSystem::UserBufferEncodingTfN encoding(0, 1.0f / 255.0f, 8);
    std::vector<size_t> strides = {static_cast<size_t>(width_) * 3, 3, 1};

    auto inBuf = factory.createUserBuffer(inputStaging_.data(), tensorBytes, strides, &encoding);
    inputMap_.add((*inputNames).at(0), inBuf.get());
    userBuffers_.push_back(std::move(inBuf));

    auto outBuf = factory.createUserBuffer(outputStaging_.data(), tensorBytes, strides, &encoding);
    outputMap_.add((*outputNames).at(0), outBuf.get());
    userBuffers_.push_back(std::move(outBuf));

    return true;
}

bool SnpeCameraPipeline::initialize(ANativeWindow* outputSurface) {
    if (!outputSurface || !initForBenchmark()) return false;
    outputWindow_ = outputSurface;
    ANativeWindow_acquire(outputWindow_);
    ANativeWindow_setBuffersGeometry(outputWindow_, width_, height_, AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM);

    media_status_t status = AImageReader_newWithUsage(
        width_, height_, AIMAGE_FORMAT_YUV_420_888,
        AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE | AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN,
        6, &imageReader_);
    if (status != AMEDIA_OK || !imageReader_) return false;

    AImageReader_ImageListener listener{this, &SnpeCameraPipeline::onImageAvailableCallback};
    AImageReader_setImageListener(imageReader_, &listener);

    running_.store(true, std::memory_order_release);
    workerThread_ = std::thread(&SnpeCameraPipeline::workerLoop, this);
    return true;
}

bool SnpeCameraPipeline::isHexagonDspActive() const {
    return snpe_ && zdl::SNPE::SNPEFactory::isRuntimeAvailable(zdl::DlSystem::Runtime_t::DSP);
}

double SnpeCameraPipeline::benchmarkSingleFrameMs() {
    auto t0 = std::chrono::steady_clock::now();
    snpe_->execute(inputMap_, outputMap_);
    auto t1 = std::chrono::steady_clock::now();
    return std::chrono::duration<double, std::milli>(t1 - t0).count();
}

ANativeWindow* SnpeCameraPipeline::getInputSurface() {
    ANativeWindow* window = nullptr;
    if (imageReader_) AImageReader_getWindow(imageReader_, &window);
    return window;
}

void SnpeCameraPipeline::stop() {
    if (running_.exchange(false, std::memory_order_acq_rel)) {
        if (workerThread_.joinable()) workerThread_.join();
    }
}

void SnpeCameraPipeline::onImageAvailableCallback(void* context, AImageReader* reader) {
    auto* self = static_cast<SnpeCameraPipeline*>(context);
    if (self) self->handleNewImage(reader);
}

void SnpeCameraPipeline::handleNewImage(AImageReader* reader) {
    AImage* rawImg = nullptr;
    if (AImageReader_acquireLatestImage(reader, &rawImg) != AMEDIA_OK || !rawImg) return;
    ScopedAImage image(rawImg);

    AHardwareBuffer* rawHwBuf = nullptr;
    if (AImage_getHardwareBuffer(image.img, &rawHwBuf) != AMEDIA_OK || !rawHwBuf) return;

    int64_t ts = 0;
    AImage_getTimestamp(image.img, &ts);
    frameQueue_.tryPush(FramePacket{ScopedHardwareBuffer(rawHwBuf, true), ts});
}

void SnpeCameraPipeline::workerLoop() {
    FramePacket packet;
    while (running_.load(std::memory_order_acquire)) {
        if (frameQueue_.tryPop(packet)) {
            executeNpuAndRender(packet);
        } else {
            std::this_thread::yield();
        }
    }
}

void SnpeCameraPipeline::executeNpuAndRender(const FramePacket& packet) {
    AHardwareBuffer_Planes planes{};
    if (AHardwareBuffer_lockPlanes(
            packet.hwBuffer.buffer, AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN, -1, nullptr, &planes) != 0) {
        return;
    }

    const uint8_t* yPlane = static_cast<const uint8_t*>(planes.planes[0].data);
    const size_t yStride = planes.planes[0].rowStride;
    for (int32_t row = 0; row < height_; ++row) {
        std::memcpy(inputStaging_.data() + row * width_ * 3, yPlane + row * yStride, width_);
    }
    AHardwareBuffer_unlock(packet.hwBuffer.buffer, nullptr);

    if (!snpe_->execute(inputMap_, outputMap_)) return;

    ANativeWindow_Buffer outBuffer{};
    if (ANativeWindow_lock(outputWindow_, &outBuffer, nullptr) == 0) {
        uint8_t* dst = static_cast<uint8_t*>(outBuffer.bits);
        const size_t copyBytes = static_cast<size_t>(width_) * 4;
        for (int32_t row = 0; row < height_; ++row) {
            std::memcpy(dst + row * outBuffer.stride * 4,
                        outputStaging_.data() + row * width_ * 3,
                        std::min(copyBytes, static_cast<size_t>(width_) * 3));
        }
        ANativeWindow_unlockAndPost(outputWindow_);
    }
}

} // namespace gt7pro::pipeline
