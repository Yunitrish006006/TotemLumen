# Modrinth Alpha 61 發布狀態

截至 2026-09-29（Asia/Taipei），GitHub `main` 包含 Totem Lumen `0.1.0-alpha.61`。`Publish Modrinth` 工作流程 [36462458198](https://github.com/Yunitrish006006/TotemLumen/actions/runs/36462458198) 已建置、上傳並讀回發布 JAR。[發布標記](modrinth-published-0.1.0-alpha.61.json)記錄專案 `DcB192se`、版本 `HjG7ke4R`、Minecraft `26.3`、Fabric 與主要 JAR 的 SHA-512。

最初的 API 讀回結果顯示專案為 **draft（草稿）**，版本為**列在該草稿內**。2026-09-29 15:18（Asia/Taipei），專案管理頁確認狀態為 **Under review（審核中）**，並顯示「Your project has been submitted for review!」。16:13 的圖示同步讀回結果顯示專案狀態為 **processing（處理中）**；匿名 `GET /v2/project/DcB192se` 仍回傳 404。這還不能確認匿名使用者可以公開下載。

2026-09-29 已儲存 Modrinth 的 **Contains AI-generated content（包含 AI 產生內容）**揭露：勾選 Code 與 Text，未勾選 Assets，並附上簡短說明。專案頁與版本日誌曾受 AI 協助，因此僅在描述中加一句話不足以符合揭露要求。送審前，版本更新日誌中的執行時證據連結已在 GitHub 與 Modrinth 兩處修正。使用者確認新的 16×16 圖示不是 AI 作品。[圖示同步工作流程 36541345637](https://github.com/Yunitrish006006/TotemLumen/actions/runs/36541345637) 於 2026-09-29 上傳並讀回 [Modrinth 圖示](https://cdn.modrinth.com/data/DcB192se/24f16007126b3cc22d71c53c9d4edb1bd69a9808.png)；下載圖片與儲存庫 PNG 的 SHA-256 `372064c1da6eaf7343e305156cf47cee26ee715333ca3a957ea41f45053e6530` 一致。是否公開取決於 Modrinth 依其[內容規則](https://modrinth.com/legal/rules)及[內容揭露指引](https://support.modrinth.com/en/articles/16567675-content-disclosures/)進行的審核。

審核結束後，應確認匿名使用者能否存取專案與版本，並更新本文的公開狀態。在此之前，應回報為「已送審」，不可稱為「已公開發布」。
