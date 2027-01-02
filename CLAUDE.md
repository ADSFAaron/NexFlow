# NexFlow — Claude Code 操作手冊

> **先讀這兩份再動手**：[`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md)（程式碼地圖：東西在哪、改某件事要動哪些檔）與 [`docs/README.md`](docs/README.md)（每份文件的性質、什麼時候要更新哪份）。
> 這份手冊管「規則與已知陷阱」，不重複那兩份的結構說明。

## 專案概述

NexFlow 是一個 Android 自動化 App（類似 MacroDroid / Tasker）。

- **語言**: Kotlin 2.x + Jetpack Compose (Material 3)
- **DI**: Hilt 2.x
- **資料庫**: Room 2.8.x
- **最低 SDK**: 30 / 目標 SDK: 37

### Module 結構

```
app/                        # 主 App module（UI、executor、trigger、service）
smoke/                      # release 冒煙測試（com.android.test），從外面操作 R8 打包後的 App
core/automation/            # 核心模型、interpreter、repository 介面
core/flow-schema/           # JSON schema（匯入/匯出格式）
core/macrodroid-compat/     # MacroDroid .mdr 格式解析
core/flow-store-tools/      # 流程商店 CLI（validate／dry-run／build-index／from-export），純 JVM，商店 repo 的 CI 用
```

---

## 最重要的開發規則

### 1. 先查官方文件，不要自己從頭寫

遇到任何 Jetpack Compose / Android API 用法問題：

1. **先查官方文件** — developer.android.com / d.android.com
2. **用 WebFetch 抓官方 sample code**
3. **照 sample 改**，不要憑印象自己發明實作

常見需要查文件的 API：
- `SwipeToDismissBox` → 用 `dismissState.dismissDirection`，不要用 `requireOffset()`
- `LazyColumn` reorder → sh.calvin.reorderable 的 `ReorderableItem` scope
- Material 3 Expressive API → 全部都是 `@ExperimentalMaterial3ExpressiveApi`，alpha 版 breaking change 很多
- `AnchoredDraggableState` → offset 在 layout phase 才初始化，composition phase 不能讀

### 2. 已知的 API 陷阱

| API | 問題 | 正確做法 |
|-----|------|----------|
| `SwipeToDismissBoxState.requireOffset()` | composition 時 offset=NaN，直接 crash | 用 `dismissState.dismissDirection` |
| `SwipeToDismissBoxState.targetValue` 做背景 | 預設 threshold 50%，要滑很遠才顯示 | `positionalThreshold = { it * 0.15f }` + `dismissDirection` |
| `HorizontalFloatingToolbar(expanded=...)` | M3 Expressive alpha，`expanded` 改變時收合會蓋掉子 view | 改用 `Column` + `FloatingActionButton` |
| M3 `MenuAnchorType` / `ExposedDropdownMenu` | 1.5.0-alpha26 把 `MenuAnchorType` 改名為 `ExposedDropdownMenuAnchorType`；`ExposedDropdownMenu` 從 scope member 變成 top-level extension，舊 member 是 HIDDEN 級 deprecated，症狀是「`MenuAnchorType` 找不到」連帶讓整個 `ExposedDropdownMenuBox` lambda 推導失敗，錯誤訊息會指向無關的行 | 改用新名字，並**明確 import** `androidx.compose.material3.ExposedDropdownMenu` |
| 直接用 `DropdownMenu` / `ExposedDropdownMenu` + 舊版 `DropdownMenuItem(text, onClick)` | 畫出來的是 Material 3 baseline 選單（一塊方形面板、整排同形狀的列），不是 Expressive：Expressive 選單的列依位置決定圓角、目前選中的列用 selected 形狀與勾號，這需要每一列的 index 與總數，自由堆疊的 `DropdownMenuItem` 拿不到 | 一律走 `ui/common/ExpressiveMenu.kt`（設計理由與沒涵蓋的部分見 `docs/ARCHITECTURE.md` 的「選單」）：浮動選單用 `NexMenu`、`ExposedDropdownMenuBox` 裡的用 `NexExposedMenu`，把列組成 `List<NexMenuItem>`（有條件的列用 `buildList { if (…) add(…) }`，圓角仍會正確）。pick-one 選單設 `selected`，動作列留 `null` |
| `sh.calvin.reorderable` v3.x `draggableHandle` | v3 改成 `ReorderableItemScope` member，不能 top-level import | 在 `ReorderableItem { }` lambda 內直接用，不 import |
| `Regex("""\{\{([^}]+)}}""")` | 某些 Android regex engine 對 `))}}` 報 syntax error | 改為 `\}\}` 明確 escape |
| `AccessibilityService.dispatchGesture()` | 沒在 accessibility-service XML 宣告 `android:canPerformGestures="true"` 就只會回 `false`，不丟例外、不寫 log，模擬點擊／滑動整個靜默失效 | `nexflow_accessibility_config.xml` 一定要有 `android:canPerformGestures="true"` |
| `GestureDescription.StrokeDescription` | 座標超出螢幕範圍會丟 `IllegalArgumentException`；座標來自使用者手打的設定，在 service 的 coroutine 裡丟出去會拖垮整個無障礙服務 | 建 `StrokeDescription` 要包 `runCatching`，失敗就回報 action 失敗。單點 `moveTo`（不 `lineTo`）是合法的「不移動的觸碰」，可直接當點擊用 |
| `NfcAdapter.enableReaderMode()` | **獨占且全裝置生效**：開著的時候所有感應都只進自己的 callback，別的 App 一律看不到標籤；`FLAG_READER_SKIP_NDEF_CHECK` 更直接關掉 NDEF 分派（javadoc 原話「NDEF-based tag dispatch will not be functional」）。在 `onResume` 無條件開啟＝只要 App 開著就吃掉使用者的網址標籤與交通卡 | 只在真的要用時開（有啟用中的 NFC 流程、或正在掃描設定），且只能有一個持有者。設定頁想掃卡就向那個持有者提出請求，不要自己 `enableReaderMode`——第二個持有者關閉時會把第一個的也關掉 |
| manifest `android.nfc.action.TAG_DISCOVERED` | 分派順序是 NDEF → TECH → TAG，TAG 是最後手段。若機器上只有你註冊，就成了所有其他 App 不處理的標籤（門禁卡、交通卡）的萬用接收者。API 37 已標 `@Deprecated` | 背景 NFC 用 `TECH_DISCOVERED` + 明確 tech-list，並把 filter 放在預設 `enabled="false"` 的 `<activity-alias>` 上，用 `setComponentEnabledSetting` 只在真的有 NFC 流程時打開——被停用的元件不參與 intent 解析。見 `NfcBackgroundDispatch` |
| NFC `tech-list` 匹配語意 | **反直覺**：官方定義是「tech-list 是標籤所報技術的 subset 才算匹配」，所以**列愈少技術匹配愈廣**。同一個 `<tech-list>` 內是 AND，多個 `<tech-list>` 之間是 OR。很多人以為列一個就是「只收這種」，其實是「所有帶這種的都收」 | 想收窄就多列幾個技術；想分開涵蓋就開多個 `<tech-list>` |
| `android.nfc.tech.Mifare*` 放進 tech-list | `MifareClassic`／`MifareUltralight` 的實作在 Android 上是**選配**的（javadoc：「If it is not implemented, then MifareClassic will never be enumerated in `getTechList`」），非 NXP 晶片的手機上永遠不會出現 → tech-list 安靜地永不匹配，不報錯也沒 log | tech-list 只用 `Ndef`／`NdefFormatable`／`NfcA`~`NfcV`。`Ndef` 是唯一「所有支援 NFC 的裝置都必須正確列舉」的，跨機一致 |
| `SCHEDULE_EXACT_ALARM` | targetSdk 33+ 的 App **全新安裝時預設拒絕**（備份還原到新機也是拒絕），但從舊版升級的裝置會保留已授予的 → 同一版有人正常有人遲到。沒授權時退回不精確鬧鐘，官方保證只有「一小時內」，排 9:00 的流程 9:10 才跑 | 宣告不等於拿到：一定要 `canScheduleExactAlarms()` 檢查 + 用 `ACTION_REQUEST_SCHEDULE_EXACT_ALARM` 引導。並且要收 `ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` 重排——鬧鐘的精度是排定當下決定的，授權後既有鬧鐘不會自己升級 |
| 流程 config 的威脅模型 | 流程可以用 `.flow` 檔分享，**作者不一定是執行的人**。而 `FlowInterpreter.interpolateAction` 會內插**所有** config 值，`{{trigger.body}}`、`{{trigger.text}}` 是傳簡訊、發通知的陌生人決定的 | 新增「完整描述要啟動什麼」的 key（intent URI 這類，能指定確切畫面、ACTION_CALL、extras）時，加進 `ActionPolicy.LITERAL_ONLY_KEYS`：只能是選擇器選出的固定值，不能含任何 `{{變數}}`。只開 App 首頁的 `package_name` 不在此列 |
| `Intent.parseUri()` + `startActivity` / `PendingIntent` | NexFlow 用自己的身分啟動 → 可以開到自己**非 exported** 的 activity；`FLAG_GRANT_*_URI_PERMISSION` 會把我們 FileProvider 的存取權交出去；selector 會取代外層 intent 被解析 | 一律走 `SafeIntents.parse()`。別人 App 的非 exported activity 系統本來就會擋，缺口只在自己的 |
| 寫檔路徑來自流程 | 擋 `..` 不夠：絕對路徑就能寫進 `dataDir`（`shared_prefs/nexflow_ai.xml` 存著 AI key 與 endpoint），影響在流程刪除後仍存在 | `WriteFileActionExecutor.isAppPrivate()` 用 canonicalPath 比對 `dataDir` 與 device-protected `dataDir` |
| `Regex(使用者的 pattern)` 比對外部文字 | java.util.regex 會回溯，`(a+)+$` 加一則特製通知就能卡住觸發器串流 | 用 `TextMatcher.matches`：pattern 長度上限、比對有字元讀取預算，用完就當不符合 |
| SMS／撥號／HTTP 的次數 | REPEAT 上限 10 000，疊在 SEND_SMS 上就是帳單 | `SlidingWindowRateLimiter`（每流程每分鐘：SMS 5、撥號 5、HTTP 60），超過就略過那一步、不中止流程；`LAUNCH_SHORTCUT` 的 ACTION_CALL 也算撥號 |
| 會執行流程的 `exported` 元件 | `exported` 就代表任何 App 都能送 intent 進來，intent 裡的 `flow_id`、NFC tag 都不能當作來源證明；手動執行也不看 `enabled` | 每一個這種元件都要擇一：驗 `ShortcutApproval` 的 proof（NexFlow 自己發的捷徑），或掛只有系統拿得到的 `android:permission`（NFC：`DISPATCH_NFC_MESSAGE`），或收到後什麼都不做、等使用者在我們的畫面上點了流程才執行（分享：`ShareReceiveActivity`，面板的視窗要設 `filterTouchesWhenObscured`，對外只開預設停用的 alias）。不分 schema 版本。改捷徑的 intent 格式時，`ShortcutSyncManager.refreshPublishedShortcuts()` 要能把舊的改寫掉 |
| Room `@Insert(onConflict = REPLACE)` 用在有子表的 entity | SQLite 的 REPLACE 是**先刪再插**，刪除會觸發子表的 `ON DELETE CASCADE`：`flows` 用它的時候，每存一次流程，該流程的執行紀錄就全被清空 | 父表一律用 `@Upsert`（撞主鍵改走 UPDATE）。只有沒有子表、或主鍵每次都是新 UUID 的表才可用 REPLACE |
| `registerReceiver` 註冊 sticky broadcast（Wi-Fi 狀態、`ACTION_HEADSET_PLUG`、`ACTION_BATTERY_CHANGED`） | 註冊當下系統會把目前的值「as if it had just been broadcast」送進 `onReceive`。引擎每次啟動都會重新註冊，所以不處理就會把「目前狀態」當成新事件觸發 | `isInitialStickyBroadcast` 為 true 時只記錄狀態、不觸發；Wi-Fi 還要比對前一次狀態，一次斷線會連發好幾個中間狀態 |
| `GeofencingRequest` 的 initial trigger | 預設是 `INITIAL_TRIGGER_ENTER \| INITIAL_TRIGGER_DWELL`：註冊時人在圍欄內就立刻報 ENTER，每次重新註冊都會再報一次 | `setInitialTrigger(0)`：只報真正的進出 |
| 外部文字送進 `BigDecimal` | `"1e999999999"` 能被解析，`toPlainString()` 直接 OOM（Error，`catch (Exception)` 接不到），加法也會跑上好幾秒 | 只接受純十進位、限制長度；算式的結構只取作者寫的模板，變數值永遠不當算式解析（`ExpressionEvaluator.arithmeticOrNull`） |
| App 更新（`adb install -r`、Play 自動更新） | 更新會結束程序，前景服務跟著消失；如果只有 `BOOT_COMPLETED` 會把引擎叫回來，每次更新後所有靠引擎監聽的觸發器都靜默失效，直到使用者自己打開 App | `BootReceiver` 同時收 `ACTION_MY_PACKAGE_REPLACED`（官方列為可從背景啟動前景服務的例外）。它送給更新後的新版本，所以從舊版更新上來的那一次就有效。Glance 也有自己的同名 receiver，測試要用「包含」不要用「等於」 |
| `NavHost` 的 `composable(...)` 離場動畫 | 返回時舊頁面在動畫結束前都還疊在最上面；淡出比滑出先結束，所以有一段時間**看不見卻仍會吃掉點擊**。從流程頁返回後馬上點列表的「＋」，點到的是流程頁的分享按鈕 | 加頁面一律用 `ui/navigation/Page.kt` 的 `page(...)`，不要直接用 `composable(...)`：離開中的頁面照樣播動畫，但點擊會交給底下的頁面 |
| `ExtendedFloatingActionButton` 的 `text` | 元件會把 `text` 從無障礙樹拿掉，圖示的 `contentDescription` 是 `null` 時，TalkBack 只唸得出「按鈕」 | 這個元件的圖示要寫 `contentDescription`，內容跟 `text` 相同 |
| `Service.stopSelf()` | 不帶參數就是**無條件**停止，`onDestroy` 會取消 scope 裡所有還在跑的工作。「跑完就走」寫成每個請求結束都 `stopSelf()`，第二個請求一結束就把第一個殺掉 | 計數正在跑的請求，歸零時才用 `stopSelfResult(最新的 startId)`（見 `StopWhenIdle`） |

### 3. 測試

測試分五層，全部由 `.github/workflows/ci.yml` 在 PR 上把關。**寫新測試前先問：最低能在哪一層驗？** 越低層跑越快、回饋越早。

| 層 | 位置 | 任務 | 何時用 |
|----|------|------|--------|
| JVM 單元 | `*/src/test`（純 Kotlin） | `:app:testGithubDebugUnitTest` 等 | 沒有 Android 相依的邏輯 |
| Robolectric | `app/src/test`（`@RunWith(AndroidJUnit4::class)`） | 同上 | 要 Android runtime／字串資源／Compose，但不要實機 |
| 截圖 | `app/src/screenshotTest` | `testGithubDebugScreenshotTestDefaultTestSuite` | 版面、翻譯長度、深淺色 |
| Instrumented | `app/src/androidTest` | `api36GithubDebugAndroidTest` | 只有真 Android 才有的東西（Hilt 全圖、Room migration） |
| Release 冒煙 | `smoke/` | `tools/run-smoke.sh` | 只有 R8 打包後才會壞的東西；一條主要流程，不放細節 |

#### JVM 單元 + Robolectric

- `./gradlew :app:testGithubDebugUnitTest --quiet --console=plain --warning-mode=none`（`:app` 有 flavor，`testDebugUnitTest` 會因名稱歧義失敗）
- **CI 只把 github flavor 的測試完整跑一遍**；play 只跑「結果會隨 flavor 改變」的測試（`ci.yml` 的 `--tests` 清單：`ImportViewModelTest`、`AiCatalogTest`、`HostileConfigTest`），其餘測試的參數與 flavor 無關、結果相同，不跑第二遍。**新增依 `BuildConfig.FLAVOR`／`FlavorFeatures` 分支的測試，要加進那份清單**；play 的編譯是否過由這一步一併把關
- 新增 JVM 測試模組時，`testRuntimeOnly(libs.junit5.platform.launcher)` 不能漏，否則 Gradle 9 會報 `Failed to load JUnit Platform`
- **Robolectric 與 Compose 測試是 JUnit 4，整個專案卻是 `useJUnitPlatform()`**：靠 `testRuntimeOnly(libs.junit5.vintage.engine)` 才跑得起來，漏了會「測試不見了但 build 成功」
- `app/src/test/resources/robolectric.properties` 釘了 `sdk=37`（跟 targetSdk 一致；Robolectric 4.16 只到 API 36，所以以前釘 36，4.18 起能跑 37）與 `application=android.app.Application`（避免每個測試都去啟動 `@HiltAndroidApp` 的 `NexFlowApplication`）。要注入的 Robolectric 測試自己標 `@Config(application = HiltTestApplication::class)`

#### 流程 catalog（`docs/flow-catalog.json`）

- 從各觸發器／條件／動作編輯器的欄位產生的 golden 檔，流程商店的 CLI 靠它驗證投稿。**改了任何 `ConfigField`（新增、改名、改選項或範圍）都要重產**，否則 `FlowCatalogTest` 會失敗：

  ```bash
  ./gradlew :app:testGithubDebugUnitTest --tests '*FlowCatalogTest' -PupdateCatalog
  ```

- 新的 key 也要在 `core/flow-schema` 的 `FieldPolicy` 歸類（PERSONAL／SINKS／NEUTRAL），沒歸類 `FieldPolicyTest` 會失敗
- `since` 由產生器自動填（新條目 = 目前的 versionName），**不要手改**；play 版隱藏哪些類型看 `FlavorGates`

#### 截圖測試（Compose Preview Screenshot Testing）

- 每個預覽 2 種組合，定義在 `app/src/screenshotTest/.../LocaleThemePreviews.kt`：`ja · light`（日文是最長的翻譯，抓截字／換行；zh-TW／zh-CN 比英文短，不會在日文沒事的地方溢出）與 `en · dark`（預設語系 + 深色對比）。某個語系少翻一個字串是 `LogMessagesTest` 的事，不是截圖的
- 參考圖在 `app/src/screenshotTestDefaultGithubDebug/reference/`，**要進 repo**。UI 改動是有意的就重跑 `./gradlew :app:updateGithubDebugScreenshotTestDefaultTestSuite` 並一起 commit
- 只維護 github flavor 的參考圖；被截圖的 composable 都與 flavor 無關，所以 `targetVariants` 只列 `githubDebug`，play 沒有對應的任務
- 預覽用 `NexFlowTheme(dynamicColor = false)`——動態色會讓不同機器算出不同顏色，圖就永遠對不起來
- **CI 是 Linux、參考圖是 Mac 產的**：layoutlib 兩邊算半透明與漸層的取整差 1/255，會讓 AI 聊天那幾張在 CI 上「差 0.5% 像素」。引擎的 `threshold` 只算「多少像素不同」，分不出這種雜訊與真的改字（改一行字也才 0.64%），所以**不要設 threshold**。CI 在精確比對失敗時改跑 `tools/ScreenshotTolerance.java`：每個通道差 ≤1 才放行，缺圖、尺寸不符、超過 1 都算失敗，**兩邊任一個目錄沒有圖也算失敗**（算圖路徑 `app/build/intermediates/test_suite_results/…/rendered` 官方沒有寫，升 AGP 可能會變）。本機照舊精確比對
- **`AlertDialog` 截不到**：layoutlib 下 dialog 是獨立 window，畫面會是空的。對話框要驗就用 Robolectric 斷言，別用截圖

#### Instrumented（實體／模擬器）

- 一般跑法：`./gradlew :app:connectedGithubDebugAndroidTest`（`connectedDebugAndroidTest` 這個任務不存在，flavor 使然）
- CI 與無實機時用 Gradle Managed Device，模擬器由 Gradle 自己下載開機：

  ```bash
  ./gradlew :app:api36GithubDebugAndroidTest        # 目前用的是 API 36 的 aosp-atd
  ```

  `sdkmanager --list` 已出現 `system-images;android-37.0;aosp_atd`，**還沒驗證能不能換過去**——要換就改 `app/build.gradle.kts` 的 managed device 與 `ci.yml`，並確認 `TimeTriggerEndToEndTest` 仍過。

  只留這一台：唯一對 API 版本敏感的 `TimeTriggerEndToEndTest`（精確鬧鐘預設拒絕、前景服務型別、背景啟動被拒）需要它；其餘測試（Hilt 全圖、Room migration）在任一版結果相同。`PhoneNodeTapTest` 要實機加 `-PphysicalUiTest`，CI 上一律 skip

- **執行前必須關閉系統動畫**（用實機時），否則 Compose 文字輸入測試會因 Espresso 等不到 idle 而逾時：

  ```bash
  adb shell settings put global window_animation_scale 0
  adb shell settings put global transition_animation_scale 0
  adb shell settings put global animator_duration_scale 0
  ```

- instrumented 測試用 `com.nexflow.HiltTestRunner`（HiltTestApplication），新的 Hilt 測試直接標 `@HiltAndroidTest` 即可
- **Room migration 有自動測試了**（`NexFlowDatabaseMigrationTest`），改 schema 一定要跟著跑。`DatabaseModule` 沒有 `fallbackToDestructiveMigration`，migration 失敗等於既有使用者一開 App 就 crash

#### Release 冒煙測試（`:smoke`）

其他測試跑的都是沒經過 R8 的程式碼，instrumented 測試還換掉了 `NexFlowApplication`；只有這一層會啟動使用者真正拿到的東西。

```bash
./gradlew :app:assembleGithubReleaseSmoke :smoke:assembleGithubReleaseSmoke
ANDROID_SERIAL=<裝置> tools/run-smoke.sh \
  app/build/outputs/apk/github/releaseSmoke/app-github-releaseSmoke.apk \
  smoke/build/outputs/apk/github/releaseSmoke/smoke-github-releaseSmoke.apk
```

- 流程：清空資料 → 走完導覽頁 → 建立流程 → 執行 → 紀錄顯示成功 → 強制停止後重開，流程還在；過程中不得有 crash 或 ANR
- `releaseSmoke` 與 `release` 只差簽章、`.smoke` 後綴、App 名稱。**不要再加別的差異**，否則測到的就不是要發佈的東西；冒煙測試失敗時補 keep 規則，不要放寬整份 proguard
- `:smoke` 是 self-instrumenting：跑在自己的程序，不需要跟 App 同簽章，所以同一個測試 APK 也能測正式簽章的 release。`release.yml` 就是這樣：打包 → 冒煙測試同一個 APK → 發佈，沒過就不會有 tag
- 找畫面文字用 `:smoke` 自己的 `R.string`（建置時從 app 的 `strings.xml` 複製），不要寫死文字、不要 `getIdentifier`。Android 13 以上會把測試套件設成 en-US；更舊的版本沒有 `cmd locale`，直接用手機的語言
- 不指定類別時跑 `ReleaseSmokeTest` 與 `NavigationSmokeTest`（CI 與發佈也是這兩個）。要測「動畫還沒結束時」的行為，照後者的做法：先記下座標，在 `inSlowMotion` 裡直接點座標。**裡面不能用 `find`／`tap`**：UI Automator 找元件前會先等畫面靜止，等到的時候動畫早就結束，產品壞了測試也會過（實際發生過）
- 連 UI Automator 一律走 `connectToDevice()`：預設會在測試期間停掉手機上**所有** App 的無障礙服務，包括正式版 NexFlow 的。`adb shell uiautomator dump` 也一樣，不要在實機上用
- 測試要留的紀錄（例如程序被回收前後的 PID）用 `AppUnderTest.report`，會出現在 `build/smoke/instrument.txt`；狀態碼不能用 0，`check-instrumentation.sh` 會把它算成一個通過的測試
- **備份與還原的完整操作**在 `BackupSmokeTest`，**不在 CI**：它要操作系統的檔案畫面（DocumentsUI），各廠牌與版本不同，目前只在一台 Android 12 實機上驗過。動到備份或發版前手動跑，指令最後加上類別名稱 `com.nexflow.smoke.BackupSmokeTest`。跑的時候手機要解鎖、不要操作
- 檔案畫面只用 resource-id 定位（語言跟著手機走），只開啟與刪除測試自己取的唯一檔名，不要讀出或記錄畫面上其他檔案
- `adb shell am instrument` 失敗時 exit code 仍是 0，成敗以 `tools/check-instrumentation.sh` 解析的結果為準（略過也算失敗）
- `tools/run-monkey.sh`：固定種子的隨機點擊，有 crash／ANR 就失敗，CI 在冒煙測試後跑。**只在模擬器**（腳本會拒絕實機）：它什麼都會按，包括流程的執行鈕
- 新增頁面、底部面板或對話框時，在 `NavigationSmokeTest.everyScreenLeadsBack` 加一筆
- 不靠人想情境的單元測試，新類型會自動涵蓋：`HostileConfigTest`（每個動作類型餵壞設定）、`StepRoundTripTest`（儲存／匯出／備份往返）、`RandomEditTest`（隨機編輯序列）、`RandomBlockStructureTest`（隨機區塊結構）。失敗訊息裡的種子可以重現

#### Lint

- `./gradlew :app:lintGithubDebug`，CI 會擋。只跑 github：它是 play 程式碼的超集合，play 端由出 AAB 時的 `lintVitalPlayRelease` 把關
- `:core:*` 是純 Kotlin JVM 模組、沒套 lint plugin，所以**不會**被 lint 檢查（沒有 `checkDependencies`）
- **沒有 baseline，警告也算錯誤（`warningsAsErrors = true`）**：專案在 2026-11-13 清到零，任何新問題都會擋。確定是刻意的就在那一處加 `@SuppressLint`／`tools:ignore` 並寫明原因，不要關整個檢查、也不要再生一份 baseline
- lint 看不懂抽到別的函式裡的權限檢查（`MissingPermission`），也看不到 `runCatching` 接住的 `SecurityException`；檢查確實存在時在該變數上 `@SuppressLint` 並註明是誰檢查的
- `NewerVersionAvailable` / `GradleDependency` / `AndroidGradlePluginVersion` 已停用：它們要連網、而且會隨上游發版自己變動

#### 實機驗證（手動）

實機是使用者的私人手機，上面有真實流程：**不要啟用或執行既有流程，不要儲存 AI 對既有流程的修改**。

**自動化測試只能碰隔離套件**，不能對 `com.adsf.nexflow` 安裝、解除安裝、`pm clear`、`force-stop` 或操作：

| 套件 | 來源 |
|------|------|
| `com.adsf.nexflow.smoke` | `tools/run-smoke.sh` |
| `com.adsf.nexflow.uitest` | `:app` 的 connected 測試，**一定要加 `-PphysicalUiTest`** |

- 沒加 `-PphysicalUiTest` 會用正式版的套件名稱：手機上若是同一把 debug 金鑰簽的版本，會直接被蓋掉，跑完還會被解除安裝，資料全毀
- 安裝前先確認 APK 的套件名稱有後綴：`aapt2 dump packagename <apk>`（`run-smoke.sh` 會自己檢查並拒絕）
- 前後各記一次 `adb shell dumpsys package com.adsf.nexflow | grep -E "versionCode|firstInstallTime|lastUpdateTime"`，必須完全相同
- 用 `ANDROID_SERIAL` 指定裝置；改過的系統設定要還原；截圖與 logcat 只留在 `build/`

- 先確認前景與螢幕狀態：`adb shell dumpsys activity activities | grep mResumedActivity`、`adb shell dumpsys power | grep mWakefulness`
- **保留資料升級**：`adb install -r`，但 flavor 與簽章必須與裝置上的一致。先確認裝的是什麼：
  （schema 層級的 migration 已由 `NexFlowDatabaseMigrationTest` 自動驗證，這裡只剩「真實資料 + 真實安裝」這一層）

  ```bash
  adb shell dumpsys package com.adsf.nexflow | grep -E "versionName|pkgFlags"   # pkgFlags 有 DEBUGGABLE 即 debug 版
  adb shell dumpsys package com.adsf.nexflow | grep RECEIVE_SMS                  # 有 = github flavor
  ```

  debug 與 release 簽章不同，**互蓋會失敗，只能先解除安裝 → 使用者資料全毀**。
- **Room 是 WAL 模式**：`run-as cat databases/nexflow.db` 只拿得到已 checkpoint 的內容，剛寫入的資料會「查不到」而讓人誤判成沒寫進去。必須連 `nexflow.db-wal` 一起拉。裝置上沒有 `sqlite3`，要拉回電腦查。
- `adb shell input text` 在注音 IME 下會被當成組字輸入（英數也一樣），文字進不了欄位。要嘛點候選字提交，要嘛換測試路徑。
- 截圖用 `adb exec-out screencap -p`；`screenrecord` 遇到螢幕休眠會直接中斷。

#### Doze / App Standby 檢查表（手動，發版前）

自動化測試完全涵蓋不到這一塊：**沒有任何一層測試會在省電狀態下執行**。而 NexFlow 的整個賣點就是「手機沒在用的時候幫你做事」，所以這是唯一能證明產品核心沒壞的驗證。Core App Quality 的 `T-Power_Management` 也是必測項。

四個會被省電機制掐住的路徑：

| 機制 | 程式碼 | Doze 下的風險 |
|------|--------|---------------|
| TIME 觸發器 | `TimeTriggerScheduler`（`setExactAndAllowWhileIdle`） | 沒有 `SCHEDULE_EXACT_ALARM` 時會退回 `setAndAllowWhileIdle`，只能在維護視窗觸發 → 定時流程晚幾分鐘到幾小時 |
| 執行引擎 | `FlowExecutionService`（FGS，`specialUse`） | 前景服務不受 Doze 限制，但**啟動它的東西**受 |
| 地理圍欄 | `GeofenceTriggerHandler` | Doze 下位置更新被批次化，進出圍欄的通知會延遲 |
| 日誌清理 | `LogPrunerWorker`（WorkManager） | 只能在維護視窗跑，這是可接受的 |

```bash
PKG=com.adsf.nexflow

# ---- Doze ----
adb shell dumpsys battery unplug          # 先讓系統以為拔了電，否則 force-idle 進不去
adb shell dumpsys deviceidle force-idle   # 立刻進 Doze，不必等真的靜置
#   → 在此驗：預定時間到時 TIME 流程有沒有跑、通知有沒有出來
adb shell dumpsys deviceidle unforce
adb shell dumpsys battery reset           # 一定要 reset，忘了會讓手機一直以為沒插電

# ---- App Standby（單一 App 被冷落）----
adb shell dumpsys battery unplug
adb shell am set-inactive $PKG true
adb shell am get-inactive $PKG            # 確認真的進去了
adb shell am set-inactive $PKG false
adb shell dumpsys battery reset

# ---- Standby bucket（比 set-inactive 更接近長期不用的真實情況）----
adb shell am get-standby-bucket $PKG
adb shell am set-standby-bucket $PKG restricted   # 最嚴：鬧鐘一天一次
#   → restricted 下 TIME 觸發器基本上會失效，這是預期行為；要確認的是「安靜失敗」有沒有留下 log
adb shell am set-standby-bucket $PKG active
```

- 驗完**務必** `dumpsys battery reset`，否則使用者的手機會一直處在「沒插電」狀態，耗電行為全走樣
- 診斷用 Battery Historian 或 Android Studio 的 Power Profiler；`adb shell dumpsys deviceidle` 可以看目前處在哪個 idle 階段

### 4. Git 規則

- **`**/build/` 不進 repo** — .gitignore 已設定
- `*.dex`, `*.bin`, `*.class`, `*.jar`, `*.apk`, `*.aab`, `*.jks` 都不進 repo
- Commit 前先 `git ls-files | grep "/build/"` 確認是否乾淨
- **預設分支是 `master`，不是 `main`** —— App 內連向 GitHub 的網址要寫 `blob/master/`。曾經因為寫成 `main`，導致「關於」頁的隱私權政策與服務條款連結雙雙 404

### 5. 發布到 Google Play

- **簽章設定在 `app/keystore.properties`（不是 repo 根目錄）**，金鑰為 `app/upload-keystore.jks`，兩者都在 .gitignore。看不到就以為「這台機器不能出正式版」是錯的，先確認路徑
- 簽過章的 release 是 **V2 scheme**，`META-INF/` 底下不會有 `.RSA`／`.SF`。要判斷有沒有簽必須用：

  ```bash
  $ANDROID_HOME/build-tools/*/apksigner verify --print-certs <apk>
  ```

- 上架產物：`./gradlew :app:bundlePlayRelease`（AAB）。`assemblePlayRelease` 出的是 APK，Play 不收
- **沒有** gradle-play-publisher / fastlane，上傳是 Play Console 的人工步驟，不要嘗試自動化
- Play Console 端的聲明（無障礙使用聲明、背景定位示範影片與表單、Data safety、隱私權政策 URL）**在 1.1.0 首次上架時就已完成並過審**，不是待辦事項。隱私權政策用公開 repo 的 GitHub blob URL 即可，Play 接受
- AI 助手自 **1.1.0** 起就會把資料送到 Google（Gemini），「對外傳輸」不是後來才新增的。現在使用者還可以改送到 OpenAI、Anthropic、OpenRouter 或自訂端點（各服務的接收方與資料規則寫在 `PRIVACY.md` A.1）；傳輸內容的範圍沒變，所以是「多了接收方」，不是「多送了資料」。只有在**傳輸內容的範圍**改變時（例如 1.3.0 開始把既有流程的完整設定值送出）才需要重新評估 Data safety 表單，而那是使用者才看得到的東西

---

## 進行中的大型功能

- **Flow Store**（GitHub 上的流程商店）：定案設計、各 Phase 範圍、測試策略與進度都在
  [`docs/flow-store/DESIGN.md`](docs/flow-store/DESIGN.md)。動手前先讀；實作和文件不一致時，先改文件並寫明原因

---

## 架構重點

### Trigger 系統

```
TriggerHandler (interface)
  ├── fun supportedType: TriggerType
  └── fun observe(trigger, context): Flow<TriggerEvent>

// Android 元件橋接：用 singleton object + MutableSharedFlow
AppLaunchEventSource     ← NexFlowAccessibilityService → AppLaunchTriggerHandler
NotificationEventSource  ← NexFlowNotificationListenerService → NotificationTriggerHandler
SmsEventSource           ← SmsReceiver (BroadcastReceiver) → SmsReceivedTriggerHandler
PhoneCallEventSource     ← PhoneStateReceiver → IncomingCallTriggerHandler
NfcEventSource           ← NfcTagDispatcher ← MainActivity 的 reader mode（App 開著）／NDEF 分派（App 關著，見 NfcBackgroundDispatch）→ NfcTagTriggerHandler
GeofenceEventSource      ← GeofenceTransitionReceiver → GeofenceTriggerHandler
```

新增 TriggerHandler 後必須在 `ExecutionModule.kt` 加 `@Binds @IntoSet`。

### Action 系統

```
ActionExecutor (interface)
  ├── val supportedType: ActionType
  └── suspend fun execute(action, variables): ActionResult

// Scoped Storage (Android 10+)
// 路徑以 /storage/emulated/0/ 或 /sdcard/ 開頭 → 用 MediaStore
// 其他 → 直接 File.writeText()
```

新增 ActionExecutor 後必須在 `ExecutionModule.kt` 加 `@Binds @IntoSet`。

**失敗與略過的原因一律用 `LogText.of("代碼", 參數…)`，不要寫英文句子**：紀錄存代碼，`ui/logs/LogMessages` 在顯示時依 App 語言組字。新代碼要在四個 `strings.xml` 加 `logmsg_<代碼>` 並登記到 `LogMessages.SPECS`——`LogMessagesTest` 會掃原始碼，漏了就失敗。包住例外用 `failureFrom(代碼, e)`（已經是代碼的訊息會原樣傳出，不會被包第二層）；要補前置資訊（例如 URL）用 `LogText.prefixed`，不要把一則訊息當成另一則的參數。

### 匯入與檔案格式

- **分享流程的檔案只有一種：`.flow`（JSON）**；整包備份另有 `.nexbackup`（`BackupCodec`／`BackupService`，還原的流程一律停用，沒密碼時不得含機密值）。`.flow` 的匯入入口只有檔案選擇器與外部開啟／分享，MacroDroid `.mdr` 另走轉換器。`.flowpack`、`.nexdemo`、圖片素材與圖片比對（IMAGE locator）已全數移除；選到 zip 會回「不支援」。`.nexdiag.zip` 只匯出（給外部 AI 診斷），App 不匯入。
- **只有 schema 2**（`FlowSerializer.decode` 拒絕其他版本）。讀 1.x 的程式只有 `LegacyFlowUpgrade`／`LegacyFlowMigration`（升級路徑），不要在別處加相容分支。
- 兩個 flavor 都收 v2；`supportsUiSteps`（github 版為真）只管錄製、定位編輯器與匯入時擋畫面步驟——不要另外加旗標或建構子參數。
- **不要用版本號決定執行方式**：需不需要排隊、逾時、暫停看 `hasGuardedUiSteps`。
- 舊匯出檔的 `"assets": []` 與 Room 裡舊列的 `assets` 仍要讀得進來（匯入端剝掉、DB 端 `ignoreUnknownKeys`），非空的 `assets` 一律拒絕。
- 依 flavor 結果不同的測試要自己分支（`BuildConfig.FLAVOR`），並列進 ci.yml 的 play `--tests` 清單。

### 更新檢查（`app/.../update/`）

```
UpdateChecker (interface)  ← UI（Flows 橫幅、關於頁）只依賴它
  ├── ReleaseUpdateChecker       main 內的邏輯；GitHub 版用，fetch 由 src/github 的 GithubReleaseSource 注入
  └── StoreQueryUpdateChecker    main 內的邏輯；Play 版用，query 由 src/play 的 PlayStoreQuery 注入
```

- 兩個 flavor 各有 `di/UpdateModule.kt` 提供 `UpdateChecker`；**Play 版不能出現 GitHub 的網址或字串**（Play 政策：只能經 Play 更新）。GitHub 網址只放 `src/github`，Play 的函式庫只用 `playImplementation`
- 邏輯放 `main`、平台細節放 flavor 目錄，是為了讓邏輯能在 `src/test` 測，不必進 `testGithub`
- 自動檢查只在 `MainActivity` STARTED 時跑、每 24 小時一次、失敗靜默（同 `StoreRevocationChecker`）：App 不做沒人看得到的連線
- GitHub 回應是**不可信輸入**：只取 `tag_name`，必須過 `VersionCompare`；要開的頁面由我們用驗證過的版本號自己組，不用回應裡的 `html_url`
- App 不下載、不安裝 APK，所以不要加 `REQUEST_INSTALL_PACKAGES`
- 安裝者是 Obtainium（`InstallSource`）時，自動檢查不發請求、不顯示橫幅
- 一個 Release 只能有一個 APK，否則 Obtainium 無法靜默更新（見 `release.yml` 的註解）

### 特殊權限需求

| 功能 | 需要使用者手動開啟 |
|------|--------------------|
| APP_LAUNCH trigger | 無障礙服務 (Accessibility Service) |
| Notification trigger | 通知存取權限 (Notification Listener) |
| Geofence | ACCESS_FINE_LOCATION + ACCESS_BACKGROUND_LOCATION |
| NFC | App 開著時由 `MainActivity` 的 reader mode（唯一持有者，只在有 NFC 流程或設定頁掃描時才開，見 `NfcReaderMode`）；App 關著時只認 NDEF 標籤（`NfcBackgroundDispatch`，有 NFC 流程才啟用） |
| WRITE_SETTINGS | 需引導使用者到系統設定頁 |

---

## 常用 Compose 模式

### StateFlow → UI

```kotlin
val isRunning by vm.isRunning.collectAsState()
```

### 新增 Flow 後立即導航

```kotlin
// ViewModel
private val _navigateToFlow = MutableSharedFlow<String>(extraBufferCapacity = 1)
val navigateToFlow: SharedFlow<String> = _navigateToFlow.asSharedFlow()

// Screen
LaunchedEffect(vm) {
    vm.navigateToFlow.collect { flowId -> onFlowClick(flowId) }
}
```

### SwipeToDismissBox（照官方文件）

```kotlin
val dismissState = rememberSwipeToDismissBoxState(
    positionalThreshold = { it * 0.15f },   // 15% 就觸發，預設 50%
    confirmValueChange = { ... }
)

SwipeToDismissBox(
    state = dismissState,
    backgroundContent = {
        when (dismissState.dismissDirection) {        // ← 用 dismissDirection，不要用 requireOffset()
            SwipeToDismissBoxValue.StartToEnd -> { /* 左滑背景 */ }
            SwipeToDismissBoxValue.EndToStart -> { /* 右滑背景 */ }
            SwipeToDismissBoxValue.Settled -> {}
        }
    }
) { /* 主內容 */ }
```

### isRunning 狀態切換（避免 Compose batching 吃掉 true 狀態）

```kotlin
viewModelScope.launch {
    _isRunning.value = true
    yield()   // 讓 Compose 先 recompose，再繼續執行
    try { flowEngine.runNow(flowId) }
    finally { _isRunning.value = false }
}
```

---

## Gradle 輸出精簡與省 Token 規則

本專案的 `:app` 有 `github`／`play` 兩個 flavor，**裸的 `testDebugUnitTest`／`assembleDebug` 會因名稱歧義失敗**，所以固定指令一律指定 flavor（以 github 為準）：

1. 單元測試：`./gradlew :app:testGithubDebugUnitTest --quiet --console=plain --warning-mode=none`
2. 編譯檢查：`./gradlew :app:assembleGithubDebug --quiet --console=plain --warning-mode=none`
3. 測試失敗時只看終端機輸出的 FAILED 測試名稱與前 15 行 Stack Trace，**禁止**讀取 `app/build/reports/` 下的完整報告。
4. **嚴禁**掃描或讀取 `build/`、`.gradle/` 與 `app/build/generated/` 目錄。
