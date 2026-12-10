#include <gtest/gtest.h>
#include <android/hardware_buffer.h>
#include <malloc.h>
#include <thread>
#include <atomic>
#include "native_pipeline.hpp"

using namespace gt7pro::pipeline;

class BufferRecyclingTest : public ::testing::Test {
protected:
    static constexpr int32_t kWidth = 3840;
    static constexpr int32_t kHeight = 2160;
    static constexpr int kTotalFrames = 300;

    AHardwareBuffer* allocateMock4kYuvBuffer() {
        AHardwareBuffer_Desc desc{};
        desc.width = kWidth;
        desc.height = kHeight;
        desc.layers = 1;
        desc.format = AHARDWAREBUFFER_FORMAT_Y8Cb8Cr8_420;
        desc.usage = AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN | AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE;

        AHardwareBuffer* buf = nullptr;
        int rc = AHardwareBuffer_allocate(&desc, &buf);
        EXPECT_EQ(rc, 0);
        EXPECT_NE(buf, nullptr);
        return buf;
    }
};

TEST_F(BufferRecyclingTest, Continuous4kStreamHasZeroMemoryLeaks) {
    LockFreeFrameQueue<8> queue;
    std::atomic<bool> producerDone{false};
    std::atomic<int> consumedCount{0};
    std::atomic<int> droppedCount{0};

    {
        ScopedHardwareBuffer warmup(allocateMock4kYuvBuffer(), false);
    }
    const size_t baselineAllocatedBytes = mallinfo2().uordblks;

    std::thread consumer([&]() {
        FramePacket pkt;
        while (!producerDone.load(std::memory_order_acquire) || queue.tryPop(pkt)) {
            if (pkt.hwBuffer.buffer != nullptr || queue.tryPop(pkt)) {
                if (pkt.hwBuffer.buffer != nullptr) {
                    consumedCount.fetch_add(1, std::memory_order_relaxed);
                    pkt = FramePacket{};
                }
            } else {
                std::this_thread::yield();
            }
        }
    });

    for (int i = 0; i < kTotalFrames; ++i) {
        AHardwareBuffer* rawBuf = allocateMock4kYuvBuffer();
        FramePacket pkt{ScopedHardwareBuffer(rawBuf, false), static_cast<int64_t>(i) * 16666666LL};
        if (!queue.tryPush(std::move(pkt))) {
            droppedCount.fetch_add(1, std::memory_order_relaxed);
        }
        std::this_thread::sleep_for(std::chrono::microseconds(500));
    }

    producerDone.store(true, std::memory_order_release);
    consumer.join();

    EXPECT_EQ(consumedCount.load() + droppedCount.load(), kTotalFrames);

    const size_t finalAllocatedBytes = mallinfo2().uordblks;
    const ptrdiff_t leakDelta = static_cast<ptrdiff_t>(finalAllocatedBytes) -
                                static_cast<ptrdiff_t>(baselineAllocatedBytes);
    EXPECT_LE(leakDelta, 4096) << "Detected native memory leak of " << leakDelta << " bytes!";
}
