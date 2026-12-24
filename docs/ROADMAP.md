# NexFlow 遠期計畫

這份文件記錄**已經評估過、但要等外部條件成熟才做**的項目、**想做但不急**的改進，以及評估後決定不做的項目。每一項都寫明「什麼時候該重新拿出來看」，避免下次又從頭研究一次。

---

## 等待外部條件

### 讓系統的 Gemini 助理執行 NexFlow 流程（AppFunctions）

- **評估日期**：2026-11-09
- **狀態**：⏸ 等待 Google 開放

**目標**：使用者對系統的 Gemini 說「幫我跑回家模式」，Gemini 直接執行對應的 NexFlow 流程。未來若 Gemini 支援跨裝置（手錶、網頁版透過手機做事），也一併受惠。

**為什麼現在不做**

- 官方管道是 [AppFunctions](https://developer.android.com/ai/appfunctions)（App 在裝置上扮演 MCP server，把函式當工具提供給 agent）。官方標示 **Experimental**，只支援 **Android 16 以上**。
- 官方原文：「As of May 2026, AppFunctions integration with Gemini is in a private preview with trusted testers」。NexFlow 可以先實作，但一般使用者的 Gemini 不會呼叫它，做了也沒有效果。
- 跨裝置部分：
  - Wear OS 的 Gemini 會借用配對手機的設定，但官方只列出 Google 自家服務，沒有提到第三方 AppFunctions。
  - 網頁版／電腦版 Gemini 操控手機，目前只有 App 拆解挖到的字串，Google 沒有正式公布。

**何時重新評估**（任一條件成立即可）

- AppFunctions 的 Gemini 整合脫離 private preview，或第三方 App 可以自行上架
- NexFlow 被 [Early Access Program](https://forms.gle/GN5ybjQFhzHRCguM7) 選上
- Google 正式推出跨裝置呼叫手機 App 的功能

**屆時的設計草案**

| 項目 | 內容 |
|------|------|
| 函式 | `listFlows()` 列出可執行的流程，`runFlow(name)` 執行一個流程。第一版**不收參數**，不把 Gemini 給的文字當變數帶進流程 |
| 開關 | 每個流程加「允許 Gemini 執行」，**預設關閉**；`listFlows()` 只回傳有開的流程 |
| 版本 | `@RequiresApi(36)`，Android 15 以下完全不受影響 |
| 安全 | AI 一句話就能觸發，風險等同外部呼叫。`ActionPolicy.LITERAL_ONLY_KEYS`、`SlidingWindowRateLimiter` 照常適用。日後若要開放參數，比照 `{{trigger.*}}` 的威脅模型處理 |
| 執行路徑 | 走既有的 `FlowExecutionService` + `ACTION_RUN_FLOW`，不另開一條執行路徑 |
| 測試 | `adb shell cmd app_function list-app-functions --package com.adsf.nexflow` 驗證註冊；用同一組指令驗證執行。開關邏輯用 Robolectric 測 |
| Play | 流程名稱會出現在 Gemini（Google）那一端，需評估 Data safety 表單是否要更新 |

**參考資料**

- [Overview of AppFunctions | Android Developers](https://developer.android.com/ai/appfunctions)
- [AppFunctions sample](https://github.com/android/appfunctions)、[AppFunctions agent skill](https://github.com/android/skills/tree/main/device-ai/appfunctions)
- [Use Gemini on your smartwatch – Google Help](https://support.google.com/gemini/answer/16401122?hl=en)

---

## 想做，不急

### AI 修改預覽：更聰明的差異比對（FlowDiff）

- **評估日期**：2026-11-13
- **狀態**：💡 有空再做，沒有使用者回報

AI 助手提議修改流程時，預覽會標出哪些步驟是新增、刪除或修改（`app/.../ui/ai/FlowDiff.kt`）。做法是：

1. 先用 LCS 找出「類型和設定都一樣」的步驟當錨點，錨點之間的就是刪除或新增；
2. 再把「刪除緊接著同類型的新增」合併成一列「修改」，顯示前後差異。

第 2 步只看**緊鄰**的一對。AI 連續改了兩個步驟（A→A′、B→B′）時，LCS 會排成「刪 A、刪 B、增 A′、增 B′」，沒有任何一對緊鄰，預覽就變成四列刪增，而不是兩列修改。結果不會錯，只是不好讀。

**改法方向**：在每一段錨點之間，把刪除和新增**依類型配對**（同類型依順序配；同類型有多個時可再比設定相似度），配不上的才留成刪除或新增。範圍只在 `pairChanges`，`FlowDiffTest` 已有基礎可以加案例。

**重新評估的時機**：使用者回報預覽看不懂，或 AI 一次改多個步驟變成常見用法。

### AI 遮蔽：路徑裡的 token（Telegram、Slack、Discord）

- **評估日期**：2026-12-17
- **狀態**：💡 暫緩，等 NexFlow 有這些服務的簡易串接方式再一起做

`FlowSecrets`（`app/.../data/store/FlowSecrets.kt`）只遮 `headers` 的值、URL 的 userinfo 與名稱像金鑰的 query 參數、以及名稱像金鑰的變數。**機密放在 URL 路徑裡**的服務不在其內：Telegram Bot 的 `https://api.telegram.org/bot<TOKEN>/sendMessage`、Slack 的 `hooks.slack.com/services/T…/B…/<secret>`、Discord 的 `discord.com/api/webhooks/<id>/<token>`。這些網址整段就是憑證，AI 編輯流程時會連同流程原樣送給 Gemini 或自訂端點。HTTP 的 `body`（歸類為 NEUTRAL）也不遮。

為什麼先不做：NexFlow 目前沒有這些服務的整合，使用者要自己手寫 HTTP 請求才會碰到；單靠網域白名單補一條規則，只能涵蓋列到的服務，換個服務又漏。比較對的做法是先提供簡單好用的串接方式（例如選服務、貼上 token，由 App 組出請求並把 token 標為機密），遮蔽就能依「這個欄位是 token」判斷，不必猜網址長相。

**做的時候**：串接方式決定 token 存在哪個欄位，再讓 `FlowSecrets.derive` 與 `FieldPolicy.SECRET` 認得它；若先做規則，則對上述三個網域把路徑段當機密，並補 `FlowSecretsTest` 的案例。

**重新評估的時機**：決定做 Telegram／Slack／Discord 等通知串接，或使用者回報機密被送進 AI 對話。

### 自動備份到 Google 雲端硬碟（Drive API）

- **評估日期**：2026-12-24
- **狀態**：💡 2.0 之後

2.0 先做手動的整包備份（[plans/BACKUP.md](plans/BACKUP.md)）。之後要自動化的話，用 Drive API 上傳同一個備份檔，不用系統檔案授權（雲端硬碟能否長期保留寫入權限沒有驗證過）。換手機後登入同一個 Google 帳號，App 能自己找到備份。

**做之前要準備**

| 項目 | 內容 |
|------|------|
| Google Cloud | OAuth 同意畫面；debug、GitHub release、Play 簽章各一個 Android 用戶端 |
| 相依 | `play-services-auth`；沒有 Google Play 服務的手機用不了，手動備份要留著 |
| 範圍 | [`drive.appdata` 或 `drive.file`](https://developers.google.com/workspace/drive/api/guides/api-specific-auth)，兩者都是非敏感範圍。前者使用者看不到檔案，後者看得到 |
| 密碼 | 背景執行沒辦法詢問，密碼要用 Android Keystore 保護後存在手機上 |
| 文件 | 隱私權政策、Play Data safety |

**重新評估的時機**：2.0 發布後，有使用者反映忘記手動備份或想要自動備份。

### SECURITY.md 寫明沒有漏洞獎金

- **評估日期**：2026-12-24
- **狀態**：💡 2.0 之後

在 `SECURITY.md`「我們的回應」加一句：「本專案沒有漏洞獎金，有效的回報會在安全公告中具名感謝。」

**重新評估的時機**：2.0 發布、公開安全公告時一併加上。

---

## 評估後不做

### 強制停止其他 App

- **評估日期**：2026-11-09
- **結論**：一般 App 做不到，不實作。

| 方式 | 為什麼不行 |
|------|-----------|
| `am force-stop` 的等效 API | 需要 `FORCE_STOP_PACKAGES`，只發給系統簽章或預裝 App |
| `ActivityManager.killBackgroundProcesses()` | 本來就只殺背景程序。官方文件寫明 Android 14 起「third party applications can only use this API to kill their own processes」 |

**可能的繞道方式（目前不打算做）**

- 用無障礙服務自動按「應用程式資訊 → 強制停止」：會因廠商與語系而失效；而且這是新的無障礙用途，Play 的無障礙使用聲明可能要重送。
- Shizuku／root 執行 `am force-stop`：使用者門檻太高。
- 如果需求其實是「重新開乾淨的畫面」，可以改用 `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TASK` 開啟目標 App。這不會停止它的程序或服務。
