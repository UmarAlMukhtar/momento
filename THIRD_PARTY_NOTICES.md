# Third-party notices for Android speech recognition

Memento's native Android app uses the following components for on-device English speech recognition, including the optional wake-name listener.

| Component | Version or artifact | License |
| --- | --- | --- |
| Vosk Android | `com.alphacephei:vosk-android:0.3.75@aar` | Apache License 2.0 |
| Java Native Access (JNA) | `net.java.dev.jna:jna:5.18.1@aar` | Apache License 2.0 or LGPL 2.1 |
| Vosk small English model | `vosk-model-small-en-us-0.15` | Apache License 2.0 |

The Android build packages native libraries for ARM64 (`arm64-v8a`). Memento copies the bundled model from APK assets into app-private storage on first use. The Android manifest omits the Internet permission. Microphone input for voice commands and opt-in wake listening is processed on the device in memory.

The [full Apache License 2.0 text](licenses/Apache-2.0.txt) accompanies these components.

## Upstream sources

- [Vosk Android](https://github.com/alphacep/vosk-android)
- [Vosk model catalogue and licenses](https://alphacephei.com/vosk/models)
- [JNA 5.18.1 license](https://github.com/java-native-access/jna/blob/5.18.1/LICENSE)
