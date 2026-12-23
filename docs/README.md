# 文件索引

**要先讀什麼**

| 你是… | 順序 |
|-------|------|
| 第一次接觸專案的人／agent | [ARCHITECTURE.md](ARCHITECTURE.md)（東西在哪）→ [CLAUDE.md](../CLAUDE.md)（規則與陷阱）→ [IMPLEMENTATION_STATUS.md](ui-automation/IMPLEMENTATION_STATUS.md)（現在做到哪、剩什麼） |
| 要新增觸發器／動作 | [CONTRIBUTING.md](../CONTRIBUTING.md) → ARCHITECTURE 的「要做某件事，改哪裡」 |
| 要產生或修改 `.flow`（外部 AI） | [GENERATOR_CONTRACT.md](ui-automation/GENERATOR_CONTRACT.md)，它自給自足 |
| 要動流程商店 | [FLOW_STORE.md](FLOW_STORE.md)（使用者）→ [flow-store/DESIGN.md](flow-store/DESIGN.md)（定案設計） |
| 要發版 | [CHANGELOG.md](../CHANGELOG.md)、[play-release-notes.md](play-release-notes.md)、CLAUDE.md 的「發布到 Google Play」 |

## 每份文件的性質

文件分四種，**改程式碼時要同步的是前兩種**。

| 種類 | 文件 | 規則 |
|------|------|------|
| **結構**（描述現在的樣子） | [ARCHITECTURE.md](ARCHITECTURE.md)、[FLOW_SCHEMA.md](FLOW_SCHEMA.md)（`.flow` 格式）、[ui-automation/FLOW_SCHEMA_V2.md](ui-automation/FLOW_SCHEMA_V2.md)（畫面步驟） 與 [flow-schema-v2.json](ui-automation/flow-schema-v2.json)、[MACRODROID_IMPORT.md](MACRODROID_IMPORT.md)、[flow-store/DESIGN.md](flow-store/DESIGN.md) | 實作與文件不一致時**先改文件、寫明原因**，再改程式 |
| **產生物** | [flow-catalog.json](flow-catalog.json)、`flow-schema-v2.json`、`ui-automation/examples/*.flow` | 不要手改。catalog 由 `FlowCatalogTest -PupdateCatalog` 重產；範例有 golden 測試 |
| **進度與計畫** | [IMPLEMENTATION_STATUS.md](ui-automation/IMPLEMENTATION_STATUS.md)、[ROADMAP.md](ROADMAP.md)、[CHANGELOG.md](../CHANGELOG.md) | 每次 PR 合併會變；STATUS 寫「現在＋剩下」，不寫百分比 |
| **規格／紀錄** | [NexFlow_Android_Agent_Implementation_Plan.md](ui-automation/NexFlow_Android_Agent_Implementation_Plan.md)（錄製與 v2 的完整規格）、[plans/AI_SECRET_MASKING.md](plans/AI_SECRET_MASKING.md)（✅ 已實作，留作設計理由） | 不隨進度改；與現況衝突時以 STATUS 與程式碼為準 |

## 全部檔案

```
README.md · README.en.md        專案首頁（中／英）
CHANGELOG.md                    使用者看得到的變更
CLAUDE.md                       給 Claude Code／agent 的規則手冊：已知陷阱、測試怎麼跑
CONTRIBUTING.md                 給貢獻者：環境、測試分層、新增觸發／動作
PRIVACY(.en).md · TERMS(.en).md 隱私權政策與服務條款（核心 ＋ 附錄；新功能只在附錄加表格列）
SECURITY.md · CODE_OF_CONDUCT.md

docs/
  ARCHITECTURE.md               程式碼地圖
  FLOW_SCHEMA.md                .flow 格式
  FLOW_STORE.md                 流程商店（使用者面）
  MACRODROID_IMPORT.md          MacroDroid 匯入的對照依據與限制
  ROADMAP.md                    等外部條件／不急／決定不做的項目
  play-release-notes.md         Play「新功能」文字（各語言 500 字元上限）
  flow-catalog.json             （產生物）各觸發／條件／動作的欄位目錄
  flow-store/DESIGN.md          流程商店定案設計
  plans/AI_SECRET_MASKING.md    （已實作）送 AI 前遮蔽機密值
  ui-automation/
    IMPLEMENTATION_STATUS.md    錄製／v2 的現況與剩下的事
    NexFlow_Android_Agent_Implementation_Plan.md   完整規格
    FLOW_SCHEMA_V2.md · flow-schema-v2.json        畫面步驟契約
    GENERATOR_CONTRACT.md       給外部 AI 的修改指南
    nexflow-flow-generator/SKILL.md                同上的 skill 版
    examples/                   錄製前後範例（有測試）
  screenshots/                  README 用的截圖（中文版在根目錄、en/ 是英文版）
  appicon.png
```

另有幾個**只在本機、不在 repo**（被 `.gitignore` 排除）的 Play 上架素材：
`docs/play-screenshots/`、`docs/play-accessibility/`、`docs/PLAY_BG_LOCATION_DECLARATION.md`、`docs/demo_subtitles*.srt`。
它們不會出現在別人的 clone 裡，文件不要連結它們。

## 什麼時候要改哪份

| 做了這件事 | 要改 |
|------------|------|
| 新增／移除觸發器或動作、改 package 結構 | `ARCHITECTURE.md`（只有結構真的變了才要）、`CHANGELOG.md` |
| 改 `.flow` 格式 | `FLOW_SCHEMA.md`（畫面步驟另改 `FLOW_SCHEMA_V2.md`）、重產 catalog 與 JSON Schema |
| 合併了一個大 PR／做完 STATUS 裡的一項 | `IMPLEMENTATION_STATUS.md`：把它從「剩下的事」移到「已完成」，更新頂部的 master 基準 |
| 做出使用者看得到的功能 | `CHANGELOG.md` 的 `[未發布]`；發版時再寫 `play-release-notes.md` |
| 新增會送資料出去或讀個資的功能 | `PRIVACY`／`TERMS` 的附錄（中英兩份）；Play 的 Data safety 由使用者在 Console 處理 |
| 踩到一個 API 陷阱 | `CLAUDE.md` 的「已知的 API 陷阱」表，寫症狀與正確做法 |
