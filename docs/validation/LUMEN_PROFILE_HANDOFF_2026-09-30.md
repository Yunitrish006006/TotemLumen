# Totem Lumen 配置交接 — 2026-09-30

<a id="scope-and-current-state"></a>
## 範圍與目前狀態

本交接涉及 Minecraft 26.3／Java 25／Fabric Loader 0.19.5 的 `TOTEM_LUMEN` Vulkan compute 配置。Minecraft RGB 的遊戲與視覺驗收另記於 9 月 28–30 日 RGB 文件。`TOTEM_LUMEN` 仍有渲染器覆蓋、視覺驗證、生命週期與效能工作；不得由 RGB 驗收推論這些門檻已通過。

目前渲染路徑為 Minecraft extraction → 不可變場景快照 → 有界 GPU 場景（靜態體素、P14 網格、P14E 流體、P17 實體、P18 材質）→ 共用 compute 主射線／光照 → 可選 P16 反射 → 時間累積／降噪 → Minecraft 呈現。伺服器遊戲光場是遊戲規則的權威資料，獨立於此 Vulkan 渲染器。更動渲染器前請閱讀 `ARCHITECTURE.md` 與 `LUMEN_PROFILE_PERFORMANCE_PLAN.md`。

<a id="work-completed-in-this-handoff"></a>
## 本次交接完成的工作

- 已檢查 `ROADMAP.md`、P14D／P14E／P17／P18 文件、效能計畫、實作與驗證入口。本次工作前儲存庫乾淨。
- 將本機 26.3 開發客戶端切換至 `TOTEM_LUMEN`，進入隔離的 `CodexRgbRuntimeCopy` 世界。執行日誌確認配置選擇及 `P17 dynamic entity geometry capture active: type=minecraft:zombie quads=42`。
- 完整 P12／P18／P17 光照管線在背景 SPIR-V／Vulkan 驅動編譯約十分鐘。Minecraft 持續呈現其正常渲染器；此次未觀察到 `Full lighting pipeline prewarm COMPLETE`、P12 場景綁定、P16 場景綁定或 Totem 世界接管事件。客戶端之後正常關閉並儲存測試世界。**此次執行不能證明 Lumen 配置的視覺正確性或效能。**
- 修正發現的場景 buffer 生命週期競態：渲染器銷毀舊資源時，現在先卸離 P12 與 P16 場景 descriptor，再關閉場景 buffer。背景 descriptor 綁定與卸離使用相同鎖，已準備管線仍可供新場景使用。此修正針對效能計畫中先前 P16 綁定已關閉 buffer 的症狀。第一次建置時先前客戶端仍載入舊 classes，不會熱更新到新版本。新程式仍需遊戲內縮放／退出／重入測試；後續重新建置應遵照 README 先停止 `runClient`。
- 生命週期變更後，Gradle 9.6.1 `--offline check` 通過，包含 Java 測試、mixin 描述符門檻及 bootstrap／full／P16 著色器編譯。這是建置結果，不是競態修正的執行時證明。

<a id="remaining-work-in-order"></a>
## 尚餘工作（依順序）

1. **LP-1 執行時生命週期：**啟動修正後客戶端，等待完整 P12 管線就緒，再縮放視窗、退出／重入測試世界並切換反射。確認沒有綁定已關閉場景 buffer 的失敗、沒有過期反射 descriptor，且 P12／P16 成功重新接附。原始碼、建置、執行日誌與觀察到的影格證據需分開保存。
2. **P17 渲染器種類門檻：**在 `TOTEM_LUMEN` 實際呈現時，測試掉落石頭、平面物品與方塊形物品；船或礦車；以及兩種拋射物。檢查非零 P17 擷取／GPU 數量、可見光追幾何、消失／重入後清理及無原版退化。更廣泛的盔甲、拴繩／火焰、display／text／自訂渲染器與第一人稱手／手持物覆蓋仍需實作。
3. **P14E／P14D／P18 視覺門檻：**驗證精確流體斜面、瀑布、含水方塊共存、即時更新、水的透射／反射及熔岩發光；鐘／儲物箱動畫及其他方塊實體命令種類；LabPBR 資源重載、材質反應與 alpha 裁切。詳細案例列於現有文件；僅編譯成功不能關閉這些門檻。
4. **LP-0／LP-1 效能：**固定解析度、場景與設定，取得可重複的靜止 A/B/A Lumen 計時，再量測區段查找占用率及命中／未命中探測長度。CPU／GPU 查找對最多 128 個常駐區段使用 128 個 bucket，因此先前 `lookupMaxProbe=89` 的觀察值得進行較低負載因子實驗。改變查找容量會移動 GPU 場景偏移，必須同時更新 full-base 與 P16 著色器常數／ABI 檢查；沒有匹配執行時量測不得宣稱加速。
5. **時間累積及後續品質工作：**以逐命中身分取代移動實體的全域 history 失效，再處理主命中重用、次級 GI 及其餘 P18D 材質保真度，並設視覺驗收門檻。

<a id="local-continuation"></a>
## 本機後續執行

本機 26.3 測試設定選擇 `TOTEM_LUMEN`；該設定被 Git 忽略，不是已發布的預設值變更。開發客戶端已在儲存後關閉。儲存庫沒有已簽入的 Gradle wrapper 二進位檔；從儲存庫根目錄使用本機 Gradle 9.6.1 與文件中的任務。下一次執行應持續觀察日誌直到完整管線就緒，放置或移動探測只使用副本／測試世界。測試世界、JAR、本機路徑或憑證都不應放入儲存庫。

相關原始碼入口：`P5StableLookupRenderer`、`P12FullBasePipeline`、`P16MultipassReflection`、`VulkanComputeProgram`、`EntityRenderGeometryCapture`、`P17DynamicEntityGpuUploader`，以及 `src/client/java/dev/totem/lumen/` 下的 P14E／P18 著色器修補。

<a id="lp-1-follow-up--2026-10-01"></a>
## LP-1 後續追蹤 — 2026-10-01

本機後續工作從 `f4180149ca566ab44b91b7b1060505903c901ca8` 開始。獨立審查發現配置失敗、關閉與背景清理附近還有其他生命週期缺口。工作樹修補如下：

- 資源建立失敗時，在銷毀場景儲存前卸離 P12／P16。
- 依相同 P12 → P16 加鎖順序使 P12 worker 失效並關閉 P16。預熱後的反射接續也檢查目前 generation。
- 移除背景 `vkDeviceWaitIdle` 清理。descriptor pool 透過 Minecraft Vulkan 銷毀佇列於渲染執行緒退役；worker 請求每個客戶端 tick 及客戶端停止時排空。
- 保留共用管線物件，直到所有已綁定 descriptor 都完成 GPU 安全退役。關閉未綁定的已準備管線仍立即進行；一般場景卸離後，已準備管線仍可重用。

Java 25／Gradle 9.6.1 `--offline build --no-daemon` 通過：45 個測試套件共 152 項測試，包含九項新增生命週期測試，以及既有著色器和 mixin 驗證任務。新測試涵蓋 GPU 完成 callback 尚未結束前 owner 退役、世界重入、綁定失敗後釋放、退役後拒絕新租約及並行重複完成；它們不模擬 Vulkan 佇列時序。獨立靜態複審未發現此修補新增可處理的退化。

原生執行環境使用隔離的 Minecraft 26.3／Fabric Loader 0.19.5 客戶端、Linux x86-64、RTX 5060 Ti、NVIDIA 595.84、Vulkan 1.4.329 與 Xvfb 顯示。客戶端進入新建創造模式超平坦測試世界（`LumenLP1Runtime`，種子 20261001，停用結構）。Bootstrap 著色器／管線初始化通過。初始 854×480 → 1024×576 縮放及世界存檔／退出期間，完整光照仍在驅動管線編譯。Minecraft 在縮放時回報短暫的 swapchain-out-of-date 呈現錯誤，並在新尺寸恢復。此觀察期間未發現場景綁定失敗，但完整光照綁定或世界接管事件都尚未發生：**這不是已完成的 LP-1 執行時驗收，也不是效能量測。**

使用者將另行執行 Apple Silicon／MoltenVK 驗證。以修正後建置使用副本／測試世界，並等待以下全部事件：

1. `Full lighting pipeline prewarm COMPLETE` 和 `Full lighting scene binding READY`。
2. `Full lighting renderer READY` 和 `Totem Lumen WORLD TAKEOVER active`。
3. `Reflection scene binding READY`，接著發生實際反射 dispatch。

然後縮小／放大視窗、關閉／開啟反射、儲存並退出世界，再重新進入。擷取結果影格和日誌。每個重建場景都必須再次達到基礎／反射就緒，沒有已關閉 buffer、綁定、退役或 Vulkan 錯誤；並確認世界畫面與反射切換恢復。僅看到編譯進度或正常 Minecraft 畫面不足以驗收。

初次原生執行隨後在編譯持續時成功重新進入世界。13:54:27 儲存並退出應用程式時，在 `TotemLumen-P12FullPipeline` 的 `vkCreateComputePipelines` 中重現 SIGSEGV；完整管線 13:46:00 開始且從未就緒。這是失敗的關閉結果，不是已通過的執行時測試。

後續修正新增每裝置 worker 租約，在執行緒啟動前保留，涵蓋 bootstrap、P12／P16 準備與綁定的原生建立、發布以及失敗／過期清理。最小 `VulkanDevice.close()` HEAD mixin 在 Minecraft 銷毀裝置前拒絕新工作、使綁定等待者失效、等待未完成租約、退役 bootstrap 所有權、排空 descriptor 退役並關閉快取。中斷不能繞過等待。這可能使**最終應用程式退出**延遲，直到不可中斷的驅動編譯返回；影格渲染、縮放和退出世界不等待此門檻。四項回歸測試涵蓋未完成 native 工作、中斷關閉、執行緒啟動前保留租約、重複完成與准入關閉。獨立複審未發現目前單裝置生命週期的阻塞性程式問題。重新測試冷編譯關閉並乾淨原生退出，以及 dispatch 執行中的暖關閉，仍是必要執行時門檻。

最後的原生整合冒煙測試使用 Minecraft Vulkan 後端與本機 `MINECRAFT_PURE` 配置（沒有 Totem 編譯 worker）。正常 Quit Game 記錄 `Vulkan device workers quiesced; backend destruction is safe`，且 `runClient` 成功完成。這證明 mixin 安裝與零 worker 關閉路徑，不證明上述有未完成 worker 的執行時案例。退出後已移除暫時配置覆寫；測試客戶端已停止。

開發 JAR：`build/libs/totem-lumen-0.1.0-alpha.61.jar`。
SHA-512：
`9af3a720466b4cb689f458989689ae78dd85d242e3d5fd554f46cab5c26fe9e458419bb3b50030d501dd1866dee634d9687ceaf6f5cd8e9bc24c461e3cecb8a1`。

此修補不構成完整光照視覺驗收、P17 覆蓋、P14D／P14E／P18 驗收或 LP-0 效能量測。本機證據仍位於已忽略的 `build/reports/lp1/`；測試 JAR 保留 Alpha 61 版本，是未發布的開發建置，不是已發布的 Alpha 61 成品。

<a id="lp-1-isolated-worker-probe--2026-10-03"></a>
## LP-1 隔離 worker 探測 — 2026-10-03

[可重現的關閉探測](LP1_WORKER_SHUTDOWN_PROBE.md)現已在隔離程序中以真實 native 建立涵蓋正式 worker 門檻。四次 RTX 5060 Ti 執行通過：空應用程式快取的 bootstrap，以及匯入研究 seed 的 reflection，各自包含一般及中斷關閉。確定性的繞過負向對照會拒絕門檻過早返回。worker 已預先保留，且只在觀察到關閉程序等待後進入 native 建立。這些結果確認隔離門檻的順序；上述 Minecraft 關閉 mixin、執行中 dispatch、完整光照生命週期及 Mac 門檻仍未完成。探測不改變正式著色器或渲染器程式。

<a id="pipeline-cache-file-reliability--2026-10-03"></a>
## 管線快取檔案可靠性 — 2026-10-03

正式快取儲存現在使用有界的同 handle 讀取，以及具唯一名稱、強制寫入且原子取代的暫存檔；取代失敗時保留舊快取，拒絕的資料不會透過可能已被替換的路徑刪除。範圍、限制與報告路徑見[快取可靠性證據](../technical/PERSISTENT_VULKAN_PIPELINE_CACHE.md)。最終建置通過 159 項測試（新增七項）、著色器與 mixin 檢查。最後兩次隔離 RTX 5060 Ti 探測往返處理了 21,980 位元組快取，並確認匯入時應用程式快取命中。專用伺服器入口載入達到預期的 EULA 門檻，而非世界啟動。完整 Minecraft／Mac 執行時驗收仍未完成；不主張啟動速度或 FPS 改善。

<a id="pipeline-creation-exceptional-completion--2026-10-03"></a>
## 管線建立的例外完成 — 2026-10-03

`VulkanPipelineCacheStore` 先前只有診斷呼叫與日誌正常返回後才釋放 `activeCreates`。Java 例外可能使快取永久保持忙碌，阻塞後續持久化或使延遲的快取銷毀保持等待。現在建立程序使用 `finally` 完成路徑；只有獲准使用快取者遞減計數，成功時將快取標為 dirty，完成時一律通知監視器等待者。若清理也拋出例外，原編譯例外會保留（後者作為 suppressed）。建立日誌在釋放保留之後記錄，因此日誌失敗也不能使計數卡住。著色器、快取檔案格式、遊戲規則與跨模組契約均未變更。

`verifyPipelineCacheFailure` 現為 Gradle `check` 的相依任務。它在隔離 JVM 中針對正式完成方法注入七類情境：RuntimeException、Error、Vulkan 錯誤返回、成功建立、不使用快取的工作、重疊保留／延遲關閉，以及監視器通知。反射以零 native handle 初始化 bookkeeping：驗證器從不建立或銷毀 GPU 物件，不是原生生命週期驗收。研究／驗證類別仍排除在玩家 JAR 之外。

Java 25／Gradle 9.6.1 `--offline build prepareCompileResearch verifyWorkerShutdownResearch` 通過：執行 159 項單元測試且零失敗／錯誤，新的七類驗證器、既有關閉門檻驗證器及著色器／mixin／RGB 檢查均通過。由於儲存庫沒有 wrapper，使用文件所述的本機 Gradle。前一項檔案 I/O 變更中的專用伺服器入口冒煙測試不是新的執行時結果；此次未修改共用／伺服器程式。原生 Vulkan 遊戲內失敗／關閉／重入、Apple Silicon／MoltenVK 及完整光照／FPS 驗收仍未完成。此變更為本機修改，尚未發布。

<a id="opt-in-candidate-runtime-integration--2026-10-03"></a>
## 選擇性候選執行時整合 — 2026-10-03

CR2 shared-filtered-trace 候選現已接入實際 P12／P16 原始碼建構，並以程序固定的選擇性開關啟用；基準仍為預設。見[候選執行時說明與證據](../technical/SHADER_CANDIDATE_RUNTIME.md)。兩種變體都在 `check` 編譯，golden hash 與量測的研究原始碼完全一致。建置與 159 項單元測試通過。真實 Minecraft Vulkan 客戶端選擇了候選完整著色器；完整／反射就緒、畫面驗收、Mac 驗證及獨立整合審查仍是分開的門檻。

執行時後續：兩個 pass 均在 RTX 5060 Ti 的可拋棄世界中完成並渲染。首次實際遊戲、應用程式空快取預熱：full 746,940 毫秒、reflection 121,289 毫秒；同目錄暖重啟：full 2,568 毫秒、reflection 660 毫秒（不是遊戲總啟動時間）。暖重入與縮放重新綁定了兩個 pass。修正後首次執行以 0 退出並有 worker quiesced 證據；暖關閉已存世界／關快取，但 launcher 返回 143，原因未知。藍灰色／雜訊地面需要與基準匹配比較。這些發現不構成預設採用的授權；全部限制見連結的執行時文件。

<a id="blockbiome-tint-follow-up--2026-10-03"></a>
## 方塊／生態域 tint 後續追蹤 — 2026-10-03

靜態 quad 擷取與 P18 材質取樣器先前在兩種著色器變體中都丟失 Minecraft 方塊 tint。客戶端現在擷取 tint 來源依世界解析的 RGB，在立方體 UV 正規化／registry 去重期間保留，並打包至立方體與網格 GPU 表。完整光照與反射共用套用 tint 的 albedo 計算。負值／缺失 tint 索引維持中性；alpha、伺服器 RGB 規則、品質控制及預設變體選擇不變。

內部材質 layout 刻意變更（立方體表面 ABI v2，每面十個 word；每個模型 quad 22 個 word）。舊 CR2／預熱時間不得改標成新原始碼結果。離線建置在 54 秒內通過，含 163 項單元測試、新增正式打包／正規化檢查以及兩種著色器變體檢查。隔離專用伺服器載入到達預期的未接受 EULA 門檻並成功退出。實際客戶端擷取草頂 tint `0x91bd59`。原生 full／reflection 預熱以 741,512／120,078 毫秒完成，兩者都已綁定並渲染，可見綠色草地。天空／亮度／雜訊及更廣泛的畫面驗收仍未完成。Save and Quit 後執行 Quit Game 以 0 退出，並有 worker quiescence 證據；這沒有解決較舊的退出碼 143 事件。

tint 修訂使用相同快取重啟時，full 預熱為 684 毫秒、reflection 為 375 毫秒（不是總啟動時間）。世界重入及確認的 1024x576 縮放皆重新綁定兩個 pass；第二次 Save and Quit／Quit Game 也以 0 退出。兩個測試遊戲程序都已關閉；獨立審查仍待授權。

原始碼 hash、測試範圍及尚餘視覺、容量、MoltenVK 和獨立審查門檻見 `SHADER_CANDIDATE_RUNTIME.md`。沒有進行發布。
