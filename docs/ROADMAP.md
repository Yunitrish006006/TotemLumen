<a id="totem-lumen-roadmap"></a>
# Totem Lumen 路線圖

## Minecraft 26.4 移植狀態

開發目標已更新至 Minecraft 26.4。Linux／NVIDIA Vulkan 的 Minecraft RGB 與 Lumia 模式已進入測試世界，內建資料包已載入；Lumia 的低與標準陰影品質已驗證雪層受光。玻璃、水、金屬畫面、Totem 模式、Apple Silicon／MoltenVK 與專用伺服器的執行時驗收仍待完成。以下 Alpha 階段為歷史紀錄。

<a id="current-project-state--alpha-61"></a>
## 專案目前狀態 — Alpha 61

目前 Totem Lumen 模式的交接內容與下一步執行時驗收關卡記錄於 [LUMEN_PROFILE_HANDOFF_2026-09-30.md](validation/LUMEN_PROFILE_HANDOFF_2026-09-30.md)。

Alpha 61 持續處理 Minecraft RGB 遊戲光照的正確性與呈現。玩家回報六項人工畫面檢查通過，並確認平滑天空光邊緣回歸問題已解決。逐頂點天空光修改後，本機 `gradle check` 通過。9 月 29 日的專用伺服器數值測試矩陣通過：穩定光場一致性、兩種冷區塊載入順序、邊界、規則重載、離線移除光源，以及專用伺服器／客戶端光場一致性。9 月 30 日的後續工作量測靜止前景下 Pure／RGB 的幀時間窗口，透過跳過不發光 palette 改善伺服器初始大世界掃描，並在專用測試世界驗證移除／重新放置後的光場恢復。玩家隨後回報 RGB 測試世界的周圍光照立即響應，移向新區塊時流暢。編輯到畫面延遲的量化、配對的 Pure／RGB 區塊飛行時間、GL4 重負載成本及更廣泛的 Totem 渲染器覆蓋仍未完成；見 [RELEASE_ALPHA61.md](releases/RELEASE_ALPHA61.md)、[GAMEPLAY_RGB_RUNTIME_2026-09-28.md](validation/GAMEPLAY_RGB_RUNTIME_2026-09-28.md)、[GAMEPLAY_RGB_ACCEPTANCE_2026-09-29.md](validation/GAMEPLAY_RGB_ACCEPTANCE_2026-09-29.md) 與 [GAMEPLAY_RGB_PERFORMANCE_2026-09-30.md](validation/GAMEPLAY_RGB_PERFORMANCE_2026-09-30.md)。

Alpha 60 將模組移植至 Minecraft 26.3、Fabric Loader 0.19.5、Fabric API 0.160.5+26.3 與 Gradle 9.6.1。本機建置、測試、Vulkan shader 打包和 mixin 描述子檢查均通過。26.3 開發客戶端使用獨立執行目錄，避免隱式升級 26.2 世界。更新 GPU 後端存取器後，Apple M4 的啟動冒煙測試進入 Vulkan 裝置初始化及資源載入；世界內渲染驗收仍待完成。

Alpha 60 Minecraft RGB 載入後續工作：掃描 4,096 體素的 RGB 光源前，先依 palette 跳過不發光的區段；天空色／環境值每個客戶端 tick 擷取一次供地形工作執行緒使用；天空變化觸發的網格重建每 tick 最多處理 12 個區段，並讓位給方塊／光源更新。建置期間的佇列順序／預算檢查通過；世界內卡頓與天空轉換驗收仍待完成。

進一步的 Alpha 60 效能分析發現，Minecraft RGB 模式仍執行 Totem 專用的實體／方塊實體／流體幾何擷取及每幀體素場景擷取。一筆閒置客戶端 JFR 樣本中，97.6% 的 Java 配置壓力樣本來自動態實體快照建構。這些擷取路徑現在只在 Totem 渲染模式執行；客戶端區塊／方塊追蹤仍保留以供切換模式。新區塊卡頓是否改善仍需在世界內與 Minecraft Pure 比較。

Alpha 60 RGB 區塊飛行 JFR 後續分析：35 秒世界內擷取顯示，`RebuildTask` 反覆篩選整張光源表是取樣中最大的 CPU 成本；RGB 區段讀取也占據主要 Java 配置樣本。重建現在使用區段局部光源索引，地形工作執行緒則重用經 revision 檢查的上一區段查找。`verifyRgbHotPaths` 涵蓋負座標、光源變更／移除、新建立區段及卸載失效；完整本機建置通過。世界內卡頓改善仍待量測。觀察用的 16 區塊視距世界中，天空調色盤變更將約 1,200～2,000 個地形區段加入佇列；但測試期間玩家正手動切換晝夜，因此這些數字本身不能證明一般區塊飛行主要受天空網格重建影響。

第一階段世界內回饋表示卡頓減少，RGB 與幾何正常。第二次 35 秒 JFR 不再將整張光源表掃描列為熱點；RGB 查找造成的配置壓力由索引／快取變更前約 72% 降至之後約 4%（兩次飛行／世界生成工作負載不同，僅能視為方向性結果，不能當作受控加速比例）。後續樣本發現每個地形 quad 取樣時重複存取 `ThreadLocal`，因此現在同一 quad 的所有樣本共用取樣器。最終建置／檢查通過；世界內回饋顯示卡頓與第一階段版本相近，RGB 與幾何仍正常。第三次 35 秒 JFR 未手動切換時間：`ThreadLocal` 存取占熱方法樣本的 1.39%，RGB 區段查找占配置壓力樣本的 1.56%，312 筆 `PalettedContainer.get` 執行樣本中有 311 筆的堆疊沒有 Totem Lumen（主要是原版伺服器 tick、地形生成或 Indigo 區塊網格建置）。這些是特定工作負載下的樣本占比，不是受控幀時間加速量測。自然天空 epoch 仍會發生，但現有資料不足以支持再次修改天空網格重建演算法；將剩餘卡頓歸因於 RGB 前，應在匹配的新區塊飛行條件下與 Minecraft Pure 比較。

Minecraft RGB 手持光視覺一致性後續工作：使用者回報白色薄霧、亮度不符及看起來較短的衰減，原因是加法式僅深度螢幕 pass，而放置的 RGB 光使用線性體素衰減及乘上紋理的地形頂點色。手持 RGB pass 現在擷取加入手持光之前的場景，並取樣與地形相同的客戶端 RGB 光場之有界 atlas；僅加入移動光與放置光之間每色頻的正差值，搭配反射率／亮度餘裕權重及共用的 1.20 徑向距離比例。Pure 跳過手持表面照明；Totem 手持光在 Vulkan 路徑使用相同徑向比例。這不需要重建移動光的地形網格，且可減少移動與放置光源重疊時的重複增亮；但沒有為僅深度路徑加入方塊遮擋，仍需與放置光源做世界內比較。

手持發光體表面後續工作：發光的 `BlockItem` 模型與熔岩桶現在會把發光標記帶入 Minecraft 物品渲染狀態，並在第一人稱、第三人稱與掉落物情境使用全亮光照貼圖座標。這會使物品表面本身變亮，不會額外繪製輪廓，也不會改變不發光物品；世界內紋理／色彩一致性仍待視覺驗收。

Minecraft RGB 放置光源形狀後續工作：客戶端視覺傳播現在使用 18 個面／面對角方向、光源到格子的精確徑向距離，以及 1.20 視覺衰減比例；對角傳播仍受中間方塊遮擋。伺服器權威遊戲光場也使用同一套徑向衰減與遮擋懲罰，同時保留有界重建預算和不渲染的伺服器界線。專用伺服器生怪行為及客戶端／伺服器跨區域一致性仍待世界內驗收。

歷史 Alpha 59 已驗證／執行時基準（Minecraft 26.2）：

- **Minecraft 26.2／Fabric／Apple M4 上的 Vulkan + MoltenVK 1.4.2** 是主要已驗證平台。
- **Alpha 51 世界接管已驗證**：Totem Lumen 直接呈現至 Minecraft 主要渲染目標，Totem 幀準備好後取消原版世界繪製。F1 只隱藏 HUD／GUI，不會再露出下方第二個原版世界。
- 修正最終 Vulkan 到螢幕的 Y 方向後，**Alpha 52 呈現方向已驗證**。
- **Alpha 53 全螢幕 RT 像素預算已驗證**：全螢幕不再隨桌面 framebuffer 大小放大內部光線追蹤工作量。
- 已驗證接管路徑的最低品質執行結果約為 **96～120 FPS，依視窗模式／場景而異**；世界接管與上傳修正前的舊路徑約為 17～26 FPS。
- **Alpha 54／55 反射材質備援**在 P16 反射停用時仍保留金屬／LabPBR 表面可見；Alpha 55 移除 O0 熱路徑的輔助函式呼叫。
- **Alpha 56～59 設定介面**將渲染器選擇與 Totem 品質控制移入 Minecraft 影像設定／Quality & Performance；Alpha 59 已通過 CI，世界內使用體驗仍待驗收。
- **Alpha 57 品質調整**使用 GI 1／2／3 樣本，以及 32／64／96／128 格射線距離，預設為 64。
- **P17 動態實體追蹤與通用材質 ABI 已實作。** Player／LivingEntity 幾何與蜘蛛眼發光材質行為已經執行時驗證；其餘渲染器類型／材質精度見下文。
- **P14E 精確流體已實作／CI 通過**；細部世界內幾何／光學驗證仍待完成。
- **P18A／P18B／P18C LabPBR 整合已實作／CI 通過**，包含帶紋理表面、alpha 覆蓋、法線／AO／粗糙度／金屬／發光解碼與動畫 PBR 幀選擇。P18D 實體／方塊實體精度仍待完成。
- **伺服器遊戲光照 GL0 已完成；GL1／GL2 已實作但待執行時驗證；GL4 效能分析是下一個伺服器關卡。**

目前高優先剩餘工作：

1. 完成 P17 對掉落物、載具、投射物、拴繩／火焰、顯示／文字／自訂渲染器、盔甲／裝備、alpha 輪廓與第一人稱手／手持物品的覆蓋。
2. 完成 P14D 專用方塊實體命令類型與 P14E 流體執行時驗證。
3. 完成 P18D 實體／方塊實體紋理與材質精度，以及更廣泛的 LabPBR 執行時驗收。
4. 修正 P17 時間歷史失效，使移動實體不再使整幀歷史全域失效。
5. 繼續 GPU 效能工作：避免重複解析主要命中／材質、導入可重用的主要命中／G-buffer 路徑、減少 P16 全幀主要射線重走，並在量測支持時將 O0 巨型 shader 拆成較小且可最佳化的 pass。
6. 執行 GL4 遊戲光照效能與規模驗證，再進行 GL5 強化。
7. compute 基準穩定後，評估 P19+ 硬體 RT、ReSTIR／自適應取樣及動態解析度／升頻工作。

<a id="p0---vulkan-only-bootstrap"></a>
## P0 - 僅使用 Vulkan 的啟動流程
狀態：**已在 Apple M4／MoltenVK 1.4.2 驗證 Apple Silicon 執行時**；原生 Windows／Linux Vulkan 驗證仍待完成。

<a id="p1---scene-extraction"></a>
## P1 - 場景擷取
狀態：**已完成實作並在 Apple M4 世界內執行**；更廣泛的壓力／執行時驗證仍待完成。

即時失效後續工作（`0.1.0-alpha.14`）：
- 在 Minecraft 26.2 客戶端將更新轉交原版渲染器之前，由 `ClientLevel.sendBlockUpdated(...)` 擷取方塊變更。
- 髒方塊更新會排入高優先區段 halo 重建，不再排在初始區塊快照積壓後面。
- 每次擷取最多重建 8 個優先髒區段，背景區塊填充仍限制為每次擷取 2 個區段。
- 放置／破壞／變更方塊及發光光照變化，現在不必離開再進入世界即可看見。
- Apple M4 執行時驗證：**通過**。

<a id="p2---materials-and-cpu-scene"></a>
## P2 - 材質與 CPU 場景
狀態：**編譯／測試完成，並在 Apple M4 世界內執行過**；詳細材質／場景正確性驗證仍待完成。

<a id="p3---vulkan-gpu-scene"></a>
## P3 - Vulkan GPU 場景
狀態：**互通／記憶體／命令基礎已在 Apple M4／MoltenVK 執行時驗證**。

已實作：
- 借用 Minecraft 既有的 `VulkanDevice`；絕不建立第二個 VkDevice／MoltenVK 裝置。
- 探測核心限制及 queue family 能力。
- 穩定的區段／材質 GPU ABI 與 slot 配置器。
- 使用 Minecraft 配置器建立 Totem 擁有的 VMA 儲存／上傳／讀回緩衝區。
- Totem 擁有的 graphics family 命令池。
- Compute 命令緩衝區插入 Minecraft 既有 Vulkan 提交時間線。
- Minecraft GPU fence 回收命令緩衝區，不必每幀等待 queue idle。
- 每次 main 建置成功時，CI 發布開發版 JAR。

Apple M4 驗證：
- Minecraft 26.2 Vulkan 後端已接受。
- 偵測到 MoltenVK 1.4.2。
- Graphics queue 宣告支援 compute。
- 儲存緩衝區／compute 限制通過基準檢查。

<a id="p4---vulkan-compute-voxel-traversal"></a>
## P4 - Vulkan compute 體素走訪
狀態：**Apple M4／MoltenVK 基準路徑已完成**。

已驗證：
- shaderc -> SPIR-V -> Vulkan compute -> 儲存緩衝區 -> 障壁 -> 讀回。
- 256 個值的 compute 冒煙測試：**通過**。
- 將真實 Minecraft 區段上傳至 Vulkan 儲存緩衝區。
- 負座標安全的區段查找。
- 3D DDA 體素走訪。
- 針對 CPU 已知目標驗證確定性合成射線。
- 最近一次 Apple M4 驗證：體素 `(-463, 64, 32)`、材質 `29`、法線 `(0, 1, 0)`、距離 `0.5`、步數 `1`：**通過**。
- 最近一次相機中心診斷也在體素 `(-462, 63, 40)` 產生真實命中，材質 `29`、距離 `0.52381134`、步數 `1`。

<a id="p5---debug-visualization"></a>
## P5 - 除錯視覺化
狀態：**Apple M4／MoltenVK 已完成**。

P5A - 全畫面 DDA 除錯網格：
- 160 像素寬的低解析度目標，保留目前視窗長寬比。
- 每個除錯像素執行一次 Vulkan compute。
- 從擷取的相機四元數／FOV 產生完整相機射線。
- 已實作的除錯 shader 模式：法線、材質 ID、距離、走訪步數熱圖。
- 一次性 CPU 讀回僅用作正確性關卡；正式熱路徑仍只使用 GPU。
- 最近一次 Apple M4 執行時結果：`160x90`、`14400` 次命中、`0` 次未命中、中心 RGBA `0xff80ff80`：**通過**。

P5B - 紋理／合成關卡：
- Vulkan compute 寫入 RGBA 除錯緩衝區。
- `vkCmdCopyBufferToImage` 直接複製至 Minecraft 擁有、由 `VulkanGpuTexture` 支援的 `GpuTexture`。
- 紋理留在 Minecraft Vulkan 裝置／提交時間線內；沒有第二個裝置、surface 或 swapchain。
- 透過 Fabric 26.2 `HudElementRegistry`／`GuiGraphicsExtractor.blit` 顯示 `GpuTextureView`。
- Apple M4 執行時結果：`P5 debug composite READY`：**通過**。

P5C - 真實世界 DDA 影像合成：
- Vulkan compute 渲染真實 Minecraft 體素的法線除錯影像。
- 使用與 P5A 相同的擷取相機／區段模型。
- GPU DDA 輸出保留在 GPU，並直接複製至 Minecraft 擁有的除錯紋理。
- Apple M4 執行時結果：`P5 world DDA composite READY`：**通過**。

P5D - 持續存在的即時除錯渲染器：
- 持續保留 Vulkan 上傳／儲存緩衝區、compute 管線、命令池、`GpuTexture` 與紋理視圖。
- 同時最多只有一個執行中的除錯幀；GPU 使用映射上傳緩衝區時不得覆寫。
- 每次提交的幀更新相機／header 資料。
- 只有最近區段選擇或區段 revision 簽章改變時，才重新打包／上傳體素資料。
- 執行時視覺化模式：Normal／Material／Distance／Steps。
- F8 循環切換視覺化模式，可透過 Minecraft 控制設定重新綁定。
- 相機移動、四種模式、離開／重新進入世界及資源生命週期均已在 Apple M4 執行時驗證：**通過**。

<a id="gpu-scene-lookup-gate"></a>
## GPU 場景查找關卡
狀態：**Apple M4／MoltenVK 已完成**。

已驗證：
- 移除即時 DDA shader 對最多 64 個區段的線性掃描。
- 重用 `GpuSectionSlotAllocator`，使駐留區段體素資料在更新時保持穩定的 16 KiB slot。
- 加入明確的逐區段逐出／配置器重置支援，處理移動中的選取視窗與世界生命週期。
- `GpuSectionLookupTable` 使用 128 個 bucket 的開放定址雜湊表，每個 bucket 有 4 個 word：`sectionX`、`sectionY`、`sectionZ`、`slot+1`。
- slot 零仍可表示；第四個 word 為零則代表空 bucket。
- GLSL 與 Java 使用相同的 32 位元雜湊常數／溢位語意，包含負座標。
- DDA `materialAt()` 透過雜湊表解析 `sectionCoord -> stable slot -> fixed voxel payload`，依序找到穩定 slot 與固定體素資料。
- 僅相機變動的幀仍只上傳小型 header；只有選取區段／revision 簽章改變時才上傳體素／查找資料。
- CPU 測試涵蓋負座標、slot 零、碰撞／線性探測及打包 GPU ABI 佈局。
- Apple M4 執行時：即時影像、F8 模式、重新進入世界及生命週期均維持正確。
- 執行時診斷觀察到 `slots=24/64` 與 `lookupMaxProbe=0`，沒有 Vulkan 錯誤：**通過**。
- HUD 紋理 UV 方向已在 `0.1.0-alpha.9` 修正並重新進行視覺驗證。

<a id="p6---hard-shadows"></a>
## P6 - 硬陰影
狀態：**Apple M4／MoltenVK 已完成**。

於 `0.1.0-alpha.10` 驗證：
- 重用穩定的 P5 主要射線 DDA 與雜湊區段查找。
- 加入 `Hard Shadow` 執行時視覺化模式。
- 主要射線命中體素後，shader 將命中點偏離表面，再朝固定的方向性測試光源發射第二條 DDA 射線。
- 遮擋體素產生二元可見性 `0`；未遮擋路徑產生可見性 `1`。
- Lambert `N·L` 加上少量環境光下限，讓陰影與受光表面在視覺上可區分。
- 已在 Apple M4 視覺確認硬邊陰影、穩定相機移動及可接受的自我陰影行為：**通過**。
- F8 除錯模式切換仍正常。

<a id="p7---local-light-culling--section-light-lists"></a>
## P7 - 局部光源裁剪／區段光源列表
狀態：**Apple M4／MoltenVK 已完成**。

於 `0.1.0-alpha.11` 驗證：
- 重用已從 Minecraft `BlockState` 擷取的材質 `emissionLevel`，不保留額外的 Minecraft 光照物件參照。
- `GpuSectionLightLists` 掃描選定區段快照中的發光體素，產生精簡點光源候選。
- 全域除錯光源容量上限為 256 個候選。
- 每個穩定 GPU 區段 slot 最多取得 8 個附近光源索引，依與區段 AABB 的距離選擇。
- 支援負區段座標及穩定 slot 零。
- CPU 測試涵蓋發光擷取、負世界座標、鄰近區段分派與局部列表 8 光源上限。
- GPU 場景 ABI 在穩定體素 slot 之後加入固定區段光源數、局部索引列表及點光源紀錄。
- 主要命中解析其穩定區段 slot，只檢查該 slot 的局部列表，不掃描全部場景光源。
- 局部點光源使用由發光推得的範圍／強度、距離衰減與 P6 次要 DDA 可見性。
- Apple M4 執行時確認可見的局部發光照明及非零駐留發光體（觀察到 `lights=33`）：**通過**。

<a id="p8---emissive-materials"></a>
## P8 - 發光材質
狀態：**已實作；Apple M4 細部色調驗證仍待完成**。

於 `0.1.0-alpha.12` 實作：
- `MaterialDefinition` 除 `emissionLevel` 外也攜帶發光 RGB。
- GPU 材質 ABI 從 32 bytes 擴至 48 bytes，明確指定發光 RGB 位移。
- 原版基準發光色調由 Minecraft 材質解析器指派，不硬編碼於 shader。
- 局部點光源紀錄現在攜帶 RGB 和強度。
- 發光表面會加入自身材質發光，不受表面朝向的直接光照影響。
- 常見基準色調包括暖色火焰／火把／燈籠、青色靈魂火家族、橘紅熔岩、冷色海燈籠／潮湧核心，以及區分的螢石／蛙燈／蕈光體／終界燭類型。
- P7 區段局部裁剪及 P6 次要射線可見性維持不變。
- `0.1.0-alpha.14` 的場景失效現在可更新放置／破壞的發光方塊，不需重新載入世界。
- Java／測試／CI 開發 JAR 建置：**通過**。

執行時驗收關卡：
- 比較普通火把／燈籠與靈魂火把／燈籠、熔岩／海燈籠。
- 確認發出的光有可見色調差異。
- 確認發光方塊的表面法線沒有直接受光時，其表面仍保持明亮。
- 確認 F8 在 `Emissive Materials` 與 `Local Lights` 間切換仍穩定。
- 確認沒有 Vulkan／MoltenVK 錯誤或顯著新卡頓。

<a id="p9---soft-shadow-sampling"></a>
## P9 - 軟陰影取樣
狀態：**Apple M4／MoltenVK 已完成**。

於 `0.1.0-alpha.15` 驗證：
- 加入專用 `Soft Shadow` F8 視覺化模式，保留 `Hard Shadow` 供 A/B 比較。
- 每個主要命中使用四條確定性的方向光可見性射線。
- 將固定的低差異風格圓盤圖樣投影在 P6 方向光向量周圍，角半徑為 `0.055`。
- 每幀取樣具有確定性，因此時間重投影存在前，P9 不會引入時間閃爍。
- 表面法線與光方向偏移重用既有 P6 自我陰影 bias。
- 對有效樣本的可見性取平均，產生分數半影值，而非二元可見性。
- 在軟陰影驗證模式中，直接可見的 P8 發光表面仍保持發光。
- Apple M4 執行時確認軟陰影路徑視覺可用且穩定：**通過**。

<a id="p10---temporal-reprojection--history-validation"></a>
## P10 - 時間重投影／歷史驗證
狀態：**Apple M4／MoltenVK 已完成**。

於 `0.1.0-alpha.16` 驗證：
- 加入專用 `Temporal History` F8 模式。
- 在既有儲存緩衝區場景配置中配置兩個 GPU 常駐的逐像素歷史緩衝區；不將時間資料讀回 CPU。
- 每個完成的幀交替使用歷史緩衝區，避免目前 compute 寫入與正在取樣的歷史緩衝區競爭。
- 每筆歷史紀錄儲存累積 RGBA、命中體素、原始面法線與材質身分。
- 目前世界空間命中點透過上一個完成幀的相機基底／FOV 投影至前一幀像素座標。
- 只有重投影紀錄仍指向相同體素／材質／法線時才接受歷史；遮擋解除與幾何變更立即退回目前樣本。
- 任何選取區段／revision 場景上傳都會停用該幀的歷史重用，因此即時方塊編輯不會與過期幾何混合。
- 時間模式每幀輪流使用四個 P9 面積太陽樣本之一，以權重 `0.80` 混合接受的歷史，讓靜止像素在每幀只使用一條陰影射線時仍能跨幀收斂。
- 跨幀 Vulkan 緩衝區障壁除同步目前上傳傳輸外，也讓前一次 compute 歷史寫入對下一次 compute dispatch 可見。
- Apple M4 執行時確認靜止收斂、穩定相機移動與即時幾何更新後正確拒絕歷史：**通過**。

<a id="p11---spatial-denoising"></a>
## P11 - 空間降噪
狀態：**Apple M4／MoltenVK 已完成**。

於 `0.1.0-alpha.17`／`0.1.0-alpha.18` 驗證：
- 加入專用 `Spatial Denoise` F8 模式。
- 重用 P10 不可變的前幀歷史讀取緩衝區，不需額外儲存配置、CPU 讀回或 Vulkan dispatch。
- 啟用任何空間濾波前，重投影仍會執行嚴格的 P10 中心驗證，確認體素／材質／法線相同。
- 重投影有效後，從前一個歷史緩衝區收集 3x3 鄰域。
- 只有材質 ID 與面法線符合目前命中，且每個體素座標差距至多一格時，才接受鄰近樣本。
- 中心、軸向及對角樣本使用依序降低的空間權重；額外的體素距離權重抑制跨方塊塗抹。
- 空間濾波後的歷史使用既有 P10 時間歷史權重 `0.80`，與目前輪替的 P9 樣本混合。
- `Temporal History` 仍可供直接 A/B 比較；切換時兩種直接光時間模式可共用有效歷史鏈。
- 場景變化仍依 P10 規則使歷史重用失效，因此放置／破壞的方塊不會與過期幾何模糊混合。
- Apple M4 執行時視覺驗證確認空間降噪路徑可用：**通過**。

<a id="p12---1-bounce-diffuse-gi"></a>
## P12 - 一次反彈漫射 GI
狀態：**已實作／CI 通過；Apple M4 執行時畫面驗證待完成**。

為 `0.1.0-alpha.19` 實作：
- 每次提交幀為每個主要命中像素加入一條餘弦加權漫射半球次要射線。
- GI 樣本序列使用像素座標及幀索引低 8 位元，使樣本跨幀變化；P9 方向取樣仍使用其 4 樣本遮罩。
- 次要漫射射線重用穩定的雜湊體素場景與 3D DDA 路徑，基準 GI 距離上限為 `48` 格。
- 次要表面輻亮度估計結合命中材質顏色、其發光 RGB，以及朝既有方向除錯光源的可見性。
- 一次反彈貢獻由主要材質顏色調制，基準強度為 `0.65`。
- 加入只看一次反彈項的 `Indirect GI` 模式，以及輸出直接光＋局部光＋間接光的 `GI Composite` 模式。
- `GI Composite` 是 P12 驗證預設模式。
- P12 模式重用 P10 時間重投影與 P11 感知邊緣的 3x3 空間歷史濾波。
- 歷史相容性現已明確定義：`Temporal History`／`Spatial Denoise` 可共用直接光歷史鏈；`Indirect GI` 與 `GI Composite` 只重用相同輻亮度模式的歷史。切換不相容模式會立即使歷史失效。
- 即時場景變化仍停用變更幀的歷史重用，保留 P10 對幾何更新的拒絕行為。
- Java／測試／CI 開發 JAR 建置：**通過**。

執行時驗收關卡：
- 在亮表面旁的較暗垂直牆／地板附近使用 `Indirect GI`，確認沒有直接光的位置出現可見的一次反彈光。
- 確認遮擋角落不會收到明顯不可能的光，也沒有亮條穿過實心體素邊界。
- 固定相機並確認 GI 雜訊會在數幀內收斂，不會一直完全隨機。
- 比較 `Indirect GI` 與 `GI Composite`，確認純間接模式沒有直接／局部光。
- 在 `GI Composite` 中放置／破壞方塊，確認過期間接光被拒絕，而非以殘影穿過變更的幾何。
- 確認日誌包含 `P12 one-bounce GI READY`，且沒有 shaderc／Vulkan／MoltenVK 錯誤。

這是第一個有實質內容的公開 Alpha 目標。

<a id="p13-p16---scene-quality-baseline"></a>
## P13-P16 - 場景品質基準
狀態：**截至 Alpha 41 已實作；剩餘執行時驗證依各里程碑而異**。

已實作的基準：
- P13 太陽／天空／維度環境光照，包含 Alpha 40 程序化月亮、已解析的八階月相及確定性星空。
- P14 混合方塊幾何：精簡圖元、通用 `BlockStateModel` 網格，以及 P14D 方塊實體 `Model`／`ModelPart` 擷取。
- P15 透明／染色玻璃透射由太陽／月亮／天空／局部光／GI 路徑共用。
- P16 在獨立 compute pass 執行有界粗糙／金屬反射，具獨立失敗語意。
- Alpha 38 持久保存、依驅動／裝置區分的 Vulkan 管線快取。
- Alpha 41 明確的 Vulkan 裝置／互通／管線就緒狀態機；不會錯誤宣告渲染器已就緒。

Alpha 41 後已知的幾何／材質缺口包括動態世界實體、精確流動／斜坡流體表面、紋理 alpha 輪廓、專用渲染器命令類型及資源包／PBR 材質資料。

<a id="p17---dynamic-entities-010-alpha42"></a>
## P17 - 動態實體（`0.1.0-alpha.42+`）
狀態：**已實作／CI 通過；核心 Player／LivingEntity 路徑已部分完成執行時驗證，覆蓋範圍／精度後續工作仍在**。

P17A — 擷取＋CPU 廣相位：**已實作／CI 通過**
- Player／一般 `LivingEntity` 範圍會擷取渲染器解析出的 Minecraft `Model` 幾何。
- 暫存渲染狀態綁定至穩定的 `(dimension, Entity.getId())` 身分。
- 保留的快照不可變、不含 Minecraft 物件，並以雙精度保留 CPU 絕對世界座標。
- 實體 AABB 分派至相交的 16x16x16 區段，候選列表有界且具明確溢位診斷。
- CI 會將 Minecraft 26.2 實體／mixin 描述子與實際客戶端執行時類別核對。

P17B — 有界 Vulkan 場景 ABI＋上傳：**已實作／CI 通過**
- 第一個量測容量基準為 256 個動態實體描述子、65,536 個實體 quad、512 個區段候選雜湊 bucket，以及每區段 32 個候選。
- GPU 描述子使用整數區段原點加區段局部浮點數，以保留遠世界精度。
- 實體資料佔用既有像素／P14 區域後方獨立的場景尾端；32 位元體素紀錄不變。
- 實體姿態／移動／生命週期 revision 只重新打包並複製 P17 尾端，不重新上傳靜態區段體素。
- 在 P17 命中身分整合進歷史驗證前，實體場景變動會保守停用該幀的時間歷史讀取。

P17C — 共用最近命中整合：**已實作／CI 通過；執行時驗證進行中**
- 動態實體三角形與靜態體素／模型幾何依最近射線距離競爭。
- 共用命中路徑編譯至主要可見性與 P16 反射，並透過共用追蹤入口由陰影／GI／環境使用端重用。
- 此路徑完成執行時驗證前，Alpha 42 的畫面尚不完整。

P17D — 通用實體材質 ABI：**已實作／CI 關卡通過；精度覆蓋仍待完成**
- 通用 albedo／發光紋理取樣及光學純量透過實體材質 ABI 以資料驅動。
- 蜘蛛／洞穴蜘蛛眼睛發光已完成執行時驗證，無須蜘蛛專用 shader 分支。
- 剩餘工作包含皮膚／紋理 alpha 命中拒絕、盔甲／裝備、特定渲染層材質及非 Model 渲染器類型。

P17 主要設計／執行時驗收關卡：[`P17_DYNAMIC_ENTITIES.md`](technical/P17_DYNAMIC_ENTITIES.md)。

<a id="p14e---exact-fluid-geometry-010-alpha43"></a>
## P14E - 精確流體幾何（`0.1.0-alpha.43`）
狀態：**已實作／CI 通過；首次容量修正後 Apple M4 執行時重新驗證待完成**。

- Minecraft 26.2 `FluidRenderer` 解析的面是水／熔岩幾何的事實來源。
- P14E-A 渲染器擷取已在 Apple M4 啟用，並在世界內擷取到流動熔岩。
- P14E-B 使用 Fluid ABI v2、精確方塊座標查找及獨立有界 GPU 尾端。
- 首次 Apple M4 執行在 `17,216 / 16,384` 個格子暴露全維度快取打包錯誤；修正後 GPU 打包透過 P5 有序最近／駐留區段視窗篩選。
- 若極端駐留視窗仍超過固定預算，會保留較近的流體格子、丟棄較遠格子並警告，而非停用渲染器。
- 非駐留流體快取的 revision 不再觸發多餘的流體尾端上傳或時間歷史失效。
- P14E-C 精確三角形參與 full base／P17／P16 shader 變體使用的共用最近命中路徑。
- P14E-D 水透射使用不含光照的 Minecraft 流體色調；水反射使用同一精確表面／法線；熔岩為發光／不透明。
- 剩餘關卡是世界內幾何／光學驗證：斜坡、瀑布／熔岩瀑布、區段邊界、含水方塊共存、即時更新、水下轉換、透射／反射及有界診斷。

P14E 主要設計／執行時紀錄：[`P14E_EXACT_FLUID_GEOMETRY.md`](technical/P14E_EXACT_FLUID_GEOMETRY.md)。

<a id="p18---resource-pack--labpbr-integration"></a>
## P18 - 資源包／LabPBR 整合
狀態：**P18A／P18B／P18C 已實作／CI 通過；執行時視覺驗收與 P18D 精度後續工作仍待完成**。

已實作的基準：
- 保留渲染器解析的 sprite 身分與 sprite 局部 UV；
- LabPBR 1.3 法線／AO／高度與鏡面／粗糙度／F0／金屬／發光解碼契約；
- 有界 GPU PBR 紋理場景與完整立方體表面表；
- full base 與 P16 反射路徑共用 PBR 著色；
- 對通用紋理幾何，射線可見 alpha 為零的孔洞，並對中間 alpha 使用隨機覆蓋；
- 動畫 albedo／法線／鏡面影格順序與時間，按遊戲 tick 選擇並繼承輔助貼圖時間線；
- 分離表面發光，使發光紋理／材質規則不會強制整個方塊模型發光。

剩餘：
- P18D 方塊實體與實體材質精度；
- 盔甲／裝備／特定渲染層的材質身分；
- 以具代表性的 LabPBR 資源包進行更廣泛的執行時畫面驗收；
- `interpolate:true` 的次 tick 插值，以及 P18E 高度／POM／次要色頻仍延後。

主要文件：[`P18_RESOURCE_PACK_LABPBR.md`](technical/P18_RESOURCE_PACK_LABPBR.md)。

<a id="current-execution-order"></a>
## 目前執行順序

```text
Alpha 59 目前基準
  -> 剩餘 P14D／P14E／P17／P18 執行時與覆蓋驗收關卡
  -> 主要命中／G-buffer 與反射／GI 效能架構
  -> GL4 遊戲光照效能分析／GL5 強化
  -> P19+ 硬體 RT／ReSTIR／自適應取樣／動態解析度
```

<a id="p19---optional-hardware-rt-and-advanced-sampling"></a>
## P19+ - 選用硬體 RT 與進階取樣
- 依功能偵測 Vulkan 加速結構與 RT 管線。
- Compute 後端仍可用並受支援。
- 只有基準渲染器穩定後才考慮 ReSTIR／自適應取樣／動態解析度／升頻。

<a id="alpha-47-performance-probe"></a>
## Alpha 47 效能探測

Alpha 47 加入 F9 pass 分離探測，用於分析即使內部解析度 50%、GI Low、Shadow Low 且反射停用時仍持續約 17 FPS 的問題。F9 依 Normal -> Hard Shadow -> Local Lights -> Indirect GI -> GI Composite 循環。每個模式捨棄 10 次暖機完成結果，平均 30 筆從提交到完成的樣本，再記錄平均毫秒與有效 Totem FPS。這刻意量測目前限制新 Totem dispatch 的單幀執行中 fence 完成時間區間。

針對 132k 字元統一 full-base shader 的 Osize 實驗在執行前遭否決，因 shaderc 最佳化失敗並發生 SPIR-V ID 溢位。下一個架構決策因此取決於 pass 分離量測，而不是假設最佳化器程式碼生成能挽救巨型 shader。

<a id="alpha-48-p17-split-upload"></a>
## Alpha 48 P17 分割上傳

Alpha 48 針對 Alpha 47 效能探測揭露的 CPU／上傳端問題。動態實體姿態變更不再重新打包穩定的實體材質紋理。P17 上傳拆成 metadata、實際使用的紋理 texel 與實際使用的 quad 範圍，而非跨固定保留的 262,144 texel 紋理池複製一整段連續範圍。僅幾何變更時保留材質描述子與紋理資料，只複製 metadata 和作用中的 quad。效能探測日誌也包含最近一次 P17 CPU 打包時間與上傳 byte 數。

<a id="alpha-49-p17-contiguous-upload-regression-fix"></a>
## Alpha 49 P17 連續上傳效能回歸修正

Alpha 48 分離的 P17 metadata／紋理／quad flush＋copy 路徑使 Apple Silicon／MoltenVK 執行效能退步。Alpha 49 恢復單一連續 P17 GPU 上傳範圍，與已驗證的 Alpha 47 提交形態一致，同時保留 Alpha 48 在僅姿態更新時跳過實體材質紋理重新取樣的 CPU 最佳化。效能探測持續記錄 P17 打包時間與連續上傳 byte 數。

<a id="alpha-50-secondary-gi-visibility-experiment"></a>
## Alpha 50 次要 GI 可見性實驗

Alpha 50 測試將次要 GI 的天空／太陽／月亮可見性合併成一次保守透射查詢。建置通過 CI，但因執行時效能退步，未成為採納的效能基準。因此在 Alpha 51 世界接管變更之前，採納的最佳化基準仍是 Alpha 49。Alpha 50 實驗保留為證據：在測試場景中，單純減少次要可見性射線並非主要瓶頸。

<a id="alpha-51-direct-world-takeover"></a>
## Alpha 51 直接世界接管

Alpha 51 移除暫時性的 HUD 覆蓋呈現路徑。Minecraft 26.2 世界擷取仍每幀執行，並從 END_EXTRACTION 提交 Totem compute；但完整 Totem 幀可用後會取消 LevelRenderer 繪製階段。最新 Totem 輸出在後續手部／HUD／GUI 階段之前直接 blit 至 GameRenderer.mainRenderTarget。因此 F1 只隱藏 HUD／GUI，不得露出下方原版世界。啟動、重新編譯與渲染器失敗狀態會保留原版世界繪製作為備援，直到接管就緒。輸出／歷史資源現在符合作用中的內部解析度，不再配置 HIGH 解析度補齊的呈現紋理。

<a id="alpha-52-world-takeover-presentation-orientation"></a>
## Alpha 52 世界接管呈現方向

Alpha 52 保留 Alpha 51 直接 LevelRenderer 接管，只翻轉最終呈現列來修正 Vulkan／世界目標的垂直方向。射線產生、時間歷史與重投影仍使用原始邏輯像素座標；分割的 P16 反射 pass 在加入反射輻亮度前使用同一翻轉呈現索引。

<a id="alpha-53-fullscreen-rt-pixel-budgets"></a>
## Alpha 53 全螢幕 RT 像素預算

Alpha 53 修正直接世界接管後的全螢幕效能縮放。內部解析度預設不再是桌面 framebuffer 無上限的百分比：LOW 維持 50%，上限為 512x288 等量像素預算；BALANCED 維持 67%，上限為 768x432；HIGH 維持原生解析度，上限為 1280x720。較小／視窗化 viewport 仍使用百分比；較大全螢幕 viewport 會放大有界 Totem 輸出，不再讓光線追蹤 dispatch 成本隨桌面解析度倍增。

<a id="alpha-54-reflective-material-fallback"></a>
## Alpha 54 反射材質備援

Alpha 54 修正 P16 反射 pass 停用，或渲染目標調整大小後暫時不可用時，反射／金屬材質變黑的問題。現在只有反射 pass 實際啟用時，P18 才會抑制金屬漫射能量。Header word 46 現在表示反射 pass 的有效可用狀態（使用者設定啟用且 P16 已綁定／就緒），使反射關閉與反射綁定中的狀態保留可見的漫射備援，不會將金屬表面歸零。

<a id="alpha-55-inline-metallic-fallback"></a>
## Alpha 55 內聯金屬備援

Alpha 55 保留 Alpha 54 反射關閉時的金屬備援，但從 full-base shader 熱路徑移除輔助函式呼叫。正式 full-base shader 以 shaderc O0 編譯，無法保證輔助函式會內聯。環境、GI、局部光與合成路徑現在直接使用 uniform 表達式 `1.0 - metallic * float(scene.data[46])`，讓反射關閉時金屬仍可見，又不會在每個著色表面加入函式呼叫邊界。

<a id="alpha-56-integrated-video-settings"></a>
## Alpha 56 整合影像設定

Alpha 56 將 Totem Lumen 執行時渲染器控制直接移入 Minecraft 影像設定列表。Totem 總開關始終可在此使用。啟用 Totem Lumen 時，僅影響被取代世界渲染器的原版控制會鎖定：圖形預設、平滑光照／環境光遮蔽、實體陰影、雲模式／範圍、天氣半徑、cutout 樹葉、改良透明、區段淡入及原版紋理濾波。渲染距離、模擬距離、實體距離與顯示／介面控制仍可調整，因為它們仍影響場景可用性或非世界畫面呈現。停用 Totem 會立即重新解鎖原版渲染器控制。

<a id="alpha-57-gi-quality-and-ray-distance-tuning"></a>
## Alpha 57 GI 品質與射線距離調整

Alpha 57 將 GI 取樣從共用陰影品質 enum 分離，使 GI 等級可獨立調整：LOW=1 個樣本、BALANCED=2、HIGH=3；陰影品質仍為 1／2／4 個樣本。射線距離由 64／128／256 格調整為 32／64／96／128 格，預設 64 格。載入既有設定時，超過 128 的值限制為 128。

<a id="alpha-58-render-profiles"></a>
## Alpha 58 渲染模式

Alpha 58 將 Totem 渲染器開關改為持久化的渲染模式選擇器：Minecraft 或 Totem Lumen。模式變更時重建影像設定。Minecraft 模式顯示一般原版渲染器控制，不顯示 Totem 專用品質控制。Totem Lumen 模式從原生影像設定選項陣列篩掉只影響原版世界渲染的選項，並加入 Totem GI、陰影、射線距離、內部解析度、反射、時間累積及降噪控制。共用顯示／介面控制及渲染／模擬／實體距離在兩種模式都可使用。若沒有 renderProfile，會自動遷移舊 rendererEnabled 設定。

<a id="alpha-59-native-quality--performance-integration"></a>
## Alpha 59 原生 Quality & Performance 整合

Alpha 59 移除影像設定中額外的 Rendering 和 Totem Lumen 區段標題。渲染模式選擇器與所有 Totem 專用品質控制直接插入 Minecraft 原生 Quality & Performance 標題下方。Minecraft 模式顯示一般原版品質控制；Totem Lumen 模式只篩掉由 Totem 取代的世界渲染控制，並在同一原生區段插入 GI、陰影、射線距離、內部解析度、反射、時間累積及降噪控制。Minecraft 26.2 verifier 現在會檢查 VideoSettingsScreen 的 quality／display／preference 選項方法與 addOptions 注入描述子。
