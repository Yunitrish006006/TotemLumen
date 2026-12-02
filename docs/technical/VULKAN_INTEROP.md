<a id="vulkan-interop-boundary"></a>
# Vulkan 互通邊界

<a id="decision"></a>
## 決策

Totem Lumen **不會**建立自己的 Vulkan instance、選擇實體裝置、建立邏輯裝置、交換鏈或呈現迴圈。

這些物件由 Minecraft 26.2 擁有。Totem Lumen 透過 `GpuDevice.backend` 上一個隔離的 Mixin accessor，借用既有的 `com.mojang.blaze3d.vulkan.VulkanDevice`。

此規則同時適用於 Windows/Linux 的原生 Vulkan，以及 macOS/Apple Silicon 上 Minecraft 經由 MoltenVK 轉譯到 Metal 的路徑。

<a id="why-a-narrow-native-seam-is-required"></a>
## 為何需要範圍狹窄的原生介面

Minecraft 26.2 公開的通用 Blaze3D 介面沒有暴露 compute pipeline 或 compute dispatch API。因此 Totem Lumen 會記錄原生 Vulkan compute 命令，但只要可行，仍將 queue 提交交由 Minecraft 處理。

<a id="preferred-command-submission-strategy"></a>
## 優先採用的命令提交策略

1. 查詢實際 Vulkan queue family 的屬性。
2. 若 Minecraft 的 graphics queue 支援 compute，為相同的 graphics queue family 建立一個由 Totem Lumen 擁有的 command pool。
3. 將 copy、compute 與 barrier 命令記錄到 Totem Lumen 的 command buffer。
4. 結束 command buffer，透過 `VulkanCommandEncoder.execute(...)` 插入 Minecraft 當前的 Vulkan 提交。
5. 註冊 Minecraft GPU fence callback，只在完成後回收 command buffer。
6. 絕不每幀呼叫 `vkQueueWaitIdle`。

獨立 compute queue executor 只用於 graphics queue 無法執行 compute dispatch 的裝置。它需要明確同步，因此刻意不作為預設路徑。

這個做法不依賴 Minecraft 私有的暫時性 command buffer 配置方法，同時保留 Minecraft 的提交時序和 MoltenVK/Metal 的影格生命週期。

<a id="ownership-rules"></a>
## 所有權規則

Minecraft 擁有：
- `VkInstance`
- `VkPhysicalDevice` 的選擇
- `VkDevice`
- Minecraft 的 VMA allocator
- graphics／compute／transfer queues
- VulkanCommandEncoder 的提交時序
- swapchain／surface／presentation
- backend 關閉順序

Totem Lumen 擁有：
- 它建立的每筆 VMA buffer 配置
- 其 graphics family compute command pool
- P4 新增的 descriptor／pipeline 資源

Totem Lumen 絕不可：
- 呼叫 `VulkanDevice.close()`
- 銷毀 Minecraft 的 VMA allocator
- 銷毀 Minecraft 的 queue／surface／swapchain
- 將 `vkQueueWaitIdle` 當成每幀同步策略
- 為渲染器建立第二個 Vulkan／MoltenVK device

`VulkanResourceScope` 只擁有 Totem Lumen 建立的資源，並以建立順序的反向順序銷毀它們。

<a id="baseline-memory-plan"></a>
## 基準記憶體規劃

裝置場景 buffer 使用 `VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT` 和 VMA `AUTO_PREFER_DEVICE`。上傳 buffer 使用 `VK_BUFFER_USAGE_TRANSFER_SRC_BIT`、VMA `AUTO`、持續映射和循序寫入的主機存取方式。

在獨立 GPU 上通常表現為裝置記憶體加 staging 記憶體。在 Apple Silicon 等統一記憶體硬體上，VMA 可以選擇合適的共享記憶體類型，而 Totem Lumen 維持完全相同的 Vulkan API 路徑。

<a id="apple-silicon"></a>
## Apple Silicon

不允許另建 Apple 專用的渲染器分支。相同的 Vulkan 呼叫會用於 Minecraft 建立的 `VulkanDevice`。在 macOS 上，Minecraft 提供 MoltenVK/Metal 轉譯層。功能決策依裝置能力決定；平台／驅動程式字串偵測只供診斷使用。

<a id="abi-baseline"></a>
## ABI 基準

一個 CPU section 為 16x16x16 個 voxel，最初上傳為 4096 個小端序的無號 32 位元材質 ID（每個非空 section 為 16 KiB）。這刻意採用簡單形式，以確保 P3/P4 正確性。只有 profiling 顯示記憶體或頻寬確有需要時，才能引入壓縮／palette 編碼。

基準材質記錄為 32 bytes，適合 std430。來源 registry identifier 不會進入 GPU buffer。
