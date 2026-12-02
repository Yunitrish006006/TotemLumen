# 人工重寫清單 · 依 Profile 分路線

先選你要重寫的 profile，沿該路線的勾選項目走。共用資料、伺服器與設定介面各有獨立清單；它們被多條路線使用，完成一次即可。每格的連結指向目前實作，驗收指令從儲存庫根目錄執行，使用 Java 25 與 Gradle。

伺服器事件入口是 [TotemLumen](../../../src/main/java/dev/totem/lumen/TotemLumen.java)，用戶端入口是 [TotemLumenClient](../../../src/client/java/dev/totem/lumen/TotemLumenClient.java)，封包接收與連線清理在 [ClientLightingNetworking](../../../src/client/java/dev/totem/lumen/network/ClientLightingNetworking.java)。

| 路線 | 要追的光照來源 | 清單 |
| --- | --- | --- |
| Minecraft Vanilla | Minecraft 的原生世界繪製 | [原版路線](#minecraft-vanilla) |
| Minecraft + RGB Lighting | 伺服器區段光場、本機預測、手持光與原生地形取樣 | [RGB 路線](#minecraft--rgb-lighting) |
| Totem Lumen | 擷取後的 CPU 場景、材質與 Vulkan compute | [Totem 路線](#totem-lumen) |
| Raster Ray | 原生世界畫面、近景光照體積與合成 | [Raster Ray 路線](#raster-ray) |
| Lumia | 原生繪製、近景場景與 Lumia shader | [Lumia 路線](#lumia) |
| 所有路線共用 | RGBA 規則、伺服器遊戲光照、封包與設定 | [共用基礎](#共用基礎) |

## 共用基礎

方塊規則使用 `emission_color: [R, G, B, A]`，各值為 0～15。伺服器將一格光值存成 RGBA，怪物生成判定讀取伺服器光場。切換客戶端 profile 不會改變伺服器的生成判定。

### 光值與規則

- [ ] **色彩與座標編碼。** 從 [PackedRgbLight](../../../src/main/java/dev/totem/lumen/gameplay/light/PackedRgbLight.java) 開始，把顏色、強度到 16 位元值的轉換寫清楚。另查同目錄的 `PackedServerPos`，保留負座標的來回轉換。驗收用 `gradle test --tests '*PackedRgbLightTest' --tests '*PackedServerPosTest'`。
- [ ] **傳播一步。** 先重寫一個鄰格如何衰減，再處理待傳播節點的入列與取出。兩端共用 [RgbLightAttenuation](../../../src/main/java/dev/totem/lumen/gameplay/light/RgbLightAttenuation.java) 的方向、距離與遮擋規則。驗收用 `gradle test --tests '*RgbLightAttenuationTest' --tests '*RgbPropagationQueueTest'`。
- [ ] **規則從哪裡來。** 從 [內建資料包](../../../src/main/resources/resourcepacks) 的 magma block 範例追到 [LightingWorldRulesReloadListener](../../../src/main/java/dev/totem/lumen/world/LightingWorldRulesReloadListener.java)，再追到 [EffectiveLightingRules](../../../src/main/java/dev/totem/lumen/world/EffectiveLightingRules.java)。分辨預設值、資料包覆寫、伺服器設定逐欄覆寫，並保留規則來源與版本。驗收用 `gradle test --tests '*LightingWorldRuleTest' --tests '*DefaultLightingDataPackTest' --tests '*DoubleLightTestPackTest' --tests '*DefaultEmissionColorsTest' --tests '*BlockTextureColorTest'`。
- [ ] **伺服器設定。** [ServerLightingConfigStore](../../../src/main/java/dev/totem/lumen/config/ServerLightingConfigStore.java) 管理設定的讀取與生效，[ServerLightingCommands](../../../src/main/java/dev/totem/lumen/config/ServerLightingCommands.java) 接管理員命令。跑 `gradle test --tests '*ServerLightingConfigTest'`，在測試世界分別執行 `/totemlumen config reload` 和資料包的 `/reload`，確認修改的來源、最後生效的規則與已連線玩家的預覽一致。

### 伺服器光場

- [ ] **維度與區塊生命週期。** 從 [ServerGameplayLightingManager](../../../src/main/java/dev/totem/lumen/gameplay/light/ServerGameplayLightingManager.java) 追蹤 level、chunk 和方塊變更如何交給各維度的 engine。用兩個維度相同座標的不同光源驗收，卸載再載入後各自恢復正確顏色。
- [ ] **更新一個區域。** 在 [ServerGameplayLightEngine](../../../src/main/java/dev/totem/lumen/gameplay/light/ServerGameplayLightEngine.java) 依序處理光源索引、失效區域、傳播和穩定區段輸出。每次只換一項。在區塊邊界放燈、加牆、拆燈，比較重寫前後兩側光值與收斂結果，並確認多個維度共用每 tick 的工作量與時間預算。
- [ ] **生怪判定。** 從 [MonsterSpawnLightingMixin](../../../src/main/java/dev/totem/lumen/mixin/MonsterSpawnLightingMixin.java) 追到 [GameplaySpawnLighting](../../../src/main/java/dev/totem/lumen/gameplay/light/GameplaySpawnLighting.java)。保留「區段尚未穩定便拒絕」的早期判定，以及穩定後的天空光、維度規則及實體感光設定。用伺服器端觀測驗收，在同一位置切換玩家的畫質設定，判定條件應相同。
- [ ] **存檔與重入。** [ServerGameplayLightPersistence](../../../src/main/java/dev/totem/lumen/gameplay/light/ServerGameplayLightPersistence.java) 把穩定資料寫成世界快取。用測試世界副本分別驗證首次進入、正常重開、規則變更後重開，可用快取要和已載入區塊重新核對，過期快取要能轉回重建。

### 連線與手持光

- [ ] **區段快照。** 由 `sendFullSync` 與 `broadcastStableSections` 追到 [GameplayLightSectionsPayload](../../../src/main/java/dev/totem/lumen/network/GameplayLightSectionsPayload.java) 和 [ClientGameplayLightField.apply](../../../src/client/java/dev/totem/lumen/integration/ClientGameplayLightField.java)。記下維度、revision、清除語意和分包順序。連入含多批區段的測試世界，確認只有第一批重設狀態，其餘同 revision 的批次保留，另測空世界同步、較舊 revision 以及重新連線。
- [ ] **手持光。** [ServerHeldLightManager](../../../src/main/java/dev/totem/lumen/gameplay/light/ServerHeldLightManager.java) 產生玩家光源與啟用政策，客戶端由 [ClientHeldLightState](../../../src/client/java/dev/totem/lumen/integration/ClientHeldLightState.java) 接收。驗收用 `gradle test --tests '*HeldLightsPayloadTest' --tests '*HeldLightMixinRegistrationTest'`，再讓兩個玩家交換物品、跨維度、離線，檢查過期的光源是否消失。

## Minecraft Vanilla

`MINECRAFT_PURE` 使用 Minecraft 原生世界畫面。伺服器遊戲光照及規則同步仍由共用路線處理。

- [ ] **模式啟用與切換。** 從 [RendererSettings](../../../src/client/java/dev/totem/lumen/render/RendererSettings.java) 的 `renderProfile()` 追蹤實際模式與準備狀態。由其他模式切回 Vanilla，確認原生世界、HUD 和操作可用，並確認原模式留下的資源會清理。
- [ ] **停用狀態驗證。** 跑 `gradle test --tests '*InactiveProfileWorkContractTest'`。比較切換前後的伺服器生怪與光照規則，確認它們持續依共用伺服器光場運作。

## Minecraft + RGB Lighting

從伺服器同步或本機預測取得每格 RGBA，再把結果套用到 Minecraft 的地形與實體。前置可先完成[共用光值、伺服器與連線](#共用基礎)。

- [ ] **本機預測。** 在 [ClientGameplayLightPredictor](../../../src/client/java/dev/totem/lumen/integration/ClientGameplayLightPredictor.java) 依次重寫區塊掃描、單次編輯的即時預測、分 tick 重建。逐步保留 `ClientGameplayLightField` 對預測值、伺服器值與髒區段的管理。用 Minecraft RGB 快速放置與移除火把，確認延遲到達的伺服器結果能校正畫面，再切換 profile、世界並重連。執行 `gradle test --tests '*ClientRgbVisualLightSourceTest' --tests '*InactiveProfileWorkContractTest'` 及 `gradle verifyRgbSectionRefresh verifyRgbHotPaths verifyRgbDaylightBalance`。
- [ ] **地形與實體取樣。** 從 [VanillaRgbLighting](../../../src/client/java/dev/totem/lumen/profile/rgb/VanillaRgbLighting.java) 追區段光場、手持光到地形頂點和實體取樣。跑 `gradle verifyRgbSectionRefresh verifyRgbHotPaths verifyRgbDaylightBalance verifyHeldLightShader`，在同一位置放燈、拆燈、手持光源並跨區塊，核對顏色與更新。
- [ ] **重連與切換。** 測進入世界、切換維度、斷線重連與切換其他 profile。確認預測、伺服器區段和手持光的舊資料會清理，新資料能重新顯示。

## Totem Lumen

`TOTEM_LUMEN` 從世界擷取自己的場景，透過 Vulkan compute 產生世界畫面。伺服器仍依[共用基礎](#共用基礎)判定遊戲光照。

- [ ] **擷取與場景。** 從 [SceneExtractionBridge](../../../src/client/java/dev/totem/lumen/integration/SceneExtractionBridge.java) 追方塊變更與材質規則，接到 [RayScene](../../../src/main/java/dev/totem/lumen/scene/RayScene.java) 的 section 快照。跑 `gradle test --tests '*RaySceneTest' --tests '*ResidentSectionSelectorTest'`，確認更新、卸載與維度切換。
- [ ] **光照到畫面。** 從 [P5StableLookupRenderer](../../../src/client/java/dev/totem/lumen/vulkan/P5StableLookupRenderer.java) 追 GPU 場景、光線、光照及最後合成。依[用戶端繪圖清單的 Totem compute 路徑](REWRITE_CLIENT.md#totem-compute-路徑)逐項處理，跑 `gradle verifyRuntimeShader verifyCandidateRuntimeShader`。
- [ ] **資源包與模式切換。** 核對材質與手持光資料在重載、退出世界及切換模式後更新；依[用戶端繪圖清單](REWRITE_CLIENT.md)執行畫面與資源生命週期驗收。

## Raster Ray

`RASTER_RAY` 使用原生繪製的畫面和近景光照體積。其場景光源從方塊狀態和同步規則建立，相關規則先看[共用基礎](#共用基礎)。

- [ ] **光源與體積。** 從 [RasterLightingScene](../../../src/client/java/dev/totem/lumen/integration/RasterLightingScene.java) 追方塊狀態到光照體積與區塊更新。跑 `gradle test --tests '*Raster*'`，確認光源、遮擋及視窗移動後的內容。
- [ ] **材質與合成。** 從 [RasterMaterialCapture](../../../src/client/java/dev/totem/lumen/profile/raster/RasterMaterialCapture.java) 到 [RasterLightingRenderer](../../../src/client/java/dev/totem/lumen/profile/raster/RasterLightingRenderer.java) 追材質和畫面輸入。依[Raster Ray 繪圖項目](REWRITE_CLIENT.md#其餘三條光照路徑)測光照體積邊緣、解析度切換與資源重載。

## Lumia

`LUMIA` 使用原生繪製流程，讓 Lumia 場景與 shader 對支援的表面計算光照。

- [ ] **場景資料。** 從 [LumiaScene](../../../src/client/java/dev/totem/lumen/profile/lumia/LumiaScene.java) 追近景體素、實體、探針和手持光。以固定時間跨區塊移動、編輯遮光方塊，核對場景與陰影更新；跑 `gradle test --tests '*Lumia*'`。
- [ ] **管線與表面。** 從 [LumiaPreparation](../../../src/client/java/dev/totem/lumen/profile/lumia/LumiaPreparation.java) 到 [LumiaPipelines](../../../src/client/java/dev/totem/lumen/profile/lumia/LumiaPipelines.java) 追地形、玻璃、水和實體的繪製。跑 `gradle verifyLumiaPipelines`，並依[Lumia 繪圖項目](REWRITE_CLIENT.md#其餘三條光照路徑)檢查遮擋、設定與資源重載。

## 所有 Profile 的設定與管理

- [ ] **唯讀伺服器預覽。** 從 [ServerLightingViewService](../../../src/main/java/dev/totem/lumen/gameplay/light/ServerLightingViewService.java) 追一次 summary → page request → page → [ClientServerLightingViewState](../../../src/client/java/dev/totem/lumen/gui/ClientServerLightingViewState.java)。換頁中途修改搜尋字或重新載入規則，舊回覆應被忽略。執行 `gradle test --tests '*ServerLightingViewPacketsTest' --tests '*ServerLightingViewServiceTest'`。
- [ ] **單機資料包編輯。** 從 [LightingRuleEditorScreen](../../../src/client/java/dev/totem/lumen/gui/LightingRuleEditorScreen.java) 追草稿到 [ClientLightingPackManager](../../../src/client/java/dev/totem/lumen/gui/ClientLightingPackManager.java)。保留新建、批次儲存、更新既有自訂包、排序及套用，內建包和第三方包維持唯讀。跑 `gradle test --tests '*LightingRuleBatchTest'`，再用世界副本重開，核對規則值和啟用順序。連入遠端伺服器時檢查只能預覽。
- [ ] **本機顯示設定。** 沿 [TotemLumenVideoSettingsIntegration](../../../src/client/java/dev/totem/lumen/gui/TotemLumenVideoSettingsIntegration.java) → [RendererSettings](../../../src/client/java/dev/totem/lumen/render/RendererSettings.java) → 各 profile 的使用端追一個選項。在支援此效果的每個 profile 切換、儲存、重啟，以 [英文與繁中語系檔](../../../src/client/resources/assets/totem-lumen/lang) 對照名稱。專用伺服器應能在無圖形環境載入世界並處理光照。

保留一份重寫前後的觀測紀錄，寫下世界與座標、資料包順序、profile、操作和結果。自動測試可重跑編碼與元件契約，跨維度、重新連線、伺服器收斂與畫面驗收則需另外記錄其執行結果。更多既有驗收場景見 [Gameplay RGB 驗收](../../validation/GAMEPLAY_RGB_ACCEPTANCE_2026-09-29.md) 與 [伺服器光照設計](../../technical/SERVER_GAMEPLAY_LIGHTING.md)。
