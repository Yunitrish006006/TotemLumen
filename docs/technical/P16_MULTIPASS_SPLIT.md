<a id="p16-multi-pass-reflection-split"></a>
# P16 多階段反射拆分

<a id="why-alpha-36-exists"></a>
## 為何需要 Alpha 36

Alpha 34 證實大型 P16 SPIR-V 資料不能放在 LWJGL `MemoryStack`。Alpha 35 將 `vkCreateComputePipelines` 移出 Minecraft 渲染執行緒，讓遊戲維持回應；但 Apple M4 + MoltenVK 1.4.2 的執行時測試顯示，背景 pipeline 建立可能停留在 Metal 編譯路徑超過五分鐘仍未完成。

重要的區別是：

- Alpha 35 解決了渲染執行緒凍結；
- 它沒有讓單體 P12-P16 Metal pipeline 在受測的 Apple 路徑上達到實際可編譯的程度。

因此，延長等待時間不是採用的架構。

<a id="alpha-36-pass-model"></a>
## Alpha 36 pass 模型

```text
Scene SSBO
   |
   +--> Pass A: P12-P15 base renderer
   |      - primary voxel RT
   |      - P13 environment lighting
   |      - P14 local block geometry
   |      - P15 filtered glass transmission
   |      - temporal / denoise / one-bounce diffuse GI
   |      - writes base RGBA8-packed pixel words
   |
   +--> compute -> compute SSBO barrier
   |
   +--> Pass B: P16 reflection / roughness
          - reconstructs primary ray
          - reuses extracted P14 geometry trace helpers
          - reuses P15 filtered glass trace helpers
          - one bounded secondary reflection ray
          - Schlick Fresnel + metallic F0
          - adds reflected radiance to Pass A pixel words
   |
   +--> existing compute -> transfer barrier
   +--> existing buffer -> image copy
   +--> Minecraft HUD/world composite
```

兩個 pass 綁定相同的場景 storage buffer。Alpha 36 **不會**新增第二個完整場景 buffer，也不改變打包的 32-bit voxel ABI。

<a id="compilation-boundaries"></a>
## 編譯邊界

原本的 P16 Java shader transform 對 base shader 現在刻意不做任何動作。Pass A 只經 P12-P15 轉換。

Pass B 從精簡來源產生。它以已驗證的 P12-P15 轉換後 shader 為基礎，但只擷取反射所需的連續輔助函式區段：

1. section 查找 + P14 幾何 + trace 函式；
2. pack／unpack／material／random 輔助函式；
3. P13 環境 + P15 透射輔助函式。

它不包含 base pass 的時間累積、空間降噪、漫射 GI 整合、除錯分支或原本的 `main()` 控制流程。

這是 shader 複雜度的拆分，不只是執行緒拆分。

<a id="runtime-readiness-and-fallback"></a>
## 執行時就緒與備援

Pass A 仍是渲染器就緒條件。base pipeline 就緒後，Totem Lumen 可立即渲染 P12-P15 影格。

只有即時場景 SSBO 存在後才開始 Pass B。其 shaderc 和 Vulkan/Metal pipeline 建立工作由專屬 daemon worker 執行。Pass B 編譯期間：

- Minecraft 保持回應；
- Totem Lumen 基礎光照維持啟用；
- 反射暫時不顯示。

若 Pass B 失敗或驅動程式編譯器停滯，故障僅限於反射。它不可停用 P12-P15 渲染器，或強迫玩家永久回退至原版渲染。

<a id="synchronization"></a>
## 同步

P5 命令串流原本為：

```text
base dispatch -> compute-to-transfer barrier -> pixel buffer copy
```

Alpha 36 將其改為：

```text
base dispatch
-> compute-to-compute buffer barrier
-> optional P16 dispatch
-> existing compute-to-transfer barrier
-> pixel buffer copy
```

插入的 barrier 對共用場景 SSBO 使用 shader-write 來源存取與 shader-read/write 目標存取。因此既有最終 barrier 在傳輸前涵蓋 P16 像素寫入。

<a id="runtime-log-gates"></a>
## 執行時日誌條件

預期的基礎渲染器路徑：

```text
Background shader prewarm COMPLETE
Background Vulkan pipeline creation START
Background Vulkan pipeline creation COMPLETE
P5 stable GPU lookup READY
```

場景 buffer 附加後，反射獨立開始：

```text
P16 split pipeline creation START
P16 split pipeline creation COMPLETE
P16 multipass reflection READY
```

Alpha 36 的關鍵要求是 `P5 stable GPU lookup READY` 不依賴 `P16 split pipeline creation COMPLETE`。

<a id="ci-gates-and-shaderc-policy"></a>
## CI 條件與 shaderc 政策

CI 分別以執行時相同的最佳化等級編譯兩份 shader 來源：

- P12-P15 base shader：O0；
- P16 分離反射 shader：O0。

P16 pass 最初以 shaderc 效能最佳化測試。雖然編譯成功，該實驗從 40,898 字元來源產生了 1,515,084 bytes 的 SPIR-V 模組，並在 CI 花費約 20 秒。相同分離來源的 O0 建置產生 107,128 bytes，且幾乎立即驗證完成。因此明確拒絕 P16 效能最佳化路徑，直到 shader 結構改變到足以重新測試。

採用的 Alpha 36 CI 測量如下：

| Pass | GLSL 字元數 | 最佳化 | SPIR-V bytes | 結果 |
| --- | ---: | --- | ---: | --- |
| P12-P15 base | 60,796 | O0 | 157,952 | 0 警告 / 0 錯誤 |
| P16 reflection | 40,898 | O0 | 107,128 | 0 警告 / 0 錯誤 |

任一 shader 未通過 shaderc 驗證時，不可合併變更。

<a id="follow-up"></a>
## 後續工作

持久化 `VkPipelineCache` 在 Alpha 36 之後仍有用，但現在它屬於優化，不是讓渲染器可用的必要機制。未來渲染器階段應優先新增有界 pass，而不是持續擴大單一 compute shader。
