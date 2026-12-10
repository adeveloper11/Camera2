cmake_minimum_required(VERSION 3.22.1)
project(gt7pro_native_pipeline LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(SNPE_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/third_party/snpe")
set(SNPE_LIB "${SNPE_ROOT}/lib/${ANDROID_ABI}/libSNPE.so")

add_library(gt7pro_native_pipeline SHARED
    src/main/cpp/snpe_engine.cpp
    src/main/cpp/jni_bridge.cpp
)

target_include_directories(gt7pro_native_pipeline PRIVATE
    src/main/cpp/include
)

find_library(ANDROID_LIB android)
find_library(MEDIANDK_LIB mediandk)
find_library(VULKAN_LIB vulkan)
find_library(LOG_LIB log)

target_link_libraries(gt7pro_native_pipeline
    ${ANDROID_LIB}
    ${MEDIANDK_LIB}
    ${VULKAN_LIB}
    ${LOG_LIB}
)

if(EXISTS "${SNPE_LIB}")
    target_compile_definitions(gt7pro_native_pipeline PRIVATE HAVE_SNPE=1)
    target_include_directories(gt7pro_native_pipeline PRIVATE "${SNPE_ROOT}/include")
    add_library(snpe_prebuilt SHARED IMPORTED)
    set_target_properties(snpe_prebuilt PROPERTIES IMPORTED_LOCATION "${SNPE_LIB}")
    target_link_libraries(gt7pro_native_pipeline snpe_prebuilt)
else()
    message(WARNING "libSNPE.so not found; building NDK pass-through pipeline without SNPE.")
endif()
