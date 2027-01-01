# NexFlow 架構地圖

給**第一次進這個 repo 的人或 agent**：一個功能在哪、改它要動哪幾處、哪些地方不能亂改。
規則與已知陷阱在 [CLAUDE.md](../CLAUDE.md)，貢獻流程在 [CONTRIBUTING.md](../CONTRIBUTING.md)，這份只管「東西在哪、怎麼串起來」。

> 這份文件描述結構，不描述進度。進度看 [IMPLEMENTATION_STATUS.md](ui-automation/IMPLEMENTATION_STATUS.md)、[CHANGELOG.md](../CHANGELOG.md)。
> 檔名與 package 以 2026-12-16（master `f5bdb1e`）核對過；懷疑過期時直接搜檔名，不要信這份。

---

## 一句話

使用者組出「**當**（觸發器）**如果**（條件）**就**（動作）」的流程；背景有一個前景服務監聽觸發器，
事件來了就在條件通過後，交給直譯器逐步執行動作，結果寫進執行紀錄。

```
事件來源 ──► TriggerHandler.observe(): Flow<TriggerEvent>
                    │
                    ▼
            FlowEngine（service/，單例）
              1. ConditionGate：所有 ConditionEvaluator 通過才往下（找不到對應 evaluator ＝ 跳過，不執行）
              2. FlowRunScheduler：會用到螢幕的流程排隊（FIFO），HTTP 類可並行；同一流程重複觸發會被丟掉
              3. FlowInterpreter（core/automation）：展開 {{變數}}，依 ActionType 找 ActionExecutor 執行
                 └ ActionPolicy 擋危險值、SlidingWindowRateLimiter 限簡訊／撥號／HTTP 次數
              4. ExecutionJournal／ExecutionLog：寫下每一步結果（失敗原因用 LogText 代碼，顯示時才組字）
```

這條鏈上的元件**全部靠 Hilt multibinding 註冊**（`@Binds @IntoSet`）：加了 handler／executor／evaluator 卻沒註冊，不會編譯錯誤，只會在執行時找不到。

---

## Module

```
core/flow-schema ◄── core/automation ◄──┐
       ▲  ▲                              ├── app
       │  └── core/macrodroid-compat ◄───┤
       └───── core/flow-store-tools ────┘（也依賴 core/automation）
```

| Module | 內容 | 環境 |
|--------|------|------|
| `core/flow-schema` | `.flow` 格式：DTO、序列化（`FlowSerializer`）、v2 契約、catalog（`FlowCatalog`／`ConfigFields`）、驗證器、`FieldPolicy`（欄位算不算個資）、`ScreenTexts`（畫面步驟裡的文字：列舉、填值、移除） | 純 JVM |
| `core/automation` | 領域模型（`Flow`、`ActionType`…）、`FlowInterpreter`、排程、`ActionExecutor`／`TriggerHandler`／`ConditionEvaluator` 介面、**畫面操作的執行邏輯**（`ui/`，只認 `UiNodeDriver` 介面，不碰 Android） | 純 JVM |
| `core/macrodroid-compat` | MacroDroid `.mdr` 解析與轉成 NexFlow 流程（[對照說明](MACRODROID_IMPORT.md)） | 純 JVM |
| `core/flow-store-tools` | 流程商店的 CLI（validate／review／dry-run／build-index／from-export），商店 repo 的 CI 用 | 純 JVM |
| `app` | 其餘全部：UI、服務、所有 Android 相依的 executor／trigger、Room、Hilt | Android |
| `smoke` | release 冒煙測試：用 UI Automator 從外面操作 R8 打包後的 App。不含產品程式碼，也不依賴 `app` 的類別，只在建置時複製它的 `strings.xml` | Android（`com.android.test`） |

**判斷放哪**：不需要 `Context` 的邏輯放 `core/*`（測試最快，在 JVM 跑）；一碰到 Android API 就放 `app`。
畫面操作是範例：執行流程在 `core/automation/ui/`，Android 實作（`AndroidUiNodeDriver`、`AndroidGestureDispatcher`）在 `app/uiautomation/`。

---

## 兩個 flavor 與 source set

`github`（功能完整、sideload）與 `play`（依政策移除簡訊／來電／撥號／畫面操作／飛航模式）。

| 目錄 | 放什麼 |
|------|--------|
| `app/src/main` | 兩版共用 |
| `app/src/github` | 只有 GitHub 版有的：簡訊與來電（`TelephonyModule`）、**畫面操作的 DI 綁定與 ML Kit OCR**（`UiAutomationModule`、`MlKitUiTextReader`）、無障礙服務設定、GitHub Release 更新來源 |
| `app/src/play` | 只有 Play 版有的：Play 商店更新詢問（`PlayStoreQuery`） |
| `src/test`、`testGithub` | JVM／Robolectric 測試；`testGithub` 只在 github flavor 編 |
| `src/androidTest`、`androidTestGithub` | 實機／模擬器 |
| `src/screenshotTest`、`src/screenshotTestDefaultGithubDebug` | Compose 截圖測試與參考圖（只維護 github）。用 AGP test suites 跑，設定在 `app/build.gradle.kts` 的 `testOptions.screenshotTests` |

- 一個能力在兩版是否存在，由 `FlavorGates`（main）與各 flavor 的 `FlavorFeatures` 決定；**不要在業務程式碼裡到處寫 `BuildConfig.FLAVOR`**。
- 兩版都用同一種流程格式（schema 2）。只差在需要找畫面元件的步驟：`supportsUiSteps`（`data/FlowFileFormats.kt`）為假的版本在匯入時拒絕。
- Play 版**不能出現** GitHub 網址或字串（Play 政策）。

---

## `app` 的 package

| Package | 角色 |
|---------|------|
| `service/` | 執行核心：`FlowEngine`、`FlowExecutionService`（前景服務）、`NexFlowAccessibilityService`、`NexFlowNotificationListenerService`、`FlowRecorder`（手機錄製）、`ExecutionJournal`、各種 overlay |
| `trigger/` | 每種觸發器一個 `*TriggerHandler`；`TimeTriggerScheduler`（AlarmManager） |
| `executor/` | 每種動作一個 `*ActionExecutor`；`SafeIntents`（任何 intent 一律走這裡）、`JsonPath` |
| `condition/` | 流程層級的限制條件 evaluator |
| `event/` | **Android 元件 → TriggerHandler 的橋**：singleton object ＋ `MutableSharedFlow`（`NfcEventSource`、`NotificationEventSource`…）。receiver／service 把事件丟進來，handler 從這裡收 |
| `receiver/`、`widget/`、`shortcut/`、`nfc/` | 其他啟動流程的入口：開機、鬧鐘、地理圍欄、桌面小工具、捷徑、NFC |
| `data/local/` | Room：`NexFlowDatabase`（目前 version 9）、`*Dao`、`*Entity`。**改 schema 要寫 migration 並跑 `NexFlowDatabaseMigrationTest`** |
| `data/repository/` | `FlowRepositoryImpl`、`GlobalVariableRepositoryImpl`（實作 `core/automation` 的介面） |
| `data/` | 檔案格式與編輯輔助：`FlowFileFormats`、`FlowJsonMapper`、`RecordingEdits`、`UiTapBinding`、`DeviceFlowCapabilities` |
| `data/store/` | 流程商店客戶端：下載、簽章驗證（`StoreSignature`）、安裝、更新、下架檢查、機密遮蔽（`FlowSecrets`、`SecretMask`） |
| `ai/` | AI 助手：`AiChatOrchestrator`、`AiCatalog`、`FlowDraftMapper`。內部對話歷史一律是 Gemini 形狀的 DTO（`GeminiDtos`），各服務在邊界轉換：`GeminiClient`（Gemini）、`OpenAiResponsesClient`（OpenAI，`/v1/responses`，`store:false`）、`AnthropicClient`（Claude，`/v1/messages`；`AnthropicMapper` 請求、`AnthropicAssembler` 串流、`AnthropicErrors` 錯誤）、`OpenAiCompatibleClient`（OpenRouter、自訂；Chat Completions）。服務規格在 `AiServices`，每服務的金鑰與模型在 `prefs/AiPrefs`；`ModelListClient`＋`ModelFilters` 取模型清單。另一個服務寫的不透明項目（OpenAI 的加密 reasoning、Claude 的 thinking／redacted_thinking 區塊）放在 `GeminiPart.providerItem`，`GeminiClient` 送出前會剔除、各 mapper 只回放給寫它的同一個模型（Claude 另要求回放的區塊是連續一段，見 `AnthropicMapper.replayableThinking`）|
| `update/` | App 自己的更新檢查：`UpdateChecker` 介面 ＋ `ReleaseUpdateChecker`（GitHub）／`StoreQueryUpdateChecker`（Play）；來源由各 flavor 注入 |
| `permissions/`、`prefs/` | 權限引導與檢查；各種 DataStore／SharedPreferences 設定 |
| `validation/` | `FlowConfigValidator`：儲存前的設定檢查 |
| `work/` | `LogPrunerWorker`（日誌清理） |
| `di/` | Hilt module：`ExecutionModule`（trigger／executor／condition 的註冊總表）、`DatabaseModule`、`RepositoryModule`、`NetworkModule`、`StoreModule` |
| `ui/` | Compose 畫面，一個功能一個子 package（`flows/`、`flows/detail/`、`logs/`、`settings/`、`store/`、`ai/`、`update/`…）；導覽在 `ui/navigation/AppNavigation.kt`；畫面搭配 `*ViewModel` |

### 分組頁面與表單（`ui/common/SettingsList.kt`）

設定、關於、紀錄、投稿精靈、商店的流程詳情頁這類頁面都由 `SettingsGroup` 組成：一組圓角磚，形狀由位置決定，條件列照樣寫 `if (…) item { … }`。
一般列用 `SettingsItem`（整列就是按鈕，不要在列裡再放按鈕），開關用 `SettingsSwitchItem`，單選用 `SettingsRadioItem`，
**直接在頁面上輸入文字用 `SettingsTextFieldItem`**，不要放 `OutlinedTextField`：外框輸入框疊在這種頁面上會像另一個 App。
說明文字放在欄位的 `supporting` 裡，或整組的 `footer`。對話框裡的輸入框不受此限。

商店詳情頁與投稿精靈另外共用 `ui/store/StoreParts.kt`：`BottomAction`（固定在底部的主按鈕，不能按時直接寫出還差什麼）、
`StatusCard`（頁首的結果或原因）、`NoticeItem`（只提醒、不能點的一格）。按鈕按完的結果顯示在頁首時，要把頁面捲回頂端。

### 執行中詢問使用者（`ui/menu/`）

「顯示選單」與「要求輸入」共用一條路：executor → `Prompter` → `MenuPickerBridge`（排隊，一次一題），
再由目前在畫面上的 host 用 `PromptSheet` 畫出來；沒有 host 時發通知（`MenuWaitingNotifier`）。

文字問題多兩件事：離開畫面不算取消（`hide`，草稿留在 bridge，回來接著打），逾時算的是「沒有輸入」的時間。
輸入面板固定顯示流程名稱：匯入的流程可以自訂提示文字，使用者要看得出是誰在問。

### 分享給流程（`share/`）

別的 App「分享 → NexFlow」進到 `ShareReceiveActivity`。對外只有 `ShareTargetAlias`，預設停用，
`ShareDispatch`（在 `NexFlowApplication` 觀察已啟用的流程）只在有流程用 `SHARE` 觸發器時打開它。
收到東西不會執行任何流程：面板列出可接收的流程，使用者點了才跑，同一個視窗接著當提問的 host（`RunHostActivity`，
與桌面捷徑共用）。`SHARE` 觸發器本身不監聽任何東西；分享的內容以 `{{trigger.text}}` 等變數帶進那一次執行。
App 內按「執行」有分享觸發器的流程時，用同一個面板填內容。

圖片（`image/`）：`FlowImages` 管 `cacheDir/flow_images/`。分享來的圖片收到時立刻複製進去（URI 授權只給 activity），
`{{trigger.image}}` 與 `IMAGE_EDIT` 的輸出都是那裡面的路徑；圖片動作只讀那個目錄裡的檔案，
這是「匯入的流程不能把 App 私有檔案存進相簿」的那道牆。執行結束由 `FlowEngine` 刪掉，App 啟動時清超過一天的殘留。

### 選單（`ui/common/ExpressiveMenu.kt`）

專案裡所有選單都走這個檔，不直接寫 Material 的 `DropdownMenu`。用法：

```kotlin
// 浮動選單（放在觸發它的按鈕旁邊）
NexMenu(
    expanded = open,
    onDismissRequest = { open = false },
    items = buildList {
        add(NexMenuItem(text = "編輯", icon = Icons.Outlined.Edit, onClick = { … }))
        if (canPublish) add(NexMenuItem(text = "投稿", onClick = { … }))   // 有條件的列照樣寫
    },
)

// 挑一個值的選單：selected 標出目前的值；動作選單則留 null
NexMenuItem(text = option, selected = option == current, onClick = { … })

// ExposedDropdownMenuBox（唯讀文字框 + 下拉）裡面
NexExposedMenu(expanded, onDismissRequest, items)
```

**為什麼包一層，而不是每處直接用官方的 `DropdownMenuItem`**

- Material 3 Expressive 的選單，每一列的形狀由「它是第幾列、共幾列」決定（第一列貼著群組的上緣圓角、
  最後一列貼著下緣、中間列圓角小；被選中的那列換成選中形狀、加勾號）。官方 API 是
  `MenuDefaults.itemShape(index, count)`，呼叫端得自己帶 index 與總數。
- 這些選單裡有不少列是**有條件的**（例如流程詳情的選單，依有沒有畫面步驟、有沒有可還原版本，列數會變）。
  直接寫一排 `DropdownMenuItem`，條件列一出現，index 與總數就對不上，圓角會錯，而且不會有人發現。
- 所以選單改成「先組出一個 `List<NexMenuItem>`，再一次畫出來」：位置與總數由清單決定，
  呼叫端只管列裡有什麼。這也是為什麼不能把它改回自由堆疊的 composable。
- 形狀、顏色、勾號、捲動只在一處決定。官方 API 再改（它在 alpha 期間改過好幾次），只動這個檔。

**它沒有涵蓋的**（目前沒有選單需要；要加時擴充這個檔，不要在畫面裡繞過它自己拼）：
群組與群組標題（`DropdownMenuGroup` 多組）、輔助文字、尾端內容（快捷鍵、箭頭）、vibrant 配色、子選單。
`NexExposedMenu` 的每一列都是單選列，放不了純動作列。

**踩過的地方**

- `DropdownMenuPopup` 本身**不會捲動**（舊的 `DropdownMenu` 會）。變數選單可以列出一個流程宣告的所有變數，
  所以 `NexMenu` 把捲動放在群組上。
- 選單是獨立 window，截圖測試（layoutlib）拍不到，見 CLAUDE.md；行為用 Robolectric 測，外觀要在實機看。
- exposed 選單在 Robolectric 下，pointer 點擊（`performClick`）點不到列、`onClick` 不會觸發，原因沒有深究
  （猜是小視窗加上 popup 的定位）；測試改用語意點擊（`SemanticsActions.OnClick`）。
  所以這幾個測試證明的是「點到的列會被選起來」，不是「手指點得到」，後者要在實機確認。

### 流程怎麼被編輯

編輯器是**資料驅動**：每個觸發器／條件／動作用一組 `ConfigField` 描述它的欄位
（`ui/flows/detail/config/{Trigger,Condition,Action}Config.kt`），畫面依欄位畫出表單。
同一組欄位也產生 `docs/flow-catalog.json`（商店 CLI 驗證投稿的依據），所以改欄位＝要重產 catalog（見下表）。

---

## 要做某件事，改哪裡

| 我要… | 動這些 | 一定要跑 |
|-------|--------|----------|
| 新增觸發器／動作 | `core/automation/model/{Trigger,Action}Type.kt` → 實作 handler／executor → `di/ExecutionModule.kt` 綁定 → `ui/flows/detail/config/` 加欄位 → 四個 `strings.xml` | 見 [CONTRIBUTING](../CONTRIBUTING.md#新增-trigger-與-action) |
| 新增或改任何 `ConfigField` | 同上，另在 `core/flow-schema` 的 `FieldPolicy` 歸類（PERSONAL／SINKS／NEUTRAL） | 重產 catalog：`./gradlew :app:testGithubDebugUnitTest --tests '*FlowCatalogTest' -PupdateCatalog` |
| 讓一條失敗／略過的原因顯示給使用者 | 用 `LogText.of("代碼", …)`；四個 `strings.xml` 加 `logmsg_<代碼>`；登記到 `ui/logs/LogMessages.SPECS` | `LogMessagesTest` 會掃原始碼 |
| 只有 GitHub 版有的能力 | 實作放 `src/github`，綁定放該 flavor 的 module；main 只依賴介面 | 依 flavor 結果不同的測試要列進 `ci.yml` 的 play `--tests` 清單 |
| 改資料庫 schema | `data/local/` ＋ migration；`DatabaseModule` **沒有** destructive fallback | `NexFlowDatabaseMigrationTest` |
| 新增一個畫面 | `ui/<功能>/` ＋ `AppNavigation.kt` 用 `page(...)` 加 route（**不要直接用 `composable(...)`**，原因見 `Page.kt`） | 截圖預覽（`app/src/screenshotTest`），對話框改用 Robolectric |
| 新增或改一個選單（overflow、下拉、挑選清單） | 用 `ui/common/ExpressiveMenu.kt` 的 `NexMenu`／`NexExposedMenu`，**不要直接寫 `DropdownMenu`**；為什麼見下面「選單」 | `ExpressiveMenuTest`；畫面要看截圖時用實機或模擬器（選單是獨立 window，截圖測試拍不到） |
| 新增或改一個搜尋欄（篩選清單用的） | 用 `ui/common/NexSearchField.kt`，比對一律走 `ui/common/SearchMatch.kt`；**不要再手刻 `OutlinedTextField`**。對話框（底色與搜尋欄相同）要傳 `containerColor` 深一階；為什麼不直接用 `SearchBar` 見該檔 KDoc | `SearchMatchTest`、`NexSearchFieldScreenshotTest`；AI 模型面板的內容與行為是 `ModelPickerContent`（`ModelPickerContentTest`） |
| 改流程的搜尋或篩選（比對哪些欄位、排序、觸發器標籤、幾個流程才出現） | 規則在 `ui/common/FlowSearch.kt`（不碰 Compose）；類型與 App 名稱的索引在 `FlowSearchIndex.kt`；流程頁由總開關旁的搜尋鈕把搜尋框與標籤從標題下拉出（固定在頂端列裡，不隨清單捲動，再按一次或返回收起），狀態、清除時機與返回鍵在 `ui/flows/FlowsFilter.kt`。小工具／快速設定的挑選頁（`FlowPickerPage`）共用同一套比對，只有固定在標題下的搜尋框。**只比對名稱、說明、類型名稱與 App 名稱**，不要把電話、網址、訊息內容加進去 | `FlowSearchTest`、`FlowsFilterTest`、`FlowPickerPageTest`、`FlowsFilterScreenshotTest` |
| 加一個頁面，或改寬螢幕（摺疊機、平板、橫放）的版面 | 走 `page(...)` 的頁面自動置中限寬，寬度在 `ui/common/PageWidth.kt`（`Reading`／`Grid`／`Full`）。**不走 `page()` 的畫面要自己包 `PageFrame`**（現有：導覽頁、`FlowPickerPage`）；AI 聊天用 `Full` 再限制自己的欄寬，讓背景漸層維持滿版。流程列表幾欄在 `ui/flows/FlowGrid.kt` | `PageWidthTest`、`FlowsScreenWidthTest`、`FlowCardNarrowTest`、`WideScreenshotTest` |
| 讓圖示選擇器用某種語言搜尋，或補一個概念 | 改 `res/values*/icon_keywords.xml`（每項 `英文詞|常用說法,常用說法`，左邊是圖示 key 裡的一段，如 `directions_car` 的 `car`）；比對邏輯在 `ui/common/IconKeywords.kt`、`FlowIcons.search`。中文另有逐一圖示的 `res/raw-zh-*/icon_names.txt`：**產生檔**，要改就改 `tools/generate_icon_names.py`（用詞替換表在裡面）再重產 | `IconKeywordsResourcesTest`（詞打錯會失敗）、`IconKeywordsTest` |
| 新增 UI 文字 | `values/`、`values-zh-rTW/`、`values-zh-rCN/`、`values-ja/` 四份 | Lint（`warningsAsErrors`，缺翻譯會擋） |
| 改備份與還原 | 格式與加密在 `core/flow-schema` 的 `Backup.kt`；收集與寫回在 `data/backup/BackupService`；畫面在 `ui/settings/Backup*`。流程多了要跟著走的資料（新資料表、新的私有檔案）要加進備份 | `BackupCodecTest`、`BackupServiceTest`、`BackupViewModelTest`；真的資料庫檔案與平台的加密用 `BackupRoundTripTest`（instrumented）；從按鈕到系統檔案畫面用 `BackupSmokeTest`（要實機，不在 CI，見 CLAUDE.md 的「Release 冒煙測試」） |
| 改 proguard 規則、R8 或會用到反射的函式庫 | `app/proguard-rules.pro` | `tools/run-smoke.sh`（見 CLAUDE.md 的「Release 冒煙測試」）；其他測試都不經過 R8 |
| 改 `.flow` 格式 | `core/flow-schema`；先改 [FLOW_SCHEMA.md](FLOW_SCHEMA.md)／[v2 契約](ui-automation/FLOW_SCHEMA_V2.md) | `core/flow-schema` 的測試（含 golden 範例） |
| 新增 MacroDroid 對照 | `core/macrodroid-compat`，先看 [MACRODROID_IMPORT.md](MACRODROID_IMPORT.md) | `MdrToFlowConverterTest` |

---

## 動之前要知道的事

1. **流程可以被分享，作者不一定是執行的人**。流程裡的值要當成不可信輸入：intent 走 `SafeIntents.parse()`、
   描述「完整要做什麼」的 key 進 `ActionPolicy.LITERAL_ONLY_KEYS`、寫檔路徑要擋 `dataDir`、外部文字不直接當 regex 或算式。
   完整清單在 [CLAUDE.md](../CLAUDE.md) 的「已知的 API 陷阱」。
2. **流程格式只有 schema 2**。唯一讀 1.x 的地方是 `LegacyFlowUpgrade`（`core/flow-schema`）和呼叫它的 Room migration
   `LegacyFlowMigration`、`RetiredFieldMigration`（早期版本寫下、v2 沒有的步驟欄位；還原備份時也會換）；MacroDroid 轉換器也借它產生 v2。其他地方不要再認得舊格式。
   執行期不看版本號，看流程有沒有需要定位畫面的步驟（`hasGuardedUiSteps`）：有才排隊、限時、可暫停。
3. **畫面操作需要解鎖**，鎖屏時會等到逾時並失敗，不繞過。
4. **背景執行靠前景服務**，被省電機制掐住的路徑與驗證方法見 CLAUDE.md 的 Doze 檢查表。
5. **Gradle 一律帶 flavor**：`:app:testGithubDebugUnitTest`、`:app:assembleGithubDebug`。

## 已知的大檔案（要改之前先看）

| 檔案 | 行數 | 備註 |
|------|------|------|
| `ui/common/FlowIconCatalog.kt` | ~6500 | **產生檔，不要手改**；用 `python3 tools/generate_flow_icon_catalog.py` 重產 |
| `ui/flows/detail/ConfigDialog.kt` | ~1000 | 每一步的編輯器。`when (field)` 依 `ConfigField` 型別分支，新增欄位型別要在這裡加一個分支 |
| `ui/flows/detail/FlowDetailScreen.kt` | ~1500 | 流程詳情畫面。其中 `FlowDetailContent` 仍是一個約 1000 行的 composable，要拆就是重構而不是搬動；先確認有截圖或 Robolectric 測試護住該區塊。同 package 的其他檔：`FlowDetailDialogs.kt`（小型編輯對話框）、`FlowDetailListParts.kt`（列表卡片、區段標題、類型挑選器）、`VariableAndConditionFields.kt`（變數／條件欄位） |
| `ui/ai/AiChatScreen.kt` | ~1900 | AI 聊天畫面 |
| `ui/flows/FlowsScreen.kt` | ~1350 | 流程列表。右下「＋」選單抽在同 package 的 `FlowsFabMenu.kt`（無狀態，Robolectric 測得到；「用 AI 建立」固定排最後＝最靠近「＋」，`FlowsFabMenuTest` 守著順序） |

## 文件在哪

見 [docs/README.md](README.md)。
