<div align="center">

<img src="docs/appicon.png" width="120" alt="NexFlow logo" />

# NexFlow

**開源的 Android 自動化 App**：用「**當…（WHEN）→ 就…（THEN）**」組出自己的流程，或直接**錄一次操作**讓手機照做。

[![Platform](https://img.shields.io/badge/Platform-Android-3DDC84?logo=android&logoColor=white)](https://www.android.com)
![minSdk](https://img.shields.io/badge/minSdk-30%20(Android%2011)-blue)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/jetpack/compose)
[![License](https://img.shields.io/badge/License-Apache%202.0-D22128)](#授權)
[![Google Play](https://img.shields.io/badge/Google%20Play-NexFlow-414141?logo=googleplay&logoColor=white)](https://play.google.com/store/apps/details?id=com.adsf.nexflow)

**繁體中文** ｜ [English](README.en.md)

</div>

---

## 🎬 錄一次，手機就會做：分享目前的 Wi‑Fi

想把家裡 Wi‑Fi 的 QR code 給朋友，平常要點：設定 → 網路 → Wi‑Fi → 目前的網路 → 分享。錄一次就好：

<img src="docs/screenshots/rec_steps.png" width="100%" alt="四個步驟：首頁選單的錄製操作、錄製中的 Wi‑Fi 清單、錄好的步驟、在畫面上框出目標" />

1. **按「錄製操作」**：在首頁的 ＋ 選單。
2. **照平常點一次**：下方面板顯示錄到哪一步。
3. **自動變成步驟**：每一步都是白話，例如「等待『分享』出現」「點『分享』」。
4. **在畫面上試找**：框出執行時會點哪一個，不會真的點下去。

- **不靠座標**：記下的是元素的文字與狀態，換一個 Wi‑Fi 名稱也找得到（先找名稱，找不到就找「已連線」那一列）。
- **該等的會等**：每一步前先等目標出現，不用自己加延遲。
- **需要你的地方會停下**：例如分享前的身分驗證，執行到時會等你完成。
- 錄製與畫面操作需要無障礙服務，**僅 GitHub 版**提供；執行時手機要是解鎖狀態。

想讓 AI 幫忙加觸發或通知（例如「刷 NFC 就跑這條」），把匯出的 `.flow` 連同 [給 AI 的說明](docs/ui-automation/GENERATOR_CONTRACT.md) 交給它即可，範例見 [錄製前](docs/ui-automation/examples/wifi-share.recorded.flow)／[加上 NFC 後](docs/ui-automation/examples/wifi-share.edited.flow)。

## ✨ 也可以自己組

- 🔋 電量低於 20% → 開省電、關藍牙
- 🏠 連上家裡 Wi‑Fi → 調回音量、開勿擾
- 📷 刷 NFC 標籤 → 開 App、朗讀今日行程
- 🤖 不想組？用一句話告訴內建的 **AI 助手**（Gemini、OpenAI、Claude、OpenRouter 或自訂服務，需自備 API 金鑰）

| 我的流程 | WHEN → THEN | 動作選擇 | 執行記錄 | 權限引導 |
|:---:|:---:|:---:|:---:|:---:|
| <img src="docs/screenshots/home.png" width="150" alt="我的流程" /> | <img src="docs/screenshots/builder.png" width="150" alt="流程編輯" /> | <img src="docs/screenshots/picker.png" width="150" alt="動作選擇" /> | <img src="docs/screenshots/logs.png" width="150" alt="執行記錄" /> | <img src="docs/screenshots/settings.png" width="150" alt="設定與權限" /> |

支援限制條件、變數（含跨流程的全域變數）、If／Else、Repeat、選單，可匯入 MacroDroid 的 `.mdr`／`.macro`。介面有繁中、简中、English、日本語。

---

## 📥 下載

| 版本 | 取得方式 | 差異 |
|------|----------|------|
| **GitHub 版** | [Releases](https://github.com/ADSFAaron/NexFlow/releases) 下載 `NexFlow-vX.Y.Z.apk` | 功能完整（含錄製、畫面操作、簡訊／來電） |
| Google Play 版 | [Google Play](https://play.google.com/store/apps/details?id=com.adsf.nexflow) | 依政策移除簡訊／來電／撥號、畫面操作、飛航模式切換 |

兩版簽章不同，不能互相覆蓋升級；換版前先匯出流程備份。

安裝 GitHub 版前，請核對 Release 附的 `NexFlow-vX.Y.Z.apk.sha256`：

```bash
shasum -a 256 -c NexFlow-vX.Y.Z.apk.sha256                             # macOS / Linux（兩個檔放在同一個資料夾）
Get-FileHash NexFlow-vX.Y.Z.apk -Algorithm SHA256                      # Windows PowerShell，與 .sha256 內的值比對
apksigner verify --print-certs NexFlow-vX.Y.Z.apk | grep SHA-256      # 選用：簽章指紋
```

### 更新

- **GitHub 版**：開啟 App 時會查詢有沒有新版（一天最多一次），有的話流程頁上方會出現提示，點「更新」會開啟 Release 頁面，由你下載並安裝；「關於 → 檢查更新」可以手動查詢，也可以關閉自動檢查。App 不會自己下載或安裝任何東西。
- **Google Play 版**：由 Google Play 提供更新，App 內的提示會帶你到 Play 商店。

---

## 功能一覽

| 類別 | 內容 |
|------|------|
| **觸發** | 時間、電量、螢幕／解鎖、開機、耳機、搖晃、環境光、Wi‑Fi、藍牙、來電、簡訊、通知、App 啟動、NFC、地理圍欄、手動 |
| **限制條件** | 時間範圍、星期、電量、充電、Wi‑Fi、藍牙、螢幕狀態、運算式；不成立時記錄是哪個條件擋下 |
| **動作** | 通知／Toast／朗讀、Wi‑Fi／藍牙／勿擾／音量／亮度、媒體控制、截圖、桌布、HTTP、開網址、剪貼簿、寫檔、分享、開 App／捷徑、簡訊／撥號、延遲、If／Repeat／選單／變數 |
| **畫面操作**（GitHub 版） | 錄製、點擊／長按／滑動、填字、切換開關、等待／確認畫面、讀取文字、文字辨識（OCR） |
| **其他入口** | 桌面小工具、快速設定圖塊、桌面捷徑 |
| **流程商店** | 瀏覽、安裝、更新大家投稿的現成流程，也能投稿自己的（[說明](docs/FLOW_STORE.md)）；目錄有簽章、安裝後預設停用 |
| **匯入／匯出** | `.flow`（[格式](docs/FLOW_SCHEMA.md)）、MacroDroid（[對照](docs/MACRODROID_IMPORT.md)）；匯入的流程一律先停用 |

<details>
<summary>變數與條件式（點開看圖）</summary>

欄位右邊的 `{ }` 插入變數，條件式用「值 A → 運算子 → 值 B」點選組成，打錯的變數名會擋下儲存。

| 條件式 | 插入變數 | 錯字警示 | 全域變數 |
|:---:|:---:|:---:|:---:|
| <img src="docs/screenshots/condition_builder.png" width="170" alt="條件式產生器" /> | <img src="docs/screenshots/variable_insert.png" width="170" alt="插入變數選單" /> | <img src="docs/screenshots/unknown_var_warning.png" width="170" alt="未知變數警示" /> | <img src="docs/screenshots/global_variables.png" width="170" alt="全域變數" /> |

</details>

🔒 **安全設計**：AI 產生與匯入的流程一律停用、需你檢視後才能啟用；別人分享的流程不能寫進 NexFlow 的資料夾，每分鐘最多 5 則簡訊、5 通電話、60 個網路請求。

## 權限

App 的「設定」分頁會逐項引導開啟。

| 功能 | 權限 |
|------|------|
| 錄製、畫面操作、App 啟動觸發、截圖 | 無障礙服務 |
| 通知觸發／通知動作 | 通知存取／通知權限 |
| 準時的定時觸發 | 鬧鐘與提醒 |
| 地理圍欄、指定 Wi‑Fi 名稱 | 定位（地理圍欄需背景定位） |
| 亮度、勿擾 | 修改系統設定、勿擾存取 |
| 簡訊／來電／撥號（GitHub 版） | 簡訊、電話 |
| 飛航模式（GitHub 版） | `WRITE_SECURE_SETTINGS`（ADB 授權一次，App 內可複製指令） |

## 已知限制

- **畫面操作需要解鎖**：鎖定時會等到逾時並失敗，不會繞過鎖屏或驗證；適合手動、NFC、解鎖或開 App 時觸發。
- **未授權「鬧鐘與提醒」時定時會不準**，最多延後約一小時；流程卡片會提示。
- **激進省電的機型可能停止監聽**感應器與連線類觸發，請自行把 NexFlow 加入電池白名單。
- **Wi‑Fi 無法靜默開關**（Android 10 起的限制），會跳出系統面板讓你確認。
- **NFC 在 App 關著時只認 NDEF 標籤**；交通卡、門禁卡不會觸發，寫了網址的標籤仍會開瀏覽器。
- **MacroDroid 匯入是部分對照**，轉不過去的項目會逐項列出。
- 同一流程執行中再被觸發會略過，不排隊。

---

## 開發

```bash
./gradlew :app:assembleGithubDebug       # GitHub 版 debug APK
./gradlew :app:assembleGithubRelease     # GitHub 版 release APK（需 app/keystore.properties）
./gradlew :app:bundlePlayRelease         # Play 版 AAB
./gradlew :app:testGithubDebugUnitTest :app:lintGithubDebug   # 單元測試與 Lint
```

需要 JDK 17+、Android SDK Platform 37。模組：`app`（UI、服務、執行器）、`core/automation`（流程模型與直譯器）、`core/flow-schema`（`.flow` 格式與驗證）、`core/macrodroid-compat`、`core/flow-store-tools`（流程商店 CLI）。測試分層、flavor 與新增觸發／動作的步驟見 [CONTRIBUTING.md](CONTRIBUTING.md)。想先看懂程式碼怎麼分、改某件事要動哪些檔，讀 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)；所有文件的索引與性質在 [docs/README.md](docs/README.md)。

## 參與貢獻

- 💬 [Discussions](https://github.com/ADSFAaron/NexFlow/discussions)：使用問題、流程分享、點子
- 📋 [CONTRIBUTING.md](CONTRIBUTING.md)：開發環境與測試
- 🤝 [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md)
- 🔐 [SECURITY.md](SECURITY.md)：安全問題請私下回報

## 授權

[Apache License 2.0](LICENSE)，Copyright 2026 ADSFAaron and the NexFlow contributors。送出貢獻即表示同意以相同授權釋出。
