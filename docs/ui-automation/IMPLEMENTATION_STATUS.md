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

## 進度

| 工作包 | 狀態與驗證 |
| --- | --- |
| W00 基準 | 已記錄兩個 repo、既有工作樹修改及 JVM 基線。 |
| W01 契約 | 進行中。已接通結構化 config、純 JVM 欄位驗證、逐個 macro 拒絕、最低讀取版本推導。Flow 檔案閘門目前仍為 1。完整 v2 根物件、policy、locator、能力及切換驗收待完成。 |
| W02 排程 | 待實作。 |
| W03 Accessibility | 待實作與 API 30／36 真實服務驗證。 |
| W04 截圖 | 待實作。 |
| W05 查詢 | 精確十進位 IF 比較已實作；等待、查詢與 invalid 輸出待實作。 |
| W06 動作 | 一般 executor 的 SKIPPED 已保留；新 UI actions 及 TEXT_TRANSFORM 待實作。 |
| W07 OCR／圖片 | 待實作。 |
| W08 Room／證據 | 待實作。 |
| W09 檔案契約 | 待實作。 |
| W10 編輯器 | 待實作。 |
| W11 除錯器 | 待實作。 |
| W12 示範證據 | 待實作。 |
| W13 Agent／CLI／Store | 待實作；須核對兩個 repo 的交付 commit。 |
| W14 整合驗收 | 待執行 A01–A18、裝置和資源測試。 |
| W15 交付 | 待完成發布前公告、APK 與端到端驗收。 |
