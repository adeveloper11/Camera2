#pragma once

#include <android/hardware_buffer.h>
#include <android/native_window.h>
#include <media/NdkImage.h>
#include <media/NdkImageReader.h>

#ifdef HAVE_SNPE
#include <SNPE/SNPE.hpp>
#include <SNPE/SNPEBuilder.hpp>
#include <SNPE/SNPEFactory.hpp>
#include <DlContainer/IDlContainer.hpp>
#include <DlSystem/RuntimeList.hpp>
#include <DlSystem/UserBufferMap.hpp>
#include <DlSystem/IUserBufferFactory.hpp>
#endif

#include <array>
#include <atomic>
#include <memory>
#include <string>
#include <thread>
#include <vector>

namespace gt7pro::pipeline {

struct ScopedAImage {
    AImage* img = nullptr;
    explicit ScopedAImage(AImage* image = nullptr) : img(image) {}
    ~ScopedAImage() { if (img) AImage_delete(img); }
    ScopedAImage(const ScopedAImage&) = delete;
    ScopedAImage& operator=(const ScopedAImage&) = delete;
    ScopedAImage(ScopedAImage&& other) noexcept : img(other.img) { other.img = nullptr; }
};

struct ScopedHardwareBuffer {
    AHardwareBuffer* buffer = nullptr;
    explicit ScopedHardwareBuffer(AHardwareBuffer* buf = nullptr, bool acquire = false)
        : buffer(buf) {
        if (buffer && acquire) AHardwareBuffer_acquire(buffer);
    }
    ~ScopedHardwareBuffer() { if (buffer) AHardwareBuffer_release(buffer); }
    ScopedHardwareBuffer(const ScopedHardwareBuffer&) = delete;
    ScopedHardwareBuffer& operator=(const ScopedHardwareBuffer&) = delete;
    ScopedHardwareBuffer(ScopedHardwareBuffer&& other) noexcept : buffer(other.buffer) {
        other.buffer = nullptr;
    }
    ScopedHardwareBuffer& operator=(ScopedHardwareBuffer&& other) noexcept {
        if (this != &other) {
            if (buffer) AHardwareBuffer_release(buffer);
            buffer = other.buffer;
            other.buffer = nullptr;
        }
        return *this;
    }
};

struct FramePacket {
    ScopedHardwareBuffer hwBuffer;
    int64_t timestampNs = 0;
};

template <size_t Capacity>
class LockFreeFrameQueue {
    static_assert((Capacity & (Capacity - 1)) == 0, "Capacity must be power of two");
public:
    bool tryPush(FramePacket&& packet) {
        const size_t head = head_.load(std::memory_order_relaxed);
        const size_t nextHead = (head + 1) & (Capacity - 1);
        if (nextHead == tail_.load(std::memory_order_acquire)) {
            return false;
        }
        ring_[head] = std::move(packet);
        head_.store(nextHead, std::memory_order_release);
        return true;
    }

    bool tryPop(FramePacket& outPacket) {
        const size_t tail = tail_.load(std::memory_order_relaxed);
        if (tail == head_.load(std::memory_order_acquire)) {
            return false;
        }
        outPacket = std::move(ring_[tail]);
        tail_.store((tail + 1) & (Capacity - 1), std::memory_order_release);
        return true;
    }

private:
    std::array<FramePacket, Capacity> ring_;
    alignas(64) std::atomic<size_t> head_{0};
    alignas(64) std::atomic<size_t> tail_{0};
};

class SnpeCameraPipeline {
public:
    SnpeCameraPipeline(int32_t width, int32_t height, const std::string& dlcPath);
    ~SnpeCameraPipeline();

    bool initialize(ANativeWindow* outputSurface);
    bool initForBenchmark();
    bool isHexagonDspActive() const;
    double benchmarkSingleFrameMs();
    ANativeWindow* getInputSurface();
    void stop();

private:
    static void onImageAvailableCallback(void* context, AImageReader* reader);
    void handleNewImage(AImageReader* reader);
    void workerLoop();
    void executeNpuAndRender(const FramePacket& packet);

    int32_t width_;
    int32_t height_;
    std::string dlcPath_;

    AImageReader* imageReader_ = nullptr;
    ANativeWindow* outputWindow_ = nullptr;

#ifdef HAVE_SNPE
    std::unique_ptr<zdl::SNPE::SNPE> snpe_;
    zdl::DlSystem::UserBufferMap inputMap_;
    zdl::DlSystem::UserBufferMap outputMap_;
    std::vector<std::unique_ptr<zdl::DlSystem::IUserBuffer>> userBuffers_;
#endif

    std::vector<uint8_t> inputStaging_;
    std::vector<uint8_t> outputStaging_;

    LockFreeFrameQueue<8> frameQueue_;
    std::atomic<bool> running_{false};
    std::thread workerThread_;
};

} // namespace gt7pro::pipeline
