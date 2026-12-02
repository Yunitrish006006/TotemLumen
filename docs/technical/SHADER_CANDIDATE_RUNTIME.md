<a id="opt-in-shared-filtered-trace-runtime"></a>
# 選擇性啟用的共用濾波追蹤執行時

狀態：開發整合，**不是預設版本，也不是發布驗收**。

`shared-filtered-trace` 候選現在可在實際 P12 完整光照和 P16 反射預熱路徑中選擇。兩者使用一個程序啟動後固定的選擇器，變更需重啟；bootstrap 與預設變體選擇不變。研究匯出器使用相同轉換，避免兩份實作逐漸偏離。初始整合未改變場景 ABI；下述方塊 tint 後續工作則刻意變更基準與候選兩者的內部材質 layout。品質設定、樣本數及距離維持不變。

<a id="block-tint-follow-up--2026-10-03"></a>
## 方塊 tint 後續追蹤 — 2026-10-03

原始碼檢查發現靜態方塊擷取丟棄了 quad tint 索引，共用 P18 材質解析器則取樣未套用 Minecraft 方塊／生態域 tint 的原始 albedo。此資料路徑缺失同時存在於基準和候選，並非 filtered-trace 轉換引入。它解釋了草地缺少顏色，但單憑此發現不足以確定先前畫面中每個藍灰色／雜訊像素的原因。

擷取器現在於世界資料可用時解析 `BlockColors.getTintSource(...).colorInWorld(...)`。只有不可變 RGB 經由 `QuadSurface` 傳遞；負值／不可用 tint 索引仍為白色，tint alpha 則忽略。標準立方體 UV 轉換保留該值，registry 相等判定也包含該值，避免不同生態域顏色錯誤共用材質。Cube surface ABI v2 每面使用十個 word；模型 quad 使用 22 個 word，CPU／GLSL 共用 stride。完整光照與反射都將紋理 albedo 乘以擷取的 tint。紋理 alpha 覆蓋及伺服器 RGB 光照均未改變。

既有有界 registry 仍將 ID 限制在 4095、網格 quad 限制在 65536。額外生態域顏色變體會消耗這些既有預算；大量生態域的容量／後備行為需要執行時覆蓋。此處尚未實作逐頂點自訂模型顏色與無紋理後備幾何的 tint。

目前驗證：Java 25／Gradle 9.6.1 離線建置 54 秒通過，含 163 項單元測試、正式網格打包／立方體正規化檢查、既有 mixin／RGB 檢查，以及基準／候選著色器編譯和路由檢查。新增測試涵蓋中性／黑色 tint、與 alpha 無關的身分、依顏色區分去重、包含最後合法紀錄在內的全部立方體面，以及相鄰欄位完整性。這些測試不能據此主張著色器／執行時視覺等價。

此刻意進行的材質 ABI／原始碼修訂產生新的候選 golden hash：

- full：`66869b9374362efb6878a1446e838b0ff89293288eea8ba7400823aa84e05c06`
- reflection：`f823a2ff9238219d47e942ddd85391ee806ffaa19c188fdadab693e0c3d6b5f9`

匯出：`build/reports/compile-research/tint-20261003`。filtered-trace 轉換本身不變。以下先前 CR2 及遊戲內冷／暖計時屬於舊 hash，不是這些二進位檔的結果。tint 修訂的原生桌機證據記錄於下；Apple Silicon／MoltenVK 和獨立審查仍待完成，獨立審查並未以自我審查取代。

修訂後專用伺服器載入在預期的未接受 EULA 門檻成功完成（隔離測試目錄中的 `tint-server-smoke.log`）。這是載入／隔離檢查，不是伺服器世界驗證。遊戲內客戶端記錄 `minecraft:grass_block`、`minecraft:block/grass_block_top`、tint 索引 0、RGB `0x91bd59`。可拋棄世界已設為白天並凍結 tick 以供檢查；編譯中／後備截圖不是成功的 Lumen 影格。

原生 RTX 5060 Ti 後續：完整光照預熱於 16:28:55 完成（總計 741,512 毫秒，native create 740,804 毫秒），反射於 16:30:55 完成（總計 120,078 毫秒，native create 119,911 毫秒）。兩個場景綁定與 P16 multipass 均達到 READY。此次啟動載入先前裝置快取，但使用新的著色器 hash；未要求回饋，應用程式快取是否命中未知。合計 861,590 毫秒不是完全冷驅動基準測試。

`tint-full-ready.png` 顯示完整光照接管後、反射仍在編譯時的綠色草地。解除凍結並設定正午後，`tint-noon.png` 和無 HUD 的 `tint-both-ready.png` 顯示啟用的完整光照／反射路徑仍保留綠草。圖片位於 `/tmp/lumen-candidate-runtime.eY2QOu`。這確認 tint 有可見效果，不是整體畫面驗收：天空、亮度、雜訊、反射材質、更廣泛生態域覆蓋及匹配的基準／候選比較仍待完成。白天／正午／凍結狀態不同，代表這些截圖不是受控亮度／效能比較。

tint 修訂開發 JAR SHA-512：
`4e8c47464b9b4cd1430a68071c5235c74a5b8522c89e024b2ce4c4622570ce79677cb5e27bfc466fc922e84b30604feeb1b02d97cf559a28f96eff1d5f36a5b2`。
JAR 不含僅供研究的 tint／變體驗證器。

tint 修訂首次生命週期：Save and Quit 儲存全部三個維度並返回標題。16:33:17 執行 Quit Game 記錄 worker 靜止；客戶端 launcher 以 0 退出且 Gradle 成功。日誌：`tint-gradle.log`。這是一次正常關閉結果，不能解釋先前整合執行的 143。

tint 修訂暖重啟載入同一遊戲快取並保留兩個新來源 hash。完整預熱 684 毫秒、反射 375 毫秒（合計 1,059 毫秒；不是整個遊戲／世界載入時間，也不是重複的受控基準測試）。16:35:45 重新進入相同可拋棄世界時，兩個 pass 均已綁定並顯示綠草。日誌：`tint-warm-gradle.log`；圖片：`tint-warm-world.png`。

暖縮放在 X 視窗層級確認（960x540 -> 1024x576）。16:37:25 兩個 pass 均重新綁定，未再次預熱管線。圖片：`tint-warm-resize-confirmed.png`。先前依名稱執行的縮放指令未改變實際視窗大小，不計為通過的縮放測試。

暖 Save and Quit 儲存全部三個維度並返回標題，隨後 Quit Game 以 0 退出，具有 worker 靜止證據且 Gradle 成功。兩次 tint 修訂遊戲均正常結束；各自的私有顯示器與專用日誌監看器也已關閉。日誌監看器刻意以 SIGTERM（143）停止；那**不是**任一遊戲的退出狀態。未發布給玩家、未預設採用，也未進行獨立審查；審查授權仍待取得。

<a id="opt-in"></a>
## 選擇啟用

使用 Java 25 與此 checkout 文件記載的 Gradle 9.6.1 安裝版本（目前尚未簽入 wrapper）：

```text
gradle runClient -PlumenShaderVariant=shared-filtered-trace
```

對本機開發 JAR，等效 JVM 參數為：

```text
-Dtotem.lumen.shaderVariant=shared-filtered-trace
```

使用 `TOTEM_LUMEN` 繪圖配置及可拋棄測試世界。移除參數並重啟即可恢復基準；選擇器不會改變永久玩家設定。未知變體與原始碼錨點偏移會被拒絕，不會被默默替換。候選建立失敗時，既有失敗處理會使 Lumen 保持不可用，不會將後備影格宣稱為 Lumen 成功。

日誌會指出 `pass=full`／`pass=reflection`、所選變體及來源 SHA-256。SPIR-V 快取本已依完整原始碼與編譯設定建立 key；不透明 Vulkan 快取仍依裝置／驅動／UUID 建立 key，由驅動負責識別可重用項目。

<a id="initial-integration-validation--2026-10-03-before-block-tint"></a>
## 初始整合驗證 — 2026-10-03（方塊 tint 之前）

Java 25／Gradle 9.6.1 `--offline build prepareCompileResearch` 在 42 秒通過：159 項單元測試、既有 mixin／RGB 檢查、基準與候選 shaderc 編譯，以及獨立 JVM 中新增的預設／選擇啟用路由檢查。

`check` 現在包含兩種著色器變體。`verifyDefaultShaderVariant` 不設屬性，以測試實際預設值；`verifyOptInShaderVariant` 選擇候選。它們驗證重啟固定的選擇、兩個執行時原始碼 builder、拒絕未知變體、缺失／重複錨點、clamp 偏移及重複套用。候選 GLSL 與精確的 CR2 研究輸出一致：

- full：`46283b8a3b3b14ccd4b14254683e44a78c93785926d854c20e50400e0c8b9725`
- reflection：`d664c63448f36f9eecbc2989638f464e367798d1bfd7d4cf0c8ca225c17faff4`

Golden hash 是偏移警報，不是只更新預期值就可接受未來行為變更的授權。這些檢查及編譯成功均不能證明渲染影像等價、幀率或原生生命週期安全。

此整合後重新測試專用伺服器載入：Minecraft 26.3／Loader 0.19.5／Fabric API 0.160.5+26.3 已註冊 Lumen 伺服器遊戲入口，並停在預期的未接受 EULA 門檻。Gradle 在 24 秒成功完成。這只檢查模組載入，不是運作中的伺服器世界。日誌：`/tmp/lumen-candidate-runtime.eY2QOu/server-smoke.log`。

本機開發 JAR：`build/libs/totem-lumen-0.1.0-alpha.61.jar`（未發布）。SHA-512：`2ec164d940746be62cfc3b310a108ea2c66ba138a7d03f052c091aacabe7e07e44391d226e8b87e5a9d854fc2f221b9ffcc0962a3d65ccd86e0d4b721970c600`。JAR 包含客戶端選擇器／修補，但不含研究驗證器。

<a id="runtime-evidence-and-remaining-gates"></a>
## 執行時證據及尚餘門檻

原生桌機測試使用 RTX 5060 Ti／NVIDIA 595.84 與 Xvfb 顯示。首次啟動的 init-script 執行目錄被建置的 client 設定覆寫；它在既有開發目錄到達選單，從未開啟世界，並收到 Quit Game。日誌顯示關閉時仍有編譯 worker；launcher 之後返回 143，沒有完整關閉紀錄。這不是通過的關閉測試。

修正後 init script 在 evaluation 之後套用執行目錄覆寫；`/proc` 確認 `/tmp/lumen-candidate-runtime.eY2QOu/run`。遊戲記錄 `pass=full, variant=shared-filtered-trace` 和預期來源 hash，並開始實際驅動編譯。刻意複製的研究快取 seed **未被使用**：遊戲回報不同快取 UUID 並記錄 SESSION EMPTY。不得將此執行描述為暖快取計時結果。

修正後客戶端建立並進入可拋棄超平坦世界 `LumenCandidateTest`（種子 20261003，結構停用）。日誌在反射尚未就緒時顯示 TOTEM_LUMEN 設定與史萊姆幾何擷取。原生編譯期間進入世界不代表完整光照驗收；就緒前正常渲染器仍為後備。

日誌：`/tmp/lumen-candidate-runtime.eY2QOu/gradle.log`（首次啟動）、`isolated-gradle.log` 和 `run/logs/latest.log`（修正後啟動）。

預設採用前必須完成：遊戲內完整光照／反射就緒、原生 Vulkan 與 Apple Silicon／MoltenVK 畫面／生命週期檢查、重複且匹配的冷／暖計時，以及獨立整合審查。先前 636 秒研究編譯不是遊戲內就緒時間的承諾；此處未授權發布。

<a id="completed-native-desktop-run"></a>
### 已完成的原生桌機執行

修正後首次執行已在 Minecraft 完成（實際遊戲 UUID 的應用程式快取起初為空；驅動內部快取未控制）：

| 階段 | Native create | 包含著色器／快取工作的完整預熱 |
| --- | ---: | ---: |
| 候選完整光照 | 745,773 毫秒 | 746,940 毫秒 |
| 候選反射 | 121,148 毫秒 | 121,289 毫秒 |

完整預熱 14:01:30 開始、14:13:57 完成，反射 14:15:58 完成（2026-10-03 台北時間）：兩階段預熱合計約 14 分 28 秒。兩個場景綁定均達 READY；渲染執行緒記錄完整光照與 P16 multipass 反射就緒。白天指令和截圖在可拋棄超平坦世界測試實際運作中的候選渲染器。這只是基本畫面合理性檢查：大多為平坦地面／天空的視角不能驗證玻璃、流體、實體、複雜材質、候選／基準等價或 FPS。

世界已儲存並退出，隨後 Quit Game 關閉快取並記錄 `Vulkan device workers quiesced; backend destruction is safe`。Gradle 客戶端執行以 0 退出。保存的日誌：`cold-client.log`；圖片包括上述測試目錄中的 `day-ready-command.png` 和 `saved-menu.png`。首次被導向錯誤目錄的 launcher 退出 143 仍是獨立且未完成的結果。

<a id="second-launch-with-the-games-own-saved-cache"></a>
### 第二次啟動：使用遊戲自行儲存的快取

以相同候選選擇重啟相同隔離目錄。實際遊戲 UUID 快取記錄 SESSION LOADED；著色器來源 hash 維持不變。預熱在選單完成：

| 階段 | Native create | 包含著色器／快取工作的完整預熱 |
| --- | ---: | ---: |
| 候選完整光照 | 2,140 毫秒 | 2,568 毫秒 |
| 候選反射 | 493 毫秒 | 660 毫秒 |

兩次依序預熱合計 3.228 秒。這**不是**遊戲總啟動或世界載入時間。Minecraft 未要求管線建立回饋，因此 `applicationCacheHit=unknown`；不得改稱驅動回報命中。這是一次觀察到的暖重啟，不是受控重複基準測試，也不是對其他 GPU／MoltenVK 的承諾。首次執行未使用研究 seed；此次重啟載入 Minecraft 自己儲存的快取。

日誌：同一測試目錄下的 `warm-gradle.log`。

暖程序重新進入 `LumenCandidateTest`，完整光照與反射皆成功綁定。從 960x540 縮放至 1024x576 時，場景資源重新綁定期間短暫恢復後備，隨後兩個 pass 無需再次預熱即回到 READY。截圖：`warm-world.png`、`resized-pause.png`（過渡後備）和 `resized-menu.png`。

**視覺驗收仍未完成：**候選地面呈藍灰色且有雜訊，不同於縮放期間可見的綠色原版後備。需要匹配的基準 Lumen 比較，才能判斷這是既有渲染器／材質問題還是候選退化；此處不主張原因或等價。這是具體後續工作，不是通過的畫面基準。

暖關閉：Save and Quit 儲存全部三個維度，接著 Quit Game 並記錄快取 session CLOSED。然而 launcher 返回 **143**，沒有修正後首次執行觀察到的完整 worker 靜止／成功建置結尾。原因尚未確定；不得標記暖關閉通過。保存的日誌：`warm-client.log`。此結果不抹去已記錄的暖管線完成／重入證據，但仍是明確的生命週期門檻。
