# 錄影生成 Flow 實作紀錄

規格見 [Android 執行端實作規格](NexFlow_Android_Agent_Implementation_Plan.md)。勾選工作包前須保存該包的測試結果。

| 項目 | W00 基準 |
| --- | --- |
| Android | master，64bc894，App 1.7.3，minSdk 30，targetSdk 37，Room 5 |
| 工作分支 | feature/recording-to-flow-v2 |
| 原有工作樹修改 | .idea/gradle.xml、gradle/libs.versions.toml |
| Store | ADSFAaron/nexflow-flow-store，master，7a211c82a35acc9e6b0fe6ebd420316eb70c23dc，公開 repo，有六個暫放的 AI 範例，尚未使用 |
| 發布決策 | 首個 Flow v2 App 訂為 1.8.0（versionCode 16）。Store 切換前公告舊版 App 將無法讀取新版 Store。 |
| 基線測試 | Gradle 離線執行四個 core 模組 test 成功，包含 Gradle 判定 up-to-date 的工作。 |

## 既有程式入口

| 工作包 | 責任 | 路徑 |
| --- | --- | --- |
| W01 | 資料模型 | [DomainModels.kt](../../core/automation/src/main/kotlin/com/nexflow/core/automation/model/DomainModels.kt) |
| W01 | 序列化與驗證 | [FlowJson.kt](../../core/flow-schema/src/main/kotlin/com/nexflow/core/flowschema/FlowJson.kt)、[FlowSchemaValidator.kt](../../core/flow-schema/src/main/kotlin/com/nexflow/core/flowschema/FlowSchemaValidator.kt)、[FlowJsonMapper.kt](../../app/src/main/java/com/nexflow/data/FlowJsonMapper.kt) |
| W02、W05、W06 | 解譯與排程 | [FlowInterpreter.kt](../../core/automation/src/main/kotlin/com/nexflow/core/automation/interpreter/FlowInterpreter.kt)、[FlowEngine.kt](../../app/src/main/java/com/nexflow/service/FlowEngine.kt) |
| W03、W04 | 服務與平台請求 | [NexFlowAccessibilityService.kt](../../app/src/main/java/com/nexflow/service/NexFlowAccessibilityService.kt)、[nexflow_accessibility_config.xml](../../app/src/main/res/xml/nexflow_accessibility_config.xml)、[GestureCoordinator.kt](../../app/src/main/java/com/nexflow/service/GestureCoordinator.kt)、[GestureActionSupport.kt](../../app/src/main/java/com/nexflow/executor/GestureActionSupport.kt)、[ScreenshotCoordinator.kt](../../app/src/main/java/com/nexflow/service/ScreenshotCoordinator.kt) |
| W08 | 資料庫與日誌 | [NexFlowDatabase.kt](../../app/src/main/java/com/nexflow/data/local/NexFlowDatabase.kt)、[ExecutionStepEntity.kt](../../app/src/main/java/com/nexflow/data/local/entity/ExecutionStepEntity.kt)、[StepCollector.kt](../../app/src/main/java/com/nexflow/service/StepCollector.kt) |
| W10、W13 | 編輯器、AI、CLI | [ActionConfig.kt](../../app/src/main/java/com/nexflow/ui/flows/detail/config/ActionConfig.kt)、[FlowConfigValidator.kt](../../app/src/main/java/com/nexflow/validation/FlowConfigValidator.kt)、[AiCatalog.kt](../../app/src/main/java/com/nexflow/ai/AiCatalog.kt)、[Main.kt](../../core/flow-store-tools/src/main/kotlin/com/nexflow/store/tools/Main.kt) |

## 已驗證的分支變更

| 提交 | 驗證內容 |
| --- | --- |
| `3eb6e31` | W00 規格、兩個 repo 基準及驗收矩陣。 |
| `8dd7cf5` | 十進位 IF 比較與 executor 的 SKIPPED 結果。 |
| `b76b77d` | 匯入前驗證與混合 MacroDroid 備份。逐個 macro 檢查，保留同檔其他合法 macro。 |
| `cbb77ac` | 結構化 config 的 Room 往返、AI diff、選單插值。四個 core 測試、兩種 flavor 的 debug 單元測試、lint 與 debug 組裝通過。 |
| `77d3b7e` | App 匯入、AI、Store CLI 使用同一份 catalog。四個 core 測試、兩種 flavor 的 debug 單元測試、lint、debug 組裝及 GitHub release 組裝通過。API 30／36 的 GitHub debug managed device 皆通過 ExecutionBindingsTest，包含 APK 內的 catalog 讀取與 flavor 核對。 |
| `6af14e6` | 首個 v2 讀取版本採 1.8.0，規格要求比對 APK、catalog 與 CLI。 |
| `f9bc8cd` | App 1.8.0、versionCode 16。catalog 記錄 v2 的版本下限，App 與 CLI 共用版本、flavor 與能力推導。測試涵蓋 1.10.0 的欄位提高最低版本、背景 HTTP 與前景動作的區分，以及編輯器／MacroDroid 的 JSON 型別。 |
| `c9b6e57` | Room 拒絕載入損壞或版本不符的流程，其餘訂閱繼續運作。匯入透過資料庫的 insert-on-conflict 保留同 ID 原始資料及執行歷史。四個 core 模組與 GitHub／Play debug 單元測試通過。兩種 flavor 的 lint 與 debug APK、GitHub release APK 均通過建置；API 30／36 的 GitHub APK 通過 ExecutionBindingsTest。 |
| `bf7baaa` | Flow v2 執行設定、步驟 policy、locator、predicate、gesture、12 種新動作參數與能力推導。JVM fixture 涵蓋已綁定與待綁定 UI_TAP、嚴格 JSON 型別及 Play 相容性。App 檔案選擇、外部分享及 Store CLI 共用 2 MiB UTF-8 串流上限。四個 core 測試與 GitHub／Play debug 單元測試、lint 通過。 |
| `8ca6fb6` | App 執行器、步驟回報和日誌共用 run ID。核心排程測試涵蓋 FIFO、20 筆等待上限、非 UI 工作並行、取消與逾時清理。四個 core 模組、GitHub／Play debug 單元測試與 APK 組裝通過。排程器仍待接入 Android driver。 |
| `c446633` | [v2 JSON Schema](flow-schema-v2.json) 可由 Store CLI 依 Kotlin DTO 與 catalog 產生。JVM 測試核對版控內的 schema。已綁定和待綁定 fixture 通過 JSON Schema Draft 2020-12 驗證。見 [v2 開發契約](FLOW_SCHEMA_V2.md)。 |
| `fdb6be5` | Android 節點 driver、節點選取、記憶體截圖擷取與隔離試跑頁。Xperia API 31 實機兩項 instrumentation 通過。四個 core 模組、GitHub／Play debug 單元測試、lint 與 APK 組裝通過。 |
| `b02c63e` | v2 草稿匯入、待綁定阻擋、實機校正及 Room 往返。Room 6 為保留資料的欄位升級。Xperia Wi‑Fi ADB 實機 10 項通過。四個 core 模組、GitHub／Play debug 單元測試、lint 與 APK 組裝通過。 |
| `2f9685a` | v2 節點點擊由共用 FlowEngine 排程與派送。Xperia Wi‑Fi ADB 實機 10 項通過，含前後條件、一次點擊及 actionId 日誌。JVM 驗證取消後保留結果未確定。四個 core 模組、GitHub／Play debug 單元測試、lint 與 APK 組裝通過。 |

## 實機階段驗收

- Xperia XQ-AT52，Android 12（API 31），Wi‑Fi ADB。安裝 `com.adsf.nexflow.uitest` 的隔離 debug 版及測試 APK。測試結束時移除由測試暫時加入的無障礙服務設定。
- `guardedNodeTapClicksExactlyOnce` 驗證同名候選回報歧義、錯誤 package 被擋下、畫面更新後舊快照停止派送，以及重新選定節點後計數從 0 到 1。同一測試驗證記憶體截圖擷取和 Bitmap 釋放。首張擷取在冷卻時間內完成時，也驗證第二個請求會回報限流。
- `pickerAndTrialButtonsReachTheRealService` 從試跑頁實際查詢兩個可選節點、選取第二個、派送一次點擊，並核對頁面計數。兩項測試均通過。
- 手機上可開啟 **NexFlow UI Test → 設定 → 關於 → 無障礙試跑**。頁面提供啟用服務、找目標、選取及試跑。本階段採用 GitHub debug 專用測試畫面，正式 Flow 編輯器的 v2 匯入與校正往返仍待串接。

以同一支已連線手機重現：

```sh
./gradlew :app:installGithubDebug :app:installGithubDebugAndroidTest -PphysicalUiTest
adb shell am instrument -w -r -e class com.nexflow.uiautomation.PhoneNodeTapTest com.adsf.nexflow.uitest.test/com.nexflow.HiltTestRunner
```

## v2 草稿資料往返

- 在同一支 Xperia（API 31）用 Wi‑Fi ADB 驗證 v2 草稿。測試程式將同一份 v2 fixture 交給共用匯入器，確認即使檔案要求啟用，寫入 Room 的草稿仍停用。待綁定警告帶原 actionId，執行前檢查會先擋下未校正的動作。
- 從實機 fixture 的無障礙快照選取節點，將待綁定動作校正為 `VERIFIED`。儲存、重讀及匯出保留 actionId、policy、execution、requirements、來源資料，以及 `9007199254740993.0100` 的原始精度。
- Room 5→6 新增可空的 v2 metadata，既有 flow、啟用狀態和日誌均保留。Room 1→6 的連續升級也通過。手機上的試跑與資料庫共 10 項 instrumentation 通過，測試後確認原先啟用的無障礙服務設定已還原。
- App 的一般檔案入口與公開 Store 仍以 v1 為準。v2 資料往返在隔離的測試流程實跑，正式編輯器與執行器接線仍在後續工作包。API 30／36 模擬器暫緩。

以已連線的實體手機重現：

```sh
./gradlew :app:installGithubDebug :app:installGithubDebugAndroidTest -PphysicalUiTest
adb shell am instrument -w -r -e class com.nexflow.uiautomation.PhoneNodeTapTest,com.nexflow.data.local.NexFlowDatabaseMigrationTest com.adsf.nexflow.uitest.test/com.nexflow.HiltTestRunner
```

## v2 節點點擊執行階段

- Xperia XQ-AT52（API 31）透過 Wi‑Fi ADB 通過 10 項 instrumentation。實機流程測試從已匯入的待綁定草稿開始，使用共用 `FlowEngine.runNow` 執行與保存日誌。
- 待校正的草稿在點擊前回報錯誤，失敗步驟保留原 actionId。綁定真實節點後，前置條件包含計數為 0，後置條件要求計數為 1。實機派送一次，日誌在同一個 actionId 記錄畫面結果已驗證。立即重跑會因前置條件失敗停止，計數仍為 1。
- v2 流程由共用 engine 取得螢幕使用權及執行期限。平台派送後若停止或無法取得可靠結果，日誌保存結果未確定及對應 actionId。
- 這個階段支援前景 App 的基本 NODE 定位、單次點擊與同 App 的節點前後條件。其他定位器、視窗類型、暫停、證據保存與完整發行驗收仍在後續工作包。一般檔案入口仍使用 v1，本階段暫緩 API 30／36 模擬器。

## v2 草稿匯入與校正畫面

- Xperia XQ-AT52（API 31）的 NexFlow UI Test 以一般匯入器讀入 v2 `.flow`。匯入審查的「前往修正」開啟原動作的設定，輸入資源 ID 或完整文字後可儲存。目標 App 取自檔案的允許清單，草稿維持停用。
- Xperia 的 10 項 instrumentation 全數通過。測試實際操作匯入審查和編輯器，確認無定位值時無法儲存。保存後重新由 Room 讀取並核對原 actionId、執行條件、設定及停用狀態，切回測試畫面以 FlowEngine 派送一次。日誌確認計數由 0 變 1，重跑受同一組條件阻擋。
- 隔離版同時保留既有 v1 流程，方便在手機驗收。一般 GitHub／Play 發行入口與公開 Store 維持 v1，發行切換仍採單一 v2。獨立 `.flow` 若宣告必要素材，匯入器會提示需要流程包。
- 核心模組測試、GitHub／Play App 單元測試、Lint 與 debug APK 建置皆通過。API 30／36 模擬器暫緩。
- 校正畫面本輪支援指定前景 App 的 NODE 資源 ID 與精確文字。跨 App 選取、命中預覽、進階定位、其他 UI 動作及診斷匯出待交付。

## 節點狀態、暫停排程與容器底層

- Xperia XQ-AT52（API 31）Wi‑Fi ADB 的 15 項 instrumentation 全數通過。真實節點測試涵蓋 `UI_WAIT`、`UI_ASSERT`、`UI_QUERY`、`UI_SET_TEXT`、`UI_SET_CHECKED` 與 `TEXT_TRANSFORM`，包含空字串清除文字、讀回驗證和重跑時跳過已符合的動作。鎖屏時節點操作回報 `SCREEN_LOCKED`。
- NODE 定位可比對父子關係及內容區域。查詢的確定缺席才可將 `exists` 寫為 false；歧義及未知保持輸出無效。文字轉數字保留精確十進位，拒絕格式錯誤或範圍。畫面缺席與暫時不可觀測在等待中分別處理。
- v2 執行底層支援步驟邊界暫停、歸還螢幕使用權、恢復重新排隊及到期／取消。JVM 測試驗證等候的流程先取得螢幕，已暫停的流程恢復時遵守 FIFO。通知控制、離頁獨立生命週期及持久化重啟處理仍待串接。
- `NexArchive` 共用 flowpack／nexdemo／nexdiag 的 manifest、路徑、檔案數、大小、SHA-256、影像尺寸和驗證後原子寫出。CLI 提供 `pack-v2` 與 `verify-pack`。App 素材保存、匯入交易、示範和診斷的錄製／預覽仍待接入。

## Room 7 執行紀錄

- v2 執行在排隊前保存 run ID、觸發類型、凍結的 Flow 及修訂 SHA-256。共用執行器在動作開始、準備派送及結果產生時記錄同一個 actionId。增量紀錄合計最多 200 筆，保留前 100 筆和最後 100 筆。
- App 重啟時，未終止且無派送意圖的執行標記為 `INTERRUPTED`。已記錄派送意圖且結果未知的執行標記為 `OUTCOME_UNKNOWN`，保留 actionId。兩種狀態都由使用者重新決定是否執行。
- Xperia 的 14 項 instrumentation 全數通過，包含 Room 6→7 與 1→7 保留資料、重啟判定、步驟保留及 DI。Room 7 的版本快照一併提交。

## App 流程包往返與入口驗證

- 隔離測試版的檔案選擇和外部 `content://` 開啟／分享支援 `.flowpack`。依實際 ZIP 格式和 manifest 驗證。流程與全域變數在同一個 Room 交易保存，已驗證素材以 SHA-256 儲存在 App 私有檔案。草稿匯入後停用。
- 同檔重匯會另存流程並共用相同素材。保留素材供當次工作階段的復原功能使用；重新啟動時清理缺少流程引用的檔案。含素材的流程由編輯器匯出 `.flowpack`，純 JSON 流程匯出 `.flow`。
- v2 主畫面的外部 Intent 只能接收文件。由 App 建立的桌面捷徑使用與流程 ID 綁定的憑證。開啟與分享的 URI 都由同一匯入器驗證。
- Xperia 的 18 項 instrumentation 通過，驗證內容 URI 匯入、原檔刪除後匯出、同檔重匯、交易回滾、復原及清理、MIME 路由和捷徑憑證。GitHub／Play 單元測試通過。

## 指定容器捲動與手勢派送

- Xperia 的 24 項 instrumentation 通過，包含指定 ScrollView 捲動、長按、雙 stroke 和 POINT 點擊。測試有相同資源 ID 的容器外節點，確認捲動只依容器內目標決定是否停止。
- 捲動有次數與時間上限，分類邊界、無進展及結果未知。手勢檢查來源方向、可用顯示器和目前畫面，並等待 Android callback。遇到 callback 未收斂，當次服務連線停止後續畫面派送。
- 舊手勢路徑與 v2 使用同一平台派送核可。舊服務連線世代的請求失效。節點改值在 Android 收到前若快照失效，可重新取得定位；已派送的改值不重送。

## 進度

| 工作包 | 狀態與驗證 |
| --- | --- |
| W00 基準 | 已記錄兩個 repo、既有工作樹修改及 JVM 基線。 |
| W01 契約 | 已在隔離實機驗證 v2 草稿從一般匯入器、Room 到匯出的資料往返。舊手勢別名移除、CLI 投稿／商店往返及發行格式切換待完成。公開 Flow 檔案入口維持 v1。 |
| W02 排程 | v2 支援整條流程的螢幕排程、步驟間暫停／恢復與 FIFO 重排。已持久化階段與派送意圖，重啟時標示中斷或結果未知。服務擁有生命週期及控制入口待實作。 |
| W03 Accessibility | 已實作服務連線世代及前景 App 的內容區域。實機通過節點快照、過期快照拒絕、狀態操作與鎖屏拒絕。視窗種類、多視窗與旋轉矩陣待完成。API 30／36 模擬器暫緩。 |
| W04 截圖 | 已分離記憶體擷取與相簿保存，保留平台錯誤碼與截圖冷卻。實機驗證記憶體擷取和釋放。完整幾何映射與長跑資源測試待實作。 |
| W05 查詢 | 前景 APP 的 NODE 支援關係、範圍、容器、等待／斷言和查詢。實機與 JVM 驗證歧義、缺席、未知及 invalid 輸出。其他視窗的查詢待完成。 |
| W06 動作 | Xperia 已驗證點擊、改值、指定容器捲動、長按、雙 stroke 與座標點擊，另支援 TEXT_TRANSFORM。全域動作、待使用者續跑、進階定位、完整 policy 及移除舊別名待完成。 |
| W07 OCR／圖片 | 待實作。 |
| W08 Room／證據 | Room 7 支援凍結 Flow、執行階段、派送意圖與有限增量步驟。實機驗證升級、重啟復原及素材引用清理。v2 切換清理與執行證據儲存待實作。 |
| W09 檔案契約 | 核心與 CLI 共用 ZIP 驗證和打包。已在隔離版實機驗證 `.flowpack` 匯入、素材交易與匯出。示範／診斷輸出、能力檔案及差異預覽待實作。 |
| W10 編輯器 | 已在隔離版實機驗證一般匯入、從審查開啟原步驟、基本 NODE 校正、保存與派送後的日誌 actionId。完整目標選取、定位預覽、其他 UI 動作及診斷匯出待實作。 |
| W11 除錯器 | 待實作。 |
| W12 示範證據 | 待實作。 |
| W13 Agent／CLI／Store | 待實作；須核對兩個 repo 的交付 commit。 |
| W14 整合驗收 | 待執行 A01–A18、裝置和資源測試。 |
| W15 交付 | 待完成發布前公告、APK 與端到端驗收。 |
