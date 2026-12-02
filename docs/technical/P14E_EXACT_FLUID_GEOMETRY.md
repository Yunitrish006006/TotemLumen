<a id="p14e-exact-fluid-geometry--alpha-43"></a>
# P14E 精確流體幾何 — Alpha 43

<a id="status"></a>
## 狀態

- **P14E-A 渲染器來源流體擷取：已實作／CI 通過；已確認 Apple M4 執行時擷取**
- **P14E-B 有界 GPU 流體場景 ABI 與獨立上傳：已實作／CI 通過；Apple M4 容量修正執行時通過**
- **P14E-C 共用最近命中整合：已實作／SHADER CI 通過；執行時畫面驗證待完成**
- **P14E-D P15/P16 流體光學語意：已實作／SHADER CI 通過；執行時畫面驗證待完成**

Alpha 43 已通過實作／建置關卡。第一個 P14E-B Apple M4 執行時容量阻礙也已重新驗證成功。在下方剩餘的遊戲內畫面／執行時驗收通過之前，**不**宣稱流體渲染完整。

<a id="goal"></a>
## 目標

Alpha 43 讓水和熔岩表面成為 Totem Lumen 共用光線追蹤場景中的一級幾何。幾何真實來源是 Minecraft 26.2 解析後的流體細分，不是手寫流體等級形狀表。

基準必須涵蓋：

- 水源／靜止水與熔岩；
- 等級 1–7；
- 四角高度各自解析的傾斜頂面；
- 流動的水／熔岩；
- 垂直瀑布／熔岩瀑布側面；
- 依鄰格決定的面與 section 邊界表面；
- 即時放置／移除／流動更新；
- 水下鏡頭進出時不留下過期表面幾何。

<a id="p14e-a--minecraft-262-source-of-truth"></a>
## P14E-A — Minecraft 26.2 真實來源

Minecraft 26.2 section 網格建立會分開走訪流體狀態與方塊模型。`SectionCompiler` 呼叫 `FluidRenderer.tesselate(...)`；`FluidModel` 選擇 `ChunkSectionLayer`；`FluidRenderer` 解析最終可見面，並透過私有 `addFace(...)` helper 將每個四邊形輸出至 `FluidRenderer.Output`。

P14E 在該已解析面邊界擷取：

```text
SectionCompiler
  -> FluidRenderer.tesselate(level, pos, output, blockState, fluidState)
       -> FluidRenderer.addFace(... four resolved vertex positions/UVs ...)
```

這刻意位於流體高度／鄰格／流動計算之後。Totem Lumen 不重複實作 Minecraft 的斜面與角落高度演算法。

Minecraft section 編譯可能在 worker 執行緒上執行，因此一次 `FluidRenderer.tesselate(...)` 呼叫的擷取範圍使用 thread-local。呼叫結束後不保留 `FluidState`、`BlockState`、`BlockAndTintGetter`、`FluidRenderer`、`VertexConsumer`、`FluidModel` 或 section mesher 物件。

`FluidGeometrySnapshot` 保留：

- 作用中維度 ID；
- 來源方塊座標；
- 流體 registry ID；
- 整數 section 座標；
- section 局部的四頂點四邊形位置；
- 已解析的逐頂點 UV 座標；
- Minecraft 軸向面光照相乘後輸出的逐面 ARGB 顏色；
- 在面光照之前從 `BlockTintSource.colorInWorld(...)` 另外擷取、未受光的 `FluidModel`／世界色調；
- Minecraft 是否將該面輸出為雙面；
- cell 是純 `LiquidBlock`，還是流體與方塊幾何共存（含水／自訂 cell）。

正確光學效果需要分開未受光流體色調與輸出的面顏色：若以已受光面顏色計算水的透射，方向光會第二次乘入光學色調。

`fluidOnlyCell` 旗標也是正確性要求：含水樓梯／柵欄可在同一 voxel 中同時具有方塊幾何和精確流體表面。流體存在不可抹除方塊幾何。

絕對座標維持整數 section 原點加局部 float 幾何，保留遠距世界精度。Minecraft 26.2 的 `FluidRenderer` 本身以 `pos & 15` 輸出 section 局部座標，因此 P14E 儲存渲染器原生座標域，而不是轉換為大數值世界空間 float。

<a id="cache-and-invalidation"></a>
### 快取與失效

擷取快取限於作用中維度；由於 section 細分可能在其他執行緒執行，因此使用並行方塊位置 map。revision 與不可變場景快照的觀察經同步，避免 GPU uploader 將新 revision 配上較舊、弱一致性的 map 走訪結果。

客戶端加入世界時建立作用中維度，並在 client tick 重新檢查。維度變更／斷線／關閉時清除快取。

客戶端方塊更新會使變更方塊周圍的 3x3x3 區域失效。此範圍刻意大於來源方塊，因為流體角落高度與可見側面依賴鄰近流體／方塊狀態。Minecraft 之後的正常 section 重建會重新填入精確解析的面。

CI 針對實際 26.2 client class 檢查 Minecraft 端 ABI：

- `FluidRenderer.tesselate(BlockAndTintGetter, BlockPos, Output, BlockState, FluidState)`;
- `BlockTintSource.colorInWorld(BlockState, BlockAndTintGetter, BlockPos) -> int`;
- private `FluidRenderer.addFace(VertexConsumer, 20 floats, int color, int lightCoords, boolean addBackFace)`;
- `FluidRenderer.Output.getBuilder(ChunkSectionLayer) -> VertexConsumer`.

<a id="p14e-b--bounded-gpu-scene-abi"></a>
## P14E-B — 有界 GPU 場景 ABI

P14E 不擴大既有 32-bit voxel 記錄。精確流體幾何位於 P14 model-mesh 尾段與 P17 動態實體尾段之後的獨立場景尾段。

基準容量：

- 16,384 個 fluid-cell descriptors；
- 65,536 個已解析流體四邊形；
- 32,768 個開放定址方塊座標查找 bucket。

不同於 P17 移動實體的 section 候選清單，流體幾何有唯一來源方塊座標。因此 GPU 場景直接將精確 `(blockX, blockY, blockZ)` 雜湊至一個流體 descriptor。進入 voxel 的射線只測試該流體 cell 所屬的已解析四邊形。

Fluid ABI v2 在每個 descriptor 中儲存：

- 世界方塊座標；
- 流體種類（`water`、`lava` 或其他）；
- 穩定流體 registry-id 雜湊；
- 第一個四邊形偏移與四邊形數；
- 旗標，包括純 `LiquidBlock` cell 的 `FLUID_ONLY`；
- 未受光的流體色調 ARGB。

每個 GPU 四邊形儲存四個 section 局部位置、輸出／受光的 ARGB 面顏色與擷取的雙面旗標。UV 留在不可變 CPU 快照，供之後 P18 材質／資源包整合使用，不擴大 Alpha 43 追蹤記錄。

`P14EFluidGpuUploader` 現在遵循與 P5 voxel 渲染器相同的有界場景窗口：只有屬於依距離排序的最近／常駐 section 集合的流體 cell 能進入 GPU 流體尾段。全維度渲染器擷取快取可能含有先前建網格的 section 幾何，但不會只因它仍存在快取就打包。

常駐選擇器保留 P5 section 距離順序。若極端常駐窗口仍超出固定 cell／四邊形預算，選擇器保留較近流體幾何、丟棄較遠 cell 並明確警告，而不是丟出例外並停用整個渲染器 session。內部查找損壞／溢出仍是硬失敗。

只有流體變更時可重新打包／flush／複製流體尾段，不必重新上傳靜態 section voxel、P14 mesh 或 P17 實體 mesh。uploader 亦比較選定的不可變流體快照清單，因此僅由非常駐 section 建網格造成的 revision 不會觸發多餘 GPU 上傳或 temporal history 失效。實際常駐流體場景變更會保守地使該幀 temporal history 讀取失效，避免流動水留下過期幾何軌跡。

預期診斷：

```text
P14E fluid GPU scene: cells=<n>, quads=<n>, residentCells=<n>, residentQuads=<n>, droppedCells=<n>, droppedQuads=<n>, maxProbe=<n>, bytes=<n>, maxBytes=<n>
```

<a id="p14e-c--shared-nearest-hit-tracing"></a>
## P14E-C — 共用最近命中追蹤

`P14EFluidShaderPatch` 擴充既有共用 voxel DDA，而不建立獨立水渲染器。

對每個走訪的 voxel，它：

1. 執行方塊座標流體查找；
2. 從整數 section 原點加 section 局部 float 重建擷取頂點；
3. 將每個已解析四邊形當作兩個三角形進行相交測試；
4. 對純 `LiquidBlock` 抑制舊的完整立方體靜態 voxel proxy；
5. 對含水／自訂共存 cell，同時評估一般 P14 方塊幾何；
6. 回傳該 voxel 內最近的精確流體或靜態命中。

這保留含水幾何，同時避免一般水／熔岩 voxel 顯示為完整不透明立方體。

相同、具流體感知的 `traceRayLimited(...)` 編譯到：

- 完整 P12-P15 base 渲染；
- P17 強化動態實體渲染；
- 分離式 P16 反射。

Shader transform 順序明確保留為：

```text
P12-P15/P13/P14 baseline
  -> P14E exact fluid geometry
  -> P17 dynamic entities (where applicable)
  -> P14E fluid optical rewrites
```

P14E 光學刻意在 P17 後執行，因為 P17 的 P15 整合依賴光學處理前的 P15 marker 結構。

小型啟動 bootstrap 刻意不含流體，以免 Alpha 43 重新引入 Alpha 42 修復的 Apple/MoltenVK 冷啟動回歸。

合成的精確流體 trace 識別值為：

```text
water = 0xFFFC
lava  = 0xFFFB
other = 0xFFFA
```

它們是內部 trace 識別值，不是 Minecraft 材質 ID。

<a id="shared-tracing-invariant"></a>
## 共用追蹤不變條件

以下路徑共用一份精確流體幾何真實來源：

- 鏡頭／主要射線；
- 太陽與月亮可見性；
- 局部光源陰影；
- 漫射 GI；
- 環境／天空可見性；
- P15 透射；
- P16 反射。

不接受只供反射的水面、只供陰影的流體 proxy 或 shader 端流體等級近似。

<a id="p14e-d--optical-semantics"></a>
## P14E-D — 光學語意

第一版 Alpha 43 光學基準已實作：

- 水使用精確 P14E 表面作為可透射 P15 介面，而非不透明合成材質；
- 水透射色調使用另外擷取、未受光的 Minecraft 流體色調，不使用已受光的面顏色；
- P15 水介面只前進越過精確三角形，不跳到 voxel 出口，因此仍能找到同一 cell 的含水方塊幾何；
- 熔岩使用精確 P14E 表面，基準為發光／不透明；
- 即使 P15 透射繼續到水下場景，P16 仍將第一個原始精確水命中保留作反射表面；
- 水在精確擷取三角形法線上使用低粗糙度反射基準（`0.025`）；
- 因此 P16 反射與透射 base 共存於相同水面；
- 資源包／LabPBR 語意仍屬 P18，必須疊加於精確幾何，而非取代它。

Alpha 43 刻意保留的光學限制：

- 尚未實作折射；
- 尚未實作體積式／Beer-Lambert 水吸收；
- 基準對每個穿越的水面套用介面色調／衰減；
- 尚不宣稱支援繞過原版 `FluidRenderer.addFace(...)` 的任意 Fabric 自訂流體渲染 handler。

<a id="apple-m4-runtime-finding--2026-09-18"></a>
## Apple M4 執行時發現 — 2026-09-18

第一次 Alpha 43 遊戲內執行確認渲染器來源擷取與 GPU 場景路徑在 Apple M4 / MoltenVK 1.4.2 啟用。日誌顯示已解析流體擷取從流動熔岩 cell 開始，GPU 流體場景正常增長並提供有界 hash-probe 診斷。

該次執行暴露 P14E-B 所有權 bug：uploader 打包了整個作用中維度的擷取快取，而不是只打包 P5 常駐射線場景窗口。隨更多 chunk section 細分，快取達 `17,216` 個流體 cell，超過固定 `16,384` 個 GPU descriptor 容量，導致 Totem Lumen 在該 session 停用渲染器，而 Minecraft 本身繼續執行。

修正保留全維度擷取快取作為渲染器來源資料，但 GPU 打包會依 P5 已選擇、排序的常駐 section 窗口過濾。容量備援現為非致命且最近優先，非常駐快取 revision 不再使 temporal history 失效或造成多餘流體尾段上傳。

**重新驗證結果：通過。** 修正後 Alpha 43 建置在 Apple M4/MoltenVK 上仍可使用，且不再遇到先前的全維度流體容量關閉。這解除第一個 P14E-B 執行時阻礙；剩餘驗收工作是流體幾何與光學的畫面／行為驗證。

<a id="runtime-visual-debug-mode"></a>
## 執行時畫面除錯模式

F8 包含專用 **`P14E Fluid Geometry`** 模式，供剩餘 Alpha 43 畫面驗收使用。此模式只編譯進完整 P14E 感知 base/P17 shader；小型 bootstrap 不變。

顏色圖例：

- 青色 — 精確純水表面；
- 橘／紅色 — 精確熔岩表面；
- 黃色 — 其他精確流體表面；
- 洋紅 — 含水／自訂共存 cell 中的精確流體表面；
- 亮綠 — 共存 cell 內方塊幾何在最近命中測試中勝出；
- 近黑 — 一般非流體幾何。

此視圖用來獨立於 P15/P16 光學著色，驗證精確斜面／角落高度、瀑布、section 邊界與含水共存。確認幾何後，切回 `GI Composite` 驗證透射／反射／發光。

<a id="ci-build-gate"></a>
## CI 建置關卡

已接受的 Alpha 43 head 編譯／測試全部 Java 場景／ABI 程式碼，驗證 Minecraft 26.2 mixin descriptor，並以 O0 用 shaderc 編譯所有階段式正式變體。

最新驗證的 shader 結果：

| 階段 | GLSL 字元數 | SPIR-V bytes | 結果 |
| --- | ---: | ---: | --- |
| Vulkan bootstrap readiness | 6,815 | 19,308 | PASS |
| P12-P15 + P14E full base | 78,028 | 194,676 | PASS |
| P14E + P17 enhanced base | 89,631 | 221,636 | PASS |
| P14E + P16 + P17 reflection | 70,282 | 172,564 | PASS |

四者皆以 0 個 shader 錯誤編譯；P14E 幾何／光學 marker 和 P17 整合 marker 通過。bootstrap 驗證確認 `p14e=false`，因此精確流體工作不會阻擋初始渲染器就緒。

<a id="runtime-gate"></a>
## 執行時驗收條件

只有在遊戲世界中證明以下全部項目後，Alpha 43 才算通過驗收：

1. 靜止／源頭水產生擷取的頂面與必要側面；
2. 流體等級 1–7 產生不同高度；
3. 傾斜／流動表面保留 Minecraft 的角落高度；
4. 瀑布／熔岩瀑布產生垂直側面幾何；
5. 水／熔岩跨越 section 邊界時沒有 Totem 幾何所有權造成的接縫；
6. 追蹤含水方塊流體表面時，其方塊幾何仍存在；
7. 放置／移除水及後續流動變更可取代過期擷取面，不必重新加入世界；
8. 水下鏡頭轉換不留下過期或重複表面；
9. GPU 流體場景維持有界，不發生先前全維度容量關閉；
10. 鏡頭／陰影／GI／P15／P16 均使用相同精確流體三角形；
11. 水明顯透射後方場景，同時在精確表面保留 P16 反射；
12. 熔岩在精確表面幾何上維持發光；
13. 小型 bootstrap 仍獨立於較大的流體感知 pipeline 達到渲染器就緒；
14. Alpha 42 動態實體渲染維持正常。

<a id="follow-up-order"></a>
## 後續順序

```text
Alpha 42 / P17 Dynamic Entities
  -> Alpha 43 / P14E Exact Fluid Geometry
  -> P18 Resource Pack / LabPBR integration
```
