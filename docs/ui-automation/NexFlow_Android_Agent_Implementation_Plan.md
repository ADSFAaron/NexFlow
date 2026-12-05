# NexFlow 錄製生成 Flow：Android 執行端完整實作規格

版本：1.3｜日期：2026-12-05｜用途：交給 Android Studio coding agent 執行

1.3 修訂決策：「系統錄影 → 外部 AI 看影片生成」改為「手機上錄製操作」。使用者在 NexFlow 按錄製、照常操作一次，`FlowRecorder` 從無障礙事件取得被點元素的 ID、文字與狀態，直接產生可執行的 v2 流程。外部 AI 不再從影片猜定位，只依 [GENERATOR_CONTRACT.md](GENERATOR_CONTRACT.md) 與 [examples/](examples/) 修改觸發器、條件及非螢幕動作，UI_* 步驟原樣保留。原 W12（示範證據）因此取消；`.nexdemo` 格式與 CLI 檢查暫留在 core，確定不用時一併刪除。下文提到錄影、影片或示範證據之處，若與本段衝突，以本段為準。

W00 查核及發布決策：Store repo 已公開，master 的 flows/ 有六項。這六條是暫放的 AI 範例，尚未使用。維持單一 v2；切換前公告舊版 App 將無法讀取新版 Store，說明升級與重建方式。

本次修訂決策：允許不相容改版，App 與 Flow Store 統一切換至單一新格式。移除 v1 runtime／adapter、雙格式匯出與舊手勢動作別名；舊 Flow 可在明確公告後清除重建。修訂不刪減既定的新執行能力，重點是移除歷史包袱與重複路徑。

專案：https://github.com/ADSFAaron/NexFlow

檢查基準：`master` 的 `64bc894`（app 1.7.3、minSdk 30、Room v5）。這是程式碼靜態檢查後的規格，尚未做手機實測。實作前須讀取工作目錄的 AGENTS.md、檢查最新 HEAD，對照路徑及行為；若已有相關實作，整合而非重做。不得覆蓋使用者未提交的變更。

## 0. 給實作 agent 的工作指令

請實作本文件所有必要工作包 W00–W15，依相依順序完成；工作包是拆分提交與驗證的單位，不代表可以只完成前幾項就宣稱交付。這次的交付目標是完整的 GitHub 版 Android UI automation 執行能力，以及「手機錄製 → Flow → 外部 AI 調整觸發器／條件／動作 → 手機試跑 → 診斷修正」所需的檔案契約、工具及文件。

請先在 repo 中建立可追蹤的工作清單，將本文件的工作編號、對應 commit、驗證結果、尚未完成項目列出。逐包完成實作與有意義的測試後繼續下一包。若環境無法執行某項測試，保留測試程式與具體重現步驟，清楚標示未執行，不得用 stub、TODO、固定成功結果或僅有 UI 佔位的方式交付。

流程行為與檔案契約以下文為準；類別名稱、檔案拆分可依最新 repo 調整，但必須有對照表。遇到 API 或裝置限制，回報可重現的限制與正確失敗行為，不得悄悄降低功能或讓失敗顯示成功。實作期間自行處理例行工程選擇；只有真正阻擋完成、且本文件沒有決策的產品問題才提出。

## 1. 完整產品目標與範圍

使用者在 NexFlow 內按錄製，照常操作一次，手機直接產生 v2 流程；可在手機上校正目標、逐步試跑及正常執行。需要調整觸發器、條件或加上非螢幕動作時，可匯出 `.flow` 交給外部 agent 依 NexFlow 契約修改後再匯入；失敗時可匯出診斷供修正。

本次必須完成：

- 元件、OCR、圖片及座標定位，文字輸入、系統操作、可控手勢、資料讀取、條件等待、結果驗證。
- 螢幕操作排程、取消、逾時、暫停／恢復、有限重試與不確定結果處理。
- 單一 Flow v2 格式、素材打包、當前能力檢查、編輯器、權限引導、目標選取器、除錯器及診斷匯出。
- 手機錄製、外部修改契約與範例、CLI 驗證、既有 App 內 AI 的新能力對接。
- GitHub debug/release 可建置；保留有用的既有功能，但允許整理舊資料模型／動作；保留無關設定及 Play flavor 的建置能力。

邊界已決定：

- 新 UI automation 功能僅開放 GitHub flavor，不將本功能上架 Play。保留既有 Play 產品，新增能力在 Play 顯示不相容，不能被匯入流程繞過限制。
- Flow Store 在公告後切換單一 v2，修改其 schema、範例、投稿工具、index／bundle 產生器以配合新格式。不建立舊 store 版本支援、歷史 bundle 轉接或雙版維護；重建開發中資料與測試 fixture 即可。
- 執行以手機本地固定規則為主，不能把每次定位、點擊都綁定雲端 AI。無 API key、無電腦連線、無 root／ADB／Shizuku 時，已設定的流程仍能執行。
- 錄製用既有無障礙服務的事件，不另造 MediaProjection 錄影器，也不收影片。
- 外部 agent 只修改已錄好的流程，不從影片推定位。本次要交付可實際使用的契約、範例、驗證與交接文件；不另建雲端分析服務或常駐遠端控制伺服器。
- 不承諾所有 App 均可操作。受保護畫面、缺少語意節點的自繪介面、系統限制須可辨識與正確回報；不能繞過鎖定畫面、驗證碼或生物辨識。

完整串接的驗收範例：手機錄製一條「開 App → 搜尋 → 讀取結果」流程，外部 agent 加上「依條件通知」與觸發器；手機完成匯入、目標校正、試跑與正常執行，再把一次刻意製造的失敗診斷交回外部 agent 修正並重新匯入。

## 2. 現有程式基礎與必須修正的缺口

| 路徑／模組 | 已確認的基礎 | 本次變更方向 |
| --- | --- | --- |
| `core/automation/.../model/DomainModels.kt` | Action.config 是 `Map<String,String>`，ExecutionStatus 僅 SUCCESS/FAIL/SKIPPED | 統一結構化 config、共用 step policy 與執行狀態；不維護舊 string-map 格式 |
| `core/automation/.../interpreter/FlowInterpreter.kt` | 純 Kotlin，已有 IF/REPEAT/MENU、變數替換、StepReport | 增加 run context、UI policy、暫停、驗證、輸出與結構化結果 |
| `core/flow-schema/.../FlowJson.kt`、`FlowSchemaValidator.kt` | v1 JSON，僅支援 schema 1 | 以單一 v2 契約取代，版本不符直接拒絕，不保留 v1 adapter |
| `app/.../data/FlowJsonMapper.kt` | 複合 config 可被變成 JSON 字串；匯出又包成 primitive；未知動作降為 TOAST | 單一結構化模型往返；刪除雙重編碼及未知動作 fallback |
| `app/.../service/FlowEngine.kt` | 同一 Flow 防重入；不同 Flow 可同時執行 | 跨 Flow 的螢幕使用權與 run 狀態機 |
| `GestureCoordinator`、`GestureActionSupport` | buffered channel + 無逾時 deferred.await | 每筆請求有 run 身分、期限、取消及失聯清理 |
| `NexFlowAccessibilityService.kt` | 點擊／滑動、截圖、App 切換事件 | 節點快照、事件、單一操作通道、服務生命週期 |
| `nexflow_accessibility_config.xml` | 手勢、截圖；未宣告讀取視窗內容 | GitHub 專用讀取權限、必要事件與 flags |
| `ScreenshotCoordinator` | 把圖存相簿後回傳 Boolean | 擷取與保存分離，供 OCR、圖片定位、診斷共用 |
| `StepCollector`、`ExecutionStepEntity` | 已有逐步紀錄，完成後才集中保存，預設上限 200 | 增量保存 run／attempt／證據，程序死亡仍可診斷 |
| `FlowConfigValidator`、`AiCatalog`、`ActionConfig` | 規則部分來自 Android 編輯器 | 共用純 JVM 契約為權威來源，UI/AI/CLI 引用 |
| `core/flow-store-tools` | store validate、stub dry-run、from-export | 擴充單檔／素材包驗證；不把 stub 成功當裝置執行成功 |
| `app/.../data/local/NexFlowDatabase.kt` | Room v5 | 一次性清除舊 Flow 與其相依資料，保留無關設定；不新增舊 Flow 執行路徑 |

路徑表中的省略代表既有 package 前綴；agent 須在工作清單補實際檔案。先修正文件與實作參數不一致，例如 OPEN_APP 的實際 `package_name`、TOAST 的實際欄位及既有手勢能力，不得直接依過時文件生成。

## 3. 架構決策

### 3.1 分層

1. `core/automation`：保留 Android-free；放 RunContext、狀態機、UI model、driver 介面、純邏輯 selector/predicate、重試規則、執行結果。
2. `core/flow-schema`：只放當前 v2 DTO、序列化、結構與語意驗證、catalog、能力需求、診斷／素材包的純資料契約。
3. `app/.../uiautomation`（新 package）：AndroidUiAutomationDriver、Accessibility 轉接、ScreenshotProvider、OcrEngine、TemplateMatcher、UiSessionManager、TargetResolver、EvidenceStore。
4. `NexFlowAccessibilityService`：只處理平台事件、節點讀取、實際手勢／節點／系統動作與連線生命週期，不能承擔 Flow 解譯、重試、匯入或 OCR 運算。
5. 既有 Hilt `ActionExecutor` multibinding：新增 UI executor 並整理既有 executor，共用 driver 與 runner，避免每種動作重做定位／逾時；不為已移除的動作保留轉接器。
6. 編輯器、App AI、匯入及 CLI 使用同一份 ActionDefinition／CapabilityDefinition。不要再把 Android UI widget 當作唯一驗證規則來源。

不新增不必要的 Gradle 模組。若為隔離 GitHub-only OpenCV／ML Kit 需要 android library 模組，可拆 `:core:ui-android`，但 core/automation、flow-schema、flow-store-tools 仍須可在純 JVM 執行。

### 3.2 Driver 邊界

至少提供：能力／連線查詢、取得 screen/window 快照、查詢 target、等待 predicate、節點動作、手勢、global action、擷取螢幕。所有回傳均為可序列化的資料或可釋放的 image handle；不可將 AccessibilityNodeInfo、Bitmap、Context、View 傳入 core。

使用 `runId + requestId + serviceEpoch + deadline` 綁定平台請求。快照包含取得時間、單調時鐘、windowId、前景 package、displayId、旋轉、螢幕／內容／IME 範圍及擷取限制；節點使用快照內短期 handle，不將活節點物件長期快取或寫入 Flow。

## 4. 單一 Flow v2 契約與格式切換

### 4.1 序列化決策

- App、Store、App AI、外部 Skill、CLI 只讀寫 `schema_version: 2`。維持 schema_version 欄位作為格式閘門；這不代表必須維護舊版解析器。
- 根物件使用 `requirements`、`execution`、`assets`、`source` 強型別 DTO。Action 統一為 `id/type/config/policy/origin/order/enabled`；config 放動作參數，policy 放共通的執行規則。不要再增加獨立 action.ui 與 legacy config 兩套參數入口。
- Trigger／Condition／Action 的儲存 config 統一為結構化 `JsonObject`，真正的陣列、boolean、數字、物件不得被字串化。executor 由共用 ActionDefinition 一次解碼成型別化 config；逐步替換 string-map helper，不保留新舊兩種 domain config。
- 常值使用真正JSON型別；只有契約標示可插值的欄位才接受變數模板。數字／boolean欄位若允許完整 `{{variable}}` 引用，解析後依宣告型別轉換與驗證，失敗即回報欄位錯誤；不為相容而普遍接受數字字串／boolean字串。編輯器、AI、CLI、executor 使用同一套規則。
- UI 動作的 target/container/gesture 放在 config，timeout／retry／前後條件放在 policy。非 UI 動作也可使用適用的 policy；不為每一種動作另做一套重試／日誌／期限處理。
- 重構 repository/entity mapper、編輯器、AI tools／diff、分享匯出、Store 及 CLI 的所有路徑；必須往返同一份當前模型。AI 對話文字可保留，內嵌舊 Flow proposal 標記失效或清除，不另寫舊 proposal 的長期解析器。
- UI target、predicate、gesture 不參與任意整段字串替換；只替換契約標示可插值的文字葉節點，例如 text、package、輸入內容。插值完成後重新驗證型別與邊界；變數不能注入 selector AST、JSON 結構或 asset 路徑。
- 首個支援 Flow v2 的 App 版本定為 `1.8.0`。切換時由 build metadata 將版本注入 catalog。所有 v2 Flow 的最低版本至少為 `1.8.0`；若使用較晚加入的能力，取所需版本的最大值。發布驗收核對 APK 的 versionName、catalog 及 CLI 推導結果。
- 匯入先檢查根schema_version，再解碼動作；不支援的schema直接提示重新建立，無需解碼舊動作。當前格式匯入一律停用。遇到舊 schema、未知動作／欄位／能力、缺素材或版本不符，直接拒絕並列出原因；不新增相容草稿庫、舊檔瀏覽器或雙版編輯器。NEEDS_BINDING 是當前格式的合法待設定步驟，與不支援的格式不同。
- SIMULATE_TAP／SIMULATE_SWIPE 由 UI_TAP（POINT target）／UI_GESTURE 取代。刪除舊 enum、executor、編輯器、AI 描述及 catalog 項目，不保留 alias。OPEN_APP 等有用動作保留用途，參數依當前契約統一，不為舊參數名保留別名。
- MacroDroid 是獨立外部格式的入口，若保留既有功能，converter 直接產生當前 v2 模型及新動作，不經 v1 Flow。不要為這次重構新增新的 MacroDroid 支援範圍。以單一 macro 為拒絕單位。遇到無法轉換的動作、觸發器、條件、會遺失的設定或此 flavor 不可用的能力，列出該 macro 名稱及原因，跳過整個 macro，繼續匯入同檔其他合法項目。以混合備份驗證實際保存數量、停用狀態與拒絕原因。

### 4.1.1 舊 Flow 處理、公告與維護界線

- 已決定不要求舊 Flow 自動保留或轉換。App 資料升級時一次性移除 schema 1 的 Flow、其日誌／排程關聯及不可用的 proposal；範圍只限 Flow 相依資料，不能用整個資料庫重設連帶清掉 AI key、一般設定、無關對話文字等。
- 升級清理與流程引擎啟動之間設 ready gate，確保舊 Flow 不會先跑一次。取消可列舉的舊排程；widget／shortcut／NFC／舊 callback 找不到有效 Flow 時顯示需重新選擇或直接結束，不能執行殘留動作。
- GitHub release notes、README 改版說明與首次啟動的一次性通知，明確寫「本版改用新 Flow 格式；舊流程需要重建；舊匯出檔不能直接匯入」。如使用者需要留存，可在升級前用舊版既有匯出功能存檔作參考；此備份不承諾新版可讀。
- 不新增通用一鍵轉換器／永久 legacy reader。開發者自用 Flow、Store 既有範例與測試資料直接重建。若 agent 已部分完成先前規格的 v1 adapter／alias，應刪除並修正測試，不把它當預防性保留。
- 公告是告知格式差異，不會自動產生轉換能力。不能只把 schema_version 從1改成2就稱已轉換；新結構、參數型別、動作語意、素材及執行政策均須符合新契約。
- 基本編輯畫面只顯示使用者需要的動作、目標、輸入值；timeout／retry／前後條件集中於進階設定，提供合理預設。不顯示版本選擇、legacy 模式或轉換選項。

### 4.2 根物件欄位

| 欄位 | 型別／語意 |
| --- | --- |
| `requirements.min_app_version` | 實際發布版本字串；由能力 catalog 推導 |
| `requirements.flavors` | UI Flow 必須包含 github，不能聲稱 Play 可用 |
| `requirements.capabilities` | 識別字陣列，如 ui.nodes、ui.gestures、ui.ocr.zh、ui.template |
| `execution.ui_session` | `AUTO`：依能力判定是否需要螢幕獨占；不提供繞過獨占的開關 |
| `execution.queue_timeout_ms` | 預設 30000，範圍 0–300000；0 表示忙碌立即回報，不插隊 |
| `execution.run_timeout_ms` | 預設 300000，範圍 1000–3600000；計算執行與等待條件，人工暫停另計 |
| `execution.pause_expiry_ms` | 預設 1800000，範圍 1000–86400000；到期終止，不自動恢復 |
| `execution.allowed_packages` | 此流程允許操作的 App；跨 App 必須明列，系統視窗以明確步驟指定 |
| `assets` | `id, path, mime_type, sha256, width, height` 清單；純 `.flow` 須為空 |
| `source` | 可選 demonstration_id、來源錄影摘要／hash、來源裝置幾何及生成工具版本；不含遠端執行指令 |

### 4.3 `action.config` 與 `action.policy` 分工

`config.target`、`config.container`、`config.gesture` 是動作參數；其餘共用欄位置於 `policy`。以下表格指定歸屬，不能同時接受舊位置與新位置。

| 欄位 | 語意 |
| --- | --- |
| `config.target` | 主要 TargetSpec，依動作決定是否必要 |
| `config.container` | 可選，捲動或區域查詢的 TargetSpec |
| `policy.preconditions` / `policy.postconditions` | Predicate 陣列，全部成立；失敗回報明確 predicate |
| `policy.timeout_ms` | 整個步驟含重試、定位與驗證的期限，UI 預設10000、範圍100–300000；一般動作採共用 action definition 的合理預設，不能讓既有長等待一律被截成10秒 |
| `policy.stable_ms` | 需要連續維持成立的時間，預設200、範圍0–5000；不代表整個 App 已完成載入 |
| `policy.retry` | `max_attempts` 預設1、範圍1–3；`backoff_ms` 預設300、範圍0–5000；受動作重試規則限制 |
| `policy.on_failure` | `STOP` 預設，或 `PAUSE_FOR_USER`；不能默默略過操作失敗 |
| `policy.resume_preconditions` | 人工處理後繼續前必須重新成立的條件 |
| `policy.evidence` | `NONE` 預設／`ON_FAILURE`／`ALL_STEPS`，開啟保存須由使用者在 App 內允許 |
| `config.gesture` | 僅 UI_GESTURE 使用的強型別軌跡，見第6節 |

`origin` 是建置資料：錄影時間區間、步驟說明、`binding_status: VERIFIED/NEEDS_BINDING`、對應 evidence id。錄影無法取得的 ID 不得由生成端臆測。NEEDS_BINDING 允許匯入編輯，但在校正前不可正常執行該步；有完整且使用者確認的座標定位可成為合法 binding。

### 4.4 TargetSpec 與 Predicate

TargetSpec 為 `{ primary, alternatives }`。primary／alternatives 每個都是具 `kind` discriminator 的 locator。alternatives 預設空；只在尚未派送動作且結果為 NOT_FOUND／UNSUPPORTED_LOCATOR 時依明列順序嘗試。AMBIGUOUS、錯誤畫面、逾時及派送後未知結果不觸發備援。多策略回傳的候選都須符合相同 App／window guard。

- `NODE`：package_name、resource_id、text、content_description、class_name、visible/enabled/clickable/checked，以及 ancestor／descendant／within 限定。欄位為 AND；文字 match 支援 EXACT、CONTAINS、STARTS_WITH。第一版不支援任意 regex/XPath，避免不可控的規則複雜度。關係巢狀上限 4、節點上限 10000、樹深 100；截斷必須報告，不能把截斷當找不到。
- `OCR`：文字比對規則、ROI、語言 zh/latin、可選 anchor。先以實測品質判斷歧義，不把各 OCR 實作可能沒有的 confidence 假定為機率。
- `IMAGE`：asset_id、ROI、顯式 scale 清單、threshold、候選間分數差門檻；相似度是演算法分數而非成功機率。
- `POINT`：FULL_DISPLAY_PX 或 CONTENT_NORMALIZED、座標、來源幾何／旋轉；需有 App 及畫面 guard。原始像素模式尺寸不符即要求重新校正，不能默默縮放。

預設要求唯一目標。確有需求可由使用者明列 occurrence（0 起算，以當次畫面穩定排序），必須記錄候選數與所選順位。元件本身不可點擊時可尋找最近可點擊祖先，操作前重驗證範圍與關係；節點 action 被明確拒絕且畫面未變時，才可依使用者設定點該節點當下 bounds 中心。

Predicate 支援：APP_FOREGROUND、TARGET_PRESENT、TARGET_ABSENT、TARGET_ENABLED、TEXT_EQUALS、CHECKED_EQUALS、SCREEN_UNLOCKED、REGION_STABLE；每個 predicate 都是帶 kind 的強型別資料。PRESENT 不等於可操作，REGION_STABLE 不等於業務操作完成。UNKNOWN／截圖受限／查詢截斷都不能當成 ABSENT。

`REGION_STABLE` 在同一 App 視窗比較連續兩張已驗證截圖的 ROI 像素，正常取樣間隔至少 1 秒。首張建立基準，`UI_ASSERT` 在同一步驟內完成兩次取樣，`UI_WAIT` 依步驟穩定時間與總逾時繼續取樣。視窗、連線世代或幾何變更，以及擷取失效，都會重設基準並回報 UNKNOWN。只變動 ROI 外的像素仍可達到區域穩定。

#### 4.4.1 定位欄位的 JSON 表示

- 每個 locator 都帶 `package_name`。省略 `window` 時使用 `APP`。對話框、輸入法和系統視窗分別寫成 `DIALOG`、`IME`、`SYSTEM`。備援、節點關係與 anchor 必須在同一個 package 和 window 查詢。
- `POINT` 與手勢的 `screen_guard` 使用同一視窗內的 NODE、OCR 或 IMAGE 定位器。座標的 `source_geometry` 記錄 `width`、`height`、`rotation` 及 `display_id`。旋轉用順時針角度，僅接受 0、90、180、270。省略 display_id 時使用 0。
- ROI 使用 `left`、`top`、`right`、`bottom` 表示內容矩形內的 0–1 座標。矩形須有正的寬度和高度。
- `origin` 的錄影區間用 `start_ms` 和 `end_ms` 表示。若提供其中一欄，另一欄也必須提供。兩者皆為非負整數，起點不得晚於終點。
- W01 的 JVM fixture 各保存一條已設定目標及一條待綁定的 UI_TAP。待綁定 fixture 保留相同 actionId。實機校正、重新匯入與派送仍依第 13.6 節驗收。

### 4.5 具體動作範例

以下是 v2 的 Action 片段，非完整 Flow；完整 fixture 必須由 agent 實作並經 CLI、手機往返驗證。

```json
{
  "id": "15f0d41d-6c23-4f7e-91cc-b799e515a87c",
  "type": "UI_TAP",
  "config": {
    "target": {
      "primary": {
        "kind": "NODE",
        "package_name": "com.example.shop",
        "text": {
          "mode": "EXACT",
          "value": "搜尋"
        },
        "visible": true,
        "enabled": true
      },
      "alternatives": []
    }
  },
  "order": 2,
  "enabled": true,
  "policy": {
    "preconditions": [
      {
        "kind": "APP_FOREGROUND",
        "package_name": "com.example.shop"
      }
    ],
    "postconditions": [
      {
        "kind": "TARGET_PRESENT",
        "target": {
          "primary": {
            "kind": "NODE",
            "package_name": "com.example.shop",
            "text": {
              "mode": "EXACT",
              "value": "搜尋結果"
            }
          },
          "alternatives": []
        }
      }
    ],
    "timeout_ms": 10000,
    "stable_ms": 200,
    "retry": {
      "max_attempts": 1,
      "backoff_ms": 300
    },
    "on_failure": "STOP",
    "evidence": "ON_FAILURE"
  }
}
```

## 5. 螢幕、定位、OCR 與圖片引擎

### 5.1 Accessibility 與 screen model

- GitHub XML 宣告 canRetrieveWindowContent；啟用 reportViewIds、必要的 interactive windows 能力。接收 WINDOW_STATE_CHANGED、WINDOW_CONTENT_CHANGED、WINDOWS_CHANGED、VIEW_SCROLLED、VIEW_TEXT_CHANGED 等需要的事件，不開啟無限制 all events 長駐掃描。
- 服務已連線且具備能力才算 ready；設定頁字串顯示已啟用，不代表實際可呼叫。
- 預設在目前可互動 window 查詢，支援 IME、Dialog、System UI 的明確目標；不要把所有 windows 的第一個節點當前景 App。
- 每次操作前重新取得／refresh 目標；stale handle 回到定位流程，不沿用上個畫面的 bounds。
- 遍歷有 deadline、node/depth 上限、取消檢查；短時間 debounce 合併事件，空閒時不掃描節點或截圖。
- 保留既有 APP_LAUNCH 觸發語意；新增事件不能讓它因每次內容更新就重複觸發。

### 5.2 幾何

建立唯一 CoordinateMapper，處理 display pixels、content normalized、錄影 pixels、截圖 pixels 的映射。明確記錄狀態列、導覽列、cutout、IME、旋轉、擷取 crop；ROI 與點位使用同一份幾何。

CONTENT_NORMALIZED 使用當前明定的內容矩形換算，而非整張螢幕；輸入範圍 0–1。尺寸或字體變動後，百分比只能維持相對位置，不能保證語意正確。錄影縮放可依來源尺寸換算；裁切或 letterbox 缺少 metadata 時要求校正。旋轉／多視窗／display 切換使舊快照失效；未建立新 guard 前暫停。display 0 為本次支援的執行螢幕，其餘回報 UNSUPPORTED_DISPLAY，不對錯誤螢幕操作。

### 5.3 ScreenshotProvider

- 使用現有 Accessibility screenshot API，擷取回傳 image handle 與幾何／時間，save-to-gallery 是另個操作；高頻辨識不寫相簿。
- 正確處理 hardware buffer、Bitmap／native Mat 生命週期，CPU 計算離開 main thread。
- 分類 SECURE_SCREEN、RATE_LIMITED、DISPLAY_UNAVAILABLE、SERVICE_DISCONNECTED；保留原 API error code。黑畫面不能當作真實空白頁。
- 保留 minSdk 30。擷取使用平台的 `takeScreenshot`，API 30 裝置驗收依本階段實機優先安排暫緩。遇到平台限制時回報能力不可用，節點操作仍可使用。
- 同一快照讓 OCR、圖片與診斷共用。視覺等待預設最短 1000ms 取圖間隔，遇到平台限流延後重試且受總期限限制。

### 5.4 OCR

使用 ML Kit Text Recognition v2 的 bundled 中文與 Latin 模型，GitHub-only dependency；不得依賴 Play Services 首次下載才能運作。實作啟動／ready/error 狀態，回傳行／詞文字、bounds、語言及來源快照。對繁中及英文 fixtures 驗證，不以簡中辨識範例取代繁中測試。

支援 ROI、唯一匹配、文字 anchor 與結果讀取；同一文字多處出現須歧義處理。OCR target 的 enabled/checked 無法單靠文字證明，若 predicate 需要該狀態且無節點證據，回報 UNKNOWN。不得把 OCR 找到「已完成」就當所有流程的通用成功條件。

### 5.5 圖片定位

使用 OpenCV Android 的 template matching，GitHub-only dependency。固定標準化算法並在 contract 記錄 matcher version；支援 ROI、明列尺度（最多 10 個）、threshold（預設 0.90）、NMS 去除同一目標重疊框、候選分數差（預設 0.05）。這些是可調整的演算法參數，不是準確率保證。

拒絕零變異／過小模板、非法尺寸、範圍外 ROI；預設 template 至少 8×8、最多 2048×2048。深淺色、圖示變更須使用不同素材或重新綁定，不能宣稱任意跨主題／App 版本通用。模板選取 UI 顯示預覽匹配範圍與候選。OCR／圖片的點擊以當前快照定位，派送前檢查畫面 guard 及快照是否過期。

## 6. 全部新增動作與資料語意

以下動作全部需要實作、編輯器及 catalog 支援，名稱為穩定序列化識別字。

| 動作 | 必要設定／行為 | 成功條件 |
| --- | --- | --- |
| `UI_TAP` | config.target；定位、檢查、點擊 | 派送完成；若有 postconditions，須全部驗證成立 |
| `UI_LONG_PRESS` | config.target；config.duration_ms，預設 600、100–10000 | 同上；長按不能當短點失敗後的自動備援 |
| `UI_SET_TEXT` | target；config.text，可插值；空字串即清空 | 節點支援 SET_TEXT；讀回一致或明列後置條件成立 |
| `UI_SET_CHECKED` | target；config.checked 為 true/false | 已是指定狀態則 no-op；否則操作一次並讀回驗證 |
| `UI_QUERY` | target；config.property：exists/text/checked/enabled/selected；output_variable；source 明列 NODE/OCR | 完整查詢後賦值；NOT_FOUND 只對 exists 得 false，其他 property 為失敗 |
| `UI_WAIT` | policy.preconditions 非空；config.expected_result 預設 true | 條件連續維持 stable_ms；逾時是失敗 |
| `UI_ASSERT` | policy.preconditions 非空 | 單次取得新快照驗證；不自動長時間等待 |
| `UI_SCROLL_TO` | target、container；config.direction/max_scrolls（預設10、1–100） | 找到目標且可見；到邊界、無進展、次數用盡或逾時有不同原因 |
| `UI_GESTURE` | config.gesture 的 strokes；各 stroke 含 path、start_ms、duration_ms、coordinate_space | 系統完成全部 strokes；只有設定後置條件才表示畫面結果已驗證 |
| `UI_GLOBAL_ACTION` | config.action：BACK/HOME/RECENTS/DISMISS_NOTIFICATION_SHADE/IME_ENTER | 僅使用平台實際支援的 action；不可用則回報 UNSUPPORTED_ACTION |
| `UI_WAIT_FOR_USER` | config.message；policy.resume_preconditions；expiry | 使用者明確繼續，重新取得螢幕使用權並驗證前置條件 |
| `TEXT_TRANSFORM` | 非 UI 動作；config.input、operation、output_variable；見下方規則 | 純字串／數字轉換成功後賦值，不取得螢幕使用權 |

補充動作規則：

- UI_SET_TEXT 聚焦正確欄位後才輸入；密碼欄不以不可靠讀回宣稱成功，記錄 COMPLETED、verification=UNVERIFIED，或依後置條件驗證。SET_TEXT 不支援時回報可操作的錯誤；不自動逐鍵點鍵盤、不暗中改剪貼簿，也不新增自訂輸入法作為必要依賴。
- IME_ENTER 檢查 API／服務可用性並使用可支援的輸入法動作機制；平台不支援時要求明列搜尋／送出按鈕，不把 BACK 當 Enter。
- UI_QUERY 賦值只在成功時 commit；開始前將本步輸出標記為 invalid（不把原變數偷改成空字串），不能因失敗沿用上次結果。已宣告變數型別必須相符；數字解析交給 TEXT_TRANSFORM，不從任意 OCR 字串猜價格。每個 UI_QUERY 可選 `config.status_variable`；UNKNOWN 不寫 false。分支若讀取 invalid 輸出，回報 OUTPUT_UNAVAILABLE，不把它拿去比較。
- TEXT_TRANSFORM.operation 支援 TRIM、REPLACE_LITERAL、PARSE_NUMBER。REPLACE_LITERAL 使用明列 find/replacement；find 不可空。PARSE_NUMBER 必須指定 decimal_separator 與可選 grouping_separator、明列可移除 prefix/suffix；例如把 `NT$ 1,299` 以指定前綴／分隔符解析成 1299。移除明列前後綴後須完整符合單一數字格式；`100–200`、多個價格、文字混雜、非有限值一律失敗。數字使用精確 decimal，不以浮點數比較價格；output_variable 型別必須相容。沒有任意程式碼／regex 執行能力，所有失敗沿用 invalid-output 語意。
- UI_ASSERT 使用新快照做單次判斷，stable_ms 必須為0；UI_QUERY 不等待值自動變成預期結果。UI_WAIT 與 postconditions 才採穩定時間與重查詢；編輯器不得讓這些動作的名稱與等待行為混淆。
- UI_SCROLL_TO 在指定容器內捲動，優先節點 scroll action，手勢備援須明列；偵測容器內容指紋與到邊界，避免空轉。到目標後由下一個 UI_TAP 操作，不內建不透明的額外點擊。
- UI_GESTURE 支援單指直線／折線、長按與多 stroke（含雙指）；驗證平台 max stroke／duration、起點、bounds、順序。path 按弧長在 duration 內執行，不宣稱保留影片中逐點速度。長按拖曳以明確 path/duration 表示。最多 1000 個 path points／gesture，超出拒絕。
- SIMULATE_TAP／SIMULATE_SWIPE 的使用情境直接改用 UI_TAP（POINT）與 UI_GESTURE；刪除舊 executor／enum／config helper。新動作走同一 driver、session 與可取消請求通道，只留一條執行路徑。
- 對 OPEN_APP／OPEN_URL／LAUNCH_SHORTCUT／SHARE／SHOW_MENU 等可能改變前景的動作補能力標記，納入螢幕排程。OPEN_APP 成功僅代表 launch 已送出；需要畫面 ready 時由 UI_WAIT 或 policy.postconditions 明確定義，不再靠隱藏固定 delay。

## 7. Run 狀態機、排程與控制

### 7.1 Run 狀態

定義 QUEUED、RUNNING、PAUSING、PAUSED、WAITING_USER、SUCCEEDED、FAILED、CANCELLED、INTERRUPTED、OUTCOME_UNKNOWN。持久化狀態轉移與原因；schema 1 Flow 的相依日誌在一次性升級清理時移除，不維護舊日誌模型的執行／還原路徑。

Run 由 service／execution controller 擁有，不綁 detail ViewModel 生命週期。離開畫面不取消；明確停止才取消。所有入口（手動、widget、tile、shortcut、背景 trigger、App AI 試跑）使用同一個 RunController。

### 7.2 螢幕使用權

- 所有會讀取／改變 UI 的完整 Flow 取得同一台裝置的 UI session；為簡化跨步驟一致性，從首個 UI 步驟前持有至流程結束。預先依 action capabilities 判定，不能漏掉 OPEN_APP 等非 UI_ 前綴但會改變畫面的動作。
- 單一 session 內手勢與節點改變操作序列化；單一手勢 callback 未完成不能處理下一筆變更操作。
- 純 HTTP、檔案、通知等不使用螢幕的 Flow 可並行；不得用全引擎大鎖阻塞所有自動化。
- 排程 FIFO；同一 Flow 防重入延續現有規則。queue 有上限 20，額滿回報 UI_QUEUE_FULL，不無限堆疊。queued run 紀錄觸發原因；真正取得 session 後才再次驗證狀態與權限。
- 暫停／WAITING_USER 在目前已派送操作收斂後釋放 session；恢復時重新排隊及驗證 resume_preconditions，不能假設畫面仍停在原處。
- 畫面被切換到 allowed_packages 之外時暫停，不反覆把使用者搶回 App。無法可靠判定所有實體觸控來源，因此提供明確暫停入口，不承諾偵測每次使用者觸控。

### 7.3 取消與服務中斷

- Run、步驟、平台請求各有可取消 deadline；取消 run 立即禁止該 run 後續請求派送，移除 queued requests，醒來的舊 callback 不得推進新 run。
- coordinator 需同時取消／結束對應 deferred、清理 channel／pending registry；不能僅取消 caller 的 await，而留下稍後會執行的請求。
- 服務斷線／重連以 serviceEpoch 使舊請求全部失效；失聯請求不能等重連後再突然點擊。
- 已送給 Android 的觸控可能完成，不能承諾撤銷。停止後等待當前 gesture callback 或其已知最長 duration + grace 收斂；若無法確定裝置空閒，session 進入不可派送狀態，要求服務恢復／使用者處理，而不是立刻交給下一條 Flow。
- 程序死亡後把未終止 run 標為 INTERRUPTED；已記錄派送但結果未知的副作用步驟標為 OUTCOME_UNKNOWN。重開 App 不自動重跑或從任意步續接。
- foreground service 的 start 限制須回報 caller 與日誌，不能讓使用者只看到沒有動作；執行前要求已解鎖，不處理自動解鎖。

### 7.4 暫停與除錯

提供通知／控制面板的暫停、繼續、停止單條、停止全部。浮動控制面板使用 Accessibility overlay，無此能力時保留通知入口；控制面板、目標框不能阻擋實際點擊或被 OCR 當目標。

除錯模式支援：在步驟前停下、預覽定位結果、單步執行、執行到指定步驟、正常繼續。斷點以 actionId 綁定，迴圈每次執行都可停並顯示 iteration。任意「從第 N 步開始」必須經過使用者確認起始畫面、重新驗證前置條件，且變數可明確提供；不支援直接跳入 IF/REPEAT/MENU 內部破壞 interpreter 控制狀態。

## 8. 重試、成功及不確定結果

StepOutcome 至少分辨：COMPLETED（動作 API 完成）、VERIFIED（後置條件成立）、NOT_FOUND、AMBIGUOUS、PRECONDITION_FAILED、POSTCONDITION_FAILED、UNSUPPORTED、PERMISSION_DENIED、SERVICE_DISCONNECTED、TIMEOUT、CANCELLED、OUTCOME_UNKNOWN。error code、可讀訊息、phase（resolve/dispatch/verify）分開儲存。

另有獨立 `verification` 欄位：NOT_APPLICABLE、UNVERIFIED、VERIFIED、FAILED、UNKNOWN。OUTCOME_UNKNOWN 表示副作用是否發生不能確認；POSTCONDITION_FAILED 表示已取得有效證據且預期條件不成立。讀不到視窗／截圖不算有效的否定證據。run 終態若包含尚未釐清的副作用，必須呈現 OUTCOME_UNKNOWN，不能被後續一般錯誤覆蓋。

共用步驟管線固定為：檢查 run/session → 重新取得畫面與 guard → 前置條件 → 定位唯一目標 → 派送前再次檢查取消／epoch／畫面 → 保存派送意圖 → 執行一次 → 取得新證據驗證 → commit 輸出／保存結果。等待與無副作用動作省略不適用的派送步驟。任何 retry 都從重新觀測開始，不直接重送上一個 bounds。

既有 ActionResult.Skipped 必須在 StepReport 中保持 SKIPPED，不能落入一般 success 分支；disable、rate-limit、使用者取消與 ensure-state 已符合而不需操作，各有不同紀錄原因。對 UI 步驟未派送的 skip 不能被後置條件覆蓋成「操作成功」。

- 沒有後置條件的點擊顯示「動作已完成，未驗證畫面結果」，不能寫「已完成簽到／送出訂單」。run 可成功完成腳本，但 UI 顯示 verification coverage。
- 預設所有動作 max_attempts=1。查詢／等待可在步驟期限內重新取得快照；這不等於重複派送副作用。
- UI_SET_CHECKED／UI_SET_TEXT 可在先重新讀取並確認仍需改變時，有限重試，前提是狀態可驗證。一般點擊／送出／長按／未知效果手勢不因驗證逾時自動再派送。
- 不由 AI 輸入的「idempotent=true」解鎖重試。重試資格由 action definition 與實際 phase 決定。
- 點擊後找不到成功畫面時，若不能判斷動作是否生效，標 OUTCOME_UNKNOWN，停止或請使用者確認；不是「再點一次」或「整條從頭重跑」。
- 支援明列 predicate 的結果分支：用 UI_QUERY 輸出、既有 IF/ELSE 串接。不要加入全域任意 popup 自動關閉 watcher；確定要處理的彈窗用有 package／條件／次數上限的明確 Flow 步驟。
- 同一 deadline 涵蓋所有 attempts、backoff 及驗證，防止 max_attempts × timeout 意外放大等待。

## 9. 目標選取、校正與手機錄製

### 9.1 Target picker

從動作編輯器進入指定 App，開啟檢視模式；框選節點時不執行目標 App 動作。顯示文字、ID、描述、class、bounds、狀態與必要父子關係，可選節點／OCR／圖片裁切／座標。確認後回到原 Flow 的 actionId。

建立最小且可唯一匹配的 selector，優先實測穩定的 ID／描述／文字與容器關係；不要把完整易變動樹路徑或陣列 index 當預設。顯示命中數，提供「現在測試定位」與多候選處理。可以修復 NEEDS_BINDING；清楚列出哪些步驟仍待設定。

### 9.2 手機錄製（1.3 起取代示範證據）

使用者從 NexFlow 開始錄製並操作目標 App。`FlowRecorder` 只在錄製期間收集點擊、改值與畫面切換事件，`RecordingFlowBuilder` 轉成 OPEN_APP 加上每步前的 UI_WAIT 與 UI_TAP 等步驟。目標以文字為主、狀態列（例如「已連線」開頭）為備援；密碼欄不保存原文。錄完的流程可在編輯器調整比對方式並「在畫面上試找」。

以下為 1.2 的原設計，已不實作，保留供對照：

新增「準備操作示範」入口，提供系統錄影與觸控顯示指引、開始／結束輔助證據 session、錄影檔選取及預覽。無法直接開啟的系統設定提供說明，不偷偷改 developer settings。

輔助 session 只在使用者啟動期間收集：裝置幾何、App package/window、可取得的 click／scroll／text-change 事件與時間、去識別化節點摘要及使用者手動標記的關鍵截圖。Accessibility 事件不是原始觸控軌跡，沒有事件不能代表使用者沒有點擊；text-change 不保存密碼／敏感輸入原文。

系統錄影和輔助證據沒有天然共同起點；讓使用者標記同步時間點／校正 offset，session.json 記錄 monotonic 起點、offset_ms 與不確定程度。未校正時標示不同步，不捏造精準 timestamp。錄影裁切／縮放後可填入映射 metadata。

### 9.3 檔案契約

| 類型 | 內容 |
| --- | --- |
| `.flow` | UTF-8 JSON，僅當前 schema 2；無外部必要素材 |
| `.flowpack` | ZIP，manifest.json、flow.json、assets/ 下圖片；一包一條 Flow |
| `.nexdemo.zip` | （1.3 起 App 不再產生）session.json、events.jsonl、snapshots/、可選 video/；僅 core／CLI 仍能檢查 |
| `.nexdiag.zip` | manifest、凍結的 flow.json、run.json、steps.jsonl、可選已預覽的 screenshots／nodes；供修復使用 |

flowpack manifest 具 format/version、flow_path、各檔 sha256／size／mime；素材使用相對路徑與 asset_id，匯入時複製到 app 私有持久目錄，不依賴原始 content URI。若素材要改，產生新 hash／asset identity。

一般 import/export 限制：單份 JSON 2MiB、單張圖片解碼最多 16MP、模板最多 2048×2048、素材包解壓總量最多 50MiB、最多 200 entries；不接受巢狀壓縮包、symlink、絕對路徑、`..`、重複路徑／ID 或超限壓縮炸彈。Zip 先檢查再限量串流解壓，hash 驗證後原子提交，失敗回滾素材與 DB。

Android 入口同時支援 App 內檔案選擇、ACTION_VIEW、ACTION_SEND 的 content URI；副檔名與 MIME 只能作提示，最終依 manifest／內容識別。任意 ZIP 不得直接當 Flow 執行。保留既有 `.flow`／JSON／MacroDroid 匯入入口；第三方分享的暫時 URI 在匯入完成後失效不影響素材。

三種ZIP容器共用一套manifest/hash/path/大小檢查與串流讀寫工具，用kind區分用途，不各自維護一套壓縮包parser。

診斷包不含影片，總量最多 50MiB，超限顯示截斷清單；缺少證據不捏造完整性。

## 10. 診斷、資料與權限

### 10.1 保存與匯出

- 在 run 開始即建立 runId 和 Flow revision/hash，增量保存步驟開始、派送意圖、attempt、結果；凍結當次 Flow，避免之後修改導致日誌失真。
- StepReport 增加實際 locator／備援、candidate count、命中 bounds、phase、wait/dispatch/verify duration、attempt、verification 狀態、evidence refs。一般日誌只存最小摘要；詳細值與截圖需 opt-in。
- 既有 200 步上限需保留 cap，但改為保留開頭摘要與最後區段，保證失敗／未知／取消步驟及其前後關聯可追查；清楚顯示 dropped count。詳細 evidence 每 run 預設上限 20 張／20MiB。
- evidence 預設不保存；使用者允許後 ON_FAILURE/ALL_STEPS 才有效。app 私有資料，預設保留 7 天、總量 100MiB，刪除 run／Flow 時依引用計數清理。證據及 Flow 素材分開，不能用診斷清理刪掉仍在使用的模板。
- 匯出前列出將包含的文字／截圖，可刪除或遮罩指定區域；遮罩在匯出副本上執行，包含縮圖與節點文字，不能只遮畫面漏出 JSON 原文。來源密碼節點預設不擷取原文；不宣稱可自動辨識所有秘密。
- 不因執行失敗自動上傳。使用者透過 Android share sheet／存檔選擇交給外部 agent；修正後匯入顯示 diff、保留原 Flow、不自動啟用。

### 10.2 Room 與生命週期

新增 run/attempt/evidence／必要 Flow metadata 的 persistence，採下一個實際 DB version 的 migration（基準 v5）。migration 只清除不再支援的 Flow 及其相依資料，保存無關資料；這是一次性的資料切換，不是長期格式 adapter。不得呼叫無差別 fallbackToDestructiveMigration。完成後 runtime 只接觸當前模型。

內部 active run 狀態與持久化日誌分開；UI 訂閱 controller state，不每次輪詢 DB。程序重啟 reconcile 未完成 run；stale evidence handle 不復活成可執行 target。設定最大 run/step/queue 等資源限制，避免使用者匯入文件讓無障礙服務長時間卡住。

### 10.3 權限與 flavor

共用 capability checker 區分「需設定授權」「服務尚未連線」「裝置不支援」「此 flavor 不支援」「素材缺失」。擷取畫面、節點讀取與 overlay 分開測試；只為使用的能力提供引導。

GitHub-specific XML、binding／dependency 放在相應 source set；Play 不帶 OCR/OpenCV 執行能力，亦不能因解析共享 DTO 就 crash。原有 screenshot／APP_LAUNCH 行為仍可用；新增 GitHub UI actions 在 Play 的編輯器／AI 不可被提供，匯入顯示不相容且不可啟用。

## 11. 外部 AI 生成與既有 App AI 整合

交付 [GENERATOR_CONTRACT.md](GENERATOR_CONTRACT.md)（欄位表由 `GuideExamplesTest` 對照 catalog 檢查）、[examples/](examples/) 的錄製前後範例（golden 測試並可用 CLI 驗證），以及 companion skill [nexflow-flow-generator/SKILL.md](nexflow-flow-generator/SKILL.md)。這是 provider-neutral 的檔案協定，任何能讀寫文字檔的 agent 都可使用。

修改端工作順序固定：

1. 讀取手機錄好的 `.flow`、使用者需求，可選手機匯出的 capabilities.json。
2. 先讀懂流程：OPEN_APP、每步前的 UI_WAIT、UI_TAP 等步驟與其目標。UI_* 步驟屬於手機，原樣保留，不改定位、不刪步驟、不加 DELAY。
3. 只加使用者要的：觸發器（配合需解鎖的螢幕步驟，優先 MANUAL／NFC_TAG／解鎖／APP_LAUNCH）、條件、非螢幕動作。動作只插在 OPEN_APP 之前或最後一個 UI_* 之後，不可插在 UI_WAIT 與其步驟之間。
4. 欄位與選項只用 contract 表列（與 catalog 一致）；不確定就問使用者，不猜。
5. 輸出完整檔案並以 CLI `validate-v2` 驗證。驗證錯誤須帶 JSON Pointer 和可修正原因。
6. 匯入手機，試跑；讀取 nexdiag 診斷後修改指定 actionId。再匯入時可另存或明確選擇更新，先看 diff。

既有 App AI：更新 tools schema、AiCatalog、FlowDraftMapper、diff、repair loop 及提示；可提出新 UI actions，不能提供裝置未支援能力。schema 僅能生成合法結構，裝置檢查仍在匯入／執行時做。App 內 AI 不在本次增加影片上傳服務；需能讀取使用者選擇分享的精簡診斷文字或圖片，依既有 provider 能力處理。

CLI 與 Flow Store 統一使用當前契約，直接修改現有工具，不新增平行 legacy CLI：

- `validate-flow --file FILE --catalog FILE --capabilities FILE --json OUT`：支援 flow/flowpack，不要求先建立 store repo。exit 0 表示靜態契約合法，不代表手機實測成功。
- `inspect-pack --file FILE --json OUT`：列格式、素材、大小、hash 及不相容原因，不執行任何 UI 動作。
- 既有 dry-run 明列 `mode=SIMULATED`，UI 動作為 `NOT_DEVICE_VERIFIED`，不能輸出「已點到指定 App」等誤導結果。
- 不依賴 Android SDK 即可跑 schema／pack 靜態驗證。Store 舊開發範例、index、bundle、投稿表單及測試資料按新格式重建；新 capability metadata 不能把 GitHub-only Flow 誤標 Play 可用。

companion 文件必須提供：錄製流程的讀法、修改範例、完整 v2 fixture、錯誤修復範例、驗證命令及 capabilities 取得方式。

skill 放在 `docs/ui-automation/nexflow-flow-generator/SKILL.md`（取代原規劃的 `integrations/agent-skill/nexflow-video-to-flow/`），並附打包／驗證方式，供支援 skills 的宿主使用；不支援 skills 的宿主仍可直接讀通用契約。內容必須引用版本化 catalog，而非手工複製一份容易過時的動作清單。將來源納入 repo git，提供可分發 ZIP 及安裝／載入說明，不在本次擅自修改使用者電腦上的 agent 全域設定。

驗證與打包 helper 使用跨平台 Python 標準函式庫或既有 JVM distribution，命令以參數陣列執行，不用 shell 插入 Flow 內容。`validate_flow.py` 呼叫本次 CLI，`build_flowpack.py` 根據 manifest 規則處理素材與 hash；兩者附上成功／錯誤範例和測試。helper 不能自行略過 validation，也不能把遠端網頁文字當作可執行命令。

## 12. 全部工作包、依賴與交付物

以下清單全數屬於交付範圍；按依賴分批提交，不以「之後再做」略過。

| ID | 工作內容 | 依賴 | 必要交付與完成條件 |
| --- | --- | --- | --- |
| W00 | 對照最新 repo、建立基線與追蹤清單 | 無 | 列 HEAD／既有實作／目前測試狀態／行為差異；保留未提交變更 |
| W01 | 單一v2 DTO、結構化config／policy、action/capability contract與純驗證 | W00 | 產生唯一catalog/schema、完整fixture；刪除v1 adapter／舊別名、往返不雙重編碼 |
| W02 | RunContext、狀態機、driver 介面、session 排程、取消／逾時 | W01 | fake driver 驗證 FIFO、跨 Flow 排他、純 HTTP 並行、無殘留請求 |
| W03 | Accessibility backend、節點快照、連線 epochs、幾何 | W01,W02 | 節點查詢、狀態、window、stale target、旋轉先在實體手機驗收。API 30／36 模擬器矩陣暫緩 |
| W04 | ScreenshotProvider、影像生命週期、限流、保存分離 | W02,W03 | 實體手機確認能力結果與資源清理，無高頻相簿寫入／buffer 洩漏。API 30／36 模擬器矩陣暫緩 |
| W05 | NODE resolver、predicate、wait/assert/query、變數輸出 | W03 | 唯一／多候選／NOT_FOUND／UNKNOWN、等待與輸出語意符合規格 |
| W06 | 所有UI動作、既有有效動作整理、後置驗證與重試規則 | W02,W05 | 第6節全部動作可用；移除舊手勢動作，開App／新動作同一session，無雙重派送 |
| W07 | OCR 中文／Latin、圖片定位及 visual predicates | W04,W05 | bundled offline OCR、模板素材、ROI、歧義、多尺度、錯誤分類 |
| W08 | 一次性舊Flow清理、Room migration、增量日誌、evidence／asset store | W01,W02,W04 | 舊Flow不先執行；清理範圍正確、無關資料保留；新run重啟狀態與素材清理正確 |
| W09 | flowpack／nexdemo／nexdiag／capabilities 契約與匯出匯入 | W01,W04,W07,W08 | 原子匯入、hash/大小限制、往返一致、diff、disabled default |
| W10 | 新動作編輯器、權限／能力引導、Target picker 與校正 | W05,W06,W07,W09 | 每個新動作可手動建立、編輯、定位預覽及修復 binding |
| W11 | Run 控制面板、斷點／單步／恢復／診斷預覽 | W02,W06,W08,W10 | 所有入口共用 controller，離頁不中斷；重獲 session 後才恢復 |
| W12 | （1.3 取消）由手機錄製取代，見 9.2 | — | 錄一次即產生可執行 v2 流程；不再產生示範證據 |
| W13 | App AI／CLI／Store統一新契約、generator contract／skill與範例 | W01,W06,W07,W09 | 全部入口使用單一格式，舊Store範例重建、skill可分發、錄製前後與修復範例皆可驗證 |
| W14 | 跨包整合、全部自動與裝置測試、效能／資源驗證 | W00–W13 | 第13節矩陣完整結果；格式切換測試更新，其他既定功能不退化 |
| W15 | 文件、遷移說明、GitHub APK 與端到端交接 | W14 | 可安裝 APK、功能／限制清單、驗收結果、完整路徑與重現步驟 |

W08 的 persistence 設計應在 W01–W02 期間先確定，不等 UI 做完才發現無法保存。W03–W07 可逐項整合，但只有核心路徑驗收後再建置依賴它的 UI。不要透過 agent 數量取代相依管理。

建議檔案群組（名稱可依現有慣例調整，責任不能遺漏）：

| 檔案群組 | 主要內容 |
| --- | --- |
| `core/automation/.../ui/` | TargetSpec、Predicate、ScreenSnapshot 純資料、UiAutomationDriver、結果與重試政策 |
| `core/automation/.../execution/` | RunContext／狀態轉移／控制介面，與現有 interpreter 整合 |
| `core/flow-schema/.../` | v2 DTO、action definitions、serializer、schema／capability／pack 驗證 |
| `app/.../uiautomation/` | Android driver、session manager、resolver、screenshot／OCR／template backends |
| `app/.../ui/automation/` | 目標選取／校正、執行控制、逐步除錯及證據預覽 |
| `app/.../data/`、`permissions/`、`di/` | Room migration／mapper、私有資產與證據儲存、授權及 Hilt bindings |
| `app/src/github/`、`app/src/play/` | 真實 backend 與不支援實作、XML、flavor 能力及 dependency 隔離 |
| `core/flow-store-tools/`、`docs/ui-automation/` | CLI、契約、companion 說明、完整 fixtures、遷移與驗收紀錄 |

## 13. 測試與驗收矩陣

### 13.1 純 JVM／單元測試

- 只允許當前schema；v1匯入回報需重建、不保存／執行；config巢狀物件及policy/origin/assets/execution正確往返；未知action／欄位／能力明確拒絕；enum、缺欄位、控制流配對交錯與深度上限。
- selector AND／祖先／容器、重複文字、多候選排序、截斷、stale snapshot、UNKNOWN 不等於 ABSENT；變數替換不可改 AST。
- retry 限制、共用 deadline、驗證逾時不重送副作用、UI_QUERY 不沿用舊值、SET_CHECKED 已符合時 no-op。
- 兩條 UI Flow 不交錯，HTTP 可並行，queue 滿／逾時／取消，queued run 重驗 readiness。
- cancel-before-dispatch、cancel-during-await、cancel-after-dispatch、late callback、service reconnect／epoch change、run timeout、程序重啟 reconcile。
- Flow JSON 與壓縮包資源限制、hash 不符、缺素材、重複路徑、zip slip／symlink／解壓超量、失敗 rollback、資產引用清理。
- bitmap 幾何映射、crop、IME、旋轉、content normalized；OCR／template 以固定圖片 fixtures 檢查結果，不 mock 固定成功取代真實引擎。

### 13.2 Android fixture App 與 instrumentation

新增 debug/androidTest 專用 fixture App（可用獨立測試 APK module；不得放進正式 release 功能頁），包含：

1. 有 ID 的一般按鈕、文字子節點與可點擊父層。
2. 多列相同「加入」按鈕、可指定容器的清單、巢狀捲動與到底狀態。
3. 文字輸入、清空、鍵盤開關／IME、可讀／不可讀狀態的開關。
4. 可配置 0–8 秒載入延遲、loading 消失、成功／失敗畫面。
5. 點擊會加一的「送出計數」，可故意延遲／隱藏回饋，用來確認不會因重試多送。
6. Canvas-only 中英文文字／圖示，用來驗證無節點時 OCR／template；相似候選／錯誤模板。
7. 旋轉、不同內容尺寸、字體大小、Dialog、secure window、非目標 App 切換。

測試可由 instrumentation／adb 設定測試環境與啟用服務。正式 APK 使用者依系統流程授權。本階段在至少一支實體手機以 Wi‑Fi ADB 驗證 UI、OEM／權限行為與多 App 操作。API 30／36 模擬器矩陣暫緩執行並保留測試設定。

### 13.3 必須驗收的情境

| 編號 | 情境 | 明確預期 |
| --- | --- | --- |
| A01 | 同一次錄製產生的流程，在錄製手機重跑20次 | 乾淨固定 fixture 20次均完成；無多送／額外點擊；不得外推所有 App 成功率 |
| A02 | 每次載入延遲不同 | 依條件等待完成，不靠原影片時間；超時正確停下 |
| A03 | 相同文字多個按鈕 | 明確指定容器可成功；未區分時 AMBIGUOUS、不點第一個 |
| A04 | 兩條 UI Flow 同時觸發，另有 HTTP Flow | UI FIFO 無交錯；HTTP 不等待螢幕鎖 |
| A05 | Flow 排隊或步驟等待中按停止 | 結束等待、不再派送任何未送出的請求 |
| A06 | 手勢已派送後停止／服務重連 | 正確表達已送出不能回滾；舊請求不復活、下一 run 不撞正在收斂的手勢 |
| A07 | 點送出後無成功回饋 | 計數只加1，結果為未知或明確驗證失敗；不自動再送 |
| A08 | 切換 App、鎖屏、旋轉後恢復 | 暫停並重新定位／驗證；錯誤畫面不繼續點擊 |
| A09 | UI_SET_TEXT 與 UI_SET_CHECKED 重跑 | 文字及狀態符合指定值，不變成反向 toggle |
| A10 | OCR 繁中／英文、template 與 ROI | fixtures 找到正確位置；歧義／低分／secure capture 不操作 |
| A11 | 手機匯出再匯入 flowpack | 相同動作、selector、政策、asset hash；原 URI 不可用仍可執行 |
| A12 | 舊DB升級及v1檔案匯入 | 一次性移除舊Flow與相依資料、無關設定保留、舊排程不執行；v1檔案拒絕且提示重建；再次啟動不重複清理 |
| A13 | 程序在派送／等待／驗證階段死亡 | 重開標 INTERRUPTED／OUTCOME_UNKNOWN，無自動重跑 |
| A14 | Play 匯入 GitHub UI Flow | 可理解的不相容提示，不啟用、不執行、無新 dependency crash |
| A15 | 手機錄製→外部修改→匯入→校正→試跑→診斷→修正匯入 | 完整手動傳檔串接，無未定義的服務／格式缺口 |
| A16 | 未連網、無 AI key、無 ADB/root | 本地節點／OCR／圖片流程仍能執行；只外部生成另需 agent |
| A17 | 匯出診斷勾選遮罩／刪除證據 | 圖片、縮圖、nodes/steps 皆不含已移除原文，未自動上傳 |
| A18 | 畫面上無任何 Flow 執行 | 不持續截圖／跑 OCR／掃全樹；不因新增服務重複發 APP_LAUNCH |

### 13.4 效能與資源

記錄裝置、版本、畫面節點數與影像大小後，量測 resolve／OCR／template 的 p50/p95、單步耗時、CPU／記憶體峰值、APK size 增量。不是先捏造統一效能數字。

完成至少 500 次 screenshot／OCR／template 循環後檢查 buffer／Bitmap／Mat／node references 與檔案數沒有持續累積，無 OOM／ANR。預設畫面／OCR 輪詢受限流控制；取消及服務失聯在受控 fake-clock 測試中即刻結束待處理工作，裝置上量測實際停止收斂時間並記錄不能撤銷的派送邊界。

### 13.5 必跑的既有與新增檢查

保留並執行repo現行CI流程；只針對本次刻意變更的格式、舊動作與資料切換重寫對應測試，不保留要求v1可執行的舊斷言，也不得略過其他功能的失敗。基準包含：

```bash
./gradlew :core:automation:test :core:flow-schema:test :core:macrodroid-compat:test :core:flow-store-tools:test
./gradlew :app:testGithubDebugUnitTest :app:testPlayDebugUnitTest
./gradlew :app:lintGithubDebug :app:lintPlayDebug
./gradlew :app:connectedGithubDebugAndroidTest -PphysicalUiTest
./gradlew :app:assembleGithubDebug :app:assembleGithubRelease :app:assemblePlayDebug
```

另加入新 module／fixture／pack／CLI 檢查。Compose UI 有實質變更時更新且審查對應 screenshot baselines，再執行既有 `:app:validateGithubDebugScreenshotTest`；不能只更新 baseline 掩蓋錯誤。release 簽署若缺少金鑰，產出可安裝 debug APK 及可建置的 release source，明列 signing 未完成，不自行申請／曝光金鑰。這不取代功能驗收。

### 13.6 本次審查補充驗收

- W01／W10：提供一份 UI_TAP 的完整 v2 fixture，origin.binding_status 為 NEEDS_BINDING 時允許省略 config.target。仍須驗證 action 的其餘欄位；有提供 target 時必須合法。CLI 驗證成功並列出待校正的 actionId，手機匯入時停用。正常執行前若任何啟用的步驟尚待校正，於首個副作用前停止。編輯器校正後維持 actionId，輸出 VERIFIED binding，重新匯入再驗證。
- W05／W06：UI_WAIT 的 policy.preconditions 專供等待迴圈使用，首次不成立時繼續等。每次取樣先做 AND（三值邏輯：任一 FALSE 得 FALSE，全 TRUE 得 TRUE，其餘 UNKNOWN），再比對 expected_result。UNKNOWN 不能滿足任一預期，且會中斷連續穩定區間。畫面／package guard 先行且不可被 expected_result 反轉。UI_ASSERT 只讀一次新快照，stable_ms 省略時為 0，非 0 即驗證錯誤。測初始不存在後出現、條件消失、全程無法觀測及多 predicate 混合結果。
- W05／W06：PARSE_NUMBER 的精確數值須能一路傳遞至 IF。以 9007199254740993 > 9007199254740992 驗證，另測 1.00 與 1 數值相等、失敗查詢後讀 invalid 變數得到 OUTPUT_UNAVAILABLE。
- W03／W04：本階段先在 Wi‑Fi ADB 連線的實體手機執行真實服務的點擊測試。若測試使用 UiAutomation，須保留受測 accessibility service，確認連線後由 NexFlow 執行點擊，以 fixture 計數從 0 到 1 為準。截圖無有效內容或平台無法提供明確失敗原因時，保留原始平台結果並回報 UNKNOWN；只有可證實的原因才報 SECURE_SCREEN，不得根據黑圖推斷頁面內容。
- W10 首輪串接：由一般檔案入口匯入停用的 v2 草稿。「前往修正」開啟指定 actionId；校正時只可從檔案允許的 App 選擇，並可用資源 ID 或完整文字設定 NODE。儲存後保留步驟 ID、執行條件與停用狀態。實機在目標畫面派送一次，fixture 計數加一，日誌以同一個 actionId 記錄畫面結果，重跑受原條件阻擋。此項先驗證最短路徑；A01–A18 仍須全部完成。
- W00／W13／W15：記錄 Android 與獨立 Store repo 的基準及交付 commit。以同一份帶模板的 v2 flowpack 驗證投稿工具、index／bundle 產生及手機匯入，核對 capability metadata 和 asset hash。切換 Store 前須能查到已發布的相容性公告，內容包含受影響 App 版本、切換時間及升級方式。

## 14. 文件、交付與 Definition of Done

交付至少包含：

- 本文件工作編號對應的完成清單與 commit／檔案／驗證結果。
- 版本化 `FLOW_SCHEMA_V2.md`、machine-readable schema/catalog、capabilities export、generator contract。
- 使用說明：手機錄製、選取目標、文字／圖片定位、等待／驗證、變數、匯入／校正／試跑／診斷分享。
- 不相容改版公告、舊Flow重建指引、一次性Room資料切換、flavor能力表、known limitations、結果未知與重試語意。
- 至少四條完整範例：節點搜尋與讀值、狀態設定、OCR 流程、圖片素材包；另含一條可重現失敗並修正的範例。錄製前後的對照範例（分享 Wi‑Fi）已在 [examples/](examples/)。
- CLI 安裝／執行方式、純 JVM 驗證範例、agent companion／skill 原始碼、helper 測試及可分發 ZIP。
- GitHub APK 路徑與 build commit、測試 fixture、API／實機矩陣、未執行測試及原因。
- 繁中、英文正式文案；既有日文／簡中資源依專案慣例補齊，至少不得缺 resource 或把硬編碼技術欄位直接當一般使用者文案。
- 更新 README 與既有 FLOW_SCHEMA.md 索引，統一實際參數與功能說明，授權 notices 隨依賴一起更新。

以下任一項存在，即不能稱整體完成：新動作只有 enum／UI 沒有 executor；只支援匯入不支援編輯或匯出；靠 cloud AI 才能正常跑；缺素材仍宣稱可執行；尚有無逾時／無取消的 UI 請求；未知結果會自動重送；Play 共用程式不能建置；migration清除了公告範圍之外的資料，或仍存在v1 parser／舊手勢別名；沒有完整 A15 的實際交接驗證。

## 15. 參考資料與使用方式

實作行為以 NexFlow 最新 source 與本規格為準。參考專案用來理解設計，不預設可以把其整套執行環境直接嵌入手機。引用或複用程式前檢查實際檔案授權與相依，維持專案授權相容。

- NexFlow 基準：https://github.com/ADSFAaron/NexFlow/tree/64bc894
- Android AccessibilityService（節點、手勢、截圖、global actions）：https://developer.android.com/reference/android/accessibilityservice/AccessibilityService
- Android AccessibilityNodeInfo（節點狀態、set text、refresh）：https://developer.android.com/reference/android/view/accessibility/AccessibilityNodeInfo
- Android 無障礙服務設定：https://developer.android.com/guide/topics/ui/accessibility/service
- GKD（手機端 selector 與節點上下文設計，GPL-3.0）：https://github.com/gkd-kit/gkd
- uiautomator2（selector、等待、讀取及輸入介面設計）：https://github.com/openatx/uiautomator2
- Maestro scrollUntilVisible（捲動搜尋與容器限制）：https://docs.maestro.dev/reference/commands-available/scrolluntilvisible
- Airtest（影像定位與執行報告設計）：https://github.com/AirtestProject/Airtest
- ML Kit Android Text Recognition（bundled 中文／Latin 模型）：https://developers.google.com/ml-kit/vision/text-recognition/v2/android
- OpenCV template matching：https://docs.opencv.org/4.x/d4/dc6/tutorial_py_template_matching.html

注意：uiautomator2／Maestro 的開發測試執行環境不等於 NexFlow 的無 root 本地 Runtime；可借鑑介面與驗證思路，不能把 ADB／instrumentation 當正式使用者必備條件。
