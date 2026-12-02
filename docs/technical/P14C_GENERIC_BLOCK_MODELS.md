<a id="p14c-generic-block-models"></a>
# P14C 通用方塊模型

狀態：**Alpha 37、P17 之前的實作關卡**

<a id="purpose"></a>
## 目的

P14A/P14B 以精簡的特殊情況驗證了方塊局部幾何，但舊 resolver 並非完整的 Minecraft 模型渲染器。它認識半磚、樓梯、柵欄、牆、玻璃片／鐵欄杆、門、地板門和柵欄門；其他普通方塊狀態即使 Minecraft 畫的是鐵軌、火把、梯子、按鈕、拉桿、漏斗、鍋釜、植物交叉平面或其他非立方體模型，也可能退回完整立方體。

P14C 不再將依方塊 ID 猜測形狀作為通用解法。對靜態／區塊方塊渲染而言，Minecraft/Fabric 解析後的 `BlockStateModel` 現在是幾何的真實來源。

<a id="geometry-domains"></a>
## 幾何領域

「所有 Minecraft 模型」並非單一 API。Totem Lumen 將渲染器視為數個幾何領域，避免未來工作默默退化為立方體。

| 幾何領域 | Alpha 37 狀態 | 真實來源 | 說明 |
| --- | --- | --- | --- |
| 一般靜態／區塊方塊狀態模型 | **已實作通用路徑** | `BlockStateModelSet` + `FabricBlockStateModel.emitQuads(...)` | 實際輸出的四邊形位置複製到 Totem Lumen 持有的 mesh。 |
| 標準完整立方體 | **保留快速路徑** | 辨識為單位立方體的輸出模型 | 使用既有 `SURFACE_CUBE`；沒有通用三角形迴圈。 |
| 透明／染色玻璃與玻璃片 | **保留專用光學路徑** | P15 幾何 metadata | 保留有色透射語意，不將玻璃簡化成不透明三角形。 |
| 既有 P14 精簡形狀 | **相容，但不再作為全域備援的必要條件** | 舊 P14 代碼 | 維持 ABI 相容，對舊資料／常駐資料仍有用；新擷取的一般模型可使用通用 mesh 幾何。 |
| 特殊／方塊實體渲染器 | **不等同靜態 BlockStateModel** | 方塊實體／特殊渲染器擷取 | 包括渲染器持有或動畫化的箱子、旗幟、頭顱、界伏盒等幾何。Alpha 37 僅在沒有靜態模型四邊形時使用輪廓形狀備援；此領域需另外擷取。 |
| 流體 | **專用領域待完成** | Minecraft 流體渲染器 | Alpha 37 保留目前保守流體體積；不宣稱具有精確的斜面／流動表面。 |
| Alpha 裁切輪廓 | **等待材質／貼圖整合** | 貼圖 alpha | 植物／樹葉／交叉平面幾何已有四邊形，但追蹤射線尚未對四邊形內的透明像素進行 alpha 測試。 |
| 每位置／隨機模型偏移 | **待完成** | 方塊模型偏移／狀態 | mesh 擷取目前儲存方塊局部頂點。位置專屬視覺偏移需使用 instance transform 策略，才能繼續有效去除重複 mesh。 |
| 超出所屬 voxel 的幾何 | **保守限制** | 模型／資源包 | P14C 仍以 voxel DDA 作為廣相，並將通用三角形命中裁切到該 voxel 的進入／離開區間。超出自身格子的特殊模型需要更大的 instance bounds。 |
| 動態實體 | **P17** | 不可變實體快照 | 玩家／生物／物品／實體幾何刻意與方塊狀態模型擷取分開。 |

不能因輪廓／完整立方體備援能畫出某個東西，就把尚待完成的領域標為完成。

<a id="static-block-model-extraction"></a>
## 靜態方塊模型擷取

在既有 section 快照邊界，P14C 解析方塊狀態目前的 Minecraft 模型，並要求 Fabric renderer API 在停用面剔除的情況下輸出每個四邊形。

```text
mutable Minecraft level/block state/model
    -> FabricBlockStateModel.emitQuads(...)
    -> copy four geometric vertex positions per quad
    -> deduplicate immutable Totem Lumen mesh
    -> 12-bit mesh id in voxel geometry word
    -> discard Minecraft model/quad references
```

不會將 Minecraft `BlockStateModel`、`MutableQuadView`、level 物件或方塊狀態保留為長期 GPU 輸入。

替換 `BlockStateModelSet` 的資源重新載入會透過既有有界背景快照佇列安排非空 section 的更新。既有 mesh ID 在常駐 section 重新擷取之前仍有效，避免同步重建全世界或產生懸空 mesh 索引。

<a id="voxel-abi"></a>
## Voxel ABI

P14C 保留一種既有的 16-bit 幾何系列：

```text
0xA000 = MODEL_MESH
low 12 bits = mesh id 0..4095
```

Mesh ID `0` 代表刻意留空的靜態幾何。這對不可見／特殊渲染方塊很重要：不能只因其區塊模型沒有輸出四邊形，就變成假的完整立方體。

Voxel 仍為 32 bits：

```text
low 16 bits  = material id
high 16 bits = geometry code / MODEL_MESH id
```

<a id="gpu-mesh-registry"></a>
## GPU mesh 登錄表

通用 mesh 登錄表附加在同一個場景 SSBO 中既有的 P5/P12 history + pixel 佈局之後，因此既有偏移量保持穩定。

容量基準：

| 項目 | Alpha 37 上限 |
| --- | ---: |
| 通用 mesh ID | 4095 個非零 ID |
| 每個 mesh 的四邊形 | 512 |
| 通用四邊形總數 | 65,536 |
| Descriptor words | 8,192 |
| 每個四邊形的 vertex words | 12 個 float words |
| 預留場景尾端容量 | 約 3.03 MiB |

Vulkan 配置會預留完整容量，但完整場景上傳時只 flush／複製 descriptor 表與目前使用的四邊形 words。僅鏡頭改變的影格不會重新上傳模型池。

Mesh 根據複製的局部空間頂點位置，以內容去除重複。標準六面單位立方體會略過 mesh 登錄表並保留既有完整立方體快速路徑。

<a id="ray-traversal"></a>
## 射線遍歷

Voxel DDA 仍是廣相。對 `MODEL_MESH` 候選：

1. 讀取其 mesh descriptor；
2. 走訪有上限的四邊形範圍；
3. 將每個四邊形拆成兩個雙面三角形；
4. 只在目前 DDA cell 區間內測試三角形相交；
5. 回傳最近幾何三角形的法線。

相同的轉換後 P14 trace 輔助函式供以下路徑使用：

- 主鏡頭射線；
- 方向光／局部光源可見性；
- P12 漫射 GI 反彈射線；
- P13 天空／環境可見性；
- P15 過濾式透射遍歷；
- P16 反射射線。

沒有另外近似的「反射幾何」或「陰影幾何」。

<a id="performance-policy"></a>
## 效能政策

P14C 優先考慮正確性和未來相容性，同時保留高頻完整立方體快速路徑。只有 DDA 識別出 model-mesh voxel 候選時才執行通用三角形迴圈。

不要透過恢復依方塊 ID 判斷形狀的表格來優化。若 profiling 顯示某類模型是熱點，可接受的後續作法包括 mesh bounds、BVH／cluster 加速、精簡量化頂點，或維持相同幾何真實來源的提升式快速路徑。

變更上限或近似政策前，必須在 Apple/MoltenVK 上測量執行時成本。

<a id="validation-matrix"></a>
## 驗證矩陣

Alpha 37 執行時驗證至少應包含：

- 鐵軌，包括上坡鐵軌；
- 火把與牆上火把；
- 燈籠、鎖鏈與終界燭；
- 梯子；
- 按鈕、拉桿與壓力板；
- 漏斗、鍋釜與鐵砧；
- 花、作物和草／交叉平面模型；
- 半磚、樓梯、柵欄、牆、玻璃片、門、地板門和柵欄門的回歸測試；
- P15 透明／染色玻璃透射回歸測試；
- 陰影／GI／反射落在非立方體通用幾何；
- 即時方塊狀態變更與資源重新載入更新；
- 無 shaderc／Vulkan／MoltenVK 錯誤。

之後必須另行驗證方塊實體／特殊渲染幾何、精確流體表面、alpha 裁切和動態實體，才能宣稱 Totem Lumen 完整涵蓋 Minecraft 渲染器幾何。
