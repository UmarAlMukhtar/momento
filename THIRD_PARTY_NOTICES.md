# Third-party notices for Android

Memento uses these components for on-device speech recognition, optional wake-name listening and visual place matching.

| Component | Version or artifact | License |
| --- | --- | --- |
| Vosk Android | `com.alphacephei:vosk-android:0.3.75@aar` | Apache License 2.0 |
| Java Native Access (JNA) | `net.java.dev.jna:jna:5.18.1@aar` | Apache License 2.0 or LGPL 2.1 |
| Vosk small English model | `vosk-model-small-en-us-0.15` | Apache License 2.0 |
| MediaPipe MobileNetV3 Small Image Embedder | `mobilenet_v3_small.tflite`, version 1 | Apache License 2.0 |
| Google AI Edge LiteRT runtime and API | `com.google.ai.edge.litert:litert:1.4.1`, `com.google.ai.edge.litert:litert-api:1.4.1` | Apache License 2.0 and bundled notices |

The Android build packages native libraries for ARM64 (`arm64-v8a`). Memento copies the Vosk model into app-private storage on first use and loads the visual model from the APK. The Android manifest omits the Internet permission. Microphone input for voice commands and opt-in wake listening is processed on the device in memory.

The [full Apache License 2.0 text](licenses/Apache-2.0.txt) accompanies these components.
The [LiteRT distribution license](licenses/LiteRT-1.4.1.txt) reproduces the license and third-party terms bundled in the two LiteRT artifacts.

The app includes the MediaPipe image model and LiteRT for on-device place comparisons. The build uses the unmodified model and runtime artifacts. The Android release packages the ARM64 native runtime.

## Upstream sources

- [Vosk Android](https://github.com/alphacep/vosk-android)
- [Vosk model catalogue and licenses](https://alphacephei.com/vosk/models)
- [JNA 5.18.1 license](https://github.com/java-native-access/jna/blob/5.18.1/LICENSE)
- [MediaPipe Image Embedder model documentation](https://developers.google.com/edge/mediapipe/solutions/vision/image_embedder)
- [MobileNetV3 Small model card with license and SHA-256](https://huggingface.co/litert-community/MediaPipe-ImageEmbedder-MobileNet-V3-Small)
- [MobileNetV3 Small model download from Google](https://storage.googleapis.com/mediapipe-models/image_embedder/mobilenet_v3_small/float32/1/mobilenet_v3_small.tflite)
- [LiteRT 1.4.1 runtime from Google Maven](https://dl.google.com/dl/android/maven2/com/google/ai/edge/litert/litert/1.4.1/litert-1.4.1.aar)
- [LiteRT 1.4.1 Java API from Google Maven](https://dl.google.com/dl/android/maven2/com/google/ai/edge/litert/litert-api/1.4.1/litert-api-1.4.1.aar)
