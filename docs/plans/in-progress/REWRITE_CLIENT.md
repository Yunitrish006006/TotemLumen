# 用戶端繪圖重寫清單

從「哪一種模式畫這一幀」開始追程式。先在同一個世界固定位置、視角和畫質，保存改動前的畫面與診斷數值。每格處理一個責任，跑完該格的驗證、記下差異後再勾。以下「拆出」描述的是重寫目標，類別名稱與連結則指向目前的入口。

目前可先從客戶端 `profile/rgb`、`profile/raster`、`profile/lumia` 和 `profile/totem` 找各模式已拆出的實作。整理仍在進行：共用光場、共用場景、Mixin 及部分尚未拆分的類別仍在 `integration`、`vulkan` 等套件。

## 一幀從哪裡來

[TotemLumenClient](../../../src/client/java/dev/totem/lumen/TotemLumenClient.java) 註冊 Fabric 事件。tick 處理準備狀態、模式切換和世界狀態。Totem 模式在 extraction 結束後啟動 compute，而 Minecraft 的 world draw 透過 [LevelRendererTakeoverMixin](../../../src/client/java/dev/totem/lumen/mixin/LevelRendererTakeoverMixin.java) 決定如何呈現。讀取畫面問題時，先選下面對應的一列。

| 設定值 | 世界畫面由誰產生 | 先讀的程式 |
| --- | --- | --- |
| `MINECRAFT_PURE` | Minecraft 原生繪圖，也是偏好模式尚未準備好時的有效模式 | `RendererSettings.renderProfile()`、`ProfilePreparation.status()` |
| `MINECRAFT_RGB` | Minecraft 畫地形與實體，加入 RGB 光照與手持光 | `ClientGameplayLightPredictor`、`VanillaRgbLighting`、`VanillaRgbOverlayRenderer` |
| `TOTEM_LUMEN` | Vulkan compute 產生完整幀，完成後接管世界畫面 | `SceneExtractionBridge`、`P5StableLookupRenderer`、`LevelRendererTakeoverMixin` |
| `RASTER_RAY` | 保留原生繪圖，在 world draw 結尾擷取材質並合成近景光照 | `RasterMaterialCapture`、`RasterLightingRenderer` |
| `LUMIA` | 在原生 draw pass 綁定 Lumia 的場景資料與 shader variant | `LumiaScene.beginFrame()`、`LumiaTerrainMixin`、`LumiaPipelines` |

後三種列在 Beta 選項中。`HybridTerrainPolicy` 另控制 Totem 的實驗性 terrain 合成路徑。它和 `RASTER_RAY` 有不同入口與驗證。

## 共用入口與資料邊界

- [ ] **設定與啟用。** 從 [RendererSettings](../../../src/client/java/dev/totem/lumen/render/RendererSettings.java) 拆開「儲存的偏好」、「pipeline 準備狀態」與「本幀實際模式」。UI 和快捷鍵共用選擇規則。重啟並載入既有設定，在準備中、完成、切換和停用 Beta 時核對有效模式與選單；對照 `lang/en_us.json`、`lang/zh_tw.json` 和每種模式支援的效果。
- [ ] **擷取與排程。** 從 [SceneExtractionBridge](../../../src/client/java/dev/totem/lumen/integration/SceneExtractionBridge.java) 追 chunk 載入、卸載、方塊更新到 section 快照。把讀取 Minecraft 世界的工作留在 extraction，交給後段的是 `SceneUpdate`、`SectionSnapshot` 和 `FrameSnapshot`。驗收時在負座標的區塊邊界放置、移除方塊，再卸載並返回；優先佇列須能趕上新編輯，舊資料須能消失。
- [ ] **CPU 場景。** 從 [RayScene](../../../src/main/java/dev/totem/lumen/scene/RayScene.java) 追快照如何依世界與 section 取代、移除及挑選。先用 `gradle test --tests '*RaySceneTest' --tests '*ResidentSectionSelectorTest'` 核對更新與駐留選擇，再進同一座標的另一個維度確認場景隔離。
- [ ] **幾何與材質。** 依序處理靜態模型、方塊實體、流體、動態實體。從 `MinecraftBlockModelMeshResolver`、各自的 `*RenderGeometryCapture` 追到 mesh／snapshot 與對應 uploader。保留 UV、面向、材質 ID 及 revision。跑 `gradle verifyP14DDynamicMeshes verifyP14DMixinDescriptors verifyP14EFluidMixinDescriptors`；再用開合的箱子、流動水面、移動實體與資源包重載比對前後畫面。

## Totem compute 路徑

[P5StableLookupRenderer](../../../src/client/java/dev/totem/lumen/vulkan/P5StableLookupRenderer.java) 是追蹤既有行為的入口。重寫時沿下列資料交界逐段抽離。改動方法名、欄位或 descriptor 前，同步查詢 `P5StableLookupRendererMixin`、`P5StableLookupRendererP17Mixin`、`P5RendererResourcesMixin` 與驗證程式的引用。

- [ ] **GPU 資料格式。** 從 `GpuSceneAbi`、`GpuSectionSlotAllocator` 追 section 到 slot、header word、shader 讀取位址。先只改一個 buffer 的 packer，以 `gradle test --tests 'dev.totem.lumen.gpu.*'` 核對配置，再看區塊卸載後 slot 是否可重用。
- [ ] **裝置與資源生命週期。** 從 `MinecraftVulkanBridge` 取得 Minecraft 的裝置，從 `VulkanFrameCommandPool`、`VulkanDeferredDestruction` 追提交到 fence 完成與釋放。把建立、部分建立失敗和釋放收在同一個擁有者。跑 `gradle verifyPipelineCacheFailure verifyWorkerShutdownResearch`，並在視窗縮放、離開世界及關閉遊戲時查資源數量與 Vulkan 錯誤。
- [ ] **光線命中。** 從 `runOnRenderThread()` 順到 `recordCommands()` 與 runtime shader 組裝，固定一個 voxel 場景和相機，再比較命中位置、材質與法線。用 `gradle verifyRuntimeShader verifyCandidateRuntimeShader` 確認 baseline 和候選 shader 均能編譯。留住 compute voxel 路徑；硬體 RT 只在裝置具備對應功能時啟用。
- [ ] **著色與反射。** 逐項抽取環境光、GI、玻璃、反射與 PBR，從 `P12GiShaderPatch`、`P15GlassTransmissionPatch`、`P16MultipassReflection`、`P18LabPbrShadingPatch` 追每個效果的輸入與輸出。每次只開關一個效果，比對日夜、玻璃後方與金屬表面的差異。涉及共用 primary hit 時跑 `gradle verifyPrimarySurfaceReuseBaseline verifyPrimarySurfaceReuseCandidate`。
- [ ] **歷史與降噪。** 從 `historyCompatible()` 與 `onFrameComplete()` 追前後幀 history buffer 的交替、有效旗標與成功提交的時點。依序測固定相機、移動、切換模式、改解析度和重進世界，記錄收斂幀數及是否殘留前一場景。
- [ ] **最後合成。** 從 `readyForWorldTakeover()` 到 `presentToWorldTarget()` 核對完整幀才接管、影像方向和 HUD 順序。冷啟動進世界、按 F1，再切回 Pure；視角上下和世界可見性應與基準一致。若動到 hybrid 路徑，另跑 `gradle verifyHybridTerrainShader verifyHybridCandidateTerrainShader`。

## 其餘三條光照路徑

- [ ] **Minecraft RGB。** 沿 `ClientGameplayLightField`、`ClientGameplayLightPredictor` 到地形頂點取樣，把伺服器區段資料、本地預測、地形重建分開。跑 `gradle verifyRgbSectionRefresh verifyRgbHotPaths verifyRgbDaylightBalance verifyHeldLightShader`。用同一光源依序測手持、放下、移除和越過區塊邊界，確認周圍地形正確變色並復原。
- [ ] **Raster Ray。** 從 `RasterLightingScene` 的區域光照體積，到 `RasterMaterialCapture` 的材質，再到 `RasterLightingRenderer.render()`。保留各 pass 的尺寸與有效範圍，跑 `gradle test --tests '*Raster*'`。移動至光照體積邊緣、切換解析度，核對 `raster_ray_composite.fsh` 的合成邊界。
- [ ] **Lumia 場景。** 從 `LumiaScene` 分別追 voxel atlas、actor atlas、探針更新與綁定；每次搬一種資源。跑 `gradle test --tests '*Lumia*'`。以固定時間移動跨區塊，再編輯遮光方塊，確認探針更新範圍、陰影與照明都同步。
- [ ] **Lumia 繪製。** 從 `LumiaPreparation` 追預備的 variant 到 `LumiaPipelines`、各 draw mixin，再到 [shader 資產](../../../src/client/resources/assets/totem-lumen/shaders)。依地形、透明玻璃、水、實體、天氣分次處理。每次跑 `gradle verifyLumiaPipelines`；在有透明玻璃與水面的場景檢查背景取樣、遮擋和深度，並切換設定、重載資源包再比一次。

合併涉及繪圖輸出的變更前，跑 `gradle build`，並分別記錄 Apple Silicon／MoltenVK 和原生 Vulkan 桌機在同一測試場景的結果。shader 編譯、單元測試與兩台實機的畫面結果分欄記錄，未執行的欄位留待驗證。
