# LP-1 隔離工作執行緒關閉探測 — 2026-10-03

研究測試程式現在會在隔離工作執行緒建立真實 Vulkan compute 管線時，測試正式版 `VulkanWorkerLifetime` 門檻。這補足既有 Java 生命週期測試與先前 Minecraft 零工作執行緒關閉冒煙測試之間的覆蓋缺口；但它**不代表** LP-1 Minecraft 執行時驗收已完成。

<a id="what-the-probe-establishes"></a>
## 此探測所確認的事項

- 啟動 worker 前先保留裝置租約；關閉流程會拒絕新租約。
- worker 等到觀察到關閉呼叫端正在等待，才進入 native 建立程序，因此即使快速命中快取也會與關閉等待重疊。
- 門檻返回時立即取樣完成狀態，避免防禦性等待或執行緒 join 掩蓋過早返回。
- 一般關閉和預先中斷的關閉都維持此順序。獨立測試程式會記錄中斷旗標，並在報告／快取 I/O 前清除。
- 測試程式只在 worker 完成後才銷毀管線、快取、著色器／layout 與裝置。執行器要求建立成功、門檻證據、裝置銷毀返回，以及程序退出碼為零。
- 逾時仍只終止監督程序的隔離程序群組，不會在 native 編譯器運作時同時呼叫裝置銷毀，也不會針對遊戲程序。

`verifyWorkerShutdownResearch` 分別以一般與中斷關閉測試成功及拋出例外的工作。第五個負向對照刻意略過第一次門檻等待，必須被拒絕，而防禦性清理仍會等待。工具位於 research source set，不包含在玩家 JAR 中；新增此探測不會改變正式渲染演算法或生命週期實作。

<a id="native-evidence"></a>
## 原生環境證據

Linux x86-64、Java 25.0.3+9、RTX 5060 Ti／NVIDIA 595.84，使用既有隔離 Vulkan 研究裝置設定。未涉及 Minecraft 實例、surface 或著色器 dispatch；裝置功能不等同 Minecraft 的裝置。

| 著色器／應用程式快取 | 關閉方式 | 原生建立 | 門檻至 worker join | 結果 |
| --- | --- | ---: | ---: | --- |
| bootstrap／空 | 一般 | 24.235 ms | 25.456 ms | 通過 |
| bootstrap／空 | 中斷 | 15.354 ms | 16.750 ms | 通過，已恢復中斷 |
| reflection／匯入 seed | 一般 | 25.752 ms | 27.180 ms | 通過 |
| reflection／匯入 seed | 中斷 | 34.184 ms | 36.100 ms | 通過，已恢復中斷 |

四次執行都記錄到關閉時有一個未完成租約、拒絕新工作、觀察到等待、門檻返回前工作已完成、清理前 worker 已終止、`VK_SUCCESS`、裝置銷毀與退出碼 0。Reflection 回饋顯示應用程式快取命中；bootstrap 回饋顯示未命中。應用程式快取為空不代表驅動快取為冷快取。這些時間均為單次觀察，不是效能比較或 FPS 量測。

報告位於已忽略的 `build/reports/compile-research/`，包括 `lp1-bootstrap-{wait,interrupt}-20261003/` 與 `lp1-reflection-{wait,interrupt}-20261003/`。各目錄包含來源資訊、started、native 結果、程序日誌和執行器結果。來源資訊包含實際編譯的正式生命週期類別、client／research 位元碼及匯出／著色器識別。既有快取 seed 僅讀取，不會修改。

Java 25／Gradle 9.6.1 的 `--offline build verifyWorkerShutdownResearch --no-daemon` 通過。Gradle 重用未變更的 152 項測試結果（`test UP-TO-DATE`）；著色器及 mixin 驗證器成功執行。加強探測的過早返回檢查並新增負向對照後，四次原生執行前已重新建置並通過隔離驗證任務。開發 JAR 的 SHA-512 未變，且不含研究類別。

<a id="reproduction"></a>
## 重現方式

使用 Java 25 與儲存庫記載的 Gradle 9.6.1 安裝版本（儲存庫當時尚未提供 wrapper）。先準備新的匯出：

```sh
gradle --offline exportCompileResearch verifyWorkerShutdownResearch -PresearchOutput=build/reports/compile-research/lp1-export --no-daemon
python3 scripts/run-compile-research.py --export build/reports/compile-research/lp1-export --shader bootstrap --output build/reports/compile-research/lp1-bootstrap-wait --device 'RTX 5060 Ti' --seconds 120 --shutdown-probe wait
python3 scripts/run-compile-research.py --export build/reports/compile-research/lp1-export --shader bootstrap --output build/reports/compile-research/lp1-bootstrap-interrupt --device 'RTX 5060 Ti' --seconds 120 --shutdown-probe interrupt
```

設定 `JAVA_HOME` 或向執行器傳入 `--java`。選擇測試機上實際且唯一的 GPU 名稱；執行器絕不能默默選用軟體 Vulkan。每個輸出目錄都必須是新目錄。反射檢查使用 `--shader reflection --cache-mode import --cache <matching-research-seed-directory>`。seed 缺失或不相容不表示可以移植遊戲快取；省略 `--shutdown-probe` 則保留原本同步編譯實驗。

<a id="remaining-gates"></a>
## 尚餘驗收門檻

此探測刻意在關閉開始後使用先前保留的 worker 租約啟動 native 建立。它未測試完整 Minecraft `VulkanDevice.close()` mixin、已準備管線的發布、descriptor 退役、執行中的 GPU dispatch，或遊戲退出時長時間運作的完整著色器編譯。既有 LP-1 要求仍包括：完整光照就緒、冷編譯時退出遊戲、仍有工作執行中的暖退出、視窗縮放、反射開關與退出／重入世界，之後還須驗證 Apple Silicon／MoltenVK。此處不宣稱新增 Mac、專用伺服器、畫面、FPS 或遊戲光照驗收。
