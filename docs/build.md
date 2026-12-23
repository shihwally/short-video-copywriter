# 從原始碼建置

[回到首頁](../README.md) · [一般使用指南](guide.md) · [第三方聲明](../THIRD_PARTY_NOTICES.md)

這是 Android 客戶端、共用網頁介面和可選 Python 工作室的原始碼。手機用戶直接下載 [2.1.2 APK](https://github.com/shihwally/short-video-copywriter/releases/download/v2.1.2/WenanStudio-2.1.2.apk) 即可。以下命令以 Windows 11 x64、PowerShell 和 Python 3.12 為例。

| 路徑 | 用途 |
| --- | --- |
| `android/app/src/main/java/studio/youguang/wenan` | 原生 Android、檔案、模型、影片處理、儲存與 WebView |
| `android/app/src/main/cpp` | 本機推理的 JNI/C++ 原始碼 |
| `web` | 手機和電腦共用介面、創作表單、素材和電腦管理頁 |
| `backend` | 工作室 API、資料庫、共用文字規則、公開網址讀取器 |
| `tools`、`tests` | 模型恢復、Android 建置、離線測試與驗收工具 |

## 準備工作區

建議選較短的磁碟路徑。第一次取得 Gradle、Android 套件和上游依賴時需要連網。準備 Android SDK Platform 35、Build Tools 35.0.0、Platform Tools、JDK 17 與 Python 3.12。Gradle Wrapper 使用 8.11.1，請按本機安裝位置設定 `JAVA_HOME`、`ANDROID_HOME`。

```powershell
git clone https://github.com/shihwally/short-video-copywriter.git
Set-Location short-video-copywriter
py -3.12 -m venv .venv
$py = (Resolve-Path .venv/Scripts/python.exe).Path
& $py -m pip install -r requirements.txt -r requirements-tests.txt
```

建置本版請使用同版本 2.1.2 的 GitHub APK。首頁置頂的網盤提供 2.1.1，適合直接安裝，版本及內含模型與本次編譯流程不同。

從 [Releases](https://github.com/shihwally/short-video-copywriter/releases/tag/v2.1.2) 下載同版本 APK，放在專案**上一層**，保留 `WenanStudio-2.1.2.apk` 名稱。不要放在專案的 `dist`，那裡是自己的簽名產物輸出位置。先比對 [SHA-256 清單](https://github.com/shihwally/short-video-copywriter/releases/download/v2.1.2/SHA256SUMS.txt)。

## 還原 Android 元件並建置

```powershell
$apk = (Resolve-Path ../WenanStudio-2.1.2.apk).Path
Get-FileHash -Algorithm SHA256 -LiteralPath $apk
& $py -B tools/fetch_android.py --apk $apk
& $py -B tools/prepare_mobile.py $apk
& $py -B tools/build_android.py --online
```

1. `fetch_android.py` 從 Maven Central、sherpa-onnx Releases、PyPI 取得固定版本的三個檔案，驗證大小與 SHA-256。可加 `--offline` 檢查已取得的元件。指定 `--apk` 時只還原兩種 ABI 的 JNI 函式庫，校驗值不符就停止。另有幾個較小的 Java 組件和 Gradle Wrapper 隨源碼提供。
2. `prepare_mobile.py` 使用已提交的 `mobile_models.json` 逐檔核對內建模型。資源放在 `.qa/mobile2/restored`，不會納入 Git。只解出清單中的模型，不還原發行者的私人圖片、個人資料或其他資源。翻譯專用模型是獨立項目。
3. `build_android.py` 組裝 Android、執行 lint、加入內建模型、對齊、簽名及驗證。網路依賴已快取時可省略 `--online`。輸出是 `dist/WenanStudio-2.1.2.apk` 及驗證文字檔。部分 Windows 設定若命令列使用非英文字元路徑有問題，可在短英文路徑重試。
4. 首次自行簽名時腳本會在本機建立 `.signing`。保護並備份自己的金鑰，不可上傳到 GitHub。自簽版與正式版簽名不同，不能互相覆蓋。請使用獨立模擬器，或自行改用不同應用程式 ID 測試。預設的公開版編譯不需要私人圖片，該區塊會自動隱藏。

若只驗證原始碼，可以在準備依賴和 JNI 後執行 `android/gradlew.bat -p android :app:assembleRelease :app:lintRelease`。Gradle 產出的 unsigned APK 不包含建置腳本後加的大型離線模型，日常使用請以完整的簽名包為準。

### 不沿用預編譯 JNI

`tools/build_native.py` 與 `android/app/src/main/cpp` 提供重建方式。使用 NDK r28c、CMake、Ninja 及 [llama.cpp 固定提交](https://github.com/ggml-org/llama.cpp/tree/b4768955c47f8052710dbbe0cbf816f9e7aca93d)。設定 `WENAN_NDK` 為 NDK 目錄，`WENAN_CMAKE`、`WENAN_NINJA` 為各執行檔完整路徑，`WENAN_LLAMA_SOURCE` 為該提交的原始碼根目錄。

```powershell
& $py -B tools/fetch_android.py
& $py -B tools/build_native.py --abi both
```

自行編譯的 JNI 可能與發行版雜湊不同。此路徑不需要用 `--apk` 覆蓋自己的編譯結果。安裝完整離線模型仍需相符的資料檔。替換相容的影音函式庫時，在固定依賴還原後將自己的編譯結果放入 `android/app/libs`，重新編譯並簽名。若重新執行預設依賴檢查，它會按正式版清單拒絕未匹配的檔案。

## 選用 Python 工作室

```powershell
# 僅在本機啟動
& $py -B start.py
# 或者，停止上述程序後，在受信任的區域網路提供手機連線
& $py -B start.py --lan
```

管理台預設由啟動程序在本機打開，使用 127.0.0.1 的 18741 連接埠。手機端服務使用獨立的 TLS 連接埠 18742。需要配對時，到管理台建立一次性配對碼，再在手機「连接工作室」掃描。請避免在公網直接開放服務。啟動後保留終端視窗，需要結束可在管理頁關閉。第一次啟動會在 `data` 建立本地資料庫和憑證，可用 `WENAN_DATA` 指定其他私人目錄。

**電腦端另需配置執行元件。** 啟動 API、帳號、素材和歷史管理只需相應軟體依賴。電腦端寫作、語音、翻譯及影片處理還需要下列本機元件。手機離線模式不讀取這些 Windows 路徑。此倉庫不分發私人 Windows 整合包。可指定 `WENAN_RUNTIME` 來切換元件根目錄。

- `runtime/media`　FFmpeg、FFprobe 與公開網址工具，請使用自己獲准使用的版本。
- `runtime/qwen`、`runtime/llama`　電腦端模型與 llama.cpp 執行檔。
- `runtime/asr`、`runtime/voice`、`runtime/ocr`　語音辨識、配音及 OCR。另見 `requirements-ocr.txt`。
- `runtime/translate`　電腦多語翻譯元件。建置方式見 `tools/build_translator.cmd`。

實際檔名與檢查方式請看 [tools/self_check.py](../tools/self_check.py)。在 Windows 可執行 `& $py -B tools/self_check.py` 檢查缺項。執行 `& $py -B -m pytest -q tests` 檢查程式邏輯，影音測試需備妥 FFmpeg 和 FFprobe。測試結果及適用範圍見[驗收紀錄](testing.md)。

整合測試請使用隔離的測試帳號、資料夾及獨立的 Android 模擬器。不要把自己的文案庫、配對碼、工作室憑證、個人歷史、完整日誌、模型權重或私鑰加入 Git。
