# 計劃書：一般流程送給 AI 前遮蔽機密值

**狀態**：✅ 已實作（2026-12-07）— NexFlow#55（§3.1–§3.3）與後續 PR：執行紀錄改用 `FlowSecrets`，以及§4 的第二階段。第二階段的實際範圍是 `number`、`contact`，設定位於「設定 → AI 助手 → 隱私」，預設開啟；`ssid`、座標仍不遮。
**相關文件**：`PRIVACY.md` 附錄 A.1 的警告框、`TERMS.md` 附錄 A

---

## 1. 問題

「用 AI 編輯」會把整個流程送給使用者選擇的 AI 服務（Gemini 或自訂的 OpenAI 相容端點）。

- **商店流程**：已有保護。`StoreSecrets.maskFor(flowId)` 依安裝紀錄裡標為機密的值建立 `SecretMask`，`AiChatSession` 送出前用 `hide()` 換成 `⟦secret:<id>⟧`，`AiChatViewModel.saveFlow()` 儲存時用 `restore()` 換回原值。
- **使用者自己建立的流程**：`maskFor()` 找不到安裝紀錄，回傳 `SecretMask.NONE`。HTTP 標頭裡的權杖、網址中的 API key，以及變數預設值，都會**原樣送出**。

這也和政策的寫法衝突：§1.1 說機密值在 AI 助手中會被遮住，§1.3 卻說會完整送出。新版政策先照實寫「一般流程目前沒有這層保護」，等本計劃完成後再改。

Gemini 的**未付費方案**可能由人工審閱輸入內容，Google 也要求不要提交機密資訊，所以這個問題的優先順序高於一般的隱私改善。

## 2. 目標與非目標

**目標**

1. 一般流程送給 AI 前，自動遮蔽**可判定為機密**的值，並沿用既有的 `hide` / `restore` 機制，讓 AI 改過的流程儲存後仍保有原值。
2. 已存在裝置上的舊對話若含有原值，再次送出前也要先遮蔽。
3. 首次使用 AI 前，讓使用者看到會送出哪些類型的資料、送給哪個服務。

**非目標**

- 不遮蔽使用者在對話中**自己打的字**。這是使用者主動提供的內容，在首次揭露中說明即可。
- 第一階段不遮蔽電話號碼、Wi-Fi 名稱、座標等 `PERSONAL` 欄位（見 §4 的待決事項）。
- 不改變匯出的行為：自己的流程匯出時仍保留完整值（使用者用匯出當作備份）。

## 3. 設計

### 3.1 哪些值算機密

新增 `FlowSecrets`（`app/.../data/store/` 旁，或移到 `data/secrets/`），從**流程本身**推導出機密值，再與商店的遮蔽合併：

| 來源 | 規則 | 備註 |
|---|---|---|
| 商店安裝紀錄 | 沿用 `StoreSecrets.maskFor()` | 不變 |
| `headers` 欄位 | 每一行 `Name: value` 取冒號後的值 | 與 `StoreExport.SECRET_KEYS = setOf("headers")` 是同一份清單。把它移到 `core/flow-schema` 的 `FieldPolicy.SECRET`，讓投稿精靈和這裡共用 |
| `url`、`tap_url` | URL 的 userinfo（`user:pass@`），以及名稱符合 `(?i)^(api[_-]?key\|key\|token\|access[_-]?token\|secret\|password\|pass\|auth\|sig\|signature)$` 的查詢參數值 | 只取值，保留網址其餘部分，讓 AI 仍看得懂要連到哪 |
| 流程變數的預設值 | 變數名稱符合同一組模式（例如 `api_token`） | `FlowContextFormatter` 會送出 `name = defaultValue` |

所有值仍受 `SecretMask.MIN_LENGTH = 4` 限制，以免短字串把整段訊息遮掉。不含 `{{變數}}` 的值才遮蔽，例如 `Bearer {{token}}` 本身不是機密。

### 3.2 套用的位置

| 位置 | 現狀 | 改為 |
|---|---|---|
| `AiChatSession`（約第 150 行） | `storeSecrets?.maskFor(flowId)` | `flowSecrets.maskFor(flow)`，同時涵蓋 `baselineFlow` 與 `startFlowEditing` 的內容 |
| `AiChatViewModel.saveFlow()`（約第 219 行） | 同上 | 同一個 mask 做 `restore()` |
| 還原舊對話（`store.load(flowId)` → `restoreHistory`） | 原樣載回 | 載回後先對 history 做 `hide()`，再交給 orchestrator |
| 執行紀錄（`FlowEngine` 第 333 行） | 只遮商店流程 | **選做**：一併改用 `flowSecrets`，讓錯誤訊息裡的權杖也被遮住 |

`maskFor` 需要同一份 mask 在「送出」與「儲存」兩端一致。如果使用者在對話期間改了流程，儲存時要用**送出時**的 mask，避免換回錯誤的值。做法：`AiChatSession` 在開始編輯時保留 mask，`saveFlow()` 使用它。

### 3.3 首次使用的揭露

- 第一次送出 AI 訊息前，顯示一次對話框，說明：
  - 送往哪個服務（Gemini，或自訂端點的網域）；
  - 會送出的資料類型（與 `PRIVACY.md` A.1 的表格一致）；
  - 機密值會自動遮蔽，但電話號碼、訊息內容等仍會送出；
  - 選擇 Gemini 時，提醒未付費方案可能用於改善產品並由人工審閱，以及 18 歲的年齡要求。
- 同意的紀錄存在 `nexflow_ai.xml`。**換服務或換端點時重新顯示**。
- 對話框是 `AlertDialog`，依 CLAUDE.md 用 Robolectric 斷言，不使用截圖測試。
- 四個 `strings.xml` 都要加字串。

## 4. 待決事項

1. **是否也遮蔽 `PERSONAL` 欄位**（`number`、`contact`、`ssid`、`lat`/`lng`）？
   - 好處：電話號碼與位置不會送出。
   - 風險：座標是數字，以子字串替換時可能誤傷其他數字；AI 在「把號碼改成 X」這類需求上會看不到原值。
   - 建議：第一階段只做 §3.1；第二階段在 AI 設定加入「同時隱藏電話與位置」開關，預設開啟，只遮 `number` 與 `contact`。
2. **`FieldPolicy.SECRET` 的新增會影響 `FlowCatalogTest` 與 `FieldPolicyTest` 嗎？** 只是新增一個集合，不改 `ConfigField`，預期不需要重產 catalog，實作時確認。

## 5. 測試（每一項都先用突變證明測試會失敗）

| 層 | 測試 | 突變 |
|---|---|---|
| JVM | `FlowSecretsTest`：標頭、URL 參數、userinfo、變數預設值都會被抽出；`{{變數}}` 與短值不抽 | 把抽取規則改成回傳空集合 |
| JVM | `SecretMask` 對合併後的 mask 做 `hide` → `restore` 可以還原原文 | 拿掉 `restore` 中的一個來源 |
| Robolectric | `AiChatSession` 開始編輯一般流程時，送給 orchestrator 的文字**不含**權杖原值 | 改回 `storeSecrets?.maskFor` |
| Robolectric | 儲存 AI 修改後，資料庫中的流程仍是原值，而不是 `⟦secret:…⟧` | 拿掉 `saveFlow()` 的 `restore` |
| Robolectric | 舊對話的 history 含原值時，載回後再送出的內容不含原值 | 拿掉載回時的 `hide` |
| Robolectric | 首次揭露只在第一次與換服務時顯示 | 把同意紀錄的鍵寫死成已同意 |

## 6. 完成後要更新的文件

- `PRIVACY.md`、`PRIVACY.en.md` 附錄 A.1 的 ⚠️ 警告框：改成「標頭、網址中的金鑰與權杖，以及名稱看起來是機密的變數預設值會被遮蔽；電話號碼、訊息內容等其他設定值仍會送出」。依政策第 9 節，這是**縮小**傳送範圍，不需要預先公告，但要更新日期。
- `CHANGELOG.md`
- `docs/FLOW_STORE.md` 的「機密值」段落：說明一般流程也有遮蔽。

## 7. 相關的後續事項（不在本計劃範圍，但這次審查時發現）

| 事項 | 位置 | 為什麼 |
|---|---|---|
| 投稿表單的勾選文字改成「有權依 CC0 釋出」、「了解審核前就會公開」、「同意服務條款與 MODERATION.md」 | 商店 repo 的 `.github/ISSUE_TEMPLATE/submit-flow.yml` | 目前寫的是「have the right to share it」，與 `TERMS.md` B.3 不一致。已開 [nexflow-flow-store#17](https://github.com/ADSFAaron/nexflow-flow-store/issues/17) |
| App 內的投稿精靈在送出前顯示投稿條款 | `StoreSubmitScreen` | `TERMS.md` 第 1 節第 2 項承諾「使用前提供條款」，目前只在 GitHub 表單上（#17 修好後即符合）。**暫緩**，與 Play UGC 一起處理 |
| 評估 Google Play 的 UGC 政策要求（App 內檢舉、封鎖使用者、投稿前接受規則） | Play 版本 | 目前檢舉與投稿都只透過 GitHub，Play 審查時有風險。**暫緩**：play 版商店近期不上線（2026-12-07） |
| 「關於」頁的頭像改成內建資源 | `AboutScreen.DEVELOPER_AVATAR_URL` | 可以移除一項對 GitHub 的連線，`PRIVACY.md` 第 3 節就能少一列 |
| ✅ 「關於」頁依 App 語言連到 `PRIVACY.en.md` / `TERMS.en.md` | `ui/about/LegalLinks.kt` | 已完成：中文連中文版，其他語言連英文版；`LegalLinksTest` 也檢查連到的檔案確實存在 |
| 錄製流程與 UI 自動化進入發行版前，更新 `PRIVACY.md` A.7，並重新提交 Play 的無障礙聲明 | `feature/recording-to-flow-v2` | 發行版的無障礙設定目前沒有 `canRetrieveWindowContent`，政策只寫到這個程度 |
| AI 金鑰改用加密儲存（Android Keystore） | `AiPrefs` | 政策目前照實寫「未另行加密」；改了之後可以把這句拿掉 |
