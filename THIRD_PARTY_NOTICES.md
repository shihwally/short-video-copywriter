# 第三方元件、資料與模型

本專案自有程式碼採用 [MIT](LICENSE)。下列元件、模型、詞典、字型和標誌仍各自遵循上游的條款。名稱只用於識別技術來源。對公開影片、音樂或圖片的使用與保存仍須取得相應權限。

[隨 Android 程式附上的聲明與授權原文](android/app/src/main/assets/opensource/) · [原始碼建置與替換元件](docs/build.md) · [外部服務](docs/sources.md)

## 手機內建與選用模型

| 項目 | 來源與用途 | 授權或說明 |
| --- | --- | --- |
| Qwen3-VL-2B-Instruct | [Qwen 團隊](https://huggingface.co/Qwen/Qwen3-VL-2B-Instruct-GGUF)。Q4_K_M 文字模型、Q8_0 視覺投影。 | Apache-2.0 |
| SenseVoiceSmall | [Alibaba Group / FunAudioLLM](https://github.com/FunAudioLLM/SenseVoice)，[sherpa-onnx 的 ONNX 轉換](https://k2-fsa.github.io/sherpa/onnx/sense-voice/pretrained.html)。內建 sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17。 | [FunASR 模型授權](https://github.com/modelscope/FunASR/blob/main/MODEL_LICENSE)，保留來源、作者及模型名稱。 |
| Kokoro-82M | [hexgrad](https://huggingface.co/hexgrad/Kokoro-82M)，配合 sherpa-onnx 的離線語音資源。 | Apache-2.0。eSpeak NG 資料另見[上游](https://github.com/espeak-ng/espeak-ng)及隨附的授權文字。 |
| OpenCC | [BYVoid 與貢獻者，1.1.9 字表與詞典](https://github.com/BYVoid/OpenCC/tree/ver.1.1.9/data/dictionary) | [原授權](backend/lexicon/opencc/LICENSE) |
| MADLAD-400 3B MT | [Google Research](https://huggingface.co/google/madlad400-3b-mt)，[hs-hf 量化的 Q4_K_M 檔](https://huggingface.co/hs-hf/madlad400-3b-mt-gguf/tree/15a0654f1611cdac1a3d0c5c8bfd31dd6f63f36b)。此為選用下載，未改動權重。 | [Apache-2.0](android/app/src/main/assets/opensource/Apache-2.0-LICENSE.txt) |

## 程式庫與工具

- 推理層使用 [llama.cpp](https://github.com/ggml-org/llama.cpp/tree/b4768955c47f8052710dbbe0cbf816f9e7aca93d)（MIT）、[sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx)（Apache-2.0）及 [ONNX Runtime](https://github.com/microsoft/onnxruntime)（MIT）。
- 影音使用 Android 平台介面及 [FFmpegKit 的 16 KB 分支](https://github.com/maxrave-dev/ffmpeg-kit-16KB)，發佈元件為 [io.github.maxrave-dev:ffmpeg-kit-audio:6.0.1](https://central.sonatype.com/artifact/io.github.maxrave-dev/ffmpeg-kit-audio/6.0.1)。使用非 GPL audio 組建的動態函式庫。FFmpegKit 適用 LGPL-3.0，相關外部庫各有授權。原始授權位於 AAR 的 res/raw 及 [FFmpegKit 授權](android/app/src/main/assets/opensource/ffmpeg-kit-LICENSE.txt)。[FFmpeg 原始碼](https://ffmpeg.org/download.html)與[建置專案](https://github.com/maxrave-dev/ffmpeg-kit-16KB)可供檢查。可替換相容的 AAR 後自行重建並用自己的簽名安裝，本專案不限制依法對這些程式庫進行的修改與偵錯。
- [Chaquopy](https://github.com/chaquo/chaquopy)、[CPython](https://www.python.org/)、[yt-dlp](https://github.com/yt-dlp/yt-dlp) 與其內含套件均沿用相應授權。此版使用 [yt-dlp 2026.12.12](https://pypi.org/project/yt-dlp/2026.12.12/) 原始 wheel。
- 網路與格式解析使用 [OkHttp](https://github.com/square/okhttp)、[Okio](https://github.com/square/okio)、[jsoup](https://jsoup.org/)、[ZXing](https://github.com/zxing/zxing) 和 [PDFBox Android](https://github.com/TomRoush/PdfBox-Android)。AndroidX、Kotlin、Gradle Wrapper、Smart Exception 及其他執行組件的授權以隨附檔案與各自上游為準。
- 中文文字辨識使用 [Google ML Kit](https://developers.google.com/ml-kit/vision/text-recognition/v2/android)，適用 [Google ML Kit 使用條款](https://developers.google.com/ml-kit/terms)。本專案的 MIT 授權不涵蓋其專有元件。
- 公開連結適配參考的專案、使用者授權流程與各外部服務見[影片來源說明](docs/sources.md)，另附 [MediaParser](android/app/src/main/assets/opensource/MediaParser-LICENSE.txt)、[StreamSave](android/app/src/main/assets/opensource/StreamSave-LICENSE.txt)、[btch-downloader](android/app/src/main/assets/opensource/btch-downloader-LICENSE.txt) 聲明。
- Python 工作室依賴版本見 [requirements.txt](requirements.txt) 和 [requirements-ocr.txt](requirements-ocr.txt)。Windows 個人資料、已配置的第三方服務、桌面執行程式與大型權重不在原始碼倉庫中。

正式 APK 另有發行者個人提供的「關於」頁圖片，僅供該安裝版展示。它們不在公開原始碼、文件或截圖中，亦不適用自有程式碼的 MIT 授權。
