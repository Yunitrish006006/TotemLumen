# Totem Lumen 0.1.0-alpha.61

Minecraft 26.3 · Fabric · Java 25

<a id="player-facing-changes"></a>
## 面向玩家的變更

- Minecraft RGB 中，放置光源的光現在會在方塊變更後迅速擴散到附近表面。移除光源會清除其周圍光照。
- 伺服器管理的遊戲 RGB 狀態可隨世界存檔保存；重新進入時會先提供暖啟動光場，同時依現有世界核對已載入區塊。
- Minecraft RGB 避免在晴朗正午將火把照亮的區域照得比露天更亮。夜間及陰影中的火把光仍可見。
- Smooth Lighting 選項現在也會平滑地形頂點之間的天空光照，如同既有的放置 RGB 光照。
- 客戶端限制玩家附近的背景 RGB 預測，並記錄佇列與計時診斷，供日後效能工作使用。

<a id="tested-scope"></a>
## 測試範圍

- Java 25 的 `gradle check` 包含單元測試、RGB 驗證器、mixin 描述符檢查與打包著色器編譯。
- Minecraft 26.3 的 Apple M4／MoltenVK 開發客戶端已在啟用 Minecraft RGB 與 Indigo 頂點取樣的情況下載入測試世界副本。
- 玩家回報火把放置／移除、反覆進入世界、靠近邊界、天空光與火把對照場景，以及主觀反應與效能的視覺結果正常。玩家也確認修正後平滑天空光的硬邊已消失。
- 獨立的本機專用伺服器與存檔光場探測，確認了一個光源移除／加入及附近傳播案例；見[執行時證據](https://github.com/Yunitrish006006/TotemLumen/blob/main/docs/validation/GAMEPLAY_RGB_RUNTIME_2026-09-28.md)。
- 9 月 29 日的數值後續驗證通過反覆收斂後存檔與重啟、兩種冷區塊載入順序、x／z／y 邊界、實際規則重載、離線移除光源，以及專用伺服器／客戶端 RGB 光場一致性檢查；見[數值驗收](../validation/GAMEPLAY_RGB_ACCEPTANCE_2026-09-29.md)。

<a id="alpha-limitations"></a>
## Alpha 版本限制

- 數值測試矩陣只測量選定的方塊座標與區段，不能證明繪製像素一致，也未涵蓋每種世界形狀與材質。
- 匹配條件下的幀時間與反應延遲量測、大型世界收斂、廣泛材質覆蓋和完整 Totem Vulkan 配置仍需驗證。本版本是 Minecraft 26.3 的 Alpha 版本。

需要 Fabric Loader 0.19.5 或更新版本，以及對應 Minecraft 26.3 的 Fabric API。客戶端渲染器使用 Minecraft 的 Vulkan 圖形後端；專用伺服器不需要 Vulkan。
