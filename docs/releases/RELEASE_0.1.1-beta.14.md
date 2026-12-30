# Totem Lumen 0.1.1-beta.14

Minecraft 26.4 · Fabric Loader 0.20.1+ · Fabric API · Java 25+

這份說明涵蓋 [Minecraft 26.4 移植版](https://github.com/Yunitrish006006/TotemLumen/commit/a6f2a6518d7ce3625bbeb7964a747780ad5e906a)。移植前的 Minecraft 26.3 版也使用 beta.14 版號。請依遊戲版本選用 JAR，用戶端渲染需要 Vulkan。

## 沿用的 beta.14 功能與 26.3 測試結果

- Lumia 現在會在平坦水面的實際繪製高度重用日光和天空光樣本；斜坡水面與不確定的岸邊樣本仍各自計算表面光照。在 RTX 5060 Ti、1080p 的封閉水池測試中，關閉反射與玻璃折射後，地形 GPU 時間從 beta.14 RC7 的 51.1 毫秒降至 21.6 毫秒。
- Lumia 影像設定現在分別提供玻璃折射、玻璃反射、水面光照和水面反射開關。關閉水面光照會保留原版光照貼圖、水紋理與生態域色調；水面反射可獨立保持啟用。
- Lumia 會在攝影機移動時重用未變更的日光樣本、略過玻璃不必要的背景複製，並加速高細節、帶姿態實體模型的射線測試。
