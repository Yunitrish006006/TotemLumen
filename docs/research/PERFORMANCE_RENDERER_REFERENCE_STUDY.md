<a id="performance-first-renderer-reference-study"></a>
# 以效能為優先的渲染器參考研究

日期：2026-10-11

本研究在繼續實作 U2 前回答一個特定問題：既有 Minecraft 渲染器與 shader pack 如何控制視覺效果的成本，以及哪些想法適用於 Totem Lumen 的 Vulkan／MoltenVK 渲染器？本文是架構證據，不是 FPS 比較。下列各專案的描述來自其自身文件或原始碼；對 Totem Lumen 的建議則明確標為結論。

<a id="what-other-renderers-actually-do"></a>
## 其他渲染器實際採用的方式

| 專案 | 主要渲染策略 | 重要的效能控制 | 可借鑑之處 |
| --- | --- | --- | --- |
| Sodium | 保留區塊區段，以區域管理 GPU 資源及繪製列表，提交前依圖形、視錐、遮擋與霧進行可見性判斷。目前原始碼也執行非同步裁剪、拒絕過期的相機局部結果、優先重建附近區段，並依量測到的幀時間限制上傳預算。 | 提前裁剪面、霧、區段與實體；只更新可見的動畫紋理；限制同時處理的幀數；區分重要與延後的區塊工作。 | 保持場景駐留穩定並由可見性驅動；只重建或上傳變動部分，不能讓舊相機結果成為目前結果。 |
| Iris shader 管線 | 將幾何光柵化至 `gbuffers`／陰影 pass，再對紋理及緩衝區執行延遲、合成及 compute 工作。支援較小的中間緩衝區，並保留背面、視錐、遮擋和陰影裁剪。 | 每個 pass 各自設定解析度、裁剪與有界的陰影範圍；昂貴效果使用已確定的主要可見性。 | 優先考量效能的光照渲染器應重用主要深度／材質／法線資料；次要光照不必重新尋找每個主要命中。 |
| Complementary Reimagined | 以彼此獨立的功能預算組成品質設定；公開設定分別調整陰影距離、反射、雲、細節與彩色光體素體積。 | 反射可用半解析度；陰影距離分級；低品質設定停用昂貴的實體陰影與世界空間反射；彩色光體積大小依設定限制。 | 品質設定應調整實際佔用成本最高的子系統，不應在未診斷時全面降低畫質；空間體積與射線效果需要獨立預算。 |
| VulkanMod | 以 Vulkan 取代 OpenGL 渲染器，並將降低 CPU／GPU 額外負擔、最佳化地形繪製迴圈、區段裁剪、區塊建置及實體列為主要收益。 | 減少提交負擔，並在繪製前排除區段。 | 單用 Vulkan 並不等於最佳化；保留資料、批次提交與裁剪決定 API 優勢能否保留下來。 |
| Nvidium | 取代 Sodium 地形後端，以 NVIDIA 專有功能繪製大量地形；需要 Turing 或更新的 NVIDIA 硬體。 | GPU 驅動、廠商專屬的地形路徑。 | GPU 驅動繪製／壓縮的構想可參考，但強制要求 Nvidium 類型功能不相容 Totem Lumen 的 MoltenVK 與可攜 Vulkan 基準；此類加速必須依能力啟用。 |
| Distant Horizons | 附近地形正常繪製，正常視距外使用簡化 LOD 地形。近期官方版本日誌記錄四叉樹、以玩家為中心的更新優先順序、相機後方裁剪、自動重疊／淡化及減少節點更新。 | 距離階層、遠距粗略表示、相機相關優先順序，以及不同表示方式間受控的轉換。 | 不應無限擴大同一份全解析度體素表示；應使用精確近景、粗略遠景及穩定的重疊／淡化策略。 |
| Minecraft PTGI 參考包 | 使用混合光柵管線，在陰影 pass 將體素寫入有界均勻網格，並執行全螢幕路徑追蹤 GI、對不含反照率的 GI 訊號執行 SVGF、運動緩衝區／重投影與最終 TAA。作者記錄 1 SPP／2 次反彈會閃爍，6 SPP／4 次反彈的成本大幅提高。 | 在空間及時間上降噪獨立光照訊號；限制體素範圍；提供樣本數與反彈次數的取捨。 | 少射線 GI 需要時間重建，但無法修復不穩定的幾何身分、遠距鋸齒或缺失的運動／遮擋解除資料。 |

<a id="primary-source-evidence"></a>
## 主要來源證據

- [Sodium `RenderSectionManager`](https://github.com/CaffeineMC/sodium/blob/dev/common/src/main/java/net/caffeinemc/mods/sodium/client/render/chunk/RenderSectionManager.java) 管理持久區段／區域狀態、非同步裁剪、相機結果驗證、繪製列表、量測後的上傳預算及附近任務優先順序。[Sodium 選項說明](https://github.com/CaffeineMC/sodium/blob/dev/common/src/main/resources/assets/sodium/lang/en_us.json)記錄面／霧／實體裁剪、僅更新可見紋理動畫、限制預先渲染及持久映射。
- [Sodium `OcclusionCuller`](https://github.com/CaffeineMC/sodium/blob/dev/common/src/main/java/net/caffeinemc/mods/sodium/client/render/chunk/occlusion/OcclusionCuller.java) 以距離／視錐／可見性測試走訪相連區段，並使用一致的由近至遠菱形順序，而非每幀排序無序集合。
- [Iris 程式順序文件](https://github.com/IrisShaders/docs/blob/main/src/content/docs/current/Reference/Programs/overview.mdx)區分幾何 pass 與延遲／合成／compute pass。[Iris 渲染屬性](https://github.com/IrisShaders/docs/blob/main/src/content/docs/current/Reference/Shaders.Properties/rendering.mdx)說明中間緩衝區大小及背面、視錐、遮擋與陰影裁剪。
- [Complementary 公開品質設定](https://github.com/ComplementaryDevelopment/ComplementaryReimagined/blob/main/shaders/shaders.properties)分別限制陰影距離、反射品質及彩色光體積。[選項說明](https://github.com/ComplementaryDevelopment/ComplementaryReimagined/blob/main/shaders/lang/en_US.lang)提供半解析度反射，並提醒實體陰影可能占據主要幀成本。
- [VulkanMod 官方儲存庫](https://github.com/xCollateral/VulkanMod)將減少 CPU／GPU 額外負擔、區段裁剪及繪製迴圈、區塊建置與實體最佳化列為渲染器功能。
- [Nvidium 官方儲存庫](https://github.com/MCRcortex/nvidium)說明其高吞吐量替代 Sodium 後端，以及 Turing 或更新 NVIDIA 硬體的需求。
- [Distant Horizons 官方儲存庫](https://gitlab.com/distant-horizons-team/distant-horizons)定義近距完整地形與遠距 LOD 的分工。[官方版本日誌](https://gitlab.com/distant-horizons-team/distant-horizons/-/releases)記錄四叉樹替換、以玩家為中心的更新順序、相機裁剪及轉換工作。
- [Minecraft PTGI 官方儲存庫](https://github.com/MahoganyTown/Minecraft-PTGI)記錄有界體素網格、獨立 GI 訊號、SVGF、時間重投影、TAA，以及低樣本數與遠距幾何的畫質／效能限制。

<a id="totem-lumen-comparison"></a>
## 與 Totem Lumen 比較

目前 P5 渲染器有兩個相互關聯的容量限制：

- `MAX_SECTIONS = 128` 控制精確的 16x16x16 駐留體素區段。
- `LOOKUP_CAPACITY = 128` 使用開放定址表查找相同的駐留區段。

在已觀察到的 `128/128` 駐留狀態下，查找表負載因子達到 1.0，`lookupMaxProbe` 達到 84。單純增加駐留數會使每個區段在光照／材質尾端資料之前增加 16 KiB 精確體素儲存；相較之下，只將查找容量與駐留容量分開的成本很低：四個 word 一組的 bucket 從 128 增至 256，只增加 2 KiB。因此增加查找餘裕是低風險的第一步，但不能解決世界覆蓋範圍。

更大的視覺問題是選取穩定性。`nearestSections()` 從無序場景集合複製資料，只按浮點距離排序後截斷至 128 個，沒有完整的同距離鍵值決勝規則、可見性優先、遲滯或被排除區段的表示方式。駐留集合變化會要求全量上傳，而全量上傳會停用時間歷史重用。因此觀察到的結果可能同時包含明顯的區段替換與全畫面雜訊重置。

單純提高 `MAX_SECTIONS` 並非效能優先的答案；這會擴大精確幾何駐留與射線走訪範圍，卻沒有解決選取頻繁變動、遠距品質或各 pass 成本。

<a id="decisions-for-the-implementation-plan"></a>
## 實作計畫的決策

以下是比較後的結論，作為後續微任務順序：

1. **先穩定精確區段駐留。** 使用確定性的完整順序選取區段，在截斷距離附近為目前駐留區段保留容量，並優先處理與相機／視錐相關的區段。小範圍遲滯帶內的移動不得重新洗牌駐留集合。
2. **分離雜湊容量與駐留容量。** 將開放定址查找表維持在量測後的負載因子上限以下；記錄負載因子、最大探測次數、未命中及駐留替換。
3. **局部場景變更時不再使整張時間歷史影像失效。** 攜帶區段／slot 修訂版及螢幕空間遮擋解除資訊，只讓受影響像素或 tile 拒絕歷史。此步在選取穩定後進行，因為身分持續變動時髒區域歷史無法正確。
4. **重用主要可見性。** 保留 Vulkan compute 基準，但將主要命中的深度、法線、材質、alpha／覆蓋與運動身分快取一次；陰影、GI 與反射在語意允許時使用這些資料。P16 不應長期重走同一條主要射線。
5. **分離昂貴訊號與解析度。** 直接光照、GI、反射、透明及最終合成使用獨立預算。GI／反射可採較低內部解析度並重建；UI 與穩定邊緣維持顯示解析度。
6. **加入距離階層。** 精確近景體素仍是射線命中的權威資料；遠景地形應採粗略 clipmap／brick／LOD 表示及穩定的重疊轉換，而非無限制增加精確區段或隨機缺失區塊。
7. **依裝置能力啟用加速。** indirect／mesh／硬體 RT 路徑可加速支援的原生 Vulkan 裝置；可攜 compute 在 MoltenVK 上仍須正確。
8. **以各 pass 的幀時間量測作為畫質取捨依據。** 必要計數器包括 CPU 擷取／選取／上傳時間、GPU 主要射線／GI／反射／resolve 時間戳、駐留變動、查找探測、歷史拒絕比例及各 pass 追蹤像素數。平均 FPS 會掩蓋轉向尖峰及駐留變動。

<a id="revised-bounded-execution-order"></a>
## 調整後的有界執行順序

| 順序 | 微任務 | 對應證據 | 停止邊界 |
| --- | --- | --- | --- |
| R0 | 本參考研究 | 將官方來源發現對應至目前 P5 證據 | 僅文件；不改渲染器／執行時 |
| R1 | 駐留選取穩定性 | 插入順序獨立、完整決勝、視錐優先及截斷遲滯測試 | 不修改時間／色彩路徑 |
| R2 | 查找餘裕與遙測 | 負載因子上限、碰撞／探測／未命中測試及有界記憶體增量 | 不增加精確駐留數 |
| R3 | 駐留變更失效契約 | 區段修訂版到受影響像素／tile 的對應；未變更像素保留歷史 | 修改 shader 前僅定義契約 |
| R4 | 主要命中重用效能分析 | 各 pass 時間戳證明重走成本；單一 ABI 提案涵蓋 P12／P16 使用端 | 沒有證據時不加入光柵備援或降低品質 |
| R5 | 遠距表示研究 | 記憶體／射線成本模型及相容 MoltenVK 的 clipmap／brick 原型驗收條件 | 在證明視覺轉換前不取代精確近景幾何 |

R1 仍是下一個實作任務。相關實作 checkpoint 後進行原生 Vulkan 畫面／FPS 驗證，並繼續遵守單客戶端規則。Apple Silicon／MoltenVK、生命週期及伺服器 RGB 效能分析關卡不變。

<a id="limits-of-this-study"></a>
## 本研究的限制

各專案使用不同 Minecraft 版本、圖形 API 與品質目標，因此其 FPS 數值不能與 Totem Lumen 比較。Nvidium 的廠商專用設計，以及 Iris shader pack 的 OpenGL 專屬實作細節，都僅供模式參考。上述建議仍需 Totem Lumen 的 Java 25／Minecraft 26.3 建置檢查、原生 Vulkan 量測及 Apple Silicon 證據。
