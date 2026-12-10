cmake_minimum_required(VERSION 3.22.1)
project(gt7pro_native_pipeline LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(SNPE_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/third_party/snpe")

add_library(gt7pro_native_pipeline SHARED
    src/main/cpp/snpe_engine.cpp
    src/main/cpp/jni_bridge.cpp
)

target_include_directories(gt7pro_native_pipeline PRIVATE
    src/main/cpp/include
    ${SNPE_ROOT}/include
)

find_library(ANDROID_LIB android)
find_library(MEDIANDK_LIB mediandk)
find_library(VULKAN_LIB vulkan)
find_library(LOG_LIB log)

add_library(snpe_prebuilt SHARED IMPORTED)
set_target_properties(snpe_prebuilt PROPERTIES
    IMPORTED_LOCATION "${SNPE_ROOT}/lib/${ANDROID_ABI}/libSNPE.so"
)

target_link_libraries(gt7pro_native_pipeline
    ${ANDROID_LIB}
    ${MEDIANDK_LIB}
    ${VULKAN_LIB}
    ${LOG_LIB}
    snpe_prebuilt
)
