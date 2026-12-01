# 人工重寫清單 · 遊戲光照與設定

先追一個例子：玩家跨區塊邊界放下火把。伺服器把方塊變更排入佇列，依維度更新光場，穩定後才廣播區段。怪物生成查詢由伺服器直接讀取光場。使用 Minecraft RGB 的玩家則可以先看到本機預測，稍後由伺服器結果校正。這兩條讀取路徑共用光照規則，但只有伺服器能決定遊戲結果。

伺服器事件註冊在 [TotemLumen](../src/main/java/dev/totem/lumen/TotemLumen.java)。用戶端主入口是 [TotemLumenClient](../src/client/java/dev/totem/lumen/TotemLumenClient.java)，封包接收及加入、離開連線的註冊集中在 [ClientLightingNetworking](../src/client/java/dev/totem/lumen/network/ClientLightingNetworking.java)。以下每格是一個可單獨驗收的改動。遇到跨層問題，先保留現有呼叫方式，只替換這格負責的運算或狀態。命令從儲存庫根目錄執行，使用專案的 Java 25 與 Gradle。

## 一、定義一盞燈

- [ ] **色彩與座標編碼。** 從 [PackedRgbLight](../src/main/java/dev/totem/lumen/gameplay/light/PackedRgbLight.java) 開始，把顏色、強度到 16 位元值的轉換寫清楚。另查同目錄的 `PackedServerPos`，保留負座標的來回轉換。驗收用 `gradle test --tests '*PackedRgbLightTest' --tests '*PackedServerPosTest'`。
- [ ] **傳播一步。** 先重寫一個鄰格如何衰減，再處理待傳播節點的入列與取出。兩端共用 [RgbLightAttenuation](../src/main/java/dev/totem/lumen/gameplay/light/RgbLightAttenuation.java) 的方向、距離與遮擋規則。驗收用 `gradle test --tests '*RgbLightAttenuationTest' --tests '*RgbPropagationQueueTest'`。
- [ ] **規則從哪裡來。** 從 [內建資料包](../src/main/resources/resourcepacks) 的 magma block 範例追到 [LightingWorldRulesReloadListener](../src/main/java/dev/totem/lumen/world/LightingWorldRulesReloadListener.java)，再追到 [EffectiveLightingRules](../src/main/java/dev/totem/lumen/world/EffectiveLightingRules.java)。分辨預設值、資料包覆寫、伺服器設定逐欄覆寫，並保留規則來源與版本。驗收用 `gradle test --tests '*LightingWorldRuleTest' --tests '*DefaultLightingDataPackTest' --tests '*DoubleLightTestPackTest' --tests '*DefaultEmissionColorsTest' --tests '*BlockTextureColorTest'`。
- [ ] **伺服器設定。** [ServerLightingConfigStore](../src/main/java/dev/totem/lumen/config/ServerLightingConfigStore.java) 管理設定的讀取與生效，[ServerLightingCommands](../src/main/java/dev/totem/lumen/config/ServerLightingCommands.java) 接管理員命令。跑 `gradle test --tests '*ServerLightingConfigTest'`，在測試世界分別執行 `/totemlumen config reload` 和資料包的 `/reload`，確認修改的來源、最後生效的規則與已連線玩家的預覽一致。

## 二、讓伺服器維護光場

- [ ] **維度與區塊生命週期。** 從 [ServerGameplayLightingManager](../src/main/java/dev/totem/lumen/gameplay/light/ServerGameplayLightingManager.java) 追蹤 level、chunk 和方塊變更如何交給各維度的 engine。用兩個維度相同座標的不同光源驗收，卸載再載入後各自恢復正確顏色。
- [ ] **更新一個區域。** 在 [ServerGameplayLightEngine](../src/main/java/dev/totem/lumen/gameplay/light/ServerGameplayLightEngine.java) 依序處理光源索引、失效區域、傳播和穩定區段輸出。每次只換一項。在區塊邊界放燈、加牆、拆燈，比較重寫前後兩側光值與收斂結果，並確認多個維度共用每 tick 的工作量與時間預算。
- [ ] **生怪判定。** 從 [MonsterSpawnLightingMixin](../src/main/java/dev/totem/lumen/mixin/MonsterSpawnLightingMixin.java) 追到 [GameplaySpawnLighting](../src/main/java/dev/totem/lumen/gameplay/light/GameplaySpawnLighting.java)。保留「區段尚未穩定便拒絕」的早期判定，以及穩定後的天空光、維度規則及實體感光設定。用伺服器端觀測驗收，在同一位置切換玩家的畫質設定，判定條件應相同。
- [ ] **存檔與重入。** [ServerGameplayLightPersistence](../src/main/java/dev/totem/lumen/gameplay/light/ServerGameplayLightPersistence.java) 把穩定資料寫成世界快取。用測試世界副本分別驗證首次進入、正常重開、規則變更後重開，可用快取要和已載入區塊重新核對，過期快取要能轉回重建。

## 三、把狀態傳給玩家

- [ ] **區段快照。** 由 `sendFullSync` 與 `broadcastStableSections` 追到 [GameplayLightSectionsPayload](../src/main/java/dev/totem/lumen/network/GameplayLightSectionsPayload.java) 和 [ClientGameplayLightField.apply](../src/client/java/dev/totem/lumen/integration/ClientGameplayLightField.java)。記下維度、revision、清除語意和分包順序。連入含多批區段的測試世界，確認只有第一批重設狀態，其餘同 revision 的批次保留，另測空世界同步、較舊 revision 以及重新連線。
- [ ] **手持光。** [ServerHeldLightManager](../src/main/java/dev/totem/lumen/gameplay/light/ServerHeldLightManager.java) 產生玩家光源與啟用政策，客戶端由 [ClientHeldLightState](../src/client/java/dev/totem/lumen/integration/ClientHeldLightState.java) 接收。驗收用 `gradle test --tests '*HeldLightsPayloadTest' --tests '*HeldLightMixinRegistrationTest'`，再讓兩個玩家交換物品、跨維度、離線，檢查過期的光源是否消失。
- [ ] **本機預測。** 在 [ClientGameplayLightPredictor](../src/client/java/dev/totem/lumen/integration/ClientGameplayLightPredictor.java) 依次重寫區塊掃描、單次編輯的即時預測、分 tick 重建。逐步保留 `ClientGameplayLightField` 對預測值、伺服器值與髒區段的管理。用 Minecraft RGB 快速放置與移除火把，確認延遲到達的伺服器結果能校正畫面，再切換 profile、世界並重連。執行 `gradle test --tests '*ClientRgbVisualLightSourceTest' --tests '*InactiveProfileWorkContractTest'` 及 `gradle verifyRgbSectionRefresh verifyRgbHotPaths verifyRgbDaylightBalance`。

## 四、設定畫面與資料包編輯

- [ ] **唯讀伺服器預覽。** 從 [ServerLightingViewService](../src/main/java/dev/totem/lumen/gameplay/light/ServerLightingViewService.java) 追一次 summary → page request → page → [ClientServerLightingViewState](../src/client/java/dev/totem/lumen/gui/ClientServerLightingViewState.java)。換頁中途修改搜尋字或重新載入規則，舊回覆應被忽略。執行 `gradle test --tests '*ServerLightingViewPacketsTest' --tests '*ServerLightingViewServiceTest'`。
- [ ] **單機資料包編輯。** 從 [LightingRuleEditorScreen](../src/client/java/dev/totem/lumen/gui/LightingRuleEditorScreen.java) 追草稿到 [ClientLightingPackManager](../src/client/java/dev/totem/lumen/gui/ClientLightingPackManager.java)。保留新建、批次儲存、更新既有自訂包、排序及套用，內建包和第三方包維持唯讀。跑 `gradle test --tests '*LightingRuleBatchTest'`，再用世界副本重開，核對規則值和啟用順序。連入遠端伺服器時檢查只能預覽。
- [ ] **本機顯示設定。** 沿 [TotemLumenVideoSettingsIntegration](../src/client/java/dev/totem/lumen/gui/TotemLumenVideoSettingsIntegration.java) → [RendererSettings](../src/client/java/dev/totem/lumen/render/RendererSettings.java) → 各 profile 的使用端追一個選項。在支援此效果的每個 profile 切換、儲存、重啟，以 [英文與繁中語系檔](../src/client/resources/assets/totem-lumen/lang) 對照名稱。專用伺服器應能在無圖形環境載入世界並處理光照。

保留一份重寫前後的觀測紀錄，寫下世界與座標、資料包順序、profile、操作和結果。自動測試可重跑編碼與元件契約，跨維度、重新連線、伺服器收斂與畫面驗收則需另外記錄其執行結果。更多既有驗收場景見 [Gameplay RGB 驗收](GAMEPLAY_RGB_ACCEPTANCE_2026-09-29.md) 與 [伺服器光照設計](SERVER_GAMEPLAY_LIGHTING.md)。
