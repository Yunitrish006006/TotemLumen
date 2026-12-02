<a id="totem-lumen-planning-index"></a>
# Totem Lumen 計畫索引

本文件是儲存庫中設計計畫與決策表的索引。架構決策應記錄在 GitHub 文件，而不是只留在聊天紀錄中。

計畫狀態分類：[進行中](in-progress/) · [已完成](completed/) · [功能總表](FEATURE_CATALOG.md)。目前各計畫仍有未完成工作或驗收，尚無整份已完成的計畫。完成後請依功能總表的維護方式歸檔並更新功能紀錄。

| 領域 | 主要文件 | 紀錄內容 |
| --- | --- | --- |
| 人工重寫 | [人工重寫總綱](in-progress/MANUAL_REWRITE.md) | 繁體中文的程式來源地圖、有順序的子系統清單與驗證步驟 |
| 目前更新執行 | [`UPDATE_EXECUTION_PLAN.md`](in-progress/UPDATE_EXECUTION_PLAN.md) | 依序排列的更新任務、相依關係、驗收關卡及各任務執行檢查點 |
| 效能渲染器參考資料 | [`PERFORMANCE_RENDERER_REFERENCE_STUDY.md`](../research/PERFORMANCE_RENDERER_REFERENCE_STUDY.md) | 根據官方資料比較 Sodium、Iris、Complementary、VulkanMod、Nvidium、Distant Horizons 與 PTGI；Lumen 常駐與各 pass 優先順序 |
| 全專案架構 | [`ARCHITECTURE.md`](../ARCHITECTURE.md) | Vulkan／客戶端與共用／伺服器邊界、權威模型及套件方向 |
| 渲染器階段 | [`ROADMAP.md`](../ROADMAP.md) | P0 以後渲染器里程碑與執行時驗證關卡 |
| P13 主世界月亮 | [`P13_OVERWORLD_MOON.md`](../technical/P13_OVERWORLD_MOON.md) | 月盤、與太陽相對的天體方向、八階段月相、月光可見性與執行時關卡 |
| P14C 通用方塊模型 | [`P14C_GENERIC_BLOCK_MODELS.md`](../technical/P14C_GENERIC_BLOCK_MODELS.md) | 靜態 BlockStateModel quad 擷取、通用網格 ABI／GPU 佈局、幾何領域完整度矩陣與未來相容規則 |
| P14D 方塊實體幾何 | [`P14D_BLOCK_ENTITY_GEOMETRY.md`](../technical/P14D_BLOCK_ENTITY_GEOMETRY.md) | 渲染器提交擷取、靜態與方塊實體合成、穩定可變網格 ID、模型尾部更新、生命週期及尚待處理的專用命令類別 |
| P14E 精確流體幾何 | [`P14E_EXACT_FLUID_GEOMETRY.md`](../technical/P14E_EXACT_FLUID_GEOMETRY.md) | 渲染器解析的流體面、Fluid ABI v2、最近命中整合、水／熔岩光學與執行時驗證矩陣 |
| P16 反射／粗糙度 | [`P16_REFLECTION_ROUGHNESS.md`](../technical/P16_REFLECTION_ROUGHNESS.md) | 表面回退值、32 位元體素打包、菲涅耳／反射模型、效能範圍與執行時驗證 |
| P16 MoltenVK 啟動卡頓 | [`P16_MOLTENVK_PIPELINE_STALL.md`](../validation/P16_MOLTENVK_PIPELINE_STALL.md) | Alpha 34／35 執行時卡頓、非阻塞管線預熱，以及為何等待／快取本身不足 |
| P16 多 pass 拆分 | [`P16_MULTIPASS_SPLIT.md`](../technical/P16_MULTIPASS_SPLIT.md) | Alpha 36 pass 邊界、共用 SSBO 同步、獨立反射就緒狀態、shader 編譯策略與回退語意 |
| 持久化 Vulkan 管線快取 | [`PERSISTENT_VULKAN_PIPELINE_CACHE.md`](../technical/PERSISTENT_VULKAN_PIPELINE_CACHE.md) | Alpha 37 啟動量測、Alpha 38 VkPipelineCache 持久化、快取身分／回退規則與執行時驗證 |
| P17 動態實體 | [`P17_DYNAMIC_ENTITIES.md`](../technical/P17_DYNAMIC_ENTITIES.md) | Player／LivingEntity 渲染器擷取、區段／全域粗篩、通用材質 ABI、上傳最佳化、執行時涵蓋範圍及剩餘渲染器類別 |
| P18 資源包／LabPBR | [`P18_RESOURCE_PACK_LABPBR.md`](../technical/P18_RESOURCE_PACK_LABPBR.md) | 渲染器解析的紋理身分、LabPBR 解碼／著色、動畫 PBR 紋理、alpha 覆蓋與 P18D 保真度後續工作 |
| 渲染器設定／渲染模式 | [`RENDERER_SETTINGS.md`](../technical/RENDERER_SETTINGS.md) | Alpha 59 影片設定整合、品質與效能中的渲染模式介面、目前品質範圍與執行時 ABI |
| Lumen 模式效能實驗 | [`LUMEN_PROFILE_PERFORMANCE_PLAN.md`](in-progress/LUMEN_PROFILE_PERFORMANCE_PLAN.md) | Alpha 60 Apple M4 基準、可重現量測、查找／生命週期關卡、主命中重用、GI 後續工作及有條件的光柵化主命中原型 |
| Lumen 模式編譯研究 | [`LUMEN_COMPILE_RESEARCH_PLAN.md`](in-progress/LUMEN_COMPILE_RESEARCH_PLAN.md) | CR0 精確 shader 匯出、CR2 共用追蹤／快取診斷、CR3 direct-temporal 特化；品質與 FPS 關卡不變的隔離 Vulkan 計時 |
| Lumen 模式交接 | [`LUMEN_PROFILE_HANDOFF_2026-09-30.md`](../validation/LUMEN_PROFILE_HANDOFF_2026-09-30.md) | 目前 26.3 證據、P12／P16 場景生命週期變更、未結執行時關卡與精確接續順序 |
| 伺服器遊戲光照階段 | [`GAMEPLAY_LIGHTING_ROADMAP.md`](in-progress/GAMEPLAY_LIGHTING_ROADMAP.md) | GL0–GL5 實作／驗證路線圖 |
| 權威遊戲光照設計 | [`SERVER_GAMEPLAY_LIGHTING.md`](../technical/SERVER_GAMEPLAY_LIGHTING.md) | 儲存、傳播、生成策略、天空／環境、預算、資源估計與驗證矩陣 |
| 資料包方塊光照 | [`LIGHTING_WORLD_RULES.md`](../technical/LIGHTING_WORLD_RULES.md) | `emission_color`、`gameplay_strength`、重新載入／同步語意 |
| Vulkan 互通性 | [`VULKAN_INTEROP.md`](../technical/VULKAN_INTEROP.md) | Minecraft Vulkan 所有權／互通性限制 |

<a id="alpha-59-status-snapshot"></a>
## Alpha 59 狀態快照

- 已接受的呈現架構是 Totem 直接接管世界；完整 Totem 畫面就緒後，略過原版世界繪製。
- 全螢幕內部 RT 工作使用有上限的像素預算，而非無限制依桌面 framebuffer 百分比運算。
- 目前玩家可調整的品質：GI 1／2／3 次取樣、陰影 1／2／4 次取樣、射線距離 32／64／96／128 格（預設 64），以及各預設均有像素上限的 LOW／BALANCED／HIGH 內部解析度。
- 影片設定使用持久化渲染模式（Minecraft／Totem Lumen）。Alpha 59 將選擇器及 Totem 控制項直接放入原生 Quality & Performance 區段。
- P17 Player／LivingEntity 核心幾何已啟用；蜘蛛眼睛發光材質行為已通過執行時驗證。非 Model 實體類別與完整材質保真度仍待處理。
- P18A／B／C 已實作；P18D 與更廣泛的執行時驗收仍待處理。
- GL4 伺服器光照效能分析仍是下一個遊戲光照驗證關卡。

<a id="current-accepted-client-lighting-decisions"></a>
## 目前已接受的客戶端光照決策

| 項目 | 已接受方向 |
| --- | --- |
| 主世界太陽來源 | P13 擷取的主世界時鐘驅動一個程序化太陽方向與太陽盤 |
| 主世界月亮來源 | 月亮方向恰為 P13 太陽方向的天球相反方向，並獨立依地平線控制可見性 |
| 月亮天空外觀 | 程序化圓盤加低強度光暈；不使用獨立天空紋理／資源／pass |
| 月光表面照明 | 較弱的冷色方向光，使用與日光相同的光線追蹤可見性語意 |
| 月相 | Alpha 40 擷取 Minecraft 26.2 解析後的八階 `MOON_PHASE`；3 個打包環境位元控制月亮輪廓、光暈與方向月光強度，同時保留 16 位元隨機種子 |
| 靜態方塊幾何來源 | Minecraft／Fabric `BlockStateModel` 解析後輸出的 quad；方塊 ID 形狀表不是通用權威來源 |
| 通用靜態幾何 ABI | 既有 32 位元體素字內的 `MODEL_MESH (0xA000)` 與 12 位元去重網格 ID |
| 完整方塊效能 | 偵測標準單位方塊並保留既有完整方塊快速路徑 |
| 通用幾何使用者 | 相機、陰影、GI、P13 天空、P15 透射與 P16 反射共用一條 P14 追蹤路徑 |
| 模型重新載入策略 | 透過有界背景擷取佇列更新已有資料的區段期間保留舊網格 ID |
| P14C 執行時關卡 | 靜態／區塊 `BlockStateModel` 代表形狀在 Alpha 38 通過 Apple M4 執行時驗證；鐘暴露出獨立的方塊實體渲染器領域 |
| 方塊實體幾何來源 | 在 `BlockEntityRenderDispatcher` 內擷取渲染器解析的 `Model`／`ModelPart` 提交；絕不保留可變的 Minecraft 渲染／模型物件 |
| 方塊實體合成 | 渲染器幾何補充所屬方塊的 P14C／靜態幾何，而非取代 |
| 動畫方塊實體網格 | 每個已載入 `(dimension, block position)` 使用一個穩定可變網格 ID；動畫替換該 ID 的內容，不配置新 ID |
| 方塊實體 GPU 更新 | 登錄 revision 可以只重打包／複製共用場景 SSBO 模型尾部；首次幾何碼切換後，區段體素資料保持不變 |
| 方塊實體生命週期 | 區塊卸載及客戶端世界變更時回收動態 ID |
| 專用方塊實體命令 | Model／ModelPart 是通用 P14D 基準；文字／物品／光束／傳送門／自訂命令類別需要明確配接器，不能宣稱已完成 |
| 跨格方塊實體幾何 | P17 的 instance-AABB／區段粗篩是日後跨格方塊實體擴充的優先可重用基礎；僅靠所屬體素 DDA 不足 |
| 流體幾何 | P14E 精確流動／傾斜水與熔岩幾何已用 Fluid ABI v2 和共用最近命中整合實作；詳細執行時幾何／光學驗證仍待完成 |
| Alpha 裁切幾何 | P18C 為通用紋理幾何實作零 alpha 射線可見孔洞和隨機部分 alpha 覆蓋；實體／方塊實體 alpha 保真度仍是後續工作 |
| 跨格／隨機偏移靜態模型 | 需要 instance／粗篩後續工作；不可將位置烘焙進每個網格 ID 而破壞網格去重 |
| 動態實體來源 | 在 `EntityRenderDispatcher.submit(...)` 範圍內擷取 Minecraft 26.2 渲染器解析的 `Model` 提交；不維護生物專屬射線幾何表 |
| Alpha 42 實體範圍 | 先支援 Player 與一般 `LivingEntity` 渲染器；物品、載具、投射物、文字／顯示及自訂命令類別需要明確後續配接器 |
| 動態實體所有權 | 保留的場景資料為不可變／自有複本：實體局部 quad 位置加絕對世界位置及世界 AABB；即時 `Entity`、render-state、`Model`、`ModelPart` 或 `PoseStack` 不得進入 Vulkan 程式 |
| 動態實體精度 | CPU 絕對世界位置／AABB 保持雙精度；未來 GPU ABI 應編碼相對區段的值，不可過早將遠處世界座標轉為 float |
| 動態實體粗篩 | 將每個世界 AABB 放入重疊的 16x16x16 區段；射線查詢有上限的區段候選，不線性掃描所有實體 |
| 動態實體溢位 | 每區段候選容量有上限，並明確計數／回報溢位；調整容量需執行時量測 |
| 動態實體 GPU 更新 | P17 使用隔離動態尾部；僅姿勢變更時保留材質紋理，Alpha 49 在 Alpha 48 分割複製退化後恢復單次連續、適合 MoltenVK 的上傳 |
| 動態實體使用者 | 一條共用最近命中路徑須供應相機射線、日月與局部光可見性、漫射 GI、天空／環境可見性、適用時的 P15 透射及 P16 反射 |
| 場景品質里程碑順序 | Alpha 59 基準 -> 剩餘 P14D／P14E／P17／P18 涵蓋／執行時關卡 -> 主命中／G-buffer 效能架構 -> P19+ 進階渲染 |
| 反射基準 | GI Composite 中一條有上限的次級反射射線 |
| 粗糙度 | 4 位元完整方塊回退設定；決定性的粗糙反射方向 |
| 金屬度 | 4 位元完整方塊回退設定；金屬 F0 色調 |
| 菲涅耳 | Schlick 近似 |
| 反射距離 | P16 基準上限 64 格 |
| 穿過玻璃的反射 | 沿次級射線重用 P15 過濾／透射追蹤 |
| 玻璃介面反射 | 延後至折射／菲涅耳介面傳輸 |
| 鏡面遞迴 | P16 不包含 |
| 表面權威來源 | 渲染器解析的紋理身分及可用時的 P18 LabPBR 1.3 資料；缺少 PBR 色頻時保留內建／材質規則回退 |
| 體素記憶體成長 | 每體素紀錄不增加；P14C／P14D 共用場景網格池，P17 動態實體使用獨立有界場景區域，不擴大體素 |
| 基礎 compute 管線 | 統一的 P12–P15 + P14E + P17 + P18 完整光照管線；渲染器就緒與可選 P16 反射編譯保持獨立 |
| 反射 compute 管線 | 對同一場景 SSBO 執行獨立 P16 pass；目前重新追蹤主射線，是未來主命中／G-buffer 重用目標 |
| Pass 同步 | 在基礎與反射 dispatch 間使用 compute shader-write -> shader-read/write SSBO 障壁 |
| 基礎 GLSL -> SPIR-V | 背景 shaderc 以 O0 預熱；現有正式來源在 CI 驗證 |
| 反射 GLSL -> SPIR-V | 專用 worker 以 O0 編譯；現有正式來源在 CI 驗證 |
| P16 shaderc 效能最佳化 | 目前拆分來源拒絕使用：產生 1,515,084 位元組 SPIR-V，CI 編譯約 20 秒 |
| SPIR-V -> 驅動管線 | 背景 Vulkan 管線工作；絕不阻塞 Minecraft 渲染執行緒 |
| 反射失敗策略 | 保持 P12–P15 渲染器啟用；僅對該資源 generation 停用 P16 反射 |
| MoltenVK／Vulkan 管線快取 | Alpha 38 依驅動／裝置鍵值持久化不透明的 `VkPipelineCache` 資料；Apple M4 快取命中時量得基礎 49 ms、P16 73 ms；快取始終只是最佳化，絕不是正確性依賴 |
| 未來 shader 擴充 | 優先使用較小、有界 pass 及可重用主命中／材質資料；整個大型 shader 的 Osize 最佳化因 SPIR-V ID 溢位而否決 |
| 最佳化策略 | 保留 Alpha 51+ 直接接管世界基準、量測 Apple／MoltenVK 執行時成本、避免造成 MoltenVK 退化的分割微複製，並最佳化已確認熱點而非不顧品質地減少射線 |

<a id="current-accepted-server-lighting-decisions"></a>
## 目前已接受的伺服器光照決策

| 項目 | 已接受方向 |
| --- | --- |
| 權威 | 伺服器負責遊戲光照；客戶端負責呈現 |
| 固定方塊光 | 打包 RGB 區段快取 |
| 閃爍視覺光源 | 穩定的代表性遊戲強度 |
| 真正的遊戲動態光 | 未來的空間快取 + 動態狀態層 |
| 天空／日夜循環 | 查詢時的天空／時間語意，不每 tick 重建 RGB |
| 太陽角度 | 客戶端渲染方向陰影；伺服器不追蹤太陽射線 |
| 維度環境光 | 可選的查詢時維度 RGB 設定 |
| 地獄生物 | 降低紅光敏感度，尤其環境紅光 |
| 生成查詢 | O(1) 穩定查找 + 光譜敏感度 + 原版天空／維度檢查 |
| 待處理佇列安全 | 髒光照會抑制敵對生物的暗度生成許可 |
| 伺服器 GI | 不包含 |
| RGB 持久化 | 第一版實作不包含 |
| RGB 網路同步 | 不包含；僅精簡規則同步至客戶端 |

<a id="current-resource-planning-tables"></a>
## 目前資源規劃表

正式詳細的伺服器估計在 `SERVER_GAMEPLAY_LIGHTING.md`。主要預算如下：

| 資源 | 基準目標 |
| --- | --- |
| RGB 快取 | 每個已配置的受光區段 8 KiB |
| 閒置 CPU | < 0.2 ms/tick |
| 一般 CPU | < 0.75 ms/tick |
| 大量更新 CPU | 一般 < 1.5 ms/tick |
| 光照時間硬上限 | 全伺服器約 2 ms/tick |
| 工作量上限 | 全伺服器每 tick 20,000 工作單位 |
| 持久化世界資料 | v1 的 RGB 快取為 0 位元組 |
| 穩定狀態自訂網路流量 | 約為零 |

這些 CPU 數值是工程目標，不是基準測試結果；做最佳化決策前必須先執行實際量測。
