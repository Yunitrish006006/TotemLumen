# 人工重寫總綱

**第一刀從區段座標開始。** 打開 [SectionCoordinates](../../../src/main/java/dev/totem/lumen/scene/SectionCoordinates.java) 和 [對應測試](../../../src/test/java/dev/totem/lumen/scene/SectionCoordinatesTest.java)。先跑 `gradle test --tests '*SectionCoordinatesTest'`，再重寫「方塊座標換算成 section」這個運算。拿 −17、−16、−1、0 核對負座標的取整，再確認角落編輯會通知相鄰的八個 section。這一格用 Java 25、Gradle 9.6.1 即可驗證。

## 從這裡選下一項

| 順序 | 這次重寫要回答的問題 | 完成後得到什麼 |
| --- | --- | --- |
| 1 | 一個位置、一盞燈、一筆場景更新怎麼表示？ | 能在單元測試中重現的座標、光值與快照 |
| 2 | 放下火把後，誰決定哪些方塊變亮、能否生怪？ | 各維度的伺服器光場，以及可重建的存檔 |
| 3 | 玩家連線、切維度或修改資料包時，哪些狀態要同步？ | 有版本的封包、客戶端預測與設定畫面 |
| 4 | 本幀由哪個 profile 繪製？它需要哪些世界資料？ | 選定模式、CPU 場景與 GPU 輸入格式 |
| 5 | 光線命中了什麼，這個表面如何著色？ | 可獨立驗證的 traversal、光照與反射 |
| 6 | 前一幀如何影響這一幀？最後由誰呈現？ | history 的有效條件、降噪輸出與世界畫面 |

- [ ] 完成第一刀的座標測試。
- [ ] 依序完成[遊戲光照與設定清單](REWRITE_GAMEPLAY.md)。從 RGB 編碼開始，接著走過伺服器、網路與玩家介面。
- [ ] 完成[用戶端繪圖清單](REWRITE_CLIENT.md)。先讀五種模式的入口表，再沿正在修改的模式處理。專注畫面時可以直接從此處開始。
- [ ] 核對整合與交付。跑 `gradle build`，確認產出的模組 JAR 包含兩個 Fabric 入口、mixin 宣告、語系與本次用到的 shader。涉及伺服器的部分進專用伺服器驗收；涉及 GPU 的部分記錄 Apple Silicon／MoltenVK 和原生 Vulkan 桌機的實測結果。

## 架構與所有權

用一個方塊編輯來看兩條資料流。伺服器接收編輯並計算遊戲用光值，產生的結果會影響生怪、存檔和同步。客戶端則擷取畫面需要的幾何、材質與光源。以 Totem Lumen 模式為例，各層交付的資料如下。Raster Ray、Lumia 和原生 Minecraft 的繪製入口見用戶端清單。

| 責任 | 目前讀哪裡 | 重寫時保住的交界 |
| --- | --- | --- |
| Minecraft 整合與擷取 | `integration/SceneExtractionBridge`、`mixin/` | 把遊戲事件轉成自有的快照；命令錄製只接收已擷取的資料 |
| CPU 場景 | `scene/SceneUpdateQueue`、`scene/RayScene` | 依維度與區段套用、取代或移除更新 |
| GPU 場景與資源 | `gpu/GpuSceneAbi`、`vulkan/resource/` | packer 與 shader 對齊；提交完成後才可回收資源 |
| 光線追蹤 | `vulkan/P5StableLookupRenderer`、[voxel compute 原始碼](../../../src/client/resources/assets/totem-lumen/shaders/compute/voxel_ray_tracing.comp) | 由場景和射線求出命中，再交給著色 |
| 光照 | `vulkan/VoxelRayTracingShader`、`P12GiShaderPatch`、`P16ReflectionPassShader` | 各 pass 標出使用的材質、光源、命中與輸出 |
| 時間累積與降噪 | `P5StableLookupRenderer` 的 history 判斷與 buffer 交換 | 寫入者完成後才讓下一幀讀取；場景或尺寸改變時重新判定有效性 |
| 畫面合成 | `mixin/LevelRendererTakeoverMixin` | 完整幀才可接管世界畫面；HUD 由 Minecraft 在後段繪製 |

## 找檔案與驗收

- [共用與伺服器程式](../../../src/main/java/dev/totem/lumen)放資料模型、伺服器規則，以及可獨立測試的場景與 GPU 格式運算。[客戶端程式](../../../src/client/java/dev/totem/lumen)接 Minecraft client、UI 和 Vulkan 裝置。兩處可有同名 package；判斷能否在 dedicated server 載入時，要看 source set 及它實際引用的類別。
- [共用資源](../../../src/main/resources)有模組入口、mixin 宣告與內建資料包。[客戶端資源](../../../src/client/resources/assets/totem-lumen)有材質規則、語系與 shader。移動類別或資產時，一起檢查這些以名稱連結的入口。
- [測試](../../../src/test/java/dev/totem/lumen)依 package 對應正式程式。[研究工具](../../../src/research/java/dev/totem/lumen)與 [scripts](../../../scripts)包含 shader 匯出、效能量測及發布工具。改到打包、研究或 CI 入口時，從 [Gradle 任務](../../../build.gradle) 和 [build workflow](../../../.github/workflows/build.yml) 追實際呼叫與輸入。
- 每完成一格，在勾選項目後記錄提交、測試指令與結果。涉及畫面的改動另記 profile、裝置、場景和前後差異。歷史階段名稱例如 P5、P12、P16 可從[路線圖](../../ROADMAP.md)追溯，長期邊界以[架構文件](../../ARCHITECTURE.md)為準。
