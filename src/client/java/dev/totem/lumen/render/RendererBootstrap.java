package dev.totem.lumen.render;

import com.mojang.blaze3d.pipeline.PipelineCache;
import dev.totem.lumen.TotemLumenClient;
import dev.totem.lumen.integration.CachedPipelinePreparation;
import dev.totem.lumen.profile.totem.HybridTerrainRenderer;
import dev.totem.lumen.platform.PlatformProfile;
import dev.totem.lumen.render.ProfilePreparation.Status;
import dev.totem.lumen.vulkan.MinecraftVulkanBridge;
import dev.totem.lumen.vulkan.P12FullBasePipeline;
import dev.totem.lumen.vulkan.P16MultipassReflection;
import dev.totem.lumen.vulkan.VulkanBackendInfo;
import dev.totem.lumen.vulkan.VulkanCapabilities;
import dev.totem.lumen.vulkan.VulkanCapabilityProbe;
import dev.totem.lumen.vulkan.VulkanComputeProgram;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.RenderPassLayouts;

import java.util.List;

public final class RendererBootstrap {
    private static final CachedPipelinePreparation presentation = new CachedPipelinePreparation("Totem Lumen presentation");
    private static volatile RendererState state = RendererState.NEW;
    private static PlatformProfile platformProfile;
    private static VulkanBackendInfo vulkanBackendInfo;
    private static VulkanCapabilities vulkanCapabilities;
    private static boolean loggedInteropWait;

    private RendererBootstrap() {
    }

    public static void initialize() {
        if (state != RendererState.NEW) {
            return;
        }

        if (!RendererSettings.betaRendering()) return;

        VulkanComputeProgram.prewarmMainGiShader();
        platformProfile = PlatformProfile.detect();
        TotemLumenClient.LOGGER.info("Platform: {}", platformProfile.displayName());

        if (platformProfile.appleSilicon()) {
            TotemLumenClient.LOGGER.info(
                    "Apple Silicon detected; Totem Lumen will use Minecraft's Vulkan backend through the MoltenVK/Metal path"
            );
        }

        state = RendererState.WAITING_FOR_DEVICE;
        TotemLumenClient.LOGGER.info("Renderer state: WAITING_FOR_DEVICE");
    }

    public static void replacePresentationCache(PipelineCache next) {
        presentation.replaceCache(next);
    }

    public static void tick() {
        boolean enabled = RendererSettings.betaRendering();
        try {
            presentation.tick(enabled && state == RendererState.READY_FOR_SCENE_EXTRACTION,
                    ignored -> List.of(new PipelineCache.Key(HybridTerrainPolicy.ENABLED
                            ? HybridTerrainRenderer.presentationPipeline() : RenderPipelines.TRACY_BLIT,
                            RenderPassLayouts.COLOR_ONLY.subpass(0))));
            if (enabled) advanceBootstrap();
        } catch (RuntimeException | LinkageError failure) {
            state = RendererState.PIPELINE_FAILED;
            TotemLumenClient.LOGGER.error("Vulkan renderer preparation failed", failure);
        }
    }

    private static void advanceBootstrap() {
        if (state == RendererState.NEW) {
            initialize();
        }
        switch (state) {
            case WAITING_FOR_DEVICE -> detectGraphicsBackend();
            case WAITING_FOR_VULKAN_INTEROP -> tryInitializeVulkanInterop();
            case WAITING_FOR_PIPELINE -> pollPipelinePrewarm();
            case READY_FOR_SCENE_EXTRACTION -> advanceFullPipelinePrewarm();
            default -> {
            }
        }
    }

    private static void detectGraphicsBackend() {
        BackendStatus status = BackendProbe.detect();
        if (!status.deviceAvailable()) {
            return;
        }

        TotemLumenClient.LOGGER.info(
                "Graphics backend: {} | GPU: {} | Vendor: {} | Driver: {}",
                status.backendName(),
                status.deviceName(),
                status.vendorName(),
                status.driverInfo()
        );

        if (!status.vulkan()) {
            state = RendererState.DISABLED_NON_VULKAN;
            TotemLumenClient.LOGGER.error(
                    "Renderer state: DISABLED_NON_VULKAN. Totem Lumen requires Minecraft's Vulkan backend. Current backend: {}. No OpenGL fallback will be provided.",
                    status.backendName()
            );
            return;
        }

        state = RendererState.WAITING_FOR_VULKAN_INTEROP;
        TotemLumenClient.LOGGER.info("Renderer state: WAITING_FOR_VULKAN_INTEROP");
        tryInitializeVulkanInterop();
    }

    private static void tryInitializeVulkanInterop() {
        var vulkanDevice = MinecraftVulkanBridge.currentDevice();
        vulkanBackendInfo = MinecraftVulkanBridge.inspect();
        if (vulkanDevice == null || vulkanBackendInfo == null) {
            if (!loggedInteropWait) {
                loggedInteropWait = true;
                TotemLumenClient.LOGGER.warn(
                        "Minecraft reports Vulkan, but its Vulkan backend is not accessible to Totem Lumen yet; staying in WAITING_FOR_VULKAN_INTEROP and retrying on later client ticks"
                );
            }
            return;
        }
        loggedInteropWait = false;

        vulkanCapabilities = VulkanCapabilityProbe.probe(vulkanDevice, vulkanBackendInfo);
        TotemLumenClient.LOGGER.info(
                "Vulkan interop: graphicsQueueFamily={} (compute={}), computeQueueFamily={} (compute={}), separateComputeFamily={}, MoltenVKLikely={}",
                vulkanBackendInfo.graphicsQueueFamily(),
                vulkanCapabilities.graphicsQueueSupportsCompute(),
                vulkanBackendInfo.computeQueueFamily(),
                vulkanCapabilities.computeQueueSupportsCompute(),
                vulkanBackendInfo.separateComputeQueueFamily(),
                vulkanBackendInfo.likelyMoltenVk()
        );
        TotemLumenClient.LOGGER.info(
                "Vulkan compute limits: maxStorageBufferRange={} MiB, maxInvocations={}, workGroupSize={}x{}x{}",
                vulkanCapabilities.maxStorageBufferRange() / (1024L * 1024L),
                vulkanCapabilities.maxComputeWorkGroupInvocations(),
                vulkanCapabilities.maxComputeWorkGroupSizeX(),
                vulkanCapabilities.maxComputeWorkGroupSizeY(),
                vulkanCapabilities.maxComputeWorkGroupSizeZ()
        );

        if (!vulkanCapabilities.baselineComputeUsable()) {
            state = RendererState.DISABLED_UNSUPPORTED_VULKAN;
            TotemLumenClient.LOGGER.error(
                    "Renderer state: DISABLED_UNSUPPORTED_VULKAN. The active Vulkan device does not meet Totem Lumen's minimum compute/storage limits."
            );
            return;
        }

        if (!vulkanCapabilities.canUseMinecraftFrameSubmissionForCompute()) {
            state = RendererState.DISABLED_UNSUPPORTED_VULKAN;
            TotemLumenClient.LOGGER.error(
                    "Renderer state: DISABLED_UNSUPPORTED_VULKAN. Minecraft's graphics queue lacks compute support and the dedicated compute-queue synchronization path is not implemented yet."
            );
            return;
        }

        TotemLumenClient.LOGGER.info(
                "Compute integration mode: Minecraft graphics submission (preferred portable path)"
        );

        if (vulkanCapabilities.hardwareRayTracingExtensionsEnabled()) {
            TotemLumenClient.LOGGER.info("Optional Vulkan hardware RT extensions are already enabled on the Minecraft device");
        } else {
            TotemLumenClient.LOGGER.info("Hardware RT extensions are not required; Vulkan compute voxel RT remains the baseline path");
        }

        // Pipeline compilation can be very expensive on MoltenVK because it translates SPIR-V
        // to MSL and invokes the Metal compiler. Start it as soon as the Vulkan device is known,
        // while resource loading is still in progress, and never make world rendering wait.
        VulkanComputeProgram.prewarmMainGiPipeline(vulkanDevice);
        state = RendererState.WAITING_FOR_PIPELINE;
        TotemLumenClient.LOGGER.info(
                "Renderer state: WAITING_FOR_PIPELINE. Minecraft presentation remains active through bootstrap and full-base compilation; Totem Lumen composites only after a complete full-base frame."
        );
        pollPipelinePrewarm();
    }

    private static void pollPipelinePrewarm() {
        Throwable shaderFailure = VulkanComputeProgram.mainGiShaderPrewarmFailure();
        if (shaderFailure != null) {
            state = RendererState.PIPELINE_FAILED;
            TotemLumenClient.LOGGER.error(
                    "Renderer state: PIPELINE_FAILED. Totem Lumen shader prewarm failed; its renderer is disabled for this session while Minecraft continues.",
                    shaderFailure
            );
            return;
        }

        Throwable pipelineFailure = VulkanComputeProgram.mainGiPipelinePrewarmFailure();
        if (pipelineFailure != null) {
            state = RendererState.PIPELINE_FAILED;
            TotemLumenClient.LOGGER.error(
                    "Renderer state: PIPELINE_FAILED. Totem Lumen Vulkan pipeline prewarm failed; its renderer is disabled for this session while Minecraft continues.",
                    pipelineFailure
            );
            return;
        }

        if (!VulkanComputeProgram.mainGiShaderPrewarmReady()
                || !VulkanComputeProgram.mainGiPipelinePrewarmReady()) {
            return;
        }

        state = RendererState.READY_FOR_SCENE_EXTRACTION;
        advanceFullPipelinePrewarm();
    }

    private static void advanceFullPipelinePrewarm() {
        // Each tick only reads worker results and starts the next missing pipeline. Scene buffers
        // and descriptors belong to the selected profile and are bound separately on world entry.
        switch (P12FullBasePipeline.prewarmStage()) {
            case IDLE -> P12FullBasePipeline.prewarm(MinecraftVulkanBridge.currentDevice());
            case READY -> {
                if (P16MultipassReflection.preparationStatus() == Status.IDLE) {
                    P16MultipassReflection.prewarm(MinecraftVulkanBridge.currentDevice());
                }
            }
            default -> {}
        }
    }

    public static Status preparationStatus() {
        if (!RendererSettings.betaRendering()) return Status.IDLE;
        return switch (state) {
            case NEW -> Status.IDLE;
            case DISABLED_NON_VULKAN, DISABLED_UNSUPPORTED_VULKAN, PIPELINE_FAILED -> Status.FAILED;
            case READY_FOR_SCENE_EXTRACTION -> fullPreparationStatus(
                    P12FullBasePipeline.prewarmStage(), P16MultipassReflection.preparationStatus(), presentation.status());
            default -> Status.PREPARING;
        };
    }

    static Status fullPreparationStatus(P12FullBasePipeline.PrewarmStage base, Status reflection, Status compositor) {
        if (base == P12FullBasePipeline.PrewarmStage.FAILED || reflection == Status.FAILED || compositor == Status.FAILED)
            return Status.FAILED;
        if (base == P12FullBasePipeline.PrewarmStage.READY && reflection == Status.READY && compositor == Status.READY)
            return Status.READY;
        return Status.PREPARING;
    }

    public static boolean readyForRendering() {
        // rendererEnabled() resolves the saved preference through the complete preparation gate.
        return RendererSettings.rendererEnabled();
    }

    public static void deviceClosed() {
        state = RendererState.NEW;
        vulkanBackendInfo = null;
        vulkanCapabilities = null;
        loggedInteropWait = false;
    }

    public static RendererState state() {
        return state;
    }

    public static PlatformProfile platformProfile() {
        return platformProfile;
    }

    public static VulkanBackendInfo vulkanBackendInfo() {
        return vulkanBackendInfo;
    }

    public static VulkanCapabilities vulkanCapabilities() {
        return vulkanCapabilities;
    }
}
