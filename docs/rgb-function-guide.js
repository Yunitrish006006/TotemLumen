'use strict';
// 一個步驟可含多個函式；供流程卡片與互動預覽共用。
window.RGB_FUNCTION_GUIDE = [
 [],
 [
  {name:'ServerGameplayLightingManager.tick(server)',where:'TotemLumen.onInitialize() 把它註冊給 Fabric 的 END_SERVER_TICK；每個伺服器 tick 由事件呼叫。',why:'依全伺服器的工作量與時間預算安排各維度光場工作；不負責畫面。',caller:'../src/main/java/dev/totem/lumen/TotemLumen.java',definition:'../src/main/java/dev/totem/lumen/gameplay/light/ServerGameplayLightingManager.java'},
  {name:'ServerGameplayLightEngine.tick(workBudget, timeBudgetNanos)',where:'在 ServerGameplayLightingManager.tick() 中對有工作待處理的維度引擎呼叫。',why:'在預算內推進區塊掃描和光場重建；回傳已消耗的工作量，供管理器扣除剩餘預算。',caller:'../src/main/java/dev/totem/lumen/gameplay/light/ServerGameplayLightingManager.java',definition:'../src/main/java/dev/totem/lumen/gameplay/light/ServerGameplayLightEngine.java'},
  {name:'ServerGameplayLightEngine.drainChangedSections()',where:'管理器在 engine.tick(...) 之後呼叫。',why:'取出待同步的變更區段並回傳 List<SectionSnapshot>；清單非空時才交給 broadcastStableSections(...)。暖快取可能先提供暫用區段，之後仍會校正。',caller:'../src/main/java/dev/totem/lumen/gameplay/light/ServerGameplayLightingManager.java',definition:'../src/main/java/dev/totem/lumen/gameplay/light/ServerGameplayLightEngine.java'}
 ],
 [
  {name:'broadcastStableSections(engine, sections)',where:'ServerGameplayLightingManager.tick() 在取出的區段清單非空時呼叫。',why:'依封包容量分批，為同維度玩家準備區段更新；初次連線的全量同步另走 sendFullSync(...)。',caller:'../src/main/java/dev/totem/lumen/gameplay/light/ServerGameplayLightingManager.java',definition:'../src/main/java/dev/totem/lumen/gameplay/light/ServerGameplayLightingManager.java'},
  {name:'payload(level, revision, sections, fullSync)',where:'broadcastStableSections(...) 產生每一批封包時呼叫。',why:'建立包含維度、revision、區段資料與 fullSync 的 GameplayLightSectionsPayload，再由 send 使用。',caller:'../src/main/java/dev/totem/lumen/gameplay/light/ServerGameplayLightingManager.java',definition:'../src/main/java/dev/totem/lumen/gameplay/light/ServerGameplayLightingManager.java'},
  {name:'ServerPlayNetworking.canSend(...) / send(...)',where:'broadcastStableSections(...) 的玩家迴圈中；這是 Fabric API。',why:'先確認玩家支援該封包，再把 payload 傳出去；它不會同步直接呼叫客戶端。',caller:'../src/main/java/dev/totem/lumen/gameplay/light/ServerGameplayLightingManager.java'}
 ],
 [
  {name:'ClientLightingNetworking.register()',where:'TotemLumenClient.onInitializeClient() 在客戶端啟動時呼叫一次。',why:'註冊包含 GameplayLightSectionsPayload 在內的接收回呼；此時尚未處理之後才收到的封包。',caller:'../src/client/java/dev/totem/lumen/TotemLumenClient.java',definition:'../src/client/java/dev/totem/lumen/network/ClientLightingNetworking.java'},
  {name:'區段封包接收回呼',where:'在 ClientLightingNetworking.register() 內註冊；實際收到封包時由 Fabric 呼叫。',why:'將收到的 payload 傳給 ClientGameplayLightField.apply(payload)。',caller:'../src/client/java/dev/totem/lumen/network/ClientLightingNetworking.java',definition:'../src/client/java/dev/totem/lumen/integration/ClientGameplayLightField.java'}
 ],
 [
  {name:'ClientGameplayLightField.apply(payload)',where:'GameplayLightSectionsPayload 的接收回呼在收到封包後呼叫。',why:'比對維度與 revision，處理全量同步及各區段的新舊值；對每個被替換的區段呼叫 markSectionReplacement(...)。',caller:'../src/client/java/dev/totem/lumen/network/ClientLightingNetworking.java',definition:'../src/client/java/dev/totem/lumen/integration/ClientGameplayLightField.java'},
  {name:'markSectionReplacement(key, before, after)',where:'ClientGameplayLightField.apply(...) 處理區段時呼叫；同一類別的其他區段替換也會用到。',why:'將本區段加入 dirtySections，並依邊界差異標記相鄰區段；供之後的 tick 排程重建。',caller:'../src/client/java/dev/totem/lumen/integration/ClientGameplayLightField.java',definition:'../src/client/java/dev/totem/lumen/integration/ClientGameplayLightField.java'},
  {name:'boundaryChanged(before, after, dx, dy, dz)',where:'markSectionReplacement(...) 檢查可能受影響的相鄰方向時呼叫。',why:'比較指定邊界格子的舊／新光值，回傳是否有變動，決定是否將鄰區加入 dirty。',caller:'../src/client/java/dev/totem/lumen/integration/ClientGameplayLightField.java',definition:'../src/client/java/dev/totem/lumen/integration/ClientGameplayLightField.java'}
 ],
 [
  {name:'ClientGameplayLightField.apply(payload)',where:'接收區段封包時，由 ClientLightingNetworking 的回呼呼叫。',why:'在標記變更後，將非空區段複製到 SECTIONS、移除全零區段與相應預測，並更新 revision。回傳 void；結果留在共享狀態供後續讀取。',caller:'../src/client/java/dev/totem/lumen/network/ClientLightingNetworking.java',definition:'../src/client/java/dev/totem/lumen/integration/ClientGameplayLightField.java'}
 ],
 [
  {name:'ClientGameplayLightField.drainDirtySectionsNear(dimension, cameraPos, limit)',where:'TotemLumenClient 的 END_CLIENT_TICK 回呼中，有相機時呼叫；沒有相機時改呼叫 drainDirtySections(...)。',why:'優先取出附近待更新區段，回傳 List<SectionCoordinate>；每次最多取本例的 32 個，其餘等待後續 tick。',caller:'../src/client/java/dev/totem/lumen/TotemLumenClient.java',definition:'../src/client/java/dev/totem/lumen/integration/ClientGameplayLightField.java'}
 ],
 [
  {name:'NetherRgbSectionRefresh.refresh(client, section)',where:'TotemLumenClient 的 END_CLIENT_TICK 對取出的每筆區段呼叫。',why:'通知 Minecraft 重新處理區段；Nether 特定未編譯區段可先延後，其他情況呼叫 setSectionRangeDirty(...)。',caller:'../src/client/java/dev/totem/lumen/TotemLumenClient.java',definition:'../src/client/java/dev/totem/lumen/integration/NetherRgbSectionRefresh.java'},
  {name:'ClientLevel.setSectionRangeDirty(...)',where:'NetherRgbSectionRefresh.refresh(...) 的一般分支呼叫；這是 Minecraft 函式。',why:'標記區段需要更新，由 Minecraft 後續安排；不是立即把光照畫到畫面。',caller:'../src/client/java/dev/totem/lumen/integration/NetherRgbSectionRefresh.java'}
 ],
 [
  {name:'AltModelBlockRendererImpl.transform(quad)',where:'Fabric Indigo 在建立支援的方塊面時執行；此函式屬於 Fabric Indigo。',why:'處理可變的地形 quad；本專案在其 translate 之前插入 RGB 光照接點。',caller:'../src/client/java/dev/totem/lumen/mixin/VanillaRgbIndigoLightingMixin.java'},
  {name:'VanillaRgbIndigoLightingMixin.totemLumen$applyRgb(quad, cir)',where:'Mixin 注入 Indigo transform() 中、quad.translate(...) 之前。',why:'取得 level、blockState、pos 與 face，將同一個 quad 傳給 VanillaRgbLighting.applySurfaceTint(...)。',caller:'../src/client/java/dev/totem/lumen/mixin/VanillaRgbIndigoLightingMixin.java',definition:'../src/client/java/dev/totem/lumen/mixin/VanillaRgbIndigoLightingMixin.java'}
 ],
 [
  {name:'VanillaRgbLighting.applySurfaceTint(quad, world, state, pos, faceDirection)',where:'本例由 VanillaRgbIndigoLightingMixin.totemLumen$applyRgb(...) 呼叫；原版模型使用其他接點。',why:'只在 RGB profile 處理：取得光場查詢器，計算地形面的光照，最後直接修改傳入的 quad。平滑路徑會呼叫 sampleRgbAt(...)。',caller:'../src/client/java/dev/totem/lumen/mixin/VanillaRgbIndigoLightingMixin.java',definition:'../src/client/java/dev/totem/lumen/profile/rgb/VanillaRgbLighting.java'},
  {name:'ClientGameplayLightField.localSampler()',where:'applySurfaceTint(...) 取得光場查詢器時呼叫。',why:'取得用來查詢目前維度的 LocalLookup，之後交給頂點光照取樣使用。',caller:'../src/client/java/dev/totem/lumen/profile/rgb/VanillaRgbLighting.java',definition:'../src/client/java/dev/totem/lumen/integration/ClientGameplayLightField.java'}
 ],
 [
  {name:'VanillaRgbLighting.sampleRgbAt(..., light, out)',where:'applySurfaceTint(...) 的平滑頂點取樣路徑呼叫；modelTint(...) 也會使用。',why:'讀取頂點附近光場並計算 RGB，將結果寫入傳入的 float[3]；函式本身回傳 void。不同設定及工作區試驗版本的取樣分支可能不同。',caller:'../src/client/java/dev/totem/lumen/profile/rgb/VanillaRgbLighting.java',definition:'../src/client/java/dev/totem/lumen/profile/rgb/VanillaRgbLighting.java'},
  {name:'LocalLookup.packedAtCurrentDimension(x, y, z)',where:'sampleRgbAt(...) 取樣各格光值時呼叫；其他客戶端光照取樣也可呼叫。',why:'依目前維度與座標讀取放置光和手持光，必要時混合；回傳 int 形式的打包 RGBA 光值。',caller:'../src/client/java/dev/totem/lumen/profile/rgb/VanillaRgbLighting.java',definition:'../src/client/java/dev/totem/lumen/integration/ClientGameplayLightField.java'},
  {name:'PackedRgbLight.componentMax(left, right)',where:'LocalLookup.packedAtCurrentDimension(...) 讀到同格手持光時呼叫；遊戲光場其他混光位置也會使用。',why:'按色頻比較色彩比例乘強度，將兩筆光合成打包值，再交回光場讀取端。',caller:'../src/client/java/dev/totem/lumen/integration/ClientGameplayLightField.java',definition:'../src/main/java/dev/totem/lumen/gameplay/light/PackedRgbLight.java'}
 ],
 [
  {name:'RgbSurfaceLightMath.torchGreen(red, green, blue)',where:'applySurfaceTint(...) 取得頂點方塊光後呼叫。',why:'依現有規則微調受火把色彩支持的綠光，回傳浮點色頻供後續照明計算。',caller:'../src/client/java/dev/totem/lumen/profile/rgb/VanillaRgbLighting.java',definition:'../src/client/java/dev/totem/lumen/profile/rgb/RgbSurfaceLightMath.java'},
  {name:'RgbSkyLightMath.vertexSkyLevel(lightmap, fallbackSky, emissive)',where:'applySurfaceTint(...) 處理每個頂點的天空光時呼叫。',why:'根據頂點 lightmap 與發光面 fallback 求出天空光等級，再交給每個色頻的照明計算。',caller:'../src/client/java/dev/totem/lumen/profile/rgb/VanillaRgbLighting.java',definition:'../src/client/java/dev/totem/lumen/profile/rgb/RgbSkyLightMath.java'},
  {name:'SkyPalette.illumination(channel, level, block, gain) / litChannel(source, illumination)',where:'applySurfaceTint(...) 對頂點的 R、G、B 分別計算時呼叫。',why:'結合該色頻的天空與方塊光得到照明倍率，再套用至原頂點色；計算結果交給 ARGB.color(...)。',caller:'../src/client/java/dev/totem/lumen/profile/rgb/VanillaRgbLighting.java',definition:'../src/client/java/dev/totem/lumen/profile/rgb/VanillaRgbLighting.java'},
  {name:'ARGB.color(alpha, red, green, blue)',where:'applySurfaceTint(...) 已算出頂點各色頻後呼叫；這是 Minecraft 提供的工具方法。',why:'將保留的 alpha 與算出的紅、綠、藍色頻組成頂點顏色整數，供下一步寫入 quad.color(...)。',caller:'../src/client/java/dev/totem/lumen/profile/rgb/VanillaRgbLighting.java'},
  {name:'quad.color(vertex, color) / quad.lightmap(vertex, FULL_BRIGHT)',where:'applySurfaceTint(...) 在每個頂點計算完後呼叫；這些是 Fabric MutableQuadView 方法。',why:'直接修改傳入的 quad 顏色與 lightmap；Indigo 之後繼續處理同一個 quad。',caller:'../src/client/java/dev/totem/lumen/profile/rgb/VanillaRgbLighting.java'}
 ],
 [
  {name:'Indigo transform() / Minecraft 區段網格建立',where:'VanillaRgbIndigoLightingMixin.totemLumen$applyRgb(...) 返回後，由 Fabric Indigo／Minecraft 繼續執行。',why:'使用修改後的 quad 繼續建立區段網格，保存位置、頂點色和 UV；之後的世界 draw 才使用網格。',caller:'../src/client/java/dev/totem/lumen/mixin/VanillaRgbIndigoLightingMixin.java'}
 ],
 [
  {name:'Minecraft core/terrain.vsh 的 main()',where:'Minecraft 原生地形管線繪製網格時由 GPU 執行；shader 位於 Minecraft 26.3 JAR 的 assets/minecraft/shaders/core/terrain.vsh。',why:'一般非 OIT 路徑把頂點 Color 與 lightmap 樣本相乘形成 vertexColor，並輸出位置與紋理座標給後續片段階段。這不是本專案的 Java 函式。'},
  {name:'sample_lightmap(Sampler2, UV2)',where:'Minecraft terrain.vsh 的 main() 在一般非 OIT 路徑呼叫；定義位於遊戲 JAR 的 assets/minecraft/shaders/include/sample_lightmap.glsl。',why:'根據頂點 UV2 讀取原版光照貼圖，回傳的顏色會與頂點 Color 相乘。'}
 ],
 [
  {name:'Minecraft core/terrain.fsh 的 main()',where:'Minecraft 原生地形管線在頂點處理後執行；shader 位於 Minecraft 26.3 JAR 的 assets/minecraft/shaders/core/terrain.fsh。',why:'一般非 OIT 路徑將地形紋理乘插值後的 vertexColor，套用可見性與霧並輸出 fragColor；實際由原生 render pass 寫入世界目標。'}
 ],
 [
  {name:'Minecraft 世界與介面呈現',where:'Minecraft 完成世界 render pass 後的呈現流程；手部、HUD 與 GUI 有後續階段。',why:'將世界目標及介面呈現給玩家。RGB 光照的 applySurfaceTint(...) 不會直接寫螢幕，LumiaTerrainMixin 也不是本例的 shader 實作。'}
 ]
];
