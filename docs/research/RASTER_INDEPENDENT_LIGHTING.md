> 歷史研究：Raster Ray profile 已移除；此文件保留過去的實驗紀錄，不代表現有功能或進行中的計畫。

<a id="raster-independent-lighting--staged-work-2026-10-04"></a>
# Raster 獨立光照——分階段工作，2026-10-04

<a id="requested-target-not-implemented-yet"></a>
## 需求目標（尚未實作）

保留原生光柵化幾何與視距。在可見世界以 Totem 光照取代原版**視覺**光照，使用精細近場和較粗略遠場資料。保留伺服器遊戲／生怪光照，僅為所選 profile 執行視覺工作。RGB 使用既有 Minecraft RGB profile 的光源定義。

<a id="agreed-direction-rgb-ray-traced-profile"></a>
### 已同意方向：RGB 光線追蹤模式

將現有 `RASTER_RAY` 路徑發展為 RGB 光線追蹤光照，保留原生幾何／視距並共用 RGB 光源定義，**不**同時執行 Minecraft RGB 與 Totem Lumen 渲染器。Pure／RGB／完整 Totem 模式保持分開；此方向目前不引入第五種模式或重新命名持久化設定。

順序：穩定近場直接 RGB／遮擋／材質響應；加入天空／日夜與粗略遠場涵蓋；完成實體／透明物涵蓋後才能宣稱完整取代視覺光照；接著擴充透射與進階材質效果。未支援／未就緒範圍保留原生回退。伺服器遊戲光照不移除。目前預覽並非全世界光照或路徑追蹤。

<a id="stage-1-implemented-bounded-reusable-scene-input"></a>
## 已實作第一階段：有界可重用場景輸入

- 相機跨區段時，滾動重用同世界區段。沿單軸移動一個區段會保留 216 個不可變區段中的 180 個。傳送至視窗外、世界變更及 profile 切換不重用舊世界資料。
- 優先擷取中心，合併方塊／區塊失效；每三次緊急擷取與一次循環更新交替，避免反覆編輯使常駐更新餓死。不可變快照發布後不會改變。
- 每 tick 最多擷取兩個區段，並在擷取**之間**檢查 2 ms 時限。單次擷取可能超過該時限；這不是嚴格的 2 ms 上限。
- 每幀最多上傳八個區段（128 KiB），不包含重設基準時固定的圖集清除。待處理上傳提交時不合成：原生畫面保持可見，過期 slot 內容絕不為重設基準後的世界著色。
- RGB 光源打包呼叫與 Minecraft RGB 相同的無狀態 `ClientRgbVisualLightSource`，包含伺服器規則／強度及視覺用 +1 調整；不執行 `ClientGameplayLightPredictor`。合成時套用亮度倍率；伺服器規則變動會要求新的有界視窗。
- `RasterLightingCoverage` 定義**未來**的 1／2／4／8／16／32 格 clipmap 儲存格，最多六個固定大小圖集即可涵蓋 1–32 區塊視距的角落（原始 RGBA 圖集儲存 21 MiB）。此類別是已測試的規劃 ABI，**尚未**接入遠場擷取或 GPU 渲染。

<a id="rendering-paths-and-staged-limits"></a>
## 渲染路徑與階段限制

<a id="stage-2d-candidate-stable-publication-and-light-payload-order"></a>
### 2d 階段候選：穩定發布與光源資料順序

先前即使區段內容未變，更新仍會每 tick 發布新的體積，使渲染器的體積身分快取即使在相機靜止、場景不變時也重新挑選光源。在滾動視窗中快取已發布的不可變快照；只有區段資料身分變更時才使其失效。髒區排程仍持續執行，失效時仍立即發布未知資料；重設基準／世界重設建立獨立視窗／快照。絕不修改已發布體積。

距離排序仍選擇最近 32 個發光體，但以固定 y／z／x 順序序列化所選集合。相機移動若只改變距離排序，不得改變 GPU 資料。當成員不變時，這也使 shader 前四名同分結果不依賴相機距離順序。顏色編輯／移除仍會改變資料。候選／射線／紋理預算及 shader 程式不變；上限造成的成員變動與逐像素排名變動仍可能突變。這不是淡化、遲滯或完整穩定性解決方案。

新增的五個回歸測試在舊實作失敗（17 個目標測試、五項失敗），修正後通過。Java 25 完整離線建置以 1 分 55 秒通過 210 項測試、零失敗／錯誤，以及所屬 shader／mixin 檢查。日誌：`/tmp/lumen-stability-red.log`、`/tmp/lumen-stability-build.log`。測試涵蓋不阻塞更新工作的未變更新身分、編輯／失效／還原的不變性、重設基準／世界重設、相機移動時所選集合不變的序列化、顏色編輯，以及獨立窮舉最近 32 個光源的參考結果（包括相同距離）。

影響範圍只找到 Lumen，沒有共用使用者。沒有改動 shader／GPU 資源佈局、UI／Observer、網路、伺服器權威或遊戲規則。

原生驗證的生命週期關卡**失敗**。在 Linux／RTX 5060 Ti（16311 MiB）、Xeon E-2236、系統 RAM 64208 MiB、Java 25 最大 heap 16 GiB 下，預覽於 960x540 及調整為 1024x576 後顯示兩個臨時暖色／青色光源。原始尺寸截圖 `/tmp/lumen-stability-rgb.png` 和 `/tmp/lumen-stability-resized.png` 顯示預期顏色，但也有既存的白色地板重疊過曝；不宣稱色調映射驗收通過。首次退役在 14723 個 raster 幀（包含首次擷取與測試場景編輯）內記錄 66 次選擇／61.529226 ms／768 光源上傳位元組。這不是匹配的前後計時或 FPS 結果，沒有記錄有效的 profile FPS 窗口。

`/tmp/lumen-stability-runtime.log` 於 15:02:13 記錄 swapchain-out-of-date 警告，15:02:14 接著重新啟用材質預覽。15:03:07 時，`RasterMaterialCapture.render` 重播一個 slot-0 頂點 buffer 已關閉的原生繪製。關閉該 pass 也因 debug group 不平衡而失敗，隨後原生 HUD 渲染因前一個 render pass 仍開啟而失敗。`runClient` 以 255 結束（外層 Gradle 結束碼 1）。不可把捕捉並停用的訊息視為原生回退成功：前端 encoder 仍無效。此階段未改擷取程式，但修改前重現**尚未**確立這是既有問題還是間接引入。

崩潰報告：`/tmp/lumen-hybrid-runtime.8hmQNA/run/crash-reports/crash-2026-10-04_15.03.10-client.txt`。借用繪製 buffer 的生命週期和失敗清理是下一個阻塞工作；不可預設啟用此預覽或當成穩定版發布。MoltenVK、專用伺服器執行時與獨立審查也仍待完成。

測試場景還原另外以 Pure 模式完成：兩個臨時光源已移除、208 格地板還原為草地，世界於 15:08:52 儲存。正常 Quit Game 於 15:09:08 使 Vulkan worker 靜止；清理執行回傳結束碼 0／`BUILD SUCCESSFUL`（`/tmp/lumen-stability-cleanup.log`）。之後隔離 profile 設定還原為 `RASTER_RAY`。該 Pure 清理執行**不是**失敗預覽關卡的重試／通過。候選 JAR SHA-256：`8e37393b965a5c8b87b333510f250b171db6862cf5aaa52866f0bed5c49cd459`。沒有提交、推送、發布或更改預設 profile。

<a id="stage-2c-candidate-bounded-direct-rgb-emitters"></a>
### 2c 階段候選：有界直接 RGB 發光體

相同的明確啟用材質光照預覽現在新增直接點光源取樣。一般 Raster／Pure／RGB／Totem 路徑不建立這些光源摘要，也不配置直接光紋理。在既有有界區段擷取期間，預覽區段在每個 8x8x8 八分區保留一個實際發光格子（每區段最多八個）。優先選發光最強者，再依距八分區中心的距離，最後依體素索引決定。這保留單一小光源，但密集配置中可能省略較弱光源。

最多 216*8 個代表中，以容量 32 的有界優先佇列選擇最接近相機格子的候選。座標保持相對不可變體積，即使世界原點為負值亦然。只在發布體積或相機格子變更時選擇，不在每個未變更的渲染幀重選。64x1 RGBA8 紋理儲存位置／RGB 配對，每份變更清單最多 256 位元組。清單不變時不上傳；裝置／視窗變更時重新建立並填充紋理。退役時記錄選擇次數／CPU 時間與上傳位元組；這些是計數器，不是量測到的加速宣稱。

每個低解析度材質光照像素檢查最多 32 個候選，並追蹤估計 Lambert／衰減貢獻最高的最多四個。每條可見性射線最多 64 次 DDA 迭代；未知格子與實心遮擋物拒絕射線，所選光源格子則終止射線。滿強度時視覺範圍為 12.5 格（15 / 1.20），使用平滑徑向衰減與表面餘弦。既有 1–3 條半球射線仍提供遮擋與降低的發光項。因此上限是七條次級射線，不是總共四條。所有射線工作仍限於近場表面範圍；遠處幾何保留。

這是近似點光源預覽，**不是**面光源／直接日光求解器：代表點／32 光源／4 射線上限可能丟失相關光源，受遮擋的高排名候選可能排除較低排名但可見的光，密集光源內部不以表面取樣，且仍有硬體素陰影。不透明／裁切材質擷取仍無法表示透明、流體光學、實體或天空。不改遊戲光照資料或共用模組契約。完整正式接管仍停用。

初始 Java 25 離線完整建置通過（205 項測試，零失敗／錯誤），包括有界選擇／不可變性／打包／移除測試、shader 編譯與 mixin ABI 檢查。原本無摘要的 `Section(int[])` 建構子對既有視窗／體積使用者行為不變。沒有共用模組使用者。幀指標診斷現在標示 `rasterMaterialLighting` 與直接 RGB 點光源陰影，不再把此預覽誤標成一般僅 AO Raster。

原生探測使用既有隔離世界、LOW／50% 解析度、960x540 與 1024x576、無限 FPS、VSync 關閉、渲染／模擬距離 12。兩個單一方塊（海磺燈與菌光體，懸於臨時白地板上）產生大片連續的青色／暖色照明。一格厚不透明牆分隔光照；移除青色光源後，其表面與牆／地板上的藍光貢獻隨之消失。依美術方向工作流程檢視原生尺寸截圖。這只確認這些測試場景，不代表任意薄型／裁切／半透明幾何。強度／色調映射與硬陰影／突變行為仍需改善。

首次調整大小時，診斷記錄 2690 次選擇共 246.114486 ms（每次約 0.0915 ms），以及 1280 位元組光源清單上傳。這是觀察到的 CPU 選擇時間，不是上限、GPU 計時或 FPS 加速。視窗重建記錄選中兩個光源並填充新的 256 位元組紋理。硬體仍為 Linux／RTX 5060 Ti、64,208 MiB 系統 RAM、Java 最大 heap 16 GiB。沒有執行受控的各 profile FPS 比較或峰值 RAM 基準；編輯／調整大小期間的自動窗口不是可比較基準樣本。

探測日誌：`/tmp/lumen-direct-runtime.log`。成果：`build/reports/raster-material/direct-rgb-two-sources.png` 與 `direct-rgb-occlusion.png`。14:21:40 由 Raster 切至 Pure 時退役直接光資源並恢復原生渲染；14:21:45 恢復 Raster，14:21:52 以一個剩餘光源達到 ACTIVE。儲存前已移除／還原臨時光源方塊、30 格牆及 208 格地板。14:22:39 離開世界時退役直接光、材質及體素資源；14:22:46 Vulkan worker 靜止。日誌以 Gradle `BUILD SUCCESSFUL` 結束；外層 Xvfb 啟動程序回傳 143 而非 0。因此有 GPU／世界清理證據，但不宣稱外層啟動程序乾淨退出。沒有記錄 Raster／Vulkan 執行時例外；既存 OpenAL／Realms／end-of-frame 警告仍存在。後續最終建置也包含僅指標標籤的變更（渲染程式與原生探測相同）。

最終 Java 25 離線完整建置在 1 分 18 秒通過（28 個任務，執行 23 個），包含更新的指標標籤契約測試。日誌：`/tmp/lumen-direct-final-build.log`。候選 `build/libs/totem-lumen-0.1.0-alpha.61.jar` SHA-256：`9f61c39eb144c77ed1244e5760ec4433fa3fefd227b03ac6b83e5a9520180e1f`。此候選雜湊取代指標標籤變更前的建置；它不是發布或獨立審查證據。Apple／MoltenVK、專用伺服器執行時與獨立審查仍待完成。沒有更動正式預設、發版、提交、推送或發布。

<a id="stage-2b-candidate-material-fed-rgb-diagnostic-lighting"></a>
### 2b 階段候選：以材質為輸入的 RGB 診斷光照

啟用 `RASTER_RAY` 時，同時指定 `-Dtotem.lumen.rasterMaterialCapture=true` 與 `-Dtotem.lumen.rasterMaterialLighting=true` 可選擇**僅不透明物診斷**。兩者預設關閉。若同時要求原始預覽，RGB 預覽優先。任一預覽旗標本身都不啟用擷取。原始預覽跳過一般修正 pass；RGB 預覽取代該 pass，絕不堆疊兩者。

擷取現在先於光照 pass。只能使用同一幀、同一裝置與尺寸所提交的材質顏色及其自身深度。開始新幀、退役、跳過擷取及失敗都會使其失去使用資格。缺少輸入時保留未更動的原生畫面。光照 pass 借用 view；只有擷取端擁有其延後退役責任。不修改原生網格／lightmap。

此診斷使用固定 0.08 環境光下限、近似深度法線、方塊遮擋及 1–3 次發光半球取樣（最多 64 次 DDA 步驟／24 格）。RGB 發光使用既有第一階段光源規則。射線命中的發光沿射線距離線性衰減；這**不是** RGB profile 的體素擴散衰減或直接光求解器。表面後方的體素估計提供自發光。近場權重同時淡化兩種貢獻；較遠的已擷取地形仍以環境光下限繪製，不會丟棄。缺少的不透明幾何為黑色。輪廓深度不符時使用環境光，避免照亮錯誤表面。

上採樣容差包含半個光照 texel 範圍上的連續深度斜率；各軸採用兩個相鄰深度變化中較小者，因此單次輪廓跳躍不會擴大閾值。首次原生探測顯示舊固定徑向容差造成交錯暗色地板列。此僅診斷用修改不影響一般 profile 的合成策略。調整視窗大小的探測也顯示，縮小像素落在全解析度 texel 邊界時，深度鄰點選擇不穩。共用 Raster 次級 pass 現在於所選深度 texel 中心重建位置／法線，避免重複／雙重鄰點深度步進。CPU float 位址回歸測試涵蓋七種來源尺寸及整數／非整數取樣比例。此修正也適用於一般 Raster；射線數量、預算與傳輸不變。

此路徑不同於預設 Raster 修正，乘上的是**擷取材質**，而非原生已受光顏色，因此原生 lightmap 不能壓制其 RGB。這仍只是診斷：保留原生烘焙頂點陰影，發光是整體素近似並受基礎顏色調制，稀疏射線可能錯過小光源，且沒有太陽／天空模型、真正多次漫射反彈、PBR、霧、實體、半透明或流體涵蓋。不適合正式接管。一般 profile 設定與伺服器遊戲亮度不變。

Java 25 離線完整 `build` 在 1 分 06 秒通過：200 項測試、零失敗／錯誤／略過，包含 shader 編譯、材質管線／橋接 ABI 與已設定遊戲版本的 mixin 檢查。日誌：`/tmp/lumen-material-rgb-final-build.log`。影響仍限 Lumen，沒有共用 API／使用者變更；所有實作修改均在客戶端渲染或其測試／文件。既有共用遊戲測試有執行，但本階段未重新驗證專用伺服器執行時及 Apple／MoltenVK。沒有新 FPS 基準，診斷用不透明畫面不得與一般 profile FPS 比較。候選 JAR SHA-256：`7c38e037b92b68064204e67dba70fed32fe213964217c90689f579e728c23afe`。

原生 Linux Vulkan／RTX 5060 Ti（16,311 MiB）、系統 RAM 64,208 MiB、Java 最大 heap 16 GiB：最終探測載入隔離測試世界後達到 RGB preview ACTIVE。LOW 光照（1 條射線、50% 目標）、無限 FPS 設定及 VSync 關閉；未收集 FPS 或峰值 heap 量測。依美術方向工作流程以 1x 檢查原始 960x540 與 1024x576 截圖。兩者都顯示清晰來源紋理，以及臨時白地板上的暖色／青色區塊，且沒有先前水平條紋。稀疏 LOW 射線圖樣仍產生不自然銳利且範圍有限的光斑：這**不是**完整光照的視覺驗收。

尺寸 960x540 -> 1024x576 -> 960x540 變更使材質與光照目標均退役／重建；13:52:51 和 13:52:53 記錄 ACTIVE。移除兩個 30 格臨時光源後，其表面與彩色照明消失（原始截圖 `/tmp/lumen-material-rgb-removed.png`）。208 格測試地板已還原為草地。最終離開世界於 13:54:14 退役資源，13:54:21 Vulkan worker 靜止，`runClient` 以 0 結束。沒有記錄 Raster／Vulkan 錯誤；既存缺少 OpenAL 裝置的錯誤與 Realms／end-of-frame 警告仍不相關。日誌：`/tmp/lumen-material-rgb-centered-runtime.log`。

先前僅斜率探測也驗證 Raster -> Pure 會恢復原生天空、地形與光照並退役 Raster 目標（13:48:02），返回 Raster 後建立新的擷取資源。該世界時間前進到白天；其 Pure 截圖是生命週期證據，不是匹配光照／FPS 比較。日誌：`/tmp/lumen-material-rgb-slope-runtime.log`。

截圖：`build/reports/raster-material/rgb-material-preview-960.png` 與 `rgb-material-preview-1024.png`。這些不透明診斷畫面刻意不含天空／實體。裁切／半透明涵蓋、資源重新載入驗收、Apple／MoltenVK 與更廣泛的獨立光照審查仍未完成；未進行發版、提交、推送或上傳。

<a id="stage-2a-candidate-developer-only-opaque-material-capture"></a>
### 2a 階段候選：僅供開發者使用的不透明材質擷取

`-Dtotem.lumen.rasterMaterialCapture=true` 僅在選擇 `RASTER_RAY` 時啟用獨立原生 raster 重播。`-Dtotem.lumen.rasterMaterialPreview=true` 額外將可見場景替換為該診斷 buffer。兩個旗標預設關閉；僅預覽旗標不會生效。這**不是**獨立光照模式。

此 pass 重用當幀原生不透明／裁切繪製清單、圖集、投影、頂點／索引 buffer 與深度規則。它在原生 pass 關閉後執行，並於幀邊界清除參照。它擁有獨立顏色／深度目標（最多 4096*2160 像素）；其他 profile／離開世界時退役這些目標。命令錄製期間不讀取可變世界；不修改原始 lightmap、網格或遊戲亮度。除非明確要求預覽，否則原始畫面不變。

其 shader 省略 lightmap 與霧，但保留原生頂點顏色，**包括**烘焙 AO／方向陰影與生態域色調。因此 buffer **不是純未受光 albedo**。它有覆蓋 alpha 與自身深度，但沒有法線／材質分類、實體、流體、半透明表面或與最終場景匹配的涵蓋契約。預覽黑色區域表示沒有不透明幾何，不是缺光。重用原生繪製可見性，並非無限世界渲染。目前沒有正式光照使用者讀取此 buffer；第一階段 RGB 光源規則不變。

2a 階段驗證：Java 25 離線 `build` 通過（197 項測試，零失敗／錯誤），包含八種 solid／cutout × separate／multidraw × 頂點／片段 shader 變體、管線建構與已設定遊戲版本的 mixin ABI 檢查。管線佈局檢查比較集合：RenderPearl builder 不保證佈局清單迭代順序。首次探測時執行期捕獲並安全停用無效 shader 識別符；問題已修正。第二次原生 Vulkan 探測達到 ACTIVE 並產生預期的無 lightmap／無霧 buffer。依美術方向工作流程以原生尺寸檢視原始 960x540 截圖：紋理地面、近處藍牆及遠處橘牆可見；按設計不含天空與實體。11:35:25 切至 Pure 後恢復原生夜景並退役擷取資源；11:37:13 以 Raster 重新加入時重建擷取。尺寸 960x540 -> 1024x576 -> 960x540 成功退役／重建目標。11:38:38 最後離開世界時退役擷取目標；11:38:43 Vulkan worker 靜止，`runClient` 成功退出。日誌：`/tmp/lumen-material-runtime-fixed.log` 與 `/tmp/lumen-material-validated-build.log`。

本階段沒有執行可比較 FPS 基準。開發者材質預覽不是正式光照，任何預覽幀指標都不得與一般 profile 基準比較。獨立審查、Apple／MoltenVK、專用伺服器執行時、裁切視覺驗收和完整 RGB 光照仍待完成。這不取代以下第一階段的歷史效能結果，也不表示發布。2a 建置 JAR SHA-256：`e64767918bc447a042608e103a6761d71797dd613ab21a26886bb7bcc5b3d01e`。

shader 仍會修正 24 格內已受光的原生顏色。它**不是**獨立材質／光照 buffer，且**不會**移除原版光。遠處幾何保持原生。RGB 光源一致不等於傳播或像素一致：射線命中發光與體素 RGB 擴散的傳輸／衰減不同。目前修正無法正確照亮原生黑色像素。沒有新增直接光 pass、太陽陰影、透射／折射、PBR 或遠場 GI。

<a id="next-independently-verifiable-stages"></a>
## 接下來可獨立驗證的階段

1. 在霧／透明合成前擷取未受光基礎顏色、幾何／材質法線、發光貢獻、表面類別及深度。分別驗證不透明、裁切、實體與流體順序；不要將最終受光顏色除以估計 lightmap，或全域強制全亮。
2. 在該表面 buffer 上加入直接／環境／RGB 光照。在 GPU 錄製外擷取光源調整設定快照。重用 RGB 顏色／強度規則，但明確定義射線距離衰減，不假裝體素傳播與次級射線物理上相同。
3. 實作有界粗層擷取／上傳、未知格子處理、薄牆保守涵蓋、過渡混合及遠場光照。只有涵蓋策略並不足以證明此階段已存在。
4. 只有同幀獨立輸入與輸出均就緒後才關閉原版視覺光。失敗／切換 profile／調整大小／重新載入時，必須恢復原生照明，不留下全亮網格或過期綁定。

<a id="validation-status"></a>
## 驗證狀態

目標：Minecraft 26.3、Fabric Loader 0.19.5、Fabric API 0.160.5+26.3、Java 25。透過同層 TotemCore Gradle wrapper 執行 Java 25（相同設定的 9.6.1 發行版；Lumen 無 wrapper）完成離線 `build`：195 項測試、零失敗／錯誤，客戶端編譯、打包 shader 及所屬 shader／mixin 檢查通過。`git diff --check` 通過。影響僅限 Lumen；使用無狀態光源 helper 的 RGB predictor 與 overlay 保留既有行為。

原生 Vulkan 客戶端：選擇 Raster 後達到 ACTIVE；世界座標移動時，雙軸切換保留 144 個區段、沿單軸返回保留 180 個。在隔離測試世界放置並移除臨時靈魂燈。這證明事件執行與持續渲染，**不是**最終 RGB 視覺一致性。Raster -> Pure 切換退役 Raster 場景／GPU 資源，並實際測試 Pure -> RGB -> Totem -> Raster。重新進入世界時以 `retainedSections=0` 重建，10:40:13 達到 ACTIVE。最後離開時於 Render thread 退役場景／資源；關閉時 Vulkan worker 靜止並於 10:41:40 成功退出。依 Totem 美術方向工作流程以原生 960x540 尺寸檢視原始視窗截圖；幾何在原生夜間光照下仍可見。這是生命週期／可見性證據，不是獨立光照的視覺驗收。

<a id="one-window-performance-sample-2026-10-04"></a>
### 單一窗口效能樣本（2026-10-04）

Linux、Xeon E-2236、RTX 5060 Ti（16,311 MiB）、系統 RAM 64,208 MiB。Java 25：最大 heap 16 GiB；樣本期間已提交 896 MiB。960x540、視距／模擬距離 12、UI Unlimited（`maxFps=260`）、VSync 關閉。同一相機及凍結的夜間測試世界；每種 profile 預熱 20 秒，加 60 秒幀開始間隔取樣。Raster／Totem 使用 LOW 內部解析度與 GI；Totem 射線距離 32、反射關閉；Raster 修正仍為 24 格。

| 模式 | 平均 FPS | 1% 低 FPS | 樣本結束時 heap 使用量（MiB） |
| --- | ---: | ---: | ---: |
| Minecraft Pure | 313.04 | 103.38 | 437 |
| Minecraft RGB | 316.70 | 97.91 | 534 |
| Totem Lumen | 25.16 | 11.53 | 608 |
| Raster Ray | 310.42 | 115.18 | 402 |

這些是幀開始間隔，不是 GPU 完成速率。各 profile 的效果／品質不同；heap 樣本不是峰值或各 profile 的隔離配置。為穩定比較而凍結世界，因此這些**不是**遊戲操作或移動基準。未執行匹配的新舊建置 A/B，不能確立效能增益。發生既存音訊裝置及缺少 end-of-frame 效果警告；測試世界凍結前發生整合伺服器延遲警告。

Apple Silicon／MoltenVK、獨立審查、專用伺服器執行時及 RGB 視覺驗收仍待完成。不表示發布、提交或推送。候選 JAR SHA-256：`940a780fb583c8683a1a0093594834a5ec3309712a22860a0a2de34683757209`。
