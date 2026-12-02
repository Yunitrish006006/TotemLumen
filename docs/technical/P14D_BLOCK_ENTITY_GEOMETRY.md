<a id="p14d-block-entity-geometry"></a>
# P14D 方塊實體幾何

<a id="purpose"></a>
## 目的

P14C 使用 Minecraft/Fabric 解析後輸出的四邊形，讓普通區塊／靜態 `BlockStateModel` 幾何通用化。這不涵蓋由 `BlockEntityRenderer` 繪製的幾何。第一個可見的執行時例子是鐘：其靜態支架透過 P14C 渲染，但方塊實體渲染器提交的懸掛鐘體沒有出現在 Totem Lumen 射線中。

P14D 新增獨立的方塊實體幾何領域，不回退到依方塊 ID 的形狀表或鐘的專用幾何。

<a id="source-of-truth"></a>
## 真實來源

Minecraft 26.2 方塊實體渲染透過 submit-node pipeline 提交渲染器解析的 `Model`／`ModelPart` 命令。Totem Lumen 在 `BlockEntityRenderDispatcher.submit(...)` 周圍建立擷取範圍，觀察範圍內的模型提交，並複製所得模型部件的頂點位置。

Minecraft 模型物件、渲染狀態、pose stack 與方塊實體仍由渲染執行緒持有，絕不儲存為長期光線追蹤輸入。P14D 快取只保留 Totem Lumen 持有的 primitive 陣列和穩定鍵。

<a id="coordinate-conversion"></a>
## 座標轉換

方塊實體開始提交時的 dispatcher pose 視為方塊局部原點。對每個提交的模型／模型部件，P14D 計算：

```text
blockLocal = inverse(dispatcherBasePose) * submittedPose * modelPartPose * vertex
```

這會移除鏡頭／世界位置，同時保留渲染器選定的方向、動畫姿態與巢狀 `ModelPart` transform。所得頂點可使用 P14C 引入的相同方塊局部 `MODEL_MESH` 遍歷。

<a id="static--renderer-geometry-composition"></a>
## 靜態與渲染器幾何合成

方塊實體渲染器幾何是補充，不會取代所屬方塊的一般幾何。

P14D 擷取首次出現時，所屬 section 會透過既有優先 dirty-section 路徑加入佇列。擷取該 section 時：

1. P14C 解析一般方塊幾何。
2. 基礎代碼為 `MODEL_MESH` 時，P14D 取得精確的 P14C mesh payload。
3. 精簡 primitive／完整立方體情況以 Minecraft 局部輪廓形狀方塊作為保守的基礎表示。
4. 附加擷取的方塊實體四邊形。
5. 合併 mesh 在 voxel word 中取得一個穩定的 `MODEL_MESH` ID。

這對鐘等情況是必要的：靜態支架和渲染器持有的懸掛鐘體都必須參與鏡頭、陰影、GI、透射與反射射線。

<a id="stable-mutable-mesh-ids"></a>
## 穩定且可更新的 mesh ID

動畫不可每幀消耗新的 12-bit mesh ID。因此 P14D 為 `BlockModelMeshRegistry` 擴充以位置為鍵的動態 mesh slots：

```text
(dimension, blockX, blockY, blockZ) -> stable mesh id
```

初始 section 將 voxel 幾何代碼切換到該 ID 後，之後的渲染器姿態會替換同一 ID 後方的四邊形 payload。相同姿態不會推進登錄表 revision。

chunk 卸載或客戶端 level 變更時，動態 ID 會歸還可重用池。靜態 P14C ID 仍不可變且已去重。

建置驗證檢查：

- 靜態 mesh 去重維持穩定；
- 首次動態註冊配置一個獨立 ID；
- 動畫更新替換頂點時保留該 ID；
- 相同姿態不會使登錄表變髒；
- 即使 ID 有空洞，快照 quad-pool 偏移仍連續；
- 釋放的動態 ID 會先被重用，才消耗額外 12-bit ID 空間。

<a id="gpu-upload-policy"></a>
## GPU 上傳政策

P14C 已將一個固定容量 model-mesh 區域附加到共用場景 SSBO。P14D 重用它；不新增 descriptor binding 或逐 voxel ABI。

登錄表 revision 現在可以只標記模型尾段為髒。映射的上傳 buffer 重新打包目前 descriptors／quad pool、flush 該尾段，並在既有 compute dispatch 前記錄額外 buffer copy。section voxel 資料不必因每個動畫姿態重新打包。

因此相同幾何由下列路徑使用：

- 主要鏡頭射線；
- 方向光與局部光源可見性；
- 漫射 GI；
- 環境／天空可見性；
- 適用時的 P15 過濾式透射；
- P16 反射。

<a id="runtime-gate"></a>
## 執行時驗收條件

Alpha 39 的第一個執行時驗收對象，是暴露 P14C 領域邊界的鐘。

所需證據：

1. Alpha 38 持久 pipeline cache 命中時，base／P16 啟動仍快速。
2. 透過 `Model`／`ModelPart` 提交而渲染的方塊實體，其日誌包含 `P14D block-entity geometry capture active`。
3. `P14 model GPU registry` 回報 `dynamicMeshes > 0`。
4. 先前缺失的懸掛鐘體出現在 Totem Lumen 畫面。
5. 敲鐘應更新擷取的姿態，而不持續配置新 mesh ID。如果幾何出現但沒有動畫，狀態／姿態擷取路徑仍未完成，P14D 驗收前必須修復。
6. 既有 P14C 靜態形狀、P12-P15 光照與 P16 反射維持正常。
7. chunk 卸載／重新載入與離開／重新加入世界，不得在舊位置留下過期方塊實體幾何。

鐘之後可用的次要測試：

- 箱蓋開／關；
- 界伏盒開／關；
- 其他提交一般 `Model` 或 `ModelPart` 幾何的原版方塊實體渲染器。

這些測試是執行時證據，不能由 CI 通過推定。

<a id="explicit-limitations--follow-up-domains"></a>
## 明確限制／後續領域

P14D **不**宣稱現在已擷取所有方塊實體渲染器輸出。目前通用 hook 涵蓋以 Minecraft `Model`／`ModelPart` 命令提交的幾何。提交其他命令系列的渲染路徑需要明確 adapter，例如文字、物品／展示命令、傳送門／光束、自訂 mesh callback 或其他專用 primitive。

貼圖 alpha 輪廓測試仍是材質領域的後續工作。P14D 目前複製幾何多邊形，不是逐 texel alpha 遮罩。

<a id="out-of-cell-geometry"></a>
### 超出 cell 的幾何

既有 P14 廣相是 voxel DDA：射線進入所屬方塊 cell 時才測試 `MODEL_MESH`。因此方塊實體模型的渲染幾何若明顯伸出該 1x1x1 cell，在射線進入所屬 cell 前可能被漏掉。正確處理任意超出 cell 的方塊實體幾何，需要 instance bounds／廣相擴充，而不是默默加寬每個 voxel 測試。

Alpha 42/P17 為實體引入依 section 分桶的動態 instance AABB。該基礎設施是之後超出 cell 的方塊實體擴充優先重用的基礎，不另發明第二套廣相。

<a id="fluids"></a>
### 流體

流動／傾斜的水和熔岩表面由獨立流體渲染領域產生。P14D 不將它們視為方塊實體，也不改變其幾何。

精確流體表面擷取仍有必要，但 Alpha 41 之後里程碑順序改變：缺失的 Player/LivingEntity 幾何是更大的場景完整性缺口，因此 Alpha 42 先推進 P17 動態實體。精確流體現在規劃緊接其後，作為 **Alpha 43 / P14E 精確流體幾何**。

<a id="architectural-invariant"></a>
## 架構不變條件

未來的方塊實體支援應擴充渲染器命令擷取／adapter 與共用不可變 mesh 場景。除非渲染器確實沒有提供可重用的幾何真實來源，否則不要以持續增長的方塊 ID 與手寫射線幾何表解決新方塊實體。
