# GT7Pro-NoIdleCamera

High-performance Android Camera2 + NDK + Qualcomm SNPE + Vulkan compute camera architecture optimized for the **realme GT 7 Pro** (Snapdragon 8 Elite, IMX906 Main + IMX882 3x Periscope).

## Setup Before Building APK

1. **Qualcomm SNPE SDK**:
   Download the Qualcomm Neural Processing SDK (v2.x+) and copy:
   - Headers into `core/native-pipeline/third_party/snpe/include/`
   - `arm64-v8a` libraries (`libSNPE.so`, `libsnpe_dsp_domains_v3_skel.so`, etc.) into `core/native-pipeline/third_party/snpe/lib/arm64-v8a/`
2. **Quantized `.dlc` Models**:
   Place your quantized `.dlc` models into `core/ml-models/src/main/assets/models/`:
   - `night_restore_int8.dlc`
   - `semantic_12layer_raw.dlc`
   - `subsurface_gan_int8.dlc`
   - `dense_depth_hta.dlc`
3. **Build Release APK**:
   ```bash
   ./gradlew assembleRelease
   ```
4. **Run Tests**:
   ```bash
   ./gradlew connectedAndroidTest
   ```
