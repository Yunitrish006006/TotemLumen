# P16 MoltenVK 管線停滯

<a id="runtime-finding"></a>
## 執行時發現

Alpha 34 修正了 `vkCreateShaderModule` 期間 LWJGL `MemoryStack` 溢位，但 Apple Silicon 執行日誌顯示下一個阻塞階段：

```text
P14B Vulkan pipeline creation START: shader=totem_lumen_p12_one_bounce_gi.comp
```

在客戶端失去回應前沒有對應的 `COMPLETE`。Alpha 34 的 P16 單體 compute 著色器約為 64k 個 GLSL 字元、165k 位元組的 O0 SPIR-V。

MoltenVK 必須在 `vkCreateComputePipelines` 期間將 SPIR-V 轉換成 MSL 並編譯 Metal 管線；此工作絕不能阻塞 Minecraft 渲染執行緒。

<a id="alpha-35-result"></a>
## Alpha 35 結果

Alpha 35 將主要 GI 管線建立移至專屬 daemon worker。Apple M4 + MoltenVK 1.4.2 執行測試確認 Minecraft 保持回應，但背景管線超過五分鐘仍未完成。玩家可進入世界並使用除錯控制；由於單體管線建立前無法達到 `P5 stable GPU lookup READY`，Totem Lumen 維持原版繪圖。

這證明背景執行緒雖然必要，但還不夠：P12–P16 單體驅動編譯本身在測試的 Apple 路徑上已不切實際。

<a id="alpha-36-accepted-resolution"></a>
## Alpha 36 採納的解法

Alpha 36 調整管線邊界，不再延長逾時時間：

1. P12–P15 成為基礎 compute 管線，並維持為渲染器就緒門檻。
2. P16 反射／粗糙度成為使用同一場景 SSBO 的獨立第二個 compute pass。
3. 透過 compute-to-compute buffer barrier 連接基礎像素寫入與反射 pass。
4. P16 著色器和驅動管線由 daemon worker 獨立編譯。
5. P16 編譯緩慢或失敗時，P12–P15 渲染器仍可使用；只有反射不可用。
6. 停用 P16 單體 Java 著色器注入。
7. 大型 SPIR-V 資料保留在 native heap，不使用 LWJGL `MemoryStack`。

Alpha 36 CI 記錄的 O0 著色器大小如下：

| Pass | GLSL 字元數 | SPIR-V 位元組數 |
| --- | ---: | ---: |
| P12–P15 基礎 | 60,796 | 157,952 |
| P16 反射 | 40,898 | 107,128 |

拆分反射 pass 的 shaderc 效能最佳化實驗遭否決：該著色器膨脹至 1,515,084 位元組，CI 編譯約需 20 秒。因此在此里程碑中，兩個 pass 的正式路徑皆採用 O0。

詳細同步與就緒契約記錄於 `P16_MULTIPASS_SPLIT.md`。

<a id="persistent-pipeline-cache-follow-up"></a>
## 持久管線快取後續工作

依管線快取相容性與 Totem Lumen 著色器修訂識別、相容裝置／驅動的持久 `VkPipelineCache`，仍有助於減少重複啟動時的編譯。

它現在僅是最佳化。Alpha 36 的正確性與基礎渲染器可用性不得依賴暖快取或 P16 管線就緒。

<a id="runtime-gates"></a>
## 執行時驗收門檻

基礎渲染器應能獨立就緒：

```text
Background shader prewarm COMPLETE
Background Vulkan pipeline creation START
Background Vulkan pipeline creation COMPLETE
P5 stable GPU lookup READY
```

P16 隨後具有獨立、可選的就緒序列：

```text
P16 split pipeline creation START
P16 split pipeline creation COMPLETE
P16 multipass reflection READY
```

Alpha 36 的關鍵不變條件：

> `P5 stable GPU lookup READY` 不得等待 `P16 split pipeline creation COMPLETE`。

若第二個序列緩慢或失敗，Minecraft 與 P12–P15 Totem Lumen 渲染器必須保持回應且可見。
