# 文件分類

依照要找的內容選擇資料夾：

想先看整體資料流，可以開啟[互動式系統架構拓樸圖](architecture-topology.html)；查看各模式的函式與 shader，請開啟 [profile 渲染流程圖](profile-render-flows.html)。RGB 流程上方另有[互動示意預覽](rgb-render-preview.html)，可以比較照明、天空光與紋理的組合。伺服器如何處理光源，請看[火把與靈魂火把照明流程](server-torch-light-flow.html)。這些頁面不需要網路或額外套件。

使用 SSH 時，可在儲存庫根目錄執行 `python3 -m http.server 18765 --bind 127.0.0.1`，再透過 VS Code 的「連接埠」頁面轉送 `18765`，於本機瀏覽器開啟 `http://localhost:18765/docs/architecture-topology.html`。也可以在 SSH 指令加入 `-L 18765:127.0.0.1:18765` 後開啟同一網址。使用完畢後在伺服器終端機按 `Ctrl+C` 停止服務。

| 位置 | 內容 |
| --- | --- |
| [plans/](plans) | 開發計畫與重寫清單，分成[進行中](plans/in-progress/)和[已完成](plans/completed/)；完成的功能彙整在[功能總表](plans/FEATURE_CATALOG.md)。 |
| [releases/](releases) | 各版本的更新日誌、已完成項目與已知限制。 |
| [technical/](technical) | 功能架構、渲染技術、設定格式與伺服器照明說明。 |
| [validation/](validation) | 測試結果、效能量測、探測紀錄與階段交接。 |
| [research/](research) | 技術研究、實驗與參考方案比較。 |
| [publishing/](publishing) | Modrinth 專案介紹、發布紀錄與發布資訊。 |

全專案的[架構文件](ARCHITECTURE.md)與[總路線圖](ROADMAP.md)保留在 `docs` 根目錄，作為穩定入口。

人工重寫可以直接從[總綱](plans/in-progress/MANUAL_REWRITE.md)、[遊戲與伺服器清單](plans/in-progress/REWRITE_GAMEPLAY.md)或[客戶端清單](plans/in-progress/REWRITE_CLIENT.md)開始。
