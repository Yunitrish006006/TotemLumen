# Totem Lumen

Totem Lumen 為 Minecraft 26.3 加入可設定的 RGB 遊戲光照與實驗性的 Vulkan 渲染器。

## 功能

- Minecraft RGB 模式會在附近地形顯示已放置光源的彩色光照，包含平滑天空光。
- 伺服器負責遊戲規則使用的 RGB 狀態，並在世界存檔中保存光源提示資料。
- 選用的 Totem Lumen 模式透過 Minecraft 的 Vulkan 後端探索體素光線追蹤光照、陰影、全域光照（GI）與反射。

## 需求

- Minecraft Java 版 26.3
- Fabric Loader 0.19.5 或更新版本
- Minecraft 26.3 對應的 Fabric API
- Java 25

若要使用由伺服器決定的 RGB 遊戲規則，請在伺服器安裝相同版本的模組。客戶端 Vulkan 渲染器需要 Minecraft 的 Vulkan 圖形後端；專用伺服器不需要 Vulkan。

目前為 Alpha 版本。已測試的行為與剩餘限制請見 [Alpha 61 版本更新日誌](https://github.com/Yunitrish006006/TotemLumen/blob/main/docs/releases/RELEASE_ALPHA61.md)。原始碼與問題回報位於 [GitHub](https://github.com/Yunitrish006006/TotemLumen)。

部分程式碼與文件由 AI 協助製作，並經人工審查。
