<a id="server-authoritative-gameplay-lighting"></a>
# 伺服器權威遊戲光照

狀態：**Alpha 32 實作基準**

Totem Lumen 將視覺光照與遊戲光照分開。客戶端 Vulkan 渲染器可以自由使用光線追蹤、GI、時間效果、閃爍及更豐富的物理著色。遊戲判定使用由伺服器持有、確定性的 RGB 光場，因此 shader 設定、資源包與客戶端效能不會改變生怪規則。

<a id="architecture"></a>
## 架構

```text
Server Data Pack
  ├─ block lighting rules
  ├─ entity spectral spawn profiles
  └─ dimension environment rules
          |
          v
ServerGameplayLightEngine (one per ServerLevel)
  ├─ sparse emissive-source index
  ├─ packed RGB section cache
  ├─ budgeted chunk-source scans
  ├─ budgeted local propagation
  └─ dirty/convergence tracking
          |
          v
Gameplay query
  ├─ hostile mob spawning
  └─ future plant/redstone/gameplay systems

Client
  same emission color rules
          |
          v
Vulkan direct light / shadows / GI / temporal / denoise
```

核心規則：**伺服器決定某個位置在遊戲規則中有多亮；客戶端決定如何渲染該光照。**

<a id="accepted-lighting-model"></a>
## 採用的光照模型

| 部分 | 伺服器遊戲規則處理 | 客戶端視覺處理 |
| --- | --- | --- |
| 固定方塊光 | 快取 RGB 0..15 | Vulkan 光照／GI |
| 視覺閃爍 | 穩定 `gameplay_strength` | 可即時閃爍 |
| 影響遊戲的動態光 | 未來在快取空間資料上疊加動態狀態 | 即時 |
| 天空／日光 | 原版天空可見性／亮度語意 | 方向性太陽與陰影 |
| 維度環境 | 查詢時評估低成本維度規則 | 豐富環境渲染 |

第一版伺服器實作刻意**不**執行 GI、光線反彈、HDR 累積、視覺閃爍傳播、方向性太陽陰影光線追蹤或 Vulkan 工作。

<a id="block-source-rules"></a>
## 方塊光源規則

世界資料包以四個整數色頻定義方塊發光顏色與遊戲光照強度：

```text
data/<block namespace>/totem_lumen/lighting/<block path>.json
```

```json
{
  "emission_color": [15, 8, 3, 13]
}
```

每個色頻範圍為 0 至 15。Alpha 是穩定遊戲光照強度。沒有明確規則時，內建產生的規則使用方塊狀態的原版發光強度。規則不能將原本不發光的方塊狀態變成遊戲光源。

因此閃爍火把有兩種意義：

```text
Visual:   client animation may vary every frame
Gameplay: one stable server value, e.g. 13
```

這避免短暫視覺變暗意外允許敵對生物在火把旁生成。

<a id="packed-rgba-light-storage"></a>
## 打包 RGBA 光值儲存

每個邏輯 voxel 有四個 4-bit 色頻。RGB 是未乘強度的光色色彩比例；A 是光照強度，不是方塊／貼圖不透明度：

```text
bits 0..3   red   0..15
bits 4..7   green 0..15
bits 8..11  blue  0..15
bits 12..15 light intensity A 0..15
```

一個 `16 x 16 x 16` section 包含 4096 個位置。Alpha 32 使用 `char[4096]`，即**每個已配置 RGB section 8 KiB**。全零 section 不配置密集陣列。

<a id="storage-alternatives-considered"></a>
### 考慮過的儲存方案

| 佈局 | 每個 section bytes | 優點 | 取捨 |
| --- | ---: | --- | --- |
| 三個 4-bit nibble 陣列 | 6 KiB | 歷史 RGB-only 最小值 | 無法表示獨立光照強度 A |
| 16-bit 打包 `char[4096]` | 8 KiB | 簡單、CPU 存取快速；RGBA 放在一個 word | 比舊 RGB-only 最小值多 2 KiB |

Alpha 32 選擇 16-bit 佈局，因伺服器 tick 延遲比每個受光 section 節省 2 KiB 更重要。

<a id="raw-rgb-cache-ram-forecast"></a>
### 原始 RGB 快取 RAM 估計

| 已配置 RGB sections | 6 KiB 理論佈局 | 8 KiB Alpha 32 佈局 |
| ---: | ---: | ---: |
| 1,000 | 5.86 MiB | 7.81 MiB |
| 5,000 | 29.30 MiB | 39.06 MiB |
| 10,000 | 58.59 MiB | 78.13 MiB |
| 25,000 | 146.48 MiB | 195.31 MiB |
| 50,000 | 292.97 MiB | 390.63 MiB |

這些值不含 Java map／光源索引額外成本。由於全零 section 採稀疏方式、不會配置，實際 RAM 低於 `all loaded sections x 8 KiB`。

<a id="propagation-semantics"></a>
## 傳播語意

伺服器方塊光刻意接近 Minecraft，而不是採用物理加法：

```text
source RGB = configured 4-bit light chroma
source A = configured 4-bit intensity
effective RGB = RGB * A / 15
combined effective RGB = component-wise maximum, then repack RGB + A
next voxel = same RGB chroma, A reduced by attenuation
attenuation >= 1 per step
RGB and A channel range = 0..15
```

例如：

```text
warm source = (12, 4, 1)
cool source = (2, 8, 11)
overlap     = (12, 8, 11)
```

由於每一步至少失去一級光照、光源強度上限為 15，光源不可能影響超過 15 個方塊步數以外的遊戲光照。

<a id="local-rebuild-strategy"></a>
## 局部重建策略

方塊變更絕不導致全世界重新光照。變更按其 16³ 錨定 section 合併。

對一個變更 section，重建體積是完整 section 向每個方向擴張 15 格：

```text
46 x up-to-46 x 46
```

在正常世界高度下最多 **97,336 個 voxel 位置**，最多與 27 個 section 相交。任務以增量方式執行：

1. 清除局部重建區域內的快取 RGB。
2. 將區域內所有已索引發光光源加入初始佇列。
3. 將由區域邊界進入的穩定光加入初始佇列。
4. 以逐色頻最大值傳播 RGB。
5. 移除全零 section 陣列。
6. 將受影響 section 重新標為穩定。

同一錨定 section 的多次方塊變更會合併。若 section 在重建執行中再次變更，會以最新世界狀態排入一次重新執行。

<a id="chunk-loading-and-unloading"></a>
## Chunk 載入與卸載

Chunk 光源搜尋也受預算限制。新載入 chunk 標記為照明髒區，同時增量掃描非空氣 section，尋找原版發光方塊狀態。這避免 chunk 載入時同步掃描大型 16x16x世界高度區域。

卸載時：

- 移除該 chunk 的稀疏光源項目；
- 釋放該 chunk 的密集 RGB section；
- 將受移除光源影響的鄰近已載入區域排入局部重新光照佇列。

RGB 光場是衍生狀態，Alpha 32 **不將其寫入 chunk NBT**。

<a id="dirty-region-spawn-safety"></a>
## 髒區生怪安全性

負載下傳播可能刻意跨越多個 tick。在這段期間讀取過期的暗光值，可能在玩家剛放置燈後錯誤允許敵對生物生成。

Alpha 32 使用保守規則：

```text
queried section is lighting-dirty
    -> hostile dark-enough check returns false
```

因此積壓可能暫時減少自然敵對生物生成，但不能利用過期黑暗值生成權威光照本應禁止的生物。

<a id="tick-budgets-and-instrumentation"></a>
## Tick 預算與監測

預設伺服器範圍上限，由目前有待處理光照工作的所有維度共用：

```text
work budget: 20,000 work units / tick
time budget: 2.0 ms / tick across all dimensions
slice size:  1,024 work units
```

Chunk 掃描和光照傳播都有工作時會交替執行 slice，因此初始 chunk 載入不能永久使重新光照飢餓。

<a id="design-targets"></a>
### 設計目標

| 伺服器狀態 | 額外主執行緒成本目標 |
| --- | ---: |
| 閒置 | < 0.2 ms/tick |
| 一般遊玩 | < 0.75 ms/tick |
| 大量光照更新 | < 1.5 ms/tick |
| 硬性處理上限 | 全伺服器約 2.0 ms/tick |

Minecraft 一個 tick 的預算是 50 ms；2 ms 是其中 4%。引擎記錄並定期輸出已配置 RGB sections、已索引光源、髒 sections、待處理掃描／重建、平均工作量與平均／最大光照 tick 時間。取得執行時 profiling 之前，這些目標仍只是估計。

<a id="spawn-query-cost"></a>
## 生怪查詢成本

穩定的敵對生物生怪查詢不會傳播光。它執行：

1. 一次 section 查找和打包 RGB 讀取；
2. 三次光譜感度乘法；
3. 可選的維度環境 RGB 評估；
4. 原版天空光與維度閾值檢查。

目標複雜度為 **O(1)**。昂貴的空間工作只在 chunk／光照拓撲變化時發生。

<a id="spectral-spawn-sensitivity"></a>
## 生怪光譜感度

生物的亮度不是物理亮度，而是套用該生物的遊戲感度後最強的色頻：

```text
effectiveBlock = max(
    R * blockRedSensitivity,
    G * blockGreenSensitivity,
    B * blockBlueSensitivity
)
```

這避免因人類亮度加權給藍色低係數，而不理想地將飽和藍色房間視為幾乎黑暗。

Profile 是伺服器資料資源：

```text
data/<namespace>/totem_lumen/spawn_light/<profile>.json
```

```json
{
  "priority": 100,
  "entity_tags": ["totem-lumen:nether_mobs"],
  "block_sensitivity": [0.35, 1.0, 1.0],
  "environment_sensitivity": [0.10, 1.0, 1.0]
}
```

較高優先權的符合 profile 會覆寫較低優先權 profile。實體選擇器可使用精確實體 ID 和／或實體類型 tag。

<a id="built-in-nether-policy"></a>
### 內建地獄政策

Totem Lumen 隨附 `totem-lumen:nether_mobs` 實體類型 tag 與預設 profile：

| 光照部分 | 紅色感度 | 綠色 | 藍色 |
| --- | ---: | ---: | ---: |
| 玩家／方塊光 | 0.35 | 1.0 | 1.0 |
| 維度環境 | 0.10 | 1.0 | 1.0 |

因此來自地獄的生物會忽略部分紅光，而不是將紅燈視為與白／綠／藍照明相同。資料包可取代或覆蓋這個行為。

<a id="sky-light-and-sun-angle"></a>
## 天空光與太陽角度

伺服器不對太陽進行光線追蹤。遊戲規則模型將天空照明與 RGB 方塊光分開，並保留 Minecraft 的天空光／維度生怪閾值。時間、天氣與天空亮度可變動，不必重建 RGB 方塊光快取。

客戶端 Vulkan 渲染器仍可使用真實太陽方向產生長陰影、直接照明、GI 與畫面呈現。這刻意允許視覺精度高於遊戲規則精度，同時不損害伺服器權威行為。

<a id="dimension-environment-rules"></a>
## 維度環境規則

可選資源：

```text
data/<dimension namespace>/totem_lumen/dimension_lighting/<dimension path>.json
```

```json
{
  "environment_color": [15, 3, 1, 1],
  "affects_spawning": false
}
```

`environment_color` 中四個整數色頻依序為紅、綠、藍與強度，各為 0 至 15。伺服器將它們直接打包供生怪光照查詢。維度環境光是查詢時的常數／函式，不會在每個 section 重複存入 8 KiB。`affects_spawning: false` 允許維度看起來明亮，而不默默改變生物平衡。

### RGB 畫面的環境底光

光照資料包可為每個維度提供底光。例如，地獄使用 `data/minecraft/totem_lumen/rgb_ambient/the_nether.json`。

```json
{
  "color": [15, 11, 8],
  "brightness_percent": 8
}
```

`color` 依序為紅、綠、藍，各為 0～15 的整數。`brightness_percent` 為 0～100 的整數。自訂維度沿用維度 ID 的命名空間與路徑。同一維度以優先順序最高的已啟用資料包為準，缺少規則的維度底光為 0%。伺服器在玩家加入或重新載入資料包時同步底光。玩家也可以用光照板手對空氣按右鍵編輯維度底光，左鍵切換暫存包預覽，Shift＋左鍵存成世界的光照資料包。

<a id="network-and-disk-impact"></a>
## 網路與磁碟影響

| 資源 | Alpha 32 政策 |
| --- | --- |
| 網路上的 RGB voxel 光場 | 不同步 |
| 客戶端照明規則快照 | 僅加入及成功 `/reload` 時 |
| 生怪光譜 profile | 僅伺服器端 |
| 維度遊戲規則 profile | 僅伺服器端 |
| 世界存檔中的 RGB 快取 | 不持久保存 |
| 一般穩定狀態網路流量 | 約為零 |

客戶端接收規則顏色與強度，供視覺預測使用。

<a id="overall-resource-evaluation"></a>
## 整體資源評估

| 領域 | 評估 |
| --- | --- |
| RAM | 中；主要由每個已配置受光 section 的 8 KiB 決定 |
| 閒置 CPU | 很低 |
| 生怪查詢 CPU | 很低／O(1) |
| 光照更新 CPU | 受工作量與時間預算限制 |
| 大型紅石負載韌性 | 佇列 + 合併 + 髒區生怪安全性 |
| 網路 | 很低 |
| 磁碟 | v1 無額外持久光照資料 |
| 多人擴展性 | 主要受已載入且實際受光的 section 數量影響 |
| 遊戲規則一致性 | 高；伺服器權威 |
| Vulkan 耦合 | 專用伺服器上無 |

<a id="alpha-32-implementation-checklist"></a>
## Alpha 32 實作檢查表

| 項目 | 狀態 |
| --- | --- |
| 穩定的伺服器 `gameplay_strength` | 已實作 |
| 共用備援發光顏色 | 已實作 |
| 打包 RGB section 快取 | 已實作 |
| 稀疏原版發光光源索引 | 已實作 |
| 有預算的 chunk 光源掃描 | 已實作 |
| 有預算的 15 格局部重新光照 | 已實作 |
| 髒 section 安全性 | 已實作 |
| 敵對生物生怪 hook | 已實作 |
| 資料驅動的光譜 profile | 已實作 |
| 內建地獄紅光感度 | 已實作 |
| 可選維度環境規則 | 已實作 |
| 定期效能計數器 | 已實作 |
| RGB 快取持久化 | 刻意延後 |
| 遊戲動態移動光源 | 未來擴充 |
| 伺服器 GI／太陽光線追蹤 | 刻意排除 |

<a id="runtime-validation-plan"></a>
## 執行時驗證計畫

1. 專用伺服器啟動時不載入任何 client/Vulkan class。
2. 放置／移除火把、靈魂火把、紅石燈與熔岩，確認局部 RGB 光場收斂。
3. 壓力測試反覆切換的紅石燈組，確認積壓安全增長時光照 tick 時間維持在 2 ms 預算內。
4. 確認收斂期間敵對生物不能在髒 section 生成。
5. 比較一般怪物在受控白／綠／藍／紅房間的情況。
6. 對 `totem-lumen:nether_mobs` 實體比較相同房間；紅光抑制生怪的效果應較弱。
7. 更改 `gameplay_strength` 後執行 `/reload`；已索引光源必須更新，不進行全世界 voxel 重新掃描。
8. 驗證 chunk 卸載會釋放 RGB 陣列／光源項目並移除過期鄰居光。
9. 驗證 Alpha 31 相容客戶端仍收到 RGB 發光顏色 payload。
