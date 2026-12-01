package dev.totem.lumen.vulkan;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;

import java.util.concurrent.ConcurrentLinkedQueue;

/** Hands background retirements to Minecraft's render-thread-owned Vulkan destruction queue. */
public final class VulkanDeferredDestruction {
    private static final ConcurrentLinkedQueue<Runnable> PENDING = new ConcurrentLinkedQueue<>();

    private VulkanDeferredDestruction() {}

    static void retire(VulkanDevice device, Runnable destroy) {
        // 背景編譯器只交出待釋放的資源，由渲染執行緒排入 Minecraft 的銷毀佇列，讓仍被 GPU 使用的物件活到安全時點。
        Runnable enqueue = () -> device.createCommandEncoder().queueForDestroy(destroy::run);
        if (RenderSystem.isOnRenderThread()) {
            enqueue.run();
        } else {
            PENDING.add(enqueue);
        }
    }

    /** Call every client tick, including menus/other profiles, and before renderer shutdown. */
    public static void drain() {
        RenderSystem.assertOnRenderThread();
        Runnable enqueue;
        while ((enqueue = PENDING.poll()) != null) enqueue.run();
    }
}
