# 錄影生成 Flow 實作紀錄

規格見 [Android 執行端實作規格](NexFlow_Android_Agent_Implementation_Plan.md)。勾選工作包前須保存該包的測試結果。

| 項目 | W00 基準 |
| --- | --- |
| Android | master，64bc894，App 1.7.3，minSdk 30，targetSdk 37，Room 5 |
| 工作分支 | feature/recording-to-flow-v2 |
| 原有工作樹修改 | .idea/gradle.xml、gradle/libs.versions.toml |
| Store | ADSFAaron/nexflow-flow-store，master，7a211c82a35acc9e6b0fe6ebd420316eb70c23dc，公開 repo，有六個 flow 目錄 |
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

## 進度

| 工作包 | 狀態與驗證 |
| --- | --- |
| W00 基準 | 已記錄兩個 repo、既有工作樹修改及 JVM 基線。 |
| W01 契約 | 進行中。v2 根物件、policy、locator、12 種動作參數、能力推導、機器可讀 schema 與 fixture 已有純 JVM 驗證。待完成 App／Room／CLI 往返、舊手勢別名移除與格式切換。Flow 檔案閘門仍為 1。 |
| W02 排程 | 進行中。穩定 run ID 已接入 App 執行器與日誌。核心 FIFO、佇列上限、取消及逾時已驗證。待接入 Android driver、完整 run 狀態轉移、暫停與恢復。 |
| W03 Accessibility | 待實作與 API 30／36 真實服務驗證。 |
| W04 截圖 | 待實作。 |
| W05 查詢 | 精確十進位 IF 比較已實作；等待、查詢與 invalid 輸出待實作。 |
| W06 動作 | 一般 executor 的 SKIPPED 已保留；新 UI actions 及 TEXT_TRANSFORM 待實作。 |
| W07 OCR／圖片 | 待實作。 |
| W08 Room／證據 | 待實作。 |
| W09 檔案契約 | 已完成單一 JSON 檔串流上限、UTF-8 檢查及本地化讀檔錯誤。素材包、示範及診斷容器待實作。 |
| W10 編輯器 | 待實作。 |
| W11 除錯器 | 待實作。 |
| W12 示範證據 | 待實作。 |
| W13 Agent／CLI／Store | 待實作；須核對兩個 repo 的交付 commit。 |
| W14 整合驗收 | 待執行 A01–A18、裝置和資源測試。 |
| W15 交付 | 待完成發布前公告、APK 與端到端驗收。 |
