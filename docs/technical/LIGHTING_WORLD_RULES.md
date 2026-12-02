<a id="server-lighting-world-rules"></a>
# 伺服器照明世界規則

Totem Lumen Alpha 32 將發光顏色與穩定的遊戲光照強度視為由伺服器權威管理的世界資料。規則從世界已啟用的伺服器資料包載入。發光顏色會同步給相容的 Totem Lumen 客戶端；遊戲光照強度保留在伺服器端，用於權威 RGB 遊戲光場。

<a id="rule-location"></a>
## 規則位置

每個方塊對應一個 JSON 資源。資源 namespace 與相對路徑用來識別方塊：

```text
data/<block namespace>/totem_lumen/lighting/<block path>.json
```

例如：

```text
data/minecraft/totem_lumen/lighting/torch.json
    -> minecraft:torch

data/minecraft/totem_lumen/lighting/soul_torch.json
    -> minecraft:soul_torch

data/examplemod/totem_lumen/lighting/crystal_lamp.json
    -> examplemod:crystal_lamp
```

當多個已啟用資料包提供相同路徑時，由 Minecraft 一般的資料包堆疊決定採用哪個資源。

<a id="format"></a>
## 格式

```json
{
  "emission_color": [15, 8, 3, 13]
}
```

四個整數色頻依序為 R、G、B、A，各為 0 到 15。RGB 儲存尚未乘上強度的色彩比例，A 儲存遊戲光照強度。對有明確規則的方塊而言，此欄位為必填，並提供全部四個色頻。

原本不發光的 BlockState 不會因此成為光源。設定後 A 等於零的光源不會發出遊戲光。無效規則會使重新載入失敗，不會局部套用而留下不一致的權威狀態。

內建產生的 palette 會依每個實際方塊狀態選擇 alpha，因此隨狀態改變的原版光源保留正常的發光強度。逐方塊資料包 RGBA 規則則明確指定 alpha。

伺服器 `block_overrides` 可將 `emission_color` 設為明確的 RGBA 陣列，也可以只設定 `gameplay_strength` 來覆寫 A。同一項覆寫不可同時設定兩者，因為 RGBA 已包含 A。

<a id="runtime-behavior"></a>
## 執行時行為

- 伺服器資料資源持有權威規則集合。
- 相容的客戶端加入時會收到完整 RGBA 規則快照。
- 成功執行 `/reload` 會廣播新的顏色快照。
- 每筆同步規則包含四個整數色頻。
- 客戶端收到規則強度，用於 RGB 預測。
- 伺服器在稀疏光源索引中保留所有原版會發光的位置，包括目前遊戲強度設定為 `0` 的光源。這使 `/reload` 能重新啟用它們，不必掃描每個已載入 voxel。
- 規則變更會將有上限的局部重新光照工作加入佇列，而不會同步重建整個已載入世界。
- 沒有明確規則的方塊使用 Totem Lumen 共用的內建備用色調，以及其原版發光強度。

儲存、傳播、生怪、光譜感度、維度光照及效能預算詳見 [`SERVER_GAMEPLAY_LIGHTING.md`](SERVER_GAMEPLAY_LIGHTING.md)。
