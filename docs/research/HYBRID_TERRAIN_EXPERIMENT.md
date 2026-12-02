<a id="near-ray-lighting-without-clipping-distant-terrain"></a>
# 不裁掉遠方地形的近距離光線照明

狀態：實驗性實作，尚未預設採用，也不是發布版本。仍需原生 Vulkan 與 Apple Silicon／MoltenVK 的視覺、生命週期及效能驗收。

<a id="user-contract"></a>
## 使用者要求的契約

在 Minecraft 繪製距離固定時，將射線距離從 128 降到 32 不得讓遠山或建築消失。射線預算限制的是近距離光照，而非地形可見性。此工作完全由 TotemLumen 負責，不需修改 Core／provider／網路／遊戲光照契約。

<a id="first-implementation"></a>
## 第一版實作

在 JVM 啟動時以 `-Dtotem.lumen.hybridTerrain=true` 選擇啟用。著色器變體是獨立選項（`-Dtotem.lumen.shaderVariant=shared-filtered-trace` 選擇既有候選）。兩項設定在程序啟動後固定，變更需重啟。

- 保留 Minecraft 原生 Vulkan 世界繪製及其原本繪製距離。
- 完整 GI compute 除輻射亮度平面外，也輸出命中距離平面。原始 IEEE 浮點位元透過 RGBA8 位元組傳輸並以 nearest texel 讀取；不挪用 history alpha 或 P16 輻射亮度。輸出儲存／紋理列數只在此模式加倍。標頭容量 word 51／52 包含兩個平面，使所有模型／實體／流體／PBR CPU packer 與著色器在深度平面之後定位資料，而非與它重疊。
- 世界繪製後、手部／HUD 之前的 fragment pass 從 reverse-Z 深度重建當前 raster 表面，重新投影至佇列中的射線攝影機，並拒絕天空、射線未命中、越界 UV 與深度不符。射線顏色／深度與 metadata 關聯同一個 graphics queue 提交，而非舊 callback。
- 近距離範圍外側 20% 逐漸淡入 raster 照明。射線缺失的幾何仍以 raster 繪製，不以天空／未命中像素取代。編譯／啟動失敗也保留 raster 地形。世界像素不透過網路傳送，也不供 Observer 擷取；這僅是本機 GPU 合成。
- 未設定旗標時，接管行為、輸出 layout 與著色器原始碼保持先前基準，避免默默採用未驗證的渲染器。

<a id="known-gates--limitations"></a>
## 已知驗收門檻／限制

這不是已完成的 raster-primary／G-buffer 照明渲染器，也不是效能聲明；它同時負擔 raster 可見性與近距離 compute 的成本。透明表面、粒子／天氣／選取輪廓、動態物件及低解析度邊緣需要特別檢查：raster 深度無法描述所有混合貢獻，因此世界後合成可能覆寫未寫入深度的貢獻。這些路徑驗證／解決前，此實驗不得成為預設。對移動表面而言，僅有深度對應不保證材質／身分相同。

必要場景：固定與移動攝影機；32／64／128 以外的不透明地標；近牆遮擋遠地標；裁切樹葉／草；玻璃／水；粒子；實體；HUD／F1／手；日／夜；縮放；設定變更；退出／重入與乾淨關閉。比較原生 Vulkan 與 MoltenVK。記錄 viewport／內部尺寸、射線距離、裝置、FPS／幀時間定義、RSS／heap 與 VRAM。不得從著色器建置成功推論 FPS，也不得將保留的純原版影格稱為完整光照成功。

建置時檢查包含基準／候選兩種 hybrid compute 原始碼、fragment 編譯、callback 簽名、輸出平面 layout／位元組傳輸、無效命中拒絕與距離淡出政策。這些不能取代 GPU 視覺驗證。

<a id="local-verification--2026-10-03"></a>
## 本機驗證 — 2026-10-03

- Java 25.0.3、Minecraft 26.3、Fabric Loader 0.19.5、Fabric API 0.160.5+26.3。儲存庫沒有 wrapper；使用既有 Gradle 9.6.1 wrapper 發行版。
- 初始離線建置 2 分 49 秒通過 169 項測試。後續 layout 檢查發現標頭容量 word 52 缺少第二平面，因此單靠該結果不能驗收；修正附有明確回歸檢查。修正後離線建置 1 分 32 秒通過：170 項測試，零失敗／錯誤；基準／候選 hybrid compute、合成器與 mixin 檢查均通過。
- 帶實驗屬性的隔離專用伺服器啟動到達未接受 EULA 門檻並以 0 退出（47 秒）。未接受 EULA／啟動世界；這是入口隔離冒煙測試，不是完整專用伺服器遊戲驗收。
- 初始原生客戶端在驅動預熱時進入可拋棄的地標世界，測試修正後 layout 前已儲存／退出至標題。這些純原版影格不是 hybrid 光照或效能證據。20:38:24 完整管線 worker 已執行 882 秒（執行緒 CPU 847 秒），位於 `vkCreateComputePipelines`，並非等待 Java monitor。此實驗不能修正冷驅動編譯延遲，完整光照計時仍待完成。20:39:09 請求 Quit Game；20:40:29 程序仍安全等待一個 native compiler worker，之後才關閉裝置。未強制終止；乾淨關閉與修正 layout 的執行時均尚未驗證。後續證據：`/tmp/lumen-hybrid-runtime.8hmQNA/client.log`、Gradle session 73180、原 Minecraft PID 2715447。確認退出後，在該目錄使用 `runtime.init.gradle` 與修正後建置重啟。隔離世界有近距離藍色（z=16）與遠距離橘色（z=96）地標。
- 獨立審查需要使用者批准唯讀審查者，仍待進行。本機環境無 Apple Silicon／MoltenVK。

<a id="fps-profiling-and-cpu-allocation-follow-up--2026-10-03"></a>
## FPS 剖析與 CPU 配置後續追蹤 — 2026-10-03

此後續紀錄取代先前尚未確定的關閉／執行時觀察，不取代上述尚未完成的視覺驗收或獨立審查門檻。

- 初始原生完整管線最終於 1,106,761 毫秒完成編譯；客戶端隨後讓 Vulkan worker 靜止並成功退出。暖快取測試避免了該次冷編譯。以下 CPU 修改不能修正冷驅動編譯問題。
- 修正 layout 後的原生測試在射線距離保持 32 時，顯示 z=96 的遠方橘色地標，且近處 RT 著色、手與 HUD 均可見。這只是範圍有限的不透明地標證據，不是透明表面或完整視覺驗收。
- 剖析裝置：Linux、Xeon E-2236（6C/12T）、RTX 5060 Ti 16 GB、NVIDIA 595.84、約 62.7 GiB 系統 RAM；不是 Mac／MoltenVK 量測。
- 固定設定：hybrid terrain + shared-filtered-trace 候選、960x540 視窗、480x270 內部渲染、繪製距離 12 區塊、模擬距離 4、射線距離 32 格、GI LOW、陰影 LOW、反射關閉、STABLE temporal、FAST denoise、VSync 開啟且上限 30 FPS。Java 25.0.3、`-Xmx16G`。
- JFR 初始載入樣本指出 cube UV 暫存陣列與裝箱頂點座標是配置熱點。Cube UV 正規化現在使用打包整數角點索引，對恆等順序重用不可變表面並保留 tint。模型／輪廓座標改用 Minecraft 現有 fastutil primitive float 容器；沒有新增玩家必要依賴。幾何、射線距離、品質設定與 Vulkan 同步均未變更。
- 固定輸入 helper 微基準（四種頂點旋轉、25% 恆等）測得每面配置 144 對 42 位元組，只在該 helper 降低 70.8%。時間雜訊大；這不是整體配置量或 FPS 百分比聲明。位元碼檢查確認 `FloatArrayList.add(float)`，沒有 `Float.valueOf`。
- 第一次最佳化後，夜間地標場景 F3 顯示 12 FPS。GI-composite 探針樣本約 90–92 毫秒（等效 10.8–11.1 FPS）。探針量測提交至 fence 完成的間隔，不是 GPU 時間戳耗時或 Minecraft 呈現 FPS。normal／direct-light 診斷模式約達 30 FPS 上限，間接 GI 約 73–80 毫秒；GI 仍是穩態影格主要瓶頸。測試間日光／生物／載入未凍結，這些觀察不能證明前後 FPS 增益。
- 第一次最佳化後的記憶體快照：Java heap 上限 16 GiB、已提交 880 MiB、使用約 490 MiB、程序 RSS 約 2.0 GiB、nvidia-smi 回報 GPU 配置 488 MiB。heap 上限不等於實際 RAM 使用量。
- 兩項 CPU 變更後最終離線建置 1 分 12 秒通過：174 項單元測試、零失敗／錯誤，對應著色器與 mixin 檢查通過。正規化測試涵蓋三軸上全部 24 種角點排列、格式錯誤輸入、偏移、邊界容差、tint 與恆等重用。第一次變更後的專用伺服器入口冒煙測試到達 EULA 門檻並以 0 退出，未啟動世界。未變更共用 API、Observer、網路或伺服器權威契約。
- 證據（本機暫存檔）：`/tmp/lumen-hybrid-runtime.8hmQNA/` 包含 `fps-before.jfr`、`fps-steady.jfr`、`fps-after.jfr`、`fps-final.jfr`、`fps-build-final.log`、客戶端日誌／截圖與 `CanonicalizerBench.java`。Mac 執行時、受控 FPS 比較及完整 hybrid 視覺驗收仍未完成；此建置不是發布版本，也不主張已解決低 FPS。
- 包含兩項 CPU 變更的最終客戶端在完整光照啟用下進入地標世界。F3 快照顯示 13 FPS；較晚探針樣本為 72.0–73.6 毫秒（等效 13.6–13.9 FPS），不是受控改善比例。場景中日光與實體持續變化。heap 快照：上限 16 GiB、已提交 832 MiB、使用約 440 MiB；RSS 1.91 GiB、GPU 488 MiB。JFR 不再將 appendQuad 列為主要 Lumen 配置位置。這確認變更路徑有執行，不是統計受控的配置量／FPS 比較。
  Save/Quit 日誌記錄世界儲存、管線快取關閉及 Vulkan worker 靜止；Gradle 記錄 `BUILD SUCCESSFUL in 4m 5s`。外層 xvfb-run session 回報狀態 143，因此只驗證日誌中的應用程式清理，不能確認外層 harness 退出碼為 0。

<a id="primary-surface-reuse-candidate--2026-10-03"></a>
## 主要表面重用候選 — 2026-10-03

以 `-Dtotem.lumen.reusePrimarySurface=true` 另行選擇啟用（程序啟動後固定，需重啟）。在原生／MoltenVK 視覺與計時驗收前，預設維持關閉。此選項只影響完整 GI 著色器；反射原始碼與基準著色器 hash 不變，並可與上述 hybrid terrain 和 shared-filtered-trace 選項組合。

GI 命中分支解析一次 `P18SurfaceSample`，再將值明確傳入 temporal GI、GI 取樣迴圈、直接環境光、局部光和合成。先前這些消費者在原始碼層級會將相同主要表面解析 N+3 次（N 為 GI 樣本數）。反彈命中仍評估自己的材質；天空／除錯路徑、取樣順序／數量、射線限制、著色算術、透射／alpha 規則與 history 驗證均不變。不使用共享記憶體或跨幀快取，不增加 GPU 配置，也不變更 CPU／GPU ABI。可能的著色器暫存器壓力／複製成本意味著解碼次數減少不能證明執行更快；採用前須比較固定場景 GPU／幀計時。

`verifyPrimarySurfaceReuse` 驗證完整正式原始碼、檢查單次主要解碼與參數傳遞、比較未變更的環境／局部光主體與遍歷、測試轉換組合，並拒絕來源偏移、重複和錯誤 pass。基準及 shared-filtered-trace hybrid 候選均通過 shaderc 與既有材質／流體／實體檢查。完整離線建置 1 分 12 秒通過，174 項單元測試零失敗／錯誤；未變更共用契約或伺服器／common 原始碼。已在隔離測試目錄啟動候選的原生執行時，驗收仍待完成。證據：`/tmp/lumen-surface-reuse-check.log`、`/tmp/lumen-surface-reuse-build.log`、`/tmp/lumen-surface-reuse-client.log`。

專用伺服器入口冒煙測試在未接受 EULA 門檻以 0 退出，耗時 56 秒；未啟動伺服器世界（`/tmp/lumen-surface-reuse-server.log`）。原生完整管線預熱在台灣時間 21:50:52 開始，21:53:38 尚未完成。驅動 worker 持續執行期間，可拋棄世界已儲存／退出至標題。後續：客戶端 PID 3205234、Gradle session 42075、顯示器 :103、Xauthority `/tmp/xvfb-run.GH004k/Xauthority`、初始化腳本 `/tmp/lumen-hybrid-runtime.8hmQNA/surface-reuse.init.gradle`。不得強制終止 native compiler，或將後備影格算作完整光照。只有完整管線 READY 後才重入並收集固定場景 FPS／heap／RSS；本機無 MoltenVK。此候選已實作並通過建置驗證，尚未通過執行時驗收。

<a id="continuation--same-jar-ab-handoff"></a>
### 後續執行／相同 JAR 的 A/B 交接

22:04:17 完整候選管線以 805,782 毫秒（13 分 26 秒）完成原生驅動預熱。22:18:59 候選在地標世界達到完整光照 READY，近處著色和遠方橘色地標均仍可見。這不涵蓋玻璃／水／動畫／移動攝影機或 MoltenVK 驗收。

初始自動化未能輸入部分世界指令，因此早期樣本不是固定場景證據。日誌確認 22:20:36 設定時間、22:20:38 晴天、直到 22:21:34 才凍結 tick。隨後 GI-composite 探針樣本為 81.817、81.537、78.611 和 78.701 毫秒（等效每秒完成 12.2–12.7 次）。沒有取得匹配的基準執行：不得直接與先前夜／日變化場景 FPS 比較或推論加速。硬體仍為 Xeon E-2236 + RTX 5060 Ti。目前選項顯示模擬距離 **12**，不是先前記錄的 4；繪製距離仍為 12、viewport 960x540／內部 480x270、ray32、GI／陰影 LOW、反射關閉、STABLE temporal／FAST denoise、VSync 開啟、上限 30 FPS。

凍結後記憶體快照：Java 上限 16 GiB、已提交 1,032 MiB、使用約 502 MiB；RSS 約 4.26 GiB。與先前暖啟動不同，此程序在冷驅動編譯後保留 native 記憶體；這些 RSS 快照不是受控記憶體退化的證據。著色器編譯／冷啟動與暖機後遊戲內量測必須分開報告。

準備好的本機產物：`build/handoff/totem-lumen-alpha61-surface-reuse-ab-ff53caf9.jar`。SHA-256：`ff53caf943c84affa5f240b4b3b41f9ad580c37dc431b40c3e08852555910a93`。它是已通過建置驗證的產物，不是已發布版本或新版本標籤。獨立交接審查正等待使用者允許唯讀審查者。

Mac A/B 指示（launcher JVM 參數，不是遊戲指令）：

- 兩次執行使用相同 JAR；從測試實例的 mods 資料夾移除其他 Lumen JAR。使用備份／可拋棄世界及 Java 25（Apple Silicon 使用 ARM64）、Minecraft 26.3，Fabric Loader／API 依 JAR 宣告使用相容版本。
- 兩次均保持 `-Dtotem.lumen.hybridTerrain=true` 與 `-Dtotem.lumen.shaderVariant=shared-filtered-trace` 相同。
- A：`-Dtotem.lumen.reusePrimarySurface=false`。
- B：`-Dtotem.lumen.reusePrimarySurface=true`。
- A/B 之間完全重啟。等待完整光照 READY，而不只是 bootstrap 或原版後備。首次著色器／驅動編譯時間不是遊戲 FPS。以相同攝影機、世界／時間／天氣、生物數量、資源包、viewport／內部解析度、繪製／模擬／射線距離、品質、VSync／FPS 上限及 JVM heap 上限，交替重複暖 A/B。暖測試間不要清除著色器快取，也不要新增重複／衝突的 JVM 屬性參數。
- 載入／編譯穩定後至少擷取 60 秒。報告 Mac 晶片／GPU、總 RAM、Java 架構／版本、`-Xmx`、實際 heap／RSS、FPS／幀時間取樣方法及設定，並附日誌與視覺差異；不要把單張 F3 快照當平均值，也不要從這些完成探針推論 1% low。
- 此比較僅測試著色器表面重用；A/B 均包含先前 CPU 配置修正。兩種模式都不會改變設定的地形可見距離。

最終截圖 `surface-final-runtime.png` 顯示 F3 即時讀值 17 FPS，整合伺服器標記為凍結；這不是先前探針視窗的平均值。22:22:28 測試存檔／退出，關閉管線快取並讓 Vulkan worker 靜止；Gradle 記錄 BUILD SUCCESSFUL（32 分 16 秒，包含閒置／標題畫面與驅動編譯），且 PID 3205234 已不存在。舊編排 session handle 無法取得，因此未取回外層退出碼。已檢查本機交接副本 SHA 與打包的最佳化類別。

<a id="three-profile-frame-reporting--2026-10-03-follow-up"></a>
# 三種配置的影格報告 — 2026-10-03 後續

<a id="measured-baseline-not-an-optimization-speedup-claim"></a>
## 已量測基準（不主張最佳化加速）

Linux 原生 Vulkan、Xeon E-2236（6C/12T）、RTX 5060 Ti 16 GB、驅動程式 595.84、系統 RAM 64,208 MiB（62.7 GiB）、Java 25，實際 `MaxHeapSize=17179869184`（16 GiB）。Minecraft 26.3／Loader 0.19.5／Fabric API 0.160.5+26.3。相同執行中的 JVM 及隔離測試世界／攝影機；960x540 viewport、繪製／模擬距離 12／12、上限 30 FPS、VSync 開啟。22:52:31–22:52:41 在聊天中確認世界時間 6000、晴天及 tick 凍結。此靜止／凍結場景不是遊戲操作或新區塊飛行基準。

| 配置 | 報告時間（Asia/Taipei） | 樣本數／秒數 | 平均 FPS | 1% low FPS | p95 間隔毫秒 | 已用 Heap MiB | 程序 RSS GiB |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Minecraft Pure | 22:56:46 | 1800 / 60.01 | 29.99 | 27.93 | 34.72 | 911 | 2.36 |
| Minecraft RGB | 22:59:06 | 1800 / 60.01 | 30.00 | 25.25 | 34.61 | 1138 | 2.38 |
| Totem Lumen | 22:54:01 | 1045 / 60.03 | 17.41 | 10.79 | 86.91 | 1014 | 2.33 |

每種配置只有一個完整視窗，不是重複三個視窗。所有 heap 已提交快照均為 1312 MiB，上限為 16384 MiB。各視窗後不久用 `ps` 讀取 RSS：Totem 2446660 KiB、Pure 2478248 KiB、RGB 2493336 KiB。這些是快照，不是峰值／平均記憶體量測。Totem 首先執行，因此 Pure／RGB RSS 包含此 JVM 保留的資源。Pure／RGB 達到設定的 FPS 上限，不能據此量測最高吞吐量或確立效能相等。

Totem 使用 GI LOW、陰影 LOW、射線距離 32、內部 LOW（480x270）、反射關閉、temporal STABLE、denoise FAST。實驗旗標：`hybridTerrain=true`、`reusePrimarySurface=true`、`shaderVariant=shared-filtered-trace`。兩個實驗開關預設仍關閉。完整管線暖快取預熱耗時 728 毫秒；取樣前已確認世界中的 GI Composite 就緒。這不是匹配的 reuse 關／開結果，舊 F3 快照也不是基準。

驗證：完整 Gradle 建置 1 分 31 秒通過；179 項單元測試零失敗，包含 5 項新的影格視窗測試（暖機、加權 FPS／慢尾、容量、重設、時鐘／參數驗證）。著色器及 Minecraft descriptor 門檻通過。既有 renderFrame mixin 產生三個原生 Vulkan 配置視窗；選單／配置切換會重設部分視窗。證據：`/tmp/lumen-frame-metrics-build.log`、`/tmp/lumen-frame-metrics-client.log`。Apple Silicon／MoltenVK 執行時與獨立審查仍待完成；不主張已發布或效能增益。

原 Totem 配置已恢復，隔離世界已儲存，客戶端成功退出。日誌確認後端銷毀前管線快取 session 已關閉、裝置 worker 已靜止。全新暫存目錄的專用伺服器入口冒煙測試 22 秒完成，停在未接受 EULA 門檻；未啟動世界或監聽伺服器。這是類別隔離／啟動檢查，不是伺服器遊戲驗收。日誌：`/tmp/lumen-frame-metrics-server.log`。本機測試產物（未上傳／發布）：`build/handoff/totem-lumen-alpha61-frame-metrics-4a1054fc.jar`；SHA-256 `4a1054fcf1c136a4b4a57d83a39afb42665afb0427ea412df42eb3a2dcf02c65`。

<a id="unlimited-fps--vsync-off-rerun--2026-10-03"></a>
## 無限 FPS／VSync 關閉重測 — 2026-10-03

使用者要求此僅改設定的重測；沒有實作或著色器變更，使用相同 alpha61 建置 SHA-256 `4a1054fcf1c136a4b4a57d83a39afb42665afb0427ea412df42eb3a2dcf02c65`。原生影像設定畫面明確顯示 **Max Framerate: Unlimited** 與 **VSync: OFF**。Minecraft 將此 Unlimited 選項序列化為 `maxFps:260`；不得描述為 260 FPS 上限。

相同 Linux／Xeon E-2236／RTX 5060 Ti 機器、Java 25、62.7 GiB 系統 RAM、16 GiB Java heap 上限、960x540 viewport、繪製／模擬距離 12／12，以及上述相同 Totem 品質／實驗旗標。管線暖快取預熱 295 毫秒完成。三個視窗都在同一個重啟後 JVM、世界及攝影機視角內；日誌分別在 23:13:46、23:13:51 和 23:13:57 確認時間 6000、晴天與 tick 凍結。實體在重啟世界與凍結之間移動，因此此輪內場景一致，但與前輪不是像素完全相同。

| 配置 | 先前平均（上限 30／VSync 開） | 無上限／VSync 關平均 | 新 1% low | 新 p95 間隔毫秒 | 已用 Heap MiB | 程序 RSS GiB |
| --- | --- | --- | --- | --- | --- | --- |
| Minecraft Pure | 29.99 | 173.96 | 28.96 | 32.53 | 621 | 1.94 |
| Minecraft RGB | 30.00 | 174.36 | 27.88 | 32.18 | 427 | 1.95 |
| Totem Lumen | 17.41 | 22.00 | 9.46 | 85.28 | 497 | 1.92 |

精確報告視窗（Asia/Taipei）：Totem 23:15:17，1320 樣本／60.00 秒；Pure 23:17:55，10440 樣本／60.02 秒；RGB 23:20:12，10466 樣本／60.03 秒。各自丟棄 20 秒暖機，未回報視窗溢位。實際執行日誌確認每個視窗均為 `fpsLimit=260, vsync=false`；整段 heap 已提交 872 MiB，上限 16384 MiB。各視窗後不久 RSS 快照：Totem 2009388 KiB、Pure 2039388 KiB、RGB 2041172 KiB，並非峰值或獨立冷啟動占用。不同 GC／heap 狀態使較低 RSS 不能被稱為記憶體最佳化。

此單次靜止樣本的 Pure／RGB 平均值接近；主張等價前仍需重複執行與移動／區塊載入工作負載。Totem 平均值升高，但 1% low 從 10.79 降至 9.46 FPS：解除上限尚未證明修好卡頓。設定與實體姿態變化使整個差異不能歸因單一原因。這些仍是遊戲迴圈間隔，不是獨立 RT 影格率或 Mac 結果。

證據：`/tmp/lumen-uncapped-client.log`；設定畫面驗證：`/tmp/lumen-uncapped-video-after.png`。測試世界已儲存、原 Totem 配置已恢復，並依要求在隔離測試選項保留 Unlimited／VSync OFF。客戶端以狀態 0 退出；已記錄管線快取關閉和裝置 worker 靜止。程式碼未變，此重測重用先前 179 項測試／建置／著色器／descriptor／伺服器冒煙證據，並新增原生 Vulkan 執行量測。未發布／提交／推送；既有 Apple Silicon 與獨立審查門檻仍未完成。

<a id="sampling-contract"></a>
## 取樣契約

以 `-Dtotem.lumen.frameMetrics=true` 選擇啟用（舊 `totem.lumen.rgb.frameMetrics` 屬性仍是別名）。既有 `Minecraft.renderFrame` hook 現在支援 Pure、RGB 與 Totem Lumen。它先丟棄 20 秒符合條件的暖機，再收集至少 60 秒連續影格起始間隔；保留最後一個完整間隔，絕不刪除慢幀。視窗使用固定 120,000 筆緩衝區（960,000 位元組）；溢位時發出警告並丟棄整個視窗。停用的啟動不會配置此緩衝區。

平均 FPS 為間隔數除以間隔總時長。1% low 是最慢 ceil(N/100) 個間隔平均值的倒數，不是 p99 的倒數。這些是遊戲迴圈實際時間速率，不是 GPU 時間戳、獨立光追輸出速率或顯示呈現延遲。Totem 可能在多個遊戲影格呈現同一份已完成光追結果。

世界變更、選單／overlay、失焦、暫停、配置／設定 revision、解析度、繪製／模擬距離、幀率上限及 VSync 變更都會丟棄部分視窗。Totem 需要已完成的世界接管影格及 GI Composite 模式；載入／後備／除錯影格不計入。每份報告包含實際設定及 heap 已用／已提交／上限快照（不含 RSS）。排序和日誌在視窗之間進行，接著重新暖機。

比較時使用相同世界、攝影機、時間／天氣、實體條件、解析度、幀率上限／VSync 與著色器實驗旗標，另行記錄硬體、程序 RSS 和著色器快取狀態。有上限的執行不能量測最大吞吐量。歷史 600 幀 RGB 日誌使用先前取樣器，不得與這些 60 秒視窗混合。

<a id="raster-primary-prototype-2026-10-04-not-a-release"></a>
## Raster-primary 原型（2026-10-04，非發布版本）

`RASTER_RAY` 是第四種需自行啟用的配置，與較舊的 `hybridTerrain` 實驗分開。Minecraft 保留可見性、紋理、實體、天空、透明表面及遠距幾何。一條小型 Vulkan fragment 管線從深度重建主要位置與近似法線，只有次級射線使用體素 atlas；它絕不初始化 P5／P12，也不追蹤主要可見性射線。

第一版刻意**不與完整 Totem 功能等價**：它在已受光的原生顏色上加入有界環境遮蔽與取樣發光的一次反彈修正，不提供物理 albedo、方向性太陽陰影、透射、折射、金屬反射、動態實體遮擋、精確裁切／模型幾何、時間累積或降噪。透明物件仍透過原版渲染可見，但其射線光照尚不正確；未知體素格視為中性，而非不透明。

- 光照半徑與次級射線長度：固定 24 格；地形距離不變。
- GI 品質：1／2／3 個樣本，每個樣本最多 64 次 DDA 迭代。
- 內部解析度：使用既有有界 LOW／BALANCED／HIGH 像素預算。
- CPU 體積：96 立方格、216 個不可變 16 立方格區段；每 tick 最多擷取兩個區段，區段之間有 2 毫秒檢查點（一個區段仍可能超過）。
- 使用週期性刷新，而非事件驅動更新：完整掃描至少需要 108 tick。變化可能落後一輪掃描；跨越區段邊界時捨棄先前體積。這是已知原型限制，不是最終延遲。
- Atlas：256 x 3584 RGBA8，3,670,016 位元組。只上傳改變的區段 tile。
- 暫時 GPU 目標：全尺寸原生顏色副本及有界 RGBA16F 光照係數／距離；深度感知合成乘上全解析度原生表面顏色，保留紋理細節及原生輪廓／遠方像素。
- 未啟用的配置不提交此 pass 或擷取其場景。完整 Totem extraction／模型／PBR 與 RGB 預測分別受門檻控制。配置變更會捨棄舊 CPU generation；停用時仍可退役資源。已在進行的原生驅動編譯不能安全強制終止。
- FPS 納入條件要求體積已完整走訪且 pass 提交成功；排除啟動／後備影格。這不能證明完整光照保真度。

擴充路徑：以擷取的法線／材質 ID 與未受光 albedo 取代由深度推導的法線，再加入獨立透明層及有界透射／折射遍歷。不得從單一不透明深度 buffer 推論透明材質；每條路徑由所選配置擁有。

初始確定性檢查：Java 25／Minecraft 26.3 建置通過；187 項測試、零失敗／錯誤，包含 atlas 映射、防禦性複製、負座標、配置門檻及射線預算。兩個新著色器均通過 SPIR-V 編譯。原生執行時結果、Apple Silicon／MoltenVK 與獨立審查仍為獨立門檻；不以此建置結果主張 FPS 增益。

<a id="runtime-corrections-before-acceptance"></a>
### 驗收前的執行時修正

首次原生啟動在清除 atlas 需要 `USAGE_RENDER_ATTACHMENT` 時正確採取失敗即關閉；atlas 現已宣告該用途。失敗啟動提交零個實驗影格，不是效能結果。

下一次視覺比較發現原生紋理細節隨光照一起降採樣。低解析度 pass 現在只產生光照乘數；全解析度 pass 在原像素取樣原生顏色。先前的 208.64 FPS 樣本保留於 `/tmp/lumen-raster-ray-client-v2.log` 作為已否決的中間證據，不是目前候選的效能。

Minecraft 26.3 的 `FramerateLimitTracker.getThrottleReason()` 也顯示，即使 Unlimited 滑桿啟用，60 秒無輸入後仍有 AFK 30-FPS 限制。這會污染 20 秒暖機 + 60 秒靜止視窗。歷史上啟用 AFK 的「無上限」樣本不得視為無限制吞吐量。修正後測試 fixture 使用 `inactivityFpsLimit:"minimized"`、有焦點且未最小化的視窗、`maxFps:260`（UI 的 Unlimited 設定）及 VSync false。不得把修正後結果與先前受 AFK 污染的數字比較，稱為僅程式碼造成的加速。取樣器本身尚不拒絕 AFK 限速；此設定是必要基準前提。

<a id="corrected-four-profile-native-vulkan-run"></a>
### 修正後的四配置原生 Vulkan 測試

候選 SHA-256：`11bc005d2eabbbace9b91b96dde86b0691032ccf97bfced7732d87fb89532aee`。Minecraft 26.3、Java 25.0.3、Linux、Xeon E-2236、RTX 5060 Ti（16 GB、驅動 595.84）、系統 RAM 62.7 GiB；JVM 最大 heap 16 GiB，已提交 840 MiB。Viewport 960 x 540、繪製／模擬距離 12／12、Unlimited、VSync 關閉、閒置限制 Minimized。同一已載入測試世界／攝影機、時間 6000、晴天且 tick 凍結。各視窗經 20 秒暖機後記錄 60 秒；這些是遊戲影格起始間隔，不是 GPU 完成時間。

| 配置 | 各視窗平均（FPS） | 各視窗 1% low（FPS） | 已用 Heap 快照（MiB） | RSS 快照（KiB） |
| --- | --- | --- | --- | --- |
| Minecraft Pure | 334.40 / 290.10 | 136.06 / 125.71 | 565 / 445 | 1,997,836 |
| Minecraft RGB | 316.59 / 290.42 | 102.68 / 104.09 | 570 / 658 | 2,030,396 |
| Totem Lumen | 25.51 / 26.62 / 26.25 | 10.82 / 12.59 / 12.39 | 761 / 729 / 671 | 2,120,608 |
| Raster Ray 實驗版 | 344.47 / 282.48 | 145.88 / 100.38 | 381 / 545 | 1,985,548 |

日誌：`/tmp/lumen-raster-ray-client-v3.log`。Raster 視窗：00:39:55 和 00:41:15；Pure：00:42:50 和 00:44:10；RGB：00:46:28 和 00:47:48；Totem：00:50:29、00:51:49 和 00:53:09（2026-10-04 Asia/Taipei）。所有可用的初始比較視窗均已報告，而非只選最快者。後續切換／縮放／重入檢查屬生命週期探測，不是額外 A/B 視窗。

Totem 使用 `shared-filtered-trace`、`hybridTerrain=true`、`reusePrimarySurface=true`、GI／陰影 LOW、射線距離 32、LOW 480 x 270、反射關閉、temporal STABLE、denoise FAST。Raster Ray 使用 LOW 480 x 270、一個次級樣本、射線距離 24、僅環境遮蔽（沒有方向性陰影 pass）、反射／temporal／denoise 關閉。啟動時雖有相同實驗屬性，未啟用的完整渲染器配置不執行那些管線。Pure／RGB 是安裝此模組後的原生渲染器配置，不是乾淨的未安裝模組基準。

Raster Ray 與原生配置的範圍重疊；這些樣本不能證明相對原生渲染有顯著加速。Raster Ray 的功能遠不如 Totem 完整，因此兩者差異**不是同品質最佳化的聲明**。Heap 快照包含 GC 波動，不能用來量測記憶體洩漏；此處沒有結果能預測 Mac mini 效能。

原生證據：新配置不啟動 P5／P12 bootstrap 即已啟動；切換 Pure 時其場景與目標已退役；依序切換 RGB 和 Totem 再返回 Raster Ray 成功。完整 Totem 場景積壓在除錯診斷中為零。近處藍色地形與 96 格外橘色牆均保持可見。從 960 x 540 -> 800 x 450 -> 960 x 540 縮放時，光照目標重建為 480 x 270 -> 400 x 225 -> 480 x 270，沒有渲染器錯誤。無頭音效啟動錯誤與渲染無關。專用伺服器入口已初始化遊戲光照並停在未接受 EULA 門檻；這不是完整伺服器世界／GameTest 執行。Apple／MoltenVK、透明／材質保真度與獨立審查仍未驗證；沒有提交、推送或發布。

<a id="final-disconnect-thread-correction-v4"></a>
### 最後的斷線執行緒修正（v4）

v3 重新連線探測發現 Netty 執行緒的 DISCONNECT callback 會退役新的 raster 資源。已從該 callback 移除 raster 場景／GPU 清理；client-level-change、client tick 和 CLIENT_STOPPING 保留所有權。新增回歸防護，防止網路 callback 直接銷毀 raster 資源。

最終候選 SHA-256：`05d31f01ebfd7caf66f6756964fcfc7c229513cbc74bca8402e64abe8cbc017a`。Java 25 建置 1 分 13 秒通過：188 項測試，零失敗／錯誤／略過；對應著色器／mixin 檢查通過。上表 FPS 量測對象是 v3，不是這個 v4 產物；最後變更影響斷線清理，不影響已量測的遊戲內渲染路徑。此區別不推論新的 FPS 結論。

原生 v4 日誌 `/tmp/lumen-raster-ray-client-v4.log` 確認未啟動完整 Totem bootstrap 即啟動、01:08:00 RASTER_RAY ACTIVE、01:08:50 在 **Render thread** 退役場景／資源、01:09:11 重入後 ACTIVE（2026-10-04，Asia/Taipei）。遊戲內探測中近／遠幾何保持可見。這些是開發客戶端正式渲染路徑檢查，不是打包 JAR 安裝測試。獨立審查與 Apple Silicon／MoltenVK 驗證仍待完成；實驗配置不是可發布的渲染器。最後退出於 01:09:42 在 Render thread 退役 raster 資源，01:09:49 後端銷毀前使 Vulkan 裝置 worker 靜止，執行成功退出。日誌沒有 raster 渲染失敗（如先前 fixture，無頭音效仍不可用）。
