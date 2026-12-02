<a id="p16-reflection--roughness"></a>
# P16 反射與粗糙度

狀態：**Alpha 33 實作基準**

P16 將 Totem Lumen 既有的客戶端材質粗糙度／金屬度概念轉為可見反射行為，不改變 32-bit voxel 儲存 ABI，也不新增第二條渲染路徑。

<a id="scope"></a>
## 範圍

Alpha 33 基準在 GI composite 路徑中，對不透明／完整立方體表面新增一條確定性的次級反射射線。

```text
primary hit
  -> decode roughness + metallic
  -> mirror reflection direction
  -> widen direction by roughness
  -> trace one filtered secondary ray
  -> evaluate sky/environment or reflected surface radiance
  -> Schlick Fresnel / metallic F0
  -> add reflection to GI composite
```

這刻意是一個有界的基準。P16 **不會**加入遞迴鏡面傳輸、多次反彈反射、ReSTIR、SSR、第二個 render pass 或硬體 RT 要求。

<a id="material-fallback-model"></a>
## 材質備援模型

在整合資源包／LabPBR metadata 之前，客戶端透過 `BaselineSurfaceProperties` 提供確定性的內建備援。

代表值：

| 表面 | 粗糙度 | 金屬度 |
| --- | ---: | ---: |
| 水 | 0.04 | 0.00 |
| 透明／染色玻璃 metadata | 0.05 | 0.00 |
| 冰 | 0.12 | 0.00 |
| 金磚 | 0.22 | 0.95 |
| 鐵磚 | 0.30 | 0.88 |
| 獄髓磚 | 0.38 | 0.82 |
| 銅磚／切製銅 | 0.32 | 0.78 |
| 斑駁銅 | 0.44 | 0.56 |
| 鏽蝕銅 | 0.58 | 0.32 |
| 氧化銅 | 0.72 | 0.12 |
| 泥土／一般備援 | 0.80 | 0.00 |

這些是渲染器備援，不是伺服器遊戲規則。未來的資源包 PBR 層應在客戶端取代它們。

<a id="voxel-abi"></a>
## Voxel ABI

每個 voxel word 的低 16 bits 仍為材質 ID，高 16 bits 仍為幾何 metadata。

P16 新增幾何系列：

```text
0x9000 = SURFACE_CUBE

low parameter bits:
0..3  roughness 0..15
4..7  metallic  0..15
```

兩個值均量化為四個 bits。P14 幾何遍歷刻意將此系列當作一般完整立方體快速路徑。

影響：

- voxel 大小維持 **32 bits**；
- 不配置新的逐 voxel GPU buffer；
- section 上傳大小不變；
- 既有 P14/P15 幾何系列維持相容。

P15 透射玻璃保留既有 `0x8000`／玻璃片 metadata，不改寫為 `SURFACE_CUBE`。

<a id="reflection-model"></a>
## 反射模型

P16 從主要命中點發出一條次級射線。

- 最大反射距離：**64 格**。
- 方向從理想鏡面 `reflect()` 開始。
- 粗糙度以一次確定性取樣擴大射線方向。
- 粗糙度擴散大致與 `roughness²` 成比例。
- Fresnel 使用 Schlick 近似。
- 電介質 F0 基準為 `0.04`。
- 金屬材質使 F0 趨向材質基礎色。
- 粗糙表面減少反射能量貢獻。

反射射線使用 P15 過濾式追蹤路徑，因此**沿反射射線**遇到的染色／透明玻璃可為反射輻射染色／衰減。

<a id="current-limitations"></a>
## 目前限制

| 項目 | Alpha 33 狀態 |
| --- | --- |
| 一條次級反射射線 | 已實作 |
| 粗糙度控制擴散 | 已實作 |
| 金屬 F0 響應 | 已實作 |
| Schlick Fresnel | 已實作 |
| 沿射線穿過 P15 玻璃的反射 | 已實作 |
| 完整立方體粗糙度／金屬度 metadata | 已實作 |
| 形狀方塊的逐材質粗糙度 metadata | 延後 |
| 透明／染色玻璃表面 Fresnel | 隨折射工作延後 |
| 遞迴／多次反彈鏡面光 | 不包含 |
| 貼圖／PBR 驅動的表面屬性 | 未來資源包／LabPBR 階段 |
| RT 材質響應中的真實貼圖 albedo | 未來資源包整合 |

P15 目前允許鏡頭射線穿過可透射透明／染色玻璃後才回傳不透明主要命中。因此 P16 尚不宣稱物理上正確的玻璃表面 Fresnel 反射；這屬於之後的折射／介面傳輸工作。

<a id="performance-model"></a>
## 效能模型

目前 `GI Composite` 路徑中，每個命中像素最多增加一次反射追蹤。

```text
P12/P15 GI composite:
  primary + GI + visibility/transmission work

P16 GI composite:
  previous work + <= 1 reflection secondary ray
```

反射距離上限為 64 格，並使用既有雜湊 section 查找／DDA／P14 幾何／P15 透射路徑。

P16 表面 profile 編碼不會增加 CPU 場景 buffer 大小。

優化前必須測量執行時效能。尤其 Apple M4／MoltenVK 驗證應在相同場景比較 P16 前後的 GPU／影格成本，不能只依賴理論射線數。

<a id="validation-plan"></a>
## 驗證計畫

1. CI 使用完整 P12 -> P16 轉換鏈，將 shader transform 編譯為 SPIR-V。
2. 比較金磚／鐵磚／獄髓磚和泥土：金屬應顯示明顯較強的反射輻射。
3. 比較拋光／黑曜石／冰／水等低粗糙度表面與一般粗糙方塊。
4. 移動鏡頭經過掠射角，確認 Schlick Fresnel 朝掠射入射時增強反射。
5. 在反射表面與反射環境／光源之間放染色玻璃，確認反射射線被染色／衰減，而不是把玻璃當成不透明。
6. 確認一般粗糙地形不會變成鏡面。
7. 確認即時方塊編輯仍正確使既有 temporal/GI history 失效。
8. 確認沒有 Vulkan validation、shaderc、MoltenVK 或場景上傳錯誤。
9. 在改變射線數、距離或取樣策略前，記錄客戶端影格時間／GPU 成本觀察。
