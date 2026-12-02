<a id="p17-dynamic-entities--alpha-42"></a>
# P17 動態實體——Alpha 42

<a id="status"></a>
## 狀態

- **P17A 擷取 + CPU 粗篩：已實作／CI 通過**
- **P17B 有界 Vulkan 場景 ABI + 獨立尾部上傳：已實作／CI 通過**
- **P17C 共用最近命中 shader 整合：已實作／CI 通過，執行時驗證進行中**
- **P17D 通用實體材質 ABI：已實作／CI 關卡；蜘蛛眼發光行為已經執行時驗證**
- **Alpha 49 上傳路徑：已經執行時驗證的效能基準；避免僅姿勢變動時 CPU 材質重打包，恢復單次連續、適合 MoltenVK 的 GPU 上傳**

核心 Player／LivingEntity 路徑已啟用，但 P17 不宣稱涵蓋 Minecraft 的所有實體渲染器。非 Model 渲染器類別、盔甲／裝備、alpha 輪廓與第一人稱視圖模型渲染仍是明確的後續工作。

<a id="alpha-59-item-renderer-adapter--compiled-runtime-acceptance-pending"></a>
## Alpha 59 物品渲染器配接器——已編譯；執行時驗收待完成

下一個涵蓋切片在 Minecraft 26.2 的 `SubmitNodeCollection.submitItem(...)` 邊界新增客戶端 mixin。當 `minecraft:item` 實體提交作用中時，配接器將渲染器解析的 `BakedQuad` 位置與打包 UV 複製至與生物實體相同的不可變 P17 快照路徑。不改動原版物品渲染，也尚不宣稱支援物品專屬材質身分、alpha 保真度或特殊模型渲染器；這些仍屬獨立材質／渲染器後續工作。

本切片所需驗收證據：

1. Java 25 `check` 通過，包含 P17 物品提交描述符關卡。
2. 客戶端啟動時，`SubmitNodeCollection.submitItem` 沒有 mixin 套用錯誤。
3. 掉落物品在日誌產生 `P17 dynamic entity geometry capture active: type=minecraft:item` 與非零 quad 數量。
4. P17 GPU 診斷在實體／quad 總數中回報物品幾何，且無區段溢位或渲染器停用。
5. Totem Lumen 渲染模式啟用時，掉落的石頭、扁平物品及方塊形物品在光線追蹤世界中保持可見，同時原版物品提交的外觀保持完整。
6. 物品移動／消失與離開／重新加入世界不留下過期 P17 幾何。

這是實作／執行時關卡，不代表執行時關卡已通過。

<a id="alpha-59-vehicleprojectile-model-family-expansion"></a>
## Alpha 59 載具／投射物模型類別擴充

既有 `EntityRenderDispatcher.submit(...)` 範圍現在允許使用 Minecraft `submitModel(...)` 路徑的明確載具與投射物類別：船、儲物船、礦車、箭、三叉戟、煙火火箭及一般投擲物／火球投射物類型。此處重用已驗證模型擷取與有界 P17 場景路徑；不宣稱支援文字／顯示或自訂幾何命令類別。

本切片執行時驗收至少需要一艘船或一輛礦車與兩種投射物產生非零 P17 幾何，且沒有過期快照、區段溢位或原版渲染器退化。

<a id="goal"></a>
## 目標

Alpha 42 讓玩家與一般生物實體成為 Totem Lumen 光線追蹤場景的第一級幾何，而非在光線追蹤世界上保留僅有原版的圖層。

第一個接受的領域包括：

- 本地／遠端玩家；
- 提交 Minecraft `Model` 幾何的一般 `LivingEntity` 渲染器；
- 每個可見幀擷取的渲染器／模型動畫與姿勢變化。

實作必須通用，不得新增玩家、殭屍、牛或其他生物專屬的射線幾何表。

<a id="source-of-truth"></a>
## 權威來源

Minecraft 26.2 實體渲染以提交為基礎。`EntityRenderDispatcher.submit(...)` 限定一次實體渲染器呼叫的範圍；生物實體身體及許多渲染圖層最終透過 `SubmitNodeCollector.submitModel(...)`／有序提交集合提交 `Model` 幾何。

因此 P17 重用 P14D 的架構原則：

1. 在 `EntityRenderer.createRenderState(...)` 期間將 Minecraft 暫時渲染狀態綁定至穩定來源實體身分；
2. 在一次實體提交周圍建立擷取範圍；
3. 觀察 Minecraft 已選定、由渲染器解析的 `Model` 命令；
4. 複製幾何前，將精確渲染狀態套用至模型；
5. 僅將轉換後的基本型別位置複製至 Totem Lumen 擁有的陣列；
6. 光線追蹤場景中不保留即時 Minecraft `Entity`、`Model`、`ModelPart`、render-state 或 `PoseStack` 物件。

Alpha 42 初始只擷取 `LivingEntityRenderState` 範圍；其他實體命令類別是明確的後續工作。

<a id="coordinate-model"></a>
## 座標模型

實體渲染提交接收相對相機的位置 `(renderX, renderY, renderZ)` 與 `PoseStack`。Totem Lumen 擷取 dispatcher 入口姿勢，只從提交模型頂點移除 dispatcher 的位置偏移。

因此保留的幾何是實體局部座標，但已包含渲染器選定的方向、動畫、幼體／成體縮放、睡眠／游泳／潛行轉換、模型部件轉換與其他姿勢變動。

不可變快照另外儲存實體渲染狀態的絕對世界位置。世界空間邊界計算：

```text
worldBound = entityWorldPosition + capturedEntityLocalVertex
```

絕對世界位置與 AABB 在 CPU 保持雙精度。P17B GPU ABI 將其轉為整數區段原點加相對區段的 float 座標，避免遠距世界座標過早損失精度。

<a id="immutable-snapshot"></a>
## 不可變快照

`DynamicEntitySnapshot` 是共用／客戶端邊界，包含：

- Totem Lumen 實例 ID；
- 維度 ID；
- 實體類型 ID；
- 絕對世界位置；
- 世界空間 AABB；
- 複製的實體局部 quad 位置；
- 用於資料驅動實體材質取樣的複製逐頂點 UV 座標。

建構子防禦性複製幾何，並拒絕格式錯誤／非有限數值。此共用場景類型沒有 Minecraft 客戶端類別。

<a id="broad-phase"></a>
## 粗篩

體素 DDA 無法像 P14C／P14D 一樣透過所屬體素發現任意移動實體網格，因此 P17 在啟用 GPU 追蹤路徑前新增動態粗篩。

Alpha 42 基準將每個動態實體 AABB 放入所有重疊的 16x16x16 `SectionKey`。優先選擇區段分桶的原因：

- 重用 Totem Lumen 既有區段座標系統；
- 負座標已有定義清楚的向下取整語意；
- 移動實體只使少量區段成員關係變髒；
- 射線走訪可查詢目前區段的有界候選清單，而不線性掃描場景中所有實體；
- 同一機制日後可支援 P14D 跨格方塊實體幾何。

CPU 粗篩每區段預設固定容量為 32 個實體參照。溢位會明確計數，絕不能靜默破壞幾何。最終 GPU 容量僅可在執行時量測後調整。

<a id="capture-cache-and-lifecycle"></a>
## 擷取快取與生命週期

Minecraft 渲染狀態不被視為持久實體身分。`EntityRendererStateMixin` 觀察 Minecraft 26.2 官方映射的 `EntityRenderer.createRenderState(Entity, float)`，並將回傳的渲染狀態物件綁定至以 `(dimension id, Entity.getId())` 為鍵的 Totem Lumen 實例。後續 dispatcher／模型擷取使用該綁定處理目前幀。

這使每幀配置的渲染狀態使用一個穩定 Totem Lumen 實例 ID，同時確保保留場景不含即時 `Entity` 參照。Minecraft 改變擷取順序時，僅有診斷相容路徑會使用回退暫時 ID。

少數世界 tick 內未觀察到的項目會與穩定實體 ID 映射一併移除。斷線／關閉客戶端會清除所有綁定與快照。

第一個執行時診斷為：

```text
P17 dynamic entity geometry capture active: type=<entity type> quads=<count>
```

回退身分路徑另外記錄警告；成功的 Alpha 42 執行時關卡不得出現該警告。

這證明 Minecraft 即時實體提交路徑已到達通用擷取層；**單憑此結果不證明 GPU 渲染已完成**。

<a id="build-time-minecraft-abi-gate"></a>
## 建置時 Minecraft ABI 關卡

既有 mixin 描述符驗證器會對照實際 Minecraft 26.2 客戶端執行時類別，檢查所有 P17 面向 Minecraft 的方法：

- `EntityRenderer.createRenderState(Entity, float) -> EntityRenderState`；
- `EntityRenderDispatcher.submit(EntityRenderState, CameraRenderState, double, double, double, PoseStack, SubmitNodeCollector)`；
- 與 P14D 共用的兩個 `submitModel(...)` 實作。

這些是必要 mixin。描述符漂移必須令 CI 失敗，不能等到玩家啟動時才以 `InvalidInjectionException` 發現。

<a id="alpha-45-runtime-performance-work"></a>
## Alpha 45 執行時效能工作

Alpha 45 對 Alpha 44 驗證時觀察到的低 FPS 路徑新增不損失品質的 P17 粗篩最佳化。

P17 GPU 標頭現在帶有保守的全域實體區段最小／最大邊界。每條考慮實體的射線都先與此全域區域求交。未穿過區域的射線立即回傳，完全不走訪 512 bucket 區段雜湊；穿過的射線從全域邊界入口開始區段 DDA，不從原始相機、GI、陰影、透射或反射射線原點走過空區段。

這只改變粗篩工作；動態實體三角形／AABB 測試與最近命中排序不變。

擷取路徑也移除兩種高頻 Java 配置：

- 基本型別位置／UV 使用可增長 float 陣列，取代 `ArrayList<Float>` 裝箱；
- 移除熱路徑逐頂點建立 `Vector3f` 與臨時 16-float 矩陣陣列。

這些變更專門針對即使降低內部解析度、GI 品質、陰影品質及反射時仍存在的固定 P17 成本。

<a id="gpu-integration"></a>
## GPU 整合

Alpha 42 依明確關卡開發。

<a id="p17a--capture--cpu-broad-phase"></a>
### P17A — 擷取 + CPU 粗篩

狀態：**已實作／CI 通過**

- 已擷取 Player／一般 LivingEntity 模型提交。
- 穩定來源實體身分跨每幀暫時渲染狀態保留。
- 產生不可變場景快照。
- 已實作並以單元測試驗證區段分桶粗篩。
- CI 對照 26.2 驗證面向 Minecraft 的 mixin 描述符。

<a id="p17b--vulkan-scene-abi--upload"></a>
### P17B — Vulkan 場景 ABI + 上傳

狀態：**已實作／CI 通過**

`GpuDynamicEntityScene` 在既有像素目標及 P14 模型網格尾部之後新增獨立有界尾部，不擴大 32 位元體素紀錄。

基準容量：

- 256 個動態實體描述符；
- 65,536 個實體 quad；
- 512 個開放定址的區段候選 bucket；
- 每區段 32 個實體候選。

每個實體描述符儲存穩定 64 位元 Totem Lumen 實例 ID、整數原點區段座標、相對區段的實體原點與世界 AABB、首個 quad 偏移與 quad 數量，以及通用實體材質 slot。

每個 quad 儲存四個實體局部位置與四組 UV。實體材質使用固定 16 字描述符表和共用有界紋理池。Slot 0 是穩定基礎材質；額外 slot 由 CPU 根據實體類型 ID 解析。

區段候選表重用靜態體素查找的區段雜湊語意。候選溢位與最大探測長度均為明確診斷。

`P17DynamicEntityGpuUploader` 追蹤實體快取 revision；僅相機變動／靜態世界幀時，可只重打包／flush／複製 P17 尾部。因此實體動畫不會強制重打包所有區段體素。

上傳路徑日誌：

```text
P17 entity GPU scene: entities=<n>, quads=<n>, sectionBuckets=<n>, overflow=<n>, maxProbe=<n>, ...
```

實體場景改變時，Alpha 42 保守地停用該幀的時間 history 讀取；在逐像素 history 驗證納入 P17 專屬命中身分前，這能避免移動實體留下過期 P10／P11／P12 history 軌跡。

<a id="p17c--trace-integration"></a>
### P17C — 追蹤整合

狀態：**已實作／CI 通過，執行時驗證進行中**

動態實體三角形與體素／靜態模型命中競爭最近距離。同一動態幾何命中結果可供相機射線、日月可見性、局部光陰影、漫射 GI、環境／天空可見性、實體材質允許時的 P15 透射，以及 P16 反射使用。不使用僅反射或僅陰影的獨立實體幾何實作。

共用追蹤路徑現在供應通用 P17D 材質 ABI。核心 albedo／發光取樣由資料驅動；剩餘保真度缺口列於 P17D／後續工作，不需要實體專屬 shader 分支。

<a id="apple-m4--moltenvk-cold-compile-architecture"></a>
### Apple M4／MoltenVK 冷編譯架構

Apple M4 + MoltenVK 1.4.2 執行時量測顯示，舊拆分雖解決就緒隔離，但造成大得多的冷啟動成本：

```text
full lighting Vulkan pipeline:        992,772 ms  (~16m33s)
separate entity-enhanced base:      1,217,001 ms  (~20m17s)
warm-cache repeats:                         7–8 ms
```

獨立實體管線並不小：它重建幾乎整套 GI／環境／方塊幾何／流體／透射／PBR 控制流程，再加入實體追蹤，令驅動程式編譯兩份近乎重複、超過 10 萬字元的 compute shader。

目前架構因此使用一條正式完整光照管線：

1. 小型 bootstrap 仍是唯一早期 Vulkan 就緒橋接，絕不向玩家顯示；
2. 正式完整光照 shader 在同一來源包含靜態幾何、精確流體、PBR／材質著色與 P17 動態實體最近命中追蹤；
3. 執行時沒有第二條 `totem_lumen_p17_dynamic_entities.comp` Vulkan 管線；
4. 既有 `P17EnhancedBasePipeline` 類別僅是 dispatch／狀態掛接的相容介面，委派給統一完整光照程式；
5. 共用 `traceRayLimited()` 路徑仍能辨識實體，因此 P17 實體幾何仍參與主射線、日月／局部光可見性、漫射 GI 與 P15 透射；
6. P16 反射仍是獨立可選 pass，並獨立包含 P17 追蹤；
7. 統一完整光照管線就緒前仍顯示 Minecraft 一般畫面，因此首次 Metal 編譯很久也不會顯示不完整 Totem 渲染器。

CI 現在強制執行舊隔離規則的反面：統一正式 base **必須**包含 P17 實體標記，且不對 P17 變體進行第二次完整 base shaderc 編譯。

主要建置診斷：

```text
Unified full-lighting verification PASS:
staticWorld=true, fluids=true, pbr=true, dynamicEntities=true,
duplicateEntityPipeline=false
```

<a id="p17d--generic-entity-material-abi"></a>
### P17D — 通用實體材質 ABI

狀態：**已實作／CI 關卡；蜘蛛眼發光行為已經執行時驗證**

實體材質不再需要實體專屬 shader 分支。正式 shader 使用固定材質 slot 範圍與通用描述符，包含可選 albedo 紋理、可選發光紋理、發光增益、alpha cutoff、粗糙度、金屬度、反射倍率，以及供後續材質欄位使用的保留字。

實體類型 ID、資源路徑及個別實體調整完全由 CPU 透過下列檔案解析：

```text
assets/totem-lumen/entity_material_rules.json
```

例如蜘蛛／洞穴蜘蛛的 albedo 與眼睛覆蓋層只是資料項目；shader 不含蜘蛛識別符、旗標或蜘蛛專屬取樣函式。

必要的快取失效邊界：

```text
add/tune entity material rule or texture
    -> entity GPU data changes
    -> generated GLSL unchanged
    -> SPIR-V / MoltenVK pipeline cache stays reusable

change entity tracing algorithm or material ABI layout
    -> generated GLSL changes
    -> one-time pipeline rebuild
```

通用 ABI 目前處理實體 albedo／發光取樣及光學純量。盔甲、裝備、渲染圖層專屬材質、紋理 alpha 命中拒絕與非 Model 渲染器類別仍是獨立後續工作。

<a id="runtime-validation-state"></a>
## 執行時驗證狀態

目前 Apple M4／MoltenVK 路徑已實際測試：

- Player／LivingEntity 動態幾何存在於統一完整光照場景。
- 通用實體材質資料到達 shader 路徑。
- 蜘蛛／洞穴蜘蛛眼睛發光材質行為通過視覺驗證。
- Alpha 49 的連續 P17 上傳路徑，相比 Alpha 48 分割複製退化，實質改善執行時效能。

P17 被視為廣泛完成前仍需：

1. 以至少兩種不同模型的一般生物驗證行走／轉向／姿勢動畫；
2. 驗證消失／區塊移動／重新加入世界的清理，不留過期實體；
3. 驗證代表實體的方向／局部光陰影；
4. 啟用反射時驗證 P16 反射可見性；
5. 剩餘 P17D／P18D 材質工作完成後，驗證盔甲／裝備與紋理 alpha 命中拒絕；
6. 為掉落物品、載具、投射物、繩索／火焰、文字／顯示及自訂渲染器類別新增配接器及執行時關卡；
7. 將第一人稱手／手持物品渲染作為獨立視圖模型領域驗證；
8. 將目前實體場景 revision 改變時的全域時間 history 失效，替換為逐命中／逐實體 history 身分。

正式架構不再建立第二條增強 base Vulkan 管線。P17 追蹤編入統一完整光照 base，P16 仍是獨立可選反射 pass。

<a id="explicit-follow-ups"></a>
## 明確的後續工作

第一個 Alpha 42 領域不宣稱完整支援每個 Minecraft 實體渲染器。預期另需配接器／後續工作：掉落物品／物品渲染器提交；若船、木筏與礦車使用非 Model 命令路徑則需配接；箭／投射物與特殊自訂幾何；繩索；火焰；文字／顯示實體；自訂幾何回呼；紋理 alpha 輪廓測試；盔甲／裝備／材質保真度；以及與世界實體分開的第一人稱手／手持物品視圖模型渲染。

<a id="relationship-to-later-scene-quality-work"></a>
## 與後續場景品質工作的關係

P14E 精確流體幾何與 P18A／P18B／P18C LabPBR 整合現已實作，因此 P17 不再是阻礙這些里程碑的前置條件。目前順序：

```text
Alpha 59 baseline
  -> remaining P17 renderer-family/material coverage
  -> P18D entity/block-entity material fidelity
  -> shared primary-hit/G-buffer performance architecture
  -> P19+ advanced rendering
```
