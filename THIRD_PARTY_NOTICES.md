# Third-party notices — Android offline voice

Memento's Android wrapper uses the following only for explicitly started,
on-device English speech recognition. No component has network access in the
APK, and no model is downloaded at runtime.

| Component | Exact version / artifact | Size in APK | License |
| --- | --- | --- | --- |
| Vosk Android | `com.alphacephei:vosk-android:0.3.75@aar` | 12.9 MB AAR, native `libvosk.so` for arm64-v8a, armeabi-v7a, x86 and x86_64 | Apache License 2.0 |
| JNA | `net.java.dev.jna:jna:5.18.1@aar` | 0.5 MB AAR | Apache License 2.0 / LGPL 2.1 (JNA dual license) |
| Vosk small English model | `vosk-model-small-en-us-0.15` | 68 MB uncompressed model, 14 files | Apache License 2.0 (Alpha Cephei model distribution) |

## Sources

- Vosk Android: https://github.com/alphacep/vosk-android
- Vosk model catalogue and license: https://alphacephei.com/vosk/models
- JNA: https://github.com/java-native-access/jna

The bundled model is copied once from APK assets into the app's private files
directory on first use. It is never fetched from the network. Audio is held in
memory by `SpeechService` for at most the 15-second command window and is not
written to disk by Memento.

## Apache License 2.0

Licensed under the Apache License, Version 2.0 (the "License"); you may not use
these components except in compliance with the License. You may obtain a copy of
the License at:

https://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software distributed
under the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR
CONDITIONS OF ANY KIND, either express or implied. See the License for the
specific language governing permissions and limitations under the License.
