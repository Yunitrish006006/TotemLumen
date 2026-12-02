<a id="totem-lumen-architecture"></a>
# Totem Lumen 架構

<a id="non-negotiable-constraints"></a>
## 不可妥協的限制

1. Totem Lumen 客戶端渲染器只使用 Vulkan，不得加入 OpenGL 實作或備援。
2. Apple Silicon 是必要支援的客戶端目標，透過 Minecraft 26.3 Vulkan 後端及 MoltenVK／Metal 轉譯路徑運作。
3. Vulkan compute 體素光線追蹤是相容性基準；硬體 RT 擴充只能作為選用加速。
4. 除非明確核准，玩家與執行時的必要相依套件限於 Fabric Loader、Fabric API 與 Totem Lumen。
5. 不得要求玩家或伺服器管理員安裝 Vulkan SDK、MoltenVK、shader 編譯器、Xcode、RenderDoc、CUDA、DLSS SDK 或類似開發工具。
6. 執行時使用的 shader 與資產必須打包在模組內。
7. 專用伺服器的遊戲光照不得初始化或引用客戶端 Vulkan 類別。
8. 影響遊戲規則的光照由伺服器決定；生怪與其他世界規則不得信任客戶端畫面結果。

<a id="top-level-split"></a>
## 最上層分工

```text
                         Minecraft 26.3
                              |
              +---------------+----------------+
              |                                |
              v                                v
       專用／共用伺服器                     客戶端
              |                                |
              v                                v
  伺服器資料包光照規則              Fabric 擷取／生命週期
              |                                |
              v                                v
  ServerGameplayLightEngine             SceneUpdateQueue
  |- 稀疏光源索引                              |
  |- 打包 RGB 區段快取                         v
  |- 有界傳播                              RayScene
  |- 天空／環境查詢狀態                   |- 靜態區段
  `- 收斂狀態／量測                      |- 材質
              |                           |- 視覺光源
              v                           `- 動態場景
  生怪／遊戲規則判定                           |
                                               v
                                        Vulkan GPU 場景
                                        |- 體素緩衝區
                                        |- 材質緩衝區
                                        |- 光源緩衝區
                                        `- 歷史影像
                                               |
                                               v
                                        RayTracingBackend
                                        |- Vulkan 體素 compute（基準）
                                        `- Vulkan 硬體 RT（選用）
                                               |
                                               v
                               光照 -> 時間累積 -> 降噪 -> 合成
```

伺服器與客戶端可使用相同的權威光源顏色定義，但不共用渲染器或體素光照快取。

<a id="server-gameplay-lighting-boundary"></a>
## 伺服器遊戲光照的界線

伺服器光場刻意不等同物理渲染的光，而是確定性的遊戲規則近似：

| 屬性 | 伺服器規則 |
| --- | --- |
| 色頻範圍 | RGB 色彩比例與強度 A，各為 `0..15` |
| 混合 | 每個色頻分別取最大值 |
| 衰減 | 共用徑向距離、`1.20` 比例及方塊遮擋懲罰 |
| 最遠傳播 | 15 個有效光照等級 |
| 視覺閃爍 | 使用穩定的遊戲代表值 |
| GI／反彈 | 無 |
| 太陽方向陰影 | 無 |
| 儲存 | 稀疏的 16 位元打包區段陣列 |
| 重算 | 有界的局部重建 |
| 積壓保護 | 尚未穩定的區段拒絕敵對生物暗處生成檢查 |

此子系統僅使用共用／伺服器程式碼，必須能在無畫面的專用伺服器執行。

`RgbLightAttenuation` 是伺服器權威光場與客戶端本機視覺預測器的共用規則來源：兩者使用相同的 18 個軸向／面對角方向、徑向距離比例、取整後的衰減節奏及遮擋懲罰。伺服器仍只計算遊戲資料，不繪製畫面，也不初始化 Vulkan。

<a id="client-extractionrendering-boundary"></a>
## 客戶端擷取與渲染的界線

Minecraft 可變的世界物件不得成為 GPU 渲染執行緒長期持有的輸入。擷取階段產生不可變或由自身持有副本的場景更新；後續渲染階段使用 Totem Lumen 的場景表示，不得在 Vulkan 命令錄製期間讀取 `ClientLevel`。

伺服器權威光照不會改變這項規則。客戶端接收精簡的世界規則快照，在擷取期間解析，再將 Totem 擁有的不可變材質／場景資料交給 Vulkan。

<a id="authoritative-data-flow"></a>
## 權威資料流程

```text
世界資料包
  |
  +-> 方塊光照規則
  |     emission_color (RGBA)
  |
  +-> 生怪光譜設定
  |     方塊／環境 RGB 感光度
  |
  `-> 維度環境設定
        environment_color (RGBA)
        affects_spawning
              |
              v
        伺服器權威規則
              |
       +------+------+
       |             |
       v             v
 遊戲光場／生怪    色彩快照
                   傳給支援的客戶端
                     |
                     v
                視覺渲染器
```

表面外觀仍由客戶端資源包／渲染處理；影響遊戲規則的光照語意仍由伺服器／世界資料決定。

## Apple Silicon

Apple 客戶端採用與其他平台相同的 Vulkan API 設計，由 Minecraft／MoltenVK 轉譯至 Metal。程式必須依裝置能力選擇實作，不得透過檢查 `os.name` 選擇功能。

Apple Silicon 的規則：

- 不得要求 `VK_KHR_ray_tracing_pipeline`。
- 不得假設 NVIDIA 形式的 subgroup 寬度或廠商專有內建函式。
- compute workgroup 大小須可設定。
- 即使使用統一記憶體，也優先增量上傳髒區段。
- 仔細追蹤暫存及全解析度渲染目標的記憶體。
- 只有在執行中的 Vulkan 裝置實際提供必要功能／擴充時，才啟用硬體 RT。

<a id="server-performance-rules"></a>
## 伺服器效能規則

- 不得因一個方塊變更就重新計算整個已載入世界的光照。
- 不得在伺服器執行渲染品質等級的光線追蹤。
- 區塊發光體掃描必須受預算限制。
- 光照傳播必須同時限制工作量與實際執行時間。
- 在效能分析證明需要磁碟快取之前，RGB 快取維持為衍生且不持久化的資料。
- 更動資料結構以改善效能前，先記錄耗時與計數器。

完整資源模型與已採納的規劃表請見 [`SERVER_GAMEPLAY_LIGHTING.md`](technical/SERVER_GAMEPLAY_LIGHTING.md)。

<a id="package-direction"></a>
## 套件方向

```text
dev.totem.lumen
├── gameplay.light      # 伺服器權威遊戲光照
├── world               # 伺服器資料包世界規則
├── network             # 精簡的權威規則快照
├── scene               # 不可變／持有副本的 CPU 場景
├── material            # 渲染器材質模型
├── gpu                 # 渲染器 GPU ABI／輔助工具
└── [客戶端 source set]
    ├── profile
    │   ├── rgb          # RGB 地形與天空光照
    │   ├── raster       # Raster Ray 渲染與材質擷取
    │   ├── lumia        # Lumia 畫面管線與場景
    │   └── totem        # Totem 專屬整合入口
    ├── integration      # 共用光場與 Minecraft 客戶端擷取
    ├── render
    ├── platform
    └── vulkan
```

目前這是分階段整理：跨模式共用的場景、Vulkan 基礎設施、Mixin 接點與部分尚未拆分的類別仍在原套件。原版模式使用 Minecraft 自身的渲染器，不另複製一份實作。
