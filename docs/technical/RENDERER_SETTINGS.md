<a id="totem-lumen-renderer-settings"></a>
# Totem Lumen 渲染器設定

<a id="status"></a>
## 狀態

**Alpha 59 渲染 profile 的影片設定整合：已實作／CI 通過；遊戲內操作體驗驗收待完成**

入口：

```text
Options -> Video Settings -> Quality & Performance
```

原生 **Quality & Performance** 區段包含持久化的渲染 profile 選擇器：

```text
Render profile: Minecraft / Totem Lumen
```

Minecraft profile 保留原版世界渲染品質控制。Totem Lumen profile 只移除世界渲染效果被 Totem 取代的原版控制，並在同一區段顯示 Totem 的 GI／陰影／射線距離／內部解析度／反射／時間累積／降噪控制。共用顯示、介面與場景可用性設定在兩種 profile 均保留可見。

原版亮度／gamma 滑桿仍使用 Minecraft 自己的 `Options.gamma()` instance，並與這些控制一起顯示於原生 Quality & Performance 區段；Totem Lumen 不建立第二個亮度設定。

Pipeline 狀態和開發者 Render View 控制仍位於 **Diagnostics & Render View**。

<a id="defaults-and-ranges"></a>
## 預設值與範圍

| 設定 | 可選值 | 預設值 | 執行時效果 |
| --- | --- | --- | --- |
| Render profile | Minecraft / Totem Lumen | Totem Lumen | 選擇由哪個世界渲染器負責呈現，以及顯示哪些品質控制 |
| GI quality | Low / Balanced / High | Balanced | 每幀 1 / 2 / 3 個單次反彈 GI 樣本 |
| Shadow quality | Low / Balanced / High | Balanced | 1 / 2 / 4 條太陽／月亮柔和陰影射線，及每個局部發光面上的 1 / 2 / 4 個樣本 |
| Ray distance | 32 / 64 / 96 / 128 blocks | 64 | 主要／共用場景追蹤距離 |
| Internal resolution | Low / Balanced / High | Balanced | 達預設像素上限前按 50% / 67% / 100% 縮放；LOW 約 512x288、BALANCED 約 768x432、HIGH 約 1280x720 預算 |
| Reflections | Off / On | On | 就緒時啟用獨立 P16 反射 compute pass |
| Water reflections | Off / On | On | 將精確 P14E 水面納入／排除為反射介面 |
| Reflection bounces | 1 / 2 | 1 | P16 疊代反射最大反彈次數 |
| Reflection distance | 16 / 32 / 64 blocks | 64 | 每次 P16 反彈的追蹤距離 |
| Temporal | Off / Fast / Stable | Stable | 不使用 history／16 樣本 history／64 樣本 history；直接 history 權重 0 / 0.65 / 0.80 |
| Denoise | Off / Fast / Quality | Fast | 空間 history 半徑 0 / 1 / 2（1x1 / 3x3 / 5x5 範圍） |

所有值持久儲存於：

```text
config/totem-lumen.properties
```

Profile 滑桿有三個值：純 Minecraft 渲染、具有客戶端計算 RGB 地形光場的 Minecraft 幾何，以及 Totem Lumen。伺服器仍負責遊戲光照查詢並同步世界光源規則，但不串流視覺 RGB 光場。沒有 `renderProfile` 的舊設定會自動從舊的 `rendererEnabled` boolean 遷移。先前 Alpha 59 的 `renderProfile=MINECRAFT` 值遷移為 `MINECRAFT_RGB`；舊 `reflectionBounces=0` 仍解讀為停用反射。

在 `MINECRAFT_RGB` 中，已載入的方塊光源在客戶端傳播三個 0–15 色頻。地形四邊形保留 Minecraft/Indigo 幾何、貼圖和 alpha；RGB 頂點顏色承載方塊與天空照明，中性全亮 lightmap 查找可防止 Minecraft 的純量方塊光將地形變白。移除光源後，系統在 tick 預算內重新計算鄰近貢獻，再發布完成的局部區域，不暴露中途清除狀態。只有變更的 mesh section 和頂點插值所需的邊界鄰居標為髒。主世界日光使用原版天空光係數、天空色、環境色、亮度設定和 lightmap 響應。平滑天空光等級在相鄰 lightmap 項目間插值；暮光混回 RGB 夜間 palette。因天空 RGB 烘焙到地形頂點，時間／天空 epoch 變更會將已知收到天空光的已載入 section 排入有界更新佇列，近處優先；不會一次使所有已編譯幾何失效。一般火把使用紅色略少的暖白備援，靈魂火把與紅石火把保留各自 palette。亮起的紅石礦及深層紅石礦以紅石火把紅作為發光顏色；未亮礦石仍不發光。

伺服器與客戶端傳播在既有 16-bit 欄位中以 RGB 儲存光的色彩比例、以 A 儲存衰減。A 是光照強度，不是貼圖透明度，因此暖色火把的暗邊不會留下純紅邊緣。這也改變伺服器遊戲光照查詢使用的 RGB 光場。粒子、流體和部分非地形渲染系列仍使用自己的照明；此 profile 並未完整取代 Minecraft 照明 pipeline。

在 Indigo 地形上，平滑光照以浮點數從鄰近光 voxel 插值得到每個四邊形頂點的有效 RGB。它不會將表面平均值重新四捨五入成四位元 RGBA，因為那曾造成明顯色塊。關閉平滑光照時，四邊形使用單一未混合的方塊／面值；保留貼圖原本的頂點 alpha。

<a id="rgb-source-combination"></a>
## RGB 光源合成

在每個著色位置，先計算各光源的距離衰減與適用的可見性或遮擋。對所有光源分別取紅、綠、藍貢獻最大值，三個最大值可以來自不同光源。兩盞相同且重疊的光應產生與一盞相同的直接照明。例如 `(0.8, 0.2, 0.0)` 和 `(0.3, 0.1, 0.7)` 的貢獻無論順序都應得到 `(0.8, 0.2, 0.7)`。

伺服器遊戲光場已逐色頻合併傳播候選。Minecraft RGB 在每個地形樣本處逐色頻合併手持與放置光源。隨附預設照明資料包使用 1.0 亮度倍率。Totem Lumen 局部光源與 Raster Ray 直接光預覽仍使用各自既有的渲染器合成方式。Minecraft Pure 使用原版世界照明。

<a id="held-lighting"></a>
## 手持照明

Minecraft RGB 讀取 48 格內玩家及生物的主手與副手裝備，並以與放置方塊相同的發光規則解析發光方塊物品和熔岩桶。Totem Lumen 伺服器可以停用手持照明。僅提供裝備快照的舊伺服器維持原本的光源清單；原版伺服器不需要 mod 即可支援客戶端效果。手持照明不影響生怪。

當估計的手部位於不透明方塊內時，光從持有者所在的一側開始。移動會在下一次 client tick 更新光源 cell。傳播與地形 mesh 更新以增量方式執行，因此較遠表面可能較晚跟上。實心方塊阻擋泛洪傳播，開口允許光通過。手持與放置光源在地形著色前逐色頻合併。人造照明超過 75% 時使用平滑 roll-off，保留亮部漸層；暈影在鏡頭眼部取樣合併光場。

世界中的玩家與生物模型，包括第一人稱空手手臂，會取樣 RGB 光場。大型世界模型在 mesh 上插值有界網格的擷取顏色。一般圖層保留材質色、透明度和方向性陰影；發光圖層保留自身光照。Minecraft Pure 略過手持光擷取。`TOTEM_LUMEN` 將相同移動光源上傳到 Vulkan 場景中四筆保留光源記錄並直接著色，移動時不需重新打包靜態 section。每個客戶端影格最多呈現附近四盞手持光；封包上限為十六盞。發光方塊物品解析出的模型也使用全亮 lightmap 座標，因此手持或掉落的火把／燈籠表面會像對應的放置光源一樣可見，而不只是照亮附近幾何。非發光物品維持傳入的 lightmap。

<a id="runtime-abi"></a>
## 執行時 ABI

目前 96-word 場景標頭承載執行時品質／狀態欄位，不擴大逐 voxel 記錄。

| Word | 意義 |
| ---: | --- |
| 7 | 以 float bits 表示的主要／共用射線距離 |
| 42 | 反射反彈次數（1..2） |
| 43 | 以 float bits 表示的反射距離 |
| 44 | 每幀 GI 樣本數（1/2/3） |
| 45 | 太陽／月亮陰影樣本數（1/2/4） |
| 46 | 實際反射 pass 啟用旗標（使用者啟用且 P16 就緒） |
| 47 | 精確水面反射開關 |
| 48 | 時間 history 樣本上限（0/16/64） |
| 49 | 以 float bits 表示的直接時間 history 權重 |
| 50 | 空間降噪半徑（0/1/2） |

改變執行時設定會遞增渲染器設定 revision。P5 在下一幀使 temporal history 失效，避免品質／範圍變更與不相容的 history 混合。

<a id="internal-resolution-ownership"></a>
## 內部解析度的所有權

Alpha 53 將內部解析度由無上限的視窗百分比，改為百分比加每個預設的像素預算，避免全螢幕桌面解析度使光線追蹤工作量倍增。

目前預算：

- LOW：50% 縮放，上限約為 512x288 等效像素數；
- BALANCED：67% 縮放，上限約為 768x432；
- HIGH：原生縮放，上限約為 1280x720。

視窗低於上限時正常使用設定百分比；超過時按像素預算比例的平方根縮小寬度，同時保留視窗長寬比。

Alpha 51 也移除了舊 HUD overlay 呈現模型。渲染／history 資源現在符合啟用的內部尺寸。Totem compute 輸出直接呈現至 Minecraft 主 render target，只有完整 Totem 影格就緒後才取消原版 level 繪製。

影響：

- 改變全螢幕／視窗尺寸可改變使用中的內部尺寸，同時不會無限制放大 RT 工作量；
- framebuffer 超出預設預算時，最終螢幕影像是有界 Totem 輸出的升頻結果；
- F1 只影響 HUD／GUI，不會顯露 Totem 下方的第二個原版世界；
- 內部解析度變更仍會重建依大小而定的輸出／history 資源，但不需修改 shader 原始碼。

<a id="shadow-ordering"></a>
## 陰影順序

執行時太陽／月亮柔和陰影取樣刻意安排在 **P15 玻璃透射之後**：

```text
P12/P13 lighting
  -> P14 geometry
  -> P13 sky occlusion
  -> P15 colored transmission
  -> runtime shadow-quality sampling
  -> P14E / P17 staged geometry and optics
```

這保留 P15 染色玻璃來源 marker，並對選定的 1/2/4 個方向樣本平均 RGB 透射，而不是以二元可見性取代玻璃。

局部發光方塊不再視為中心點光源。對每個接收者，渲染器選擇朝向它的方塊面，並在該面評估 1 / 2 / 4 個樣本。每個樣本各有接收者 cosine、發光者 cosine、距離衰減及 P15 RGB 可見性／透射射線。相同 Shadow Quality 設定同時控制日月柔和陰影與局部發光面取樣。

<a id="startup-and-recompile-fallback"></a>
## 啟動與重新編譯備援

Totem Lumen 不再將簡化的 bootstrap 渲染器作為玩家可見的呈現方式。

- Vulkan bootstrap 和完整 P12-P18 材質感知 base 編譯期間，或選擇 Minecraft render profile 時，Minecraft 正常世界渲染保持可見。
- 保留玩家目前選擇的資源包；Totem Lumen 不強制重新載入或取代玩家資源包。
- Bootstrap 程式只用於建立編譯完整渲染器所需的即時 Vulkan 場景／儲存契約。
- 完整 base pipeline 就緒**且**完整 Totem 影格完成之前，Totem 不取消原版 level 繪製。
- 完整 base 編譯失敗時，Minecraft 正常渲染器在該 session 剩餘期間仍可使用。
- 按 **Recompile Renderer Pipelines** 後，呈現所有權交還 Minecraft，直到替換的完整 base 影格就緒。
- P17 動態實體追蹤是統一正式 base 的一部分；只有 P16 反射仍是獨立可選的分階段 pipeline。

這提供預期的「先顯示一般 Minecraft，進階光照就緒後再顯示」啟動路徑，不需耗費資源重新載入。

<a id="compile-acceleration"></a>
### 編譯加速

渲染器編譯分成**準備**與**場景綁定**：

- 先準備小型 Vulkan bootstrap，讓 Minecraft 保持回應；
- Vulkan 裝置／bootstrap 一就緒，即使玩家仍在選單，也開始編譯完整 GI／天空／幾何／材質 pipeline；
- 玩家／實體最近命中追蹤直接編譯進相同完整光照 pipeline，因此 MoltenVK 不必編譯第二個近乎重複、超過 100k 字元的 base shader；
- 統一完整光照 pipeline 準備完成後，獨立反射 pass 開始背景預熱；
- 進入世界時配置場景 storage buffer，並將已準備的 pipeline 綁定至它，不必從頭開始昂貴的驅動編譯。

跨啟動使用兩種持久快取：

```text
cache/totem-lumen/spirv/v1/<source-hash>.spv
cache/totem-lumen/vulkan-pipelines/<gpu-driver-identity>.bin
```

SPIR-V 快取以完整產生的 GLSL 原始碼、目標環境和最佳化模式為鍵，因此任何 shader 變更只自動使受影響項目失效。Vulkan pipeline cache 以 vendor／device／driver／pipeline-cache UUID 為鍵，在客戶端 session 生命週期中由所有 Totem compute pipeline 共用。

日誌回報 SPIR-V HIT/MISS、Vulkan pipeline-cache session HIT/MISS 及逐 pipeline 驅動建立時間。這些時間是判斷後續應優化 shader 產生或 MoltenVK/Metal 編譯的基準。

共用 Vulkan pipeline cache 不會序列化整個 `vkCreateComputePipelines` 呼叫。獨立驅動建置可以並行進入 pipeline 建立；快取序列化至磁碟則延後到所有作用中的建置完成。

Apple M4 冷啟動測量顯示統一 base 的必要性：舊完整光照 pipeline 在 MoltenVK/Metal 花約 16 分 33 秒，獨立且近乎重複的實體強化 base 又花約 20 分 17 秒。暖快取將這些驅動呼叫降低至個位數毫秒。因此執行時現在只編譯一個統一的完整光照／實體 pipeline，不再支付兩次冷啟動成本。

<a id="compile-progress-hud"></a>
### 編譯進度 HUD

啟用 beta 渲染後，標題畫面與可見的遊戲內 HUD 會顯示各編譯中 profile 的背景 shader 準備進度，包括 Minecraft Vanilla 正在呈現世界時。每個 Lumia 和 Raster Ray 進度條計算已安裝或已快取的 pipeline 占批次總數的比例。可選 Lumia actor 變體有自己的進度條，可在主要 profile 可用後繼續準備。

Totem Lumen 顯示 Vulkan backend 偵測、bootstrap、完整光照、反射與呈現的階段式進度。驅動程式不提供單一 pipeline 編譯內部百分比。每個批次完成或失敗後進度條消失；影片設定顯示各 profile 的就緒或失敗狀態。

<a id="render-profile"></a>
## 渲染 Profile

Alpha 58 以持久化 render profile 取代面向使用者的渲染器開／關：

- `Minecraft`：略過 Totem compute／呈現，Minecraft 負責正常 level 繪製；
- `Totem Lumen`：Totem 提交 compute 影格，完整 Totem 影格就緒後接管 level 繪製。

Alpha 59 將選擇器直接放在原生 **Quality & Performance** 區段。切換 profile 會重建影片設定畫面，使可見控制符合目前渲染器，而不留下過時的停用列。

選擇 Totem Lumen 時，頁面會過濾只影響被取代世界渲染器的原版控制。渲染距離、模擬距離、實體距離、全螢幕／解析度、FPS/VSync 與介面設定仍可使用，因為它們仍影響場景可用性或非世界畫面呈現。

Profile 會持久保存。舊 `rendererEnabled` 屬性只為向後相容／遷移而保留。

<a id="reflection-semantics"></a>
## 反射語意

反射總開關停用時會略過 P16 dispatch。

設定兩次反彈時，P16 從第一次反射表面發出真正的第二條射線，不會重新加上第一次反射。第二次反彈共用 P14E/P17 幾何。停用水面反射時，原始精確水命中會從反射介面過濾，但 base 渲染器仍可使用 P15 水透射。

<a id="diagnostics"></a>
## 診斷

Diagnostics 頁面保留：

- Vulkan bootstrap／統一完整光照與實體／反射的編譯狀態；
- 完整 Render View 輪替；
- 一鍵 GI Composite；
- 一鍵 P14E Fluid Geometry；
- F8 Render View 快捷鍵。

<a id="build-gate"></a>
## 建置關卡

CI 必須驗證所有執行時設定 shader marker，並以 shaderc 編譯：

1. bootstrap 就緒；
2. 統一完整光照 + 精確流體 + PBR + 動態實體；
3. 具有動態實體追蹤的分離反射 pass。

Bootstrap 不包含這些分階段品質功能，也絕不合成給玩家。它只作為內部就緒／編譯橋接，因此冷啟動不會以不完整 Totem 渲染器取代正常 Minecraft 呈現。
