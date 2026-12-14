# Voice Phase B: what was pinned and verified

Checked by downloading each file on 13 December 2026. The app refuses any download whose SHA-256 does not match.

| Item | Source (official k2-fsa/sherpa-onnx release) | Download | SHA-256 |
|---|---|---|---|
| sherpa-onnx library 2.0.3 (AAR) | `v2.0.3/sherpa-onnx-2.0.3.aar` | 52.4 MB | `4c766e2e74c9d33d595338c21fe3b305c73ba45d47e96a235675c33142a2ec50` |
| Voice detection (Silero) | `asr-models/silero_vad.onnx` | 0.64 MB | `9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6` |
| Speech recognition (streaming zipformer en 20M) | `asr-models/sherpa-onnx-streaming-zipformer-en-20M-2023-02-17.tar.bz2` | 127.9 MB, 44 MB kept after unpacking (int8 files only) | `9c559283e8498d3fe95913c79ca1cb454bb26281ac2b102b41306c7d752765d9` |
| Voice (Kokoro int8 multi-lang v1.0) | `tts-models/kokoro-int8-multi-lang-v1_0.tar.bz2` | 132.4 MB, 190 MB unpacked | `72c347230107ef8a31098ec4d468a605244beef5f1ed00db97efa13518800653` |
| Wake word model (Phase C, not downloaded yet) | `kws-models/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2` | 17.6 MB | not pinned yet |

First setup is about **261 MB** of downloads and about **235 MB** on the phone.

The library bundles its own ONNX Runtime (22 MB for arm64), so the APK grows by roughly that plus the sherpa libraries (about 33 MB before compression). The Phase B build reports the real APK size.

## British voices

Kokoro v1.0 orders its voices fixed: ids 24 to 27 are `bm_daniel`, `bm_fable`, `bm_george`, `bm_lewis`. The Voice Lab labels them that way; if a voice sounds wrong, tell me and I will correct the mapping.

## Wake word: openWakeWord ports

I could not open the repository you named (`msnilsen/openwakeword-android`). I found two Apache-2.0 Android ports of openWakeWord that I can compare in Phase C. Points that matter:

- openWakeWord needs a **trained model per phrase**. A ready-made "Hey Jarvis" model exists for testing; "Hey Alfred" has to be trained (a notebook run on a free GPU, done by you or with you).
- These ports run on Microsoft's ONNX Runtime, and sherpa-onnx ships its own copy. Two different versions in one app process can crash, so the wake word service would run in its own Android process.
- sherpa-onnx keyword spotting needs no training and no second runtime, so it stays the fallback.
