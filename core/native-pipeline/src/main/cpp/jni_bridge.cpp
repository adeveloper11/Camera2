#include <jni.h>
#include "native_pipeline.hpp"

using namespace gt7pro::pipeline;

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_gt7pro_camera_benchmark_SnpeNpuBenchmarkTest_nativeInitSnpeContext(
    JNIEnv* env, jobject, jstring dlcPath, jint width, jint height) {
    const char* path = env->GetStringUTFChars(dlcPath, nullptr);
    auto* pipeline = new SnpeCameraPipeline(width, height, path);
    env->ReleaseStringUTFChars(dlcPath, path);

    if (!pipeline->initForBenchmark()) {
        delete pipeline;
        return 0L;
    }
    return reinterpret_cast<jlong>(pipeline);
}

JNIEXPORT jboolean JNICALL
Java_com_gt7pro_camera_benchmark_SnpeNpuBenchmarkTest_nativeVerifyHexagonDspRuntime(
    JNIEnv*, jobject, jlong handle) {
    auto* pipeline = reinterpret_cast<SnpeCameraPipeline*>(handle);
    return pipeline && pipeline->isHexagonDspActive() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jdouble JNICALL
Java_com_gt7pro_camera_benchmark_SnpeNpuBenchmarkTest_nativeBenchmarkSingle4kFrame(
    JNIEnv*, jobject, jlong handle) {
    auto* pipeline = reinterpret_cast<SnpeCameraPipeline*>(handle);
    return pipeline ? pipeline->benchmarkSingleFrameMs() : -1.0;
}

JNIEXPORT void JNICALL
Java_com_gt7pro_camera_benchmark_SnpeNpuBenchmarkTest_nativeReleaseSnpeContext(
    JNIEnv*, jobject, jlong handle) {
    delete reinterpret_cast<SnpeCameraPipeline*>(handle);
}

} // extern "C"
