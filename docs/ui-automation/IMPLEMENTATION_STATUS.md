# 錄影生成 Flow 實作紀錄

規格見 [Android 執行端實作規格](NexFlow_Android_Agent_Implementation_Plan.md)。勾選工作包前須保存該包的測試結果。

| 項目 | W00 基準 |
| --- | --- |
| Android | master，64bc894，App 1.7.3，minSdk 30，targetSdk 37，Room 5 |
| 工作分支 | feature/recording-to-flow-v2 |
| 原有工作樹修改 | .idea/gradle.xml、gradle/libs.versions.toml |
| Store | ADSFAaron/nexflow-flow-store，master，7a211c82a35acc9e6b0fe6ebd420316eb70c23dc，公開 repo，有六個 flow 目錄 |
| 發布決策 | 維持單一 v2。Store 切換前公告舊版 App 將無法讀取新版 Store。 |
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

## 進度

| 工作包 | 狀態與驗證 |
| --- | --- |
| W00 基準 | 已記錄兩個 repo、既有工作樹修改及 JVM 基線。 |
| W01 契約 | 進行中。巢狀控制流、型別拒絕及匯入前檢查；完整 v2 格式及 catalog 尚待實作。 |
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
