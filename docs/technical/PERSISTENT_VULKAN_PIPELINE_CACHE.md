<a id="persistent-vulkan-pipeline-cache"></a>
# 持久化 Vulkan Pipeline Cache

狀態：**下方為目前磁碟可靠性後續工作；保留歷史 Alpha 38 設計供參考。**

<a id="2026-10-03-concurrent-cache-file-reliability"></a>
## 2026-10-03：並行快取檔案可靠性

目前實作使用整個 session 共用的快取，不同於下方歷史短生命週期設計。本次後續工作只改變不透明快取檔案 I/O；快取鍵、Vulkan handle 生命週期、shader 與 GPU dispatch 不變。

- `PipelineCacheFiles` 開啟同一個檔案 handle 執行大小檢查與讀取。即使其他寫入者使檔案增長，讀取仍受 64 MiB payload 限制；最多額外讀一個 byte 偵測溢出。
- 每次儲存在目標旁使用獨立且名稱唯一的暫存檔，寫入完整 blob，強制將內容寫入儲存裝置，並原子性取代目標。兩個遊戲程序不再共用或截斷同一個 `.tmp` 檔案。
- 原子性取代不可用或失敗時，儲存回報 I/O 失敗，不嘗試非原子取代。舊快取仍可用，清理只移除本次操作的暫存檔。
- 無法讀取、大小無效或被驅動程式拒絕的資料會被忽略，不刪除：另一程序可能已將該路徑取代為有效快取。一般編譯仍可使用空快取繼續。
- 儲存採**最後成功的寫入者獲勝**，不跨程序合併快取。程序突然結束可能留下唯一暫存檔；這不保證 directory fsync／斷電持久性。

七個確定性測試涵蓋檔案缺失、完整取代、讀取大小限制、無效寫入、不支援原子取代、注入 I/O 失敗，以及重疊寫入者與有界讀取者。隔離的原生編譯器探測現在透過同一 helper 匯入／匯出，並記錄其編譯後 class 雜湊。單元測試與編譯器探測都不能證明遊戲世界啟動速度、畫面正確性、FPS 或 Apple Silicon/MoltenVK 驗收。

<a id="validation-evidence"></a>
### 驗證證據

- Java 25.0.3 / Gradle 9.6.1：最終 `--offline build prepareCompileResearch` 通過（159 項測試、零失敗／錯誤）。Shader 編譯、設定的 Minecraft 26.3 mixin descriptor 與 RGB 驗證器通過。獨立 worker 關閉驗證器也在最後的非檔案 guard 更新前通過。此 checkout 沒有 Gradle wrapper；使用文件記錄的本機發行版。
- 最終 RTX 5060 Ti 編譯器探測：
  `build/reports/compile-research/cache-files-bootstrap-empty-final-20261003/`
  和 `cache-files-bootstrap-import-final-20261003/`。兩者皆以 `vkResult=0` 和 `deviceDestroyed=true` 完成。第一個儲存 21,980 bytes；第二個程序讀到相同 SHA-256，回報 `applicationCacheHit=true`。原生建立時間分別為 31.467 ms 與 25.875 ms；這是各一次編譯觀察，**不是**前後效能證據。驅動程式內部快取未受控制；沒有執行世界或 GPU dispatch。
- 專用伺服器入口 smoke test：Minecraft 26.3 / Loader 0.19.5 / Fabric API 0.160.5+26.3 載入 Lumen 並記錄伺服器玩法註冊，接著在預期的 EULA 條件退出。新的空 run 目錄亦記錄缺少 `server.properties`；沒有使用既有世界或 EULA 同意。證據：`/tmp/lumen-cache-server-smoke.kWKZZ1/run/logs/latest.log`。這是載入檢查，不是世界 tick／遊戲玩法驗收。`jdeps` 確認新 helper 只依賴 `java.base`；玩家 JAR 不含 research classes。
- 剩餘驗收條件：實際 Minecraft 快取儲存／重新啟動與渲染生命週期、Apple Silicon/MoltenVK、畫面驗收與 FPS。共用契約、Observer UI／傳輸、遊戲光照規則及網路 payload 均未變更。此 patch 不代表更廣泛的執行時驗證矩陣完成，也不授權發布。

<a id="historical-alpha-38-notes"></a>
## 歷史 Alpha 38 紀錄

<a id="motivation"></a>
## 動機

Alpha 37 確認 P14C 通用模型渲染器在 Apple M4 + MoltenVK 1.4.2 上正確，但首次使用的驅動 pipeline 編譯對一般啟動而言太慢：

| Pipeline | Alpha 37 首次編譯觀察值 |
| --- | ---: |
| P12-P15 base | 475,698 ms (~7m 55.7s) |
| P16 reflection | 71,467 ms (~71.5s) |

同次執行的 GLSL -> SPIR-V 僅 91 ms，因此啟動瓶頸是驅動／MoltenVK／Metal pipeline 階段，而不是 shaderc。

Alpha 35/36 已將 pipeline 建立移出 Minecraft 渲染執行緒，並把 P16 從 base pass 分離，因此慢速編譯器不再凍結遊戲。Alpha 38 加入持久化，讓成功的驅動工作可在之後啟動時重用。

<a id="design"></a>
## 設計

Totem Lumen 使用 Vulkan 不透明的 `VkPipelineCache` 資料作為持久化邊界。

```text
pipeline build worker
    -> identify physical device / driver
    -> load persisted opaque cache blob if present
    -> vkCreatePipelineCache(pInitialData)
    -> vkCreateComputePipelines(..., pipelineCache, ...)
    -> vkGetPipelineCacheData
    -> atomic file replace
    -> vkDestroyPipelineCache
```

`VkPipelineCache` handle 刻意維持短生命週期：只在單次 pipeline 建立前後存在，並於 build 呼叫返回前銷毀。這避免引入生命週期必須配合 Minecraft VkDevice 關閉的長期 Vulkan 子物件。

Base 與 P16 使用相同快取檔。base pipeline 成功後寫入其快取資料；P16 載入更新後的 blob，加入自身 pipeline 產生的驅動資料，再寫回合併的不透明 blob。之後啟動遊戲時因此可使用兩條 pipeline 產生的快取資料。

<a id="cache-key-and-location"></a>
## 快取鍵與位置

快取檔位於 Minecraft 遊戲目錄下：

```text
cache/totem-lumen/vulkan-pipelines/
```

檔名包含：

- Totem Lumen 快取 schema 版本；
- Vulkan `vendorID`；
- Vulkan `deviceID`；
- Vulkan `driverVersion`；
- Vulkan `pipelineCacheUUID`。

二進位格式由 Vulkan 實作擁有。Totem Lumen 不解析或修改 blob。

驅動／GPU／cache UUID 變更時自然選擇不同檔案，不會將不相容資料交給新實作。

<a id="failure-policy"></a>
## 失敗處理政策

Pipeline cache 持久化是一項優化，絕不是渲染器正確性的依賴。

- 快取不存在 -> `MISS`，正常編譯並在成功後儲存；
- 快取有效 -> `HIT`，交給 pipeline 建立並儲存更新後 blob；
- 快取遭拒／損壞 -> 捨棄並以空 `VkPipelineCache` 重試；
- 快取 I/O 或快取物件失敗 -> 退回 `vkCreateComputePipelines(..., VK_NULL_HANDLE, ...)`；
- pipeline 建立本身仍遵循既有 Alpha 35/36 背景失敗政策。

大於 64 MiB 的快取 blob 因防禦性合理範圍限制而被拒絕。檔案系統支援時，寫入使用暫存檔後原子取代。

<a id="runtime-logging"></a>
## 執行時日誌

乾淨快取首次啟動時預期：

```text
Vulkan pipeline cache MISS: shader=totem_lumen_p12_one_bounce_gi.comp, ...
...
Vulkan pipeline cache SAVED: shader=totem_lumen_p12_one_bounce_gi.comp, ...

Vulkan pipeline cache HIT: shader=totem_lumen_p16_reflection.comp, ...
...
Vulkan pipeline cache SAVED: shader=totem_lumen_p16_reflection.comp, ...
```

第一次啟動時 P16 就可能回報 `HIT`，因為 base pipeline 在 P16 開始前建立並儲存共用快取。這不表示 P16 自身先前已編譯；當時快取 blob 可能只含 base-pipeline 項目。

相同 GPU／驅動第二次啟動時預期：

```text
Vulkan pipeline cache HIT: shader=totem_lumen_p12_one_bounce_gi.comp, ...
Vulkan pipeline cache HIT: shader=totem_lumen_p16_reflection.comp, ...
```

重要測量仍是既有 pipeline 完成耗時。`HIT` 表示提供了不透明驅動快取資料；它本身不保證特定加速幅度，因為由 Vulkan 實作決定可重用的內容。

<a id="validation-gate"></a>
## 驗收條件

Alpha 38 只有在 Apple M4 執行時測試驗證以下項目後才算完成：

1. 第一次乾淨啟動達到 base 與 P16 READY，並記錄快取 `SAVED`；
2. 快取檔存在且大小合理、非零；
3. 第二次啟動記錄 base pipeline 的快取 `HIT`；
4. 第二次啟動 base 耗時明顯低於 Alpha 37 的 475,698 ms 基準；
5. 對照 71,467 ms 基準測量第二次啟動 P16 耗時；
6. 刪除快取後行為回到乾淨 `MISS`，且不破壞渲染器啟動；
7. 沒有引入 Vulkan/MoltenVK 錯誤。

若 MoltenVK 回傳快取 blob，但第二次啟動耗時沒有明顯改善，單靠持久 `VkPipelineCache` 不足。下一步應研究 MoltenVK/Metal 原生 shader／pipeline 快取行為，而不是增加等待或再次在執行緒間搬動相同工作。
