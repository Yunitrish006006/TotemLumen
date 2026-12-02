<a id="p18-resource-pack--labpbr-integration--alpha-44"></a>
# P18 資源包／LabPBR 整合——Alpha 44

<a id="status"></a>
## 狀態

- **P18A 渲染器解析的紋理身分 + LabPBR 1.3 解碼契約：已實作／CI 通過**
- **P18B 有界 PBR 紋理 GPU 場景 + 紋理方塊表面表：已實作／CI 通過**
- **P18C 共用 LabPBR 著色 + alpha 覆蓋：已實作／SHADER CI 通過；執行時視覺驗收仍在進行**
- **動畫 PBR 影格選擇：已實作／CI 通過；離散遊戲 tick 選擇已啟用，小於 tick 的插值延後**
- **P18D 實體／方塊實體材質保真度：透過通用 P17 實體材質 ABI 部分實作；更廣泛保真度仍待處理**
- **P18E 高度／POM 與次要 LabPBR 色頻：延後**

Alpha 44 以已接受的 Alpha 43 渲染器／設定分支為基礎，除非後續量測關卡證明必要，否則不擴大既有 32 位元體素字。

<a id="target-format"></a>
## 目標格式

第一種支援的資源包材質格式是 **LabPBR 1.3**。

資源慣例：

```text
<texture>.png      albedo / alpha
<texture>_n.png    normal XY + AO + height
<texture>_s.png    smoothness + F0/metal + porosity/SSS + emission
```

資源包可在 `assets/minecraft/optifine/texture.properties` 宣告 `format=lab-pbr/1.3`。若資源包未宣告但提供有效輔助貼圖，P18 也必須安全降級。

<a id="canonical-labpbr-13-decode"></a>
### 標準 LabPBR 1.3 解碼

法線貼圖：

- R／G：DirectX 切線空間 X／Y。Totem 將向下的 Y 轉為自身 +Y 切線慣例。
- B：環境遮蔽。
- A：供後續 POM 使用的高度。

鏡面貼圖：

- R：感知平滑度，解碼為 `roughness = (1 - R)^2`。
- G 0–229：線性儲存為 G/255 的介電質 F0（229 ≈ 0.898）。
- G 230–237：預定義金屬。
- G 238–254：保留／自訂金屬相容範圍。
- G 255：以 albedo 作為導體反射率的自訂金屬。
- B 0–64：孔隙度。
- B 65–255：次表面／厚度領域。
- A 1–254：發光強度；0／255 視為不發光端點。

`LabPbr13Decoder` 是 CPU 參考實作。GPU 解碼必須符合其單元測試。

<a id="p18a--renderer-resolved-surface-identity"></a>
## P18A — 渲染器解析的表面身分

P18 不能從方塊登錄 ID 推測紋理。Minecraft／Fabric 模型輸出仍是權威來源。

對 P14C 方塊模型，既有 `FabricBlockStateModel.emitQuads(...)` 路徑現在保留：

- 渲染器輸出的精確 quad 位置；
- 已解析紋理 sprite 資源 ID；
- 以 sprite 而非拼接圖集正規化的逐頂點 UV 座標。

透過 Fabric `SpriteFinder` 從 quad 宣告的圖集找回 sprite。保留資料只包含 Totem 擁有的不可變紀錄中的字串／浮點數；不保留 `TextureAtlasSprite`、`TextureAtlas`、`QuadView` 或其他 Minecraft 渲染器物件。

必須使用 sprite 局部 UV。資源重新載入重新拼接或移動 sprite 時，圖集 UV 會過期。

<a id="generic-meshes"></a>
### 通用網格

`BlockModelMeshRegistry` 的靜態網格去重現在除位置外也包含 `QuadSurface` 中繼資料。幾何相同但面紋理不同的兩個模型不得合併為同一網格 ID。

P14D 動態網格目前經相容路徑進入並取得無紋理表面。實體／方塊實體紋理保真度屬 P18D。

<a id="canonical-full-cubes"></a>
### 標準完整方塊

完整方塊必須保留快速 AABB 求交路徑。因此 P18A 以固定順序將渲染器解析的六個面記錄至 `BlockSurfaceSetRegistry`：

```text
0 -X
1 +X
2 -Y
3 +Y
4 -Z
5 +Z
```

登錄使用與 12 位元相容的最大 ID 4095。P18A 僅擷取／去重表面集合，刻意保持現有 `SURFACE_CUBE` 幾何碼不變，直到 P18B 上傳表面集合表且 P18C 能在無視覺退化下使用。

<a id="p18b--bounded-pbr-texture-scene"></a>
## P18B — 有界 PBR 紋理場景

第一階段已實作的 GPU 場景使用精簡 SSBO 紋理尾部，因為既有 P5／P12／P16 管線綁定一個場景儲存 buffer。

目前不變條件：

- 模型擷取只觀察渲染器解析的 sprite ID；PNG 解碼延後至客戶端 tick 並限制每 tick 數量，使區段網格 worker 不同步解碼資源包；
- 已解碼 albedo／`_n`／`_s` 像素複製至 Totem 擁有的不可變資料；
- 穩定 12 位元紋理 handle 在資源重新載入時保留，資料 revision 被替換；
- GPU 尾部保留原始 albedo alpha 和法線／鏡面輔助色頻；
- 每張上傳紋理限制為 128x128，同時保留長寬比；
- GPU 紋理總容量上限 2,097,152 texel，明確診斷丟棄的紋理；
- 缺少 `_n`／`_s` 貼圖時明確表示，並回退至基礎材質行為；
- 標準完整方塊使用固定索引六面表面集合表，並留在 AABB 快速路徑；
- 通用 P14C 網格紀錄帶有 sprite 局部 UV 與紋理 handle；
- 不新增玩家執行時對外部 PBR 工具的依賴。

後續若量測證明在原生 Vulkan 與 MoltenVK 上顯著較快，可將 PBR 貼圖移至取樣 Vulkan 影像。目前有界選擇依 handle／順序進行，並非最終依距離優先的常駐策略；這仍是執行時效能分析後可能的最佳化。

<a id="p18c--shared-material-evaluation"></a>
## P18C — 共用材質評估

同一表面評估必須供應所有使用者：主／相機著色、日月可見性響應、局部光響應、漫射 GI、適用時的 P15 透射、P16 反射／菲涅耳，以及發光表面輻射亮度。

已實作的共用 `P18SurfaceSample` 對接受的 P14C／紋理方塊命中解析：資源包 albedo、由 LabPBR R／G 重建的切線空間法線、法線貼圖 B 色頻的 AO、感知平滑度轉粗糙度、線性介電質 F0 或金屬身分、預定義金屬碼 230–237 與相容自訂金屬回退，以及 LabPBR 發光。

射線命中 ABI 保持不變。只對已接受的著色命中重建紋理身分／UV／切線基底，避免擴大 P14E／P17／P16 共用 `HitResult` 契約。

P12 環境光、GI 與局部光使用同一材質樣本。P16 反射使用相同法線、粗糙度、F0、金屬狀態與 albedo。AO 影響環境／間接項，不直接抑制發光輻射亮度。

高度／POM、孔隙濕潤度與次表面散射刻意留至後續關卡。

<a id="alpha-coverage-is-part-of-the-baseline"></a>
### Alpha 覆蓋屬於基準的一部分

P18 上傳／著色時不丟棄 albedo alpha。

- alpha = 0：texel 是孔洞；拒絕候選三角形命中並繼續射線走訪；
- alpha = 255：一般不透明紋理命中；
- 0 < alpha < 255：隨機覆蓋；利用穩定逐候選雜湊與幀種子，以 alpha/255 機率接受候選，使時間累積趨近原始覆蓋率而不將表面變成假的玻璃體積。

此 alpha 測試在幾何三角形／AABB 求交後、接受共用命中前執行，因此主射線、日月陰影、局部光陰影、GI 與 P16 反射看到相同覆蓋輪廓。真正玻璃／水體積與介面透射仍由 P15／P14E 負責。

<a id="stable-material-abi"></a>
## 穩定材質 ABI

ABI v4 之後，P18 紋理／材質調整由資料驅動。產生的正式 GLSL 為每個紋理讀取固定 24 字描述符。執行時材質值使用下列穩定描述符 slot：

```text
+11 baseline_emission_scale
+12 labpbr_emission_scale
+13 roughness_scale
+14 normal_strength
+15 alpha_cutoff
+16 reflection_scale
+17..+23 reserved
```

這些值以上傳 GPU 資料提供。因此編輯紋理規則**不會**改變產生的 GLSL 來源、SPIR-V 快取鍵或 MoltenVK 管線身分。

內建預設位置：

```text
assets/totem-lumen/material_rules.json
```

資源包可以覆寫該資源。例如：

```json
{
  "textures": {
    "minecraft:block/campfire_log_lit": {
      "baseline_emission_scale": 0.0
    },
    "minecraft:block/example_emissive": {
      "labpbr_emission_scale": 1.5,
      "roughness_scale": 0.8,
      "normal_strength": 1.2,
      "alpha_cutoff": 0.5
    }
  }
}
```

語意：

- `baseline_emission_scale`：倍率套用於粗略 Minecraft／BlockState 表面自發光，不改變方塊的局部光貢獻；
- `labpbr_emission_scale`：倍率套用於 LabPBR 鏡面 alpha 發光色頻；
- `roughness_scale`：調整基礎／LabPBR 解碼後的粗糙度；
- `normal_strength`：在重建 Z 前縮放切線空間法線貼圖 X／Y；
- `alpha_cutoff`：`0` 保留隨機部分 alpha 覆蓋；大於零使用固定閾值。

僅修改這些規則不得要求重新編譯 shader 或 Metal 管線。ABI 佈局變動仍需一次 shader 重建，並必須遞增 P18 紋理 ABI 版本。

<a id="stable-renderer-runtime-data"></a>
## 穩定渲染器執行時資料

共用渲染器調整值現在透過保留的 96 字幀標頭與 16 字材質執行時紀錄上傳。值位於：

```text
assets/totem-lumen/renderer_runtime.json
assets/totem-lumen/block_material_rules.json
```

執行時標頭涵蓋局部光增益、反射散布／能量／偏移、透射層與 epsilon 控制、水／熔岩光學顏色、流體反射屬性、表面發光增益及 GI 顯示增益。標頭第 89 至 95 字保留給未來數值控制。

每材質執行時紀錄包含發光 RGB／強度、透射 RGB、不透明度、IOR、粗糙度、金屬度、功能旗標、局部光半徑／強度倍率、反射倍率及一個保留字。

方塊規則支援有序 `exact`、`prefix`、`suffix` 與 `contains` 比對器。因此資源包可調整個別方塊或方塊類別而不改變產生的 GLSL。數值規則變更只需更新場景／材質資料，不改變 SPIR-V 或 MoltenVK 管線快取身分。

預期失效邊界：

```text
material_rules.json / block_material_rules.json / renderer_runtime.json
    -> GPU data changes
    -> shader binary unchanged

ray-tracing algorithm / control flow / ABI layout
    -> shader source changes
    -> one-time SPIR-V / driver pipeline rebuild
```

<a id="surface-emission-separation"></a>
## 表面發光分離

方塊光發射與可見表面自發光是獨立事項。

體素／材質表仍保留方塊 Minecraft 發光等級，使營火、燈與其他光源繼續照亮附近幾何。P18 表面著色接著逐紋理表面解析自發光：

- 存在 LabPBR 鏡面貼圖時，其逐 texel 發光色頻為權威，不再於下方疊加粗略 BlockState 發光；
- 內建 `material_rules.json` 將 `baseline_emission_scale: 0` 指派給原版營火木材 sprite；這是資料，不是 shader 特例；
- 沒有 LabPBR 發光貼圖時，營火火焰 sprite 仍可使用原版方塊發光回退。

這避免整個營火模型發亮，同時保留局部光貢獻與動畫火焰發光。

<a id="animated-textures"></a>
## 動畫紋理

Minecraft 動畫紋理屬於 P18 紋理場景，不是每幀 CPU 上傳。

對任何含 `.png.mcmeta` 動畫區段的已觀察 albedo、法線或鏡面資源，Totem Lumen 現在保留影格寬／高、預設 `frametime`、明確 `frames` 順序、逐影格 `time` 覆寫、供診斷的 `interpolate` 要求，以及 albedo、法線與鏡面／發光貼圖各自的時間軸。

若 LabPBR `_n` 或 `_s` 貼圖沒有側檔中繼資料但與 albedo 影格網格一致，便繼承 albedo 動畫。這涵蓋輔助貼圖依賴基礎紋理動畫的資源包。

GPU 常駐資料將每種獨特影格組合儲存一次，加上有界逐 tick 查找時間軸。場景標頭第 53 字傳送目前世界遊戲 tick，因此 alpha 裁切、albedo、法線、粗糙度／金屬度及 LabPBR 發光都選擇相同目前動畫狀態，而不必每 tick 重新上傳整個 P18 紋理尾部。

目前基準使用離散影格選擇。會偵測並保留 Minecraft `interpolate: true`，但小於 tick 的混合延後；影格順序與時間仍保留。

只要 Minecraft 解析的模型幾何將 sprite 暴露給既有 P14／P18 擷取路徑，此路徑旨在涵蓋營火／火焰類紋理等動畫方塊／模型表面。

<a id="p18d--fidelity-follow-up"></a>
## P18D — 保真度後續工作

通用 P17 實體材質 ABI 現在為支援的實體材質 slot 提供資料驅動 albedo／發光紋理與光學純量。蜘蛛／洞穴蜘蛛眼睛發光已透過該通用路徑完成執行時驗證。

剩餘保真度工作：方塊實體紋理身分；完整玩家皮膚／實體紋理涵蓋；盔甲／裝備及渲染圖層專屬材質；實體／方塊實體的紋理 alpha 命中拒絕；目前映射的通用材質規則以外的發光圖層；以及非 Model 渲染器類別的材質身分。

剩餘 P17 材質保真度技術債在此與 P18 匯合。

<a id="ci-gate"></a>
## CI 關卡

目前 Alpha 59 CI 持續驗證：

- Java 25 編譯 + 單元測試；
- P18 紋理／表面 ABI 測試；
- 統一完整 base 與 P16 反射 pass 的 P18 紋理表面驗證；
- 統一完整 base 與 P16 反射 pass 的 P18 LabPBR 著色驗證；
- 動畫紋理／材質選擇標記；
- bootstrap、統一完整光照／P14E／P17／P18 及拆分 P16 反射均以零錯誤通過 shaderc 編譯。

舊的獨立 P17 增強 base shader 已不是正式編譯目標。

<a id="runtime-validation-gate"></a>
## 執行時驗證關卡

P18A／B／C 已實作，但廣泛視覺驗收仍需：

1. 資源重新載入後偵測到 LabPBR 1.3 資源包；
2. 變更／重新載入資源包會更新保留的 PBR 紋理，不必重啟世界；
3. 石頭／木材類介電質的粗糙度／F0 視覺改變，而幾何不變；
4. 預定義／自訂金屬產生類導體反射行為；
5. 切線法線貼圖改變光照／反射方向，而不改變命中幾何；
6. AO 調制間接／環境貢獻，不壓制直接發光；
7. LabPBR 發光在紋理表面提供貢獻；
8. 無 PBR 貼圖的資源包回退至 Alpha 43 基準；
9. 完整方塊留在快速求交路徑；
10. 通用 P14C 網格使用渲染器解析的逐 quad 紋理身分；
11. Alpha 43 流體／實體／渲染設定行為仍正常運作；
12. 零 alpha albedo texel 在 P14C 表面產生射線真正可見的孔洞；
13. 中間 alpha 不變成假的不透明三角形或假的 P15 玻璃體積；
14. bootstrap 就緒與較大、具 PBR 的管線保持獨立。
