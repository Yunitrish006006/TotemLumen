package dev.totem.lumen.vulkan;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuTexture;
import dev.totem.lumen.TotemLumenClient;
import dev.totem.lumen.gpu.GpuSectionLightLists;
import dev.totem.lumen.gpu.GpuSectionLookupTable;
import dev.totem.lumen.gpu.GpuSectionSlotAllocator;
import dev.totem.lumen.gameplay.light.PackedRgbLight;
import dev.totem.lumen.integration.ClientHeldLightState;
import dev.totem.lumen.integration.ClientGameplayLightField;
import dev.totem.lumen.integration.LabPbrTextureRegistry;
import dev.totem.lumen.integration.RendererRuntimeTuningRegistry;
import dev.totem.lumen.integration.SceneExtractionBridge;
import dev.totem.lumen.render.RendererSettings;
import dev.totem.lumen.render.HybridTerrainPolicy;
import dev.totem.lumen.profile.totem.HybridTerrainRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import dev.totem.lumen.scene.FrameSnapshot;
import dev.totem.lumen.scene.ResidentSectionSelector;
import dev.totem.lumen.scene.SectionKey;
import dev.totem.lumen.scene.SectionSnapshot;
import dev.totem.lumen.scene.SectionVoxelData;
import dev.totem.lumen.vulkan.resource.VulkanOwnedBuffer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.RenderPassLayouts;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkBufferCopy;
import org.lwjgl.vulkan.VkBufferImageCopy;
import org.lwjgl.vulkan.VkBufferMemoryBarrier;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkImageMemoryBarrier;

import java.nio.ByteBuffer;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Persistent P5-P12 renderer using stable section slots, hashed lookup, local light lists,
 * GPU-resident temporal history, edge-aware spatial denoising and a one-bounce diffuse GI baseline.
 */
public final class P5StableLookupRenderer {
    private static final int MAX_SECTIONS = 128;
    private static final int MIN_SECTIONS = 16;
    private static final double RESIDENT_HOLD_DISTANCE = 8.0;
    private static final int HEADER_WORDS = 96;
    private static final int LOOKUP_CAPACITY = 256;
    private static final int LOOKUP_BASE_WORD = HEADER_WORDS;
    private static final int LOOKUP_WORDS = LOOKUP_CAPACITY * GpuSectionLookupTable.WORDS_PER_BUCKET;
    private static final int VOXEL_BASE_WORD = LOOKUP_BASE_WORD + LOOKUP_WORDS;
    private static final int SECTION_LIGHT_COUNT_BASE_WORD = VOXEL_BASE_WORD + MAX_SECTIONS * SectionVoxelData.VOXEL_COUNT;
    private static final int SECTION_LIGHT_INDEX_BASE_WORD = SECTION_LIGHT_COUNT_BASE_WORD + MAX_SECTIONS;
    private static final int LIGHT_DATA_BASE_WORD = SECTION_LIGHT_INDEX_BASE_WORD
            + MAX_SECTIONS * GpuSectionLightLists.MAX_LIGHTS_PER_SECTION;
    private static final int LIGHT_WORDS_PER_RECORD = 8;
    private static final int HELD_LIGHT_BASE_WORD = LIGHT_DATA_BASE_WORD
            + GpuSectionLightLists.MAX_STATIC_LIGHTS * LIGHT_WORDS_PER_RECORD;
    private static final long HELD_LIGHT_BYTE_OFFSET = (long) HELD_LIGHT_BASE_WORD * Integer.BYTES;
    private static final long HELD_LIGHT_COPY_BYTES =
            (long) GpuSectionLightLists.RESERVED_DYNAMIC_LIGHTS * LIGHT_WORDS_PER_RECORD * Integer.BYTES;
    private static final int MAX_MATERIALS = 4096;
    private static final int MATERIAL_EMISSION_WORDS_PER_RECORD = 16;
    private static final int MATERIAL_EMISSION_BASE_WORD = LIGHT_DATA_BASE_WORD
            + GpuSectionLightLists.MAX_GLOBAL_LIGHTS * LIGHT_WORDS_PER_RECORD;
    private static final int STATIC_DATA_END_WORD = MATERIAL_EMISSION_BASE_WORD
            + MAX_MATERIALS * MATERIAL_EMISSION_WORDS_PER_RECORD;
    private static final int HISTORY_RECORD_WORDS = 8;
    static final int HISTORY_ABI_VERSION = 2;
    private static final int MAX_STEPS = 512;
    private static final float MAX_DISTANCE = 256.0f;
    private static final int CAMERA_UPLOAD_WORDS = HEADER_WORDS;
    private static final int SOFT_SHADOW_SAMPLES = 4;
    private static final float SOFT_SHADOW_ANGULAR_RADIUS = 0.055f;
    private static final float TEMPORAL_HISTORY_WEIGHT = 0.80f;
    private static final int SPATIAL_DENOISE_RADIUS = 1;
    private static final float GI_MAX_DISTANCE = 48.0f;
    private static final float GI_STRENGTH = 0.65f;
    private static final int GI_HISTORY_MAX_SAMPLES = 64;

    private static final GpuSectionSlotAllocator SLOT_ALLOCATOR = new GpuSectionSlotAllocator(MAX_SECTIONS);
    private static final Set<SectionKey> RESIDENT_KEYS = new HashSet<>();

    public enum DebugMode {
        NORMAL(0, "Normal"),
        MATERIAL(1, "Material"),
        DISTANCE(2, "Distance"),
        STEPS(3, "Steps"),
        HARD_SHADOW(4, "Hard Shadow"),
        SOFT_SHADOW(7, "Soft Shadow"),
        TEMPORAL_HISTORY(8, "Temporal History"),
        SPATIAL_DENOISE(9, "Spatial Denoise"),
        INDIRECT_GI(10, "Indirect GI"),
        GI_COMPOSITE(11, "GI Composite"),
        FLUID_GEOMETRY(12, "P14E Fluid Geometry"),
        LOCAL_LIGHTS(5, "Local Lights"),
        EMISSIVE_MATERIALS(6, "Emissive Materials");

        private final int shaderValue;
        private final String label;

        DebugMode(int shaderValue, String label) {
            this.shaderValue = shaderValue;
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    private static final DebugMode[] PERFORMANCE_PROBE_MODES = {
            DebugMode.NORMAL,
            DebugMode.HARD_SHADOW,
            DebugMode.LOCAL_LIGHTS,
            DebugMode.INDIRECT_GI,
            DebugMode.GI_COMPOSITE
    };
    private static final int PERFORMANCE_PROBE_WARMUP_FRAMES = 10;
    private static final int PERFORMANCE_PROBE_SAMPLE_FRAMES = 30;

    private static Resources resources;
    private static DebugMode mode = DebugMode.GI_COMPOSITE;
    private static boolean inFlight;
    private static boolean ready;
    private static boolean resetRequested;
    private static boolean firstFrameLogged;
    private static boolean p7Logged;
    private static boolean p8Logged;
    private static boolean p9Logged;
    private static boolean p10Logged;
    private static boolean p11Logged;
    private static boolean p12Logged;
    private static boolean sceneUploadRequired = true;
    private static boolean historyValid;
    private static long sceneSignature = Long.MIN_VALUE;
    private static long lastSubmittedFrame = -1;
    private static int historyReadIndex = -1;
    private static int lastLookupSize;
    private static int lastLookupMaxProbe;
    private static double lastLookupLoadFactor;
    private static int lastLightCount;
    private static int lastMaxLightsPerSection;
    private static int lastPopulatedLightLists;
    private static int lastEmissiveMaterialCount;
    private static FrameSnapshot lastCompletedFrame;
    private static DebugMode lastCompletedMode;
    private static String dimensionId;
    private static long lastSettingsRevision = Long.MIN_VALUE;
    private static long lastRuntimeTuningRevision = Long.MIN_VALUE;
    private static long lastRgbFieldRevision = Long.MIN_VALUE;
    private static long lastAnimationSignature = Long.MIN_VALUE;
    private static int lastUploadedGammaBits = Integer.MIN_VALUE;
    private static int activeRenderWidth;
    private static int activeRenderHeight;
    private static DebugMode performanceProbeMode;
    private static int performanceProbeWarmup;
    private static int performanceProbeSamples;
    private static long performanceProbeAccumulatedNanos;
    private static boolean worldTakeoverLogged;

    private P5StableLookupRenderer() {
    }

    private static boolean usesTemporalHistory(DebugMode debugMode) {
        if (RendererSettings.temporalQuality() == RendererSettings.TemporalQuality.OFF) return false;
        return debugMode == DebugMode.TEMPORAL_HISTORY
                || debugMode == DebugMode.SPATIAL_DENOISE
                || debugMode == DebugMode.INDIRECT_GI
                || debugMode == DebugMode.GI_COMPOSITE;
    }

    private static boolean historyCompatible(DebugMode current, DebugMode previous) {
        if (current == null || previous == null) return false;
        // 直接光的時間累積與空間降噪共用歷史；純間接光與最終合成各自儲存不同的亮度，切換時要分開。
        boolean currentDirectTemporal = current == DebugMode.TEMPORAL_HISTORY || current == DebugMode.SPATIAL_DENOISE;
        boolean previousDirectTemporal = previous == DebugMode.TEMPORAL_HISTORY || previous == DebugMode.SPATIAL_DENOISE;
        if (currentDirectTemporal && previousDirectTemporal) return true;
        return current == previous && (current == DebugMode.INDIRECT_GI || current == DebugMode.GI_COMPOSITE);
    }

    public static void runOnRenderThread() {
        if (!RendererSettings.rendererEnabled()) {
            historyValid = false;
            return;
        }
        if (!P5WorldDebugComposite.ready() || inFlight || resetRequested) return;

        // 抽取階段交出這一幀的相機與維度。先核對場景、幀號和區段數，避免重複提交或畫出前一個世界。
        FrameSnapshot frame = SceneExtractionBridge.latestFrame();
        if (frame == null || !frame.dimensionId().equals(SceneExtractionBridge.scene().activeDimension())) return;
        if (frame.frameIndex() == lastSubmittedFrame) return;
        if (SceneExtractionBridge.scene().populatedSectionCount() < MIN_SECTIONS) return;

        VulkanCapabilities capabilities = dev.totem.lumen.render.RendererBootstrap.vulkanCapabilities();
        VulkanDevice device = MinecraftVulkanBridge.currentDevice();
        if (capabilities == null || device == null || !capabilities.canUseMinecraftFrameSubmissionForCompute()) return;

        List<SectionSnapshot> sections = selectResidentSections(frame);
        if (sections.size() < MIN_SECTIONS) return;

        long settingsRevision = RendererSettings.revision();
        boolean settingsChanged = settingsRevision != lastSettingsRevision;
        if (settingsChanged) {
            historyValid = false;
            lastSettingsRevision = settingsRevision;
        }

        RendererRuntimeTuningRegistry.ensureLoaded(Minecraft.getInstance().getResourceManager());
        long runtimeTuningRevision = RendererRuntimeTuningRegistry.revision();
        if (runtimeTuningRevision != lastRuntimeTuningRevision) {
            historyValid = false;
            lastRuntimeTuningRevision = runtimeTuningRevision;
        }

        long animationTick = currentAnimationTick(frame);
        long animationSignature = LabPbrTextureRegistry.loadedAnimatedCount() == 0
                ? Long.MIN_VALUE
                : LabPbrTextureRegistry.animationSignature(animationTick);
        if (animationSignature != lastAnimationSignature) {
            historyValid = false;
            lastAnimationSignature = animationSignature;
        }

        int windowWidth = Math.max(1, Minecraft.getInstance().getWindow().getWidth());
        int windowHeight = Math.max(1, Minecraft.getInstance().getWindow().getHeight());
        int targetWidth = RendererSettings.internalResolution().targetWidth(
                windowWidth,
                windowHeight
        );
        int targetHeight = Math.max(1, Math.round(targetWidth * (windowHeight / (float) windowWidth)));
        // The world-takeover blit samples the whole output texture. Keep the resource extent
        // equal to the active internal resolution so there is no unused HIGH-resolution padding
        // and no HUD-only UV crop dependency.
        int capacityWidth = targetWidth;
        int capacityHeight = targetHeight;

        if (settingsChanged) {
            TotemLumenClient.LOGGER.info(
                    "Renderer settings ACTIVE: window={}x{}, render={}x{}, internalResolution={}, pixelBudget={}, giSamples={}, shadowSamples={}, rayDistance={}, reflections={}, reflectionPassReady={}, reflectionBounces={}, reflectionDistance={}, temporal={}, denoiseRadius={}",
                    windowWidth,
                    windowHeight,
                    targetWidth,
                    targetHeight,
                    RendererSettings.internalResolution(),
                    RendererSettings.internalResolution().maxPixels(),
                    RendererSettings.giQuality().samples(),
                    RendererSettings.shadowQuality().samples(),
                    RendererSettings.rayDistance(),
                    RendererSettings.reflectionsEnabled(),
                    P16MultipassReflection.ready(),
                    RendererSettings.reflectionBounces(),
                    RendererSettings.reflectionDistance(),
                    RendererSettings.temporalQuality(),
                    RendererSettings.denoiseQuality().radius()
            );
        }

        if (resources == null || resources.width != capacityWidth || resources.height != capacityHeight) {
            destroyResourcesIfSafe();
            resources = Resources.create(device, capacityWidth, capacityHeight);
            sceneUploadRequired = true;
            sceneSignature = Long.MIN_VALUE;
            ready = false;
        }
        activeRenderWidth = targetWidth;
        activeRenderHeight = targetHeight;

        // Resources/bootstrap exist only to give the full P12-P18 pipeline a live Vulkan scene
        // to compile against. Do not expose the simplified bootstrap renderer to the player.
        // Minecraft's own renderer (and the player's currently selected resource pack) stays
        // visible until the complete material-aware base pipeline is ready.
        if (!P12FullBasePipeline.ready()) {
            ready = false;
            historyValid = false;
            historyReadIndex = -1;
            lastCompletedFrame = null;
            lastCompletedMode = null;
            return;
        }

        if (!frame.dimensionId().equals(dimensionId)) {
            resetSceneSlots();
            dimensionId = frame.dimensionId();
            sceneUploadRequired = true;
            sceneSignature = Long.MIN_VALUE;
            ready = false;
        }

        long rgbFieldRevision = ClientGameplayLightField.revision();
        if (rgbFieldRevision != lastRgbFieldRevision) {
            lastRgbFieldRevision = rgbFieldRevision;
            sceneUploadRequired = true;
            historyValid = false;
        }

        long newSignature = sectionSignature(sections);
        if (newSignature != sceneSignature) {
            syncStableSlots(sections);
            sceneSignature = newSignature;
            sceneUploadRequired = true;
        }

        Resources r = resources;
        boolean fullSceneUpload = sceneUploadRequired;
        DebugMode submittedMode = mode;
        boolean canReuseHistory = usesTemporalHistory(submittedMode)
                && historyValid
                && historyCompatible(submittedMode, lastCompletedMode)
                && lastCompletedFrame != null
                && !fullSceneUpload
                && frame.dimensionId().equals(lastCompletedFrame.dimensionId());
        // 兩份歷史緩衝區輪流讀寫；這一幀寫到另一份，同時保留上一個已完成的結果供重投影取樣。
        int historyWriteIndex = historyReadIndex < 0 ? 0 : 1 - historyReadIndex;

        ByteBuffer upload = r.upload.mappedView();
        packHeader(
                upload,
                frame,
                r,
                sections.size(),
                submittedMode,
                canReuseHistory ? lastCompletedFrame : null,
                canReuseHistory ? historyReadIndex : -1,
                historyWriteIndex,
                activeRenderWidth,
                activeRenderHeight
        );

        int uploadBytes;
        boolean entityChanged = false;
        if (fullSceneUpload) {
            packLookupSectionsAndLights(upload, sections);
            // Keep the dynamic-entity tail on the same explicit upload path as the static scene.
            // The entity capture can happen after the first full scene pack, so this must also be
            // refreshed on later camera uploads when the retained entity revision changes.
            P17DynamicEntityGpuUploader.pack(upload);
            uploadBytes = STATIC_DATA_END_WORD * Integer.BYTES;
        } else {
            entityChanged = P17DynamicEntityGpuUploader.packIfDirty(upload);
            uploadBytes = CAMERA_UPLOAD_WORDS * Integer.BYTES;
        }
        packHeldLights(upload, ClientHeldLightState.captured());
        r.upload.flush(0, uploadBytes);
        r.upload.flush(HELD_LIGHT_BYTE_OFFSET, HELD_LIGHT_COPY_BYTES);

        if (fullSceneUpload || entityChanged) {
            flushTail(
                    r.upload,
                    P17DynamicEntityGpuUploader.lastContiguousByteOffset(),
                    P17DynamicEntityGpuUploader.lastContiguousCopyBytes()
            );
        }

        sceneUploadRequired = false;
        inFlight = true;
        lastSubmittedFrame = frame.frameIndex();

        try {
            long submitStartedNanos = System.nanoTime();
            VulkanFrameComputeBatch batch = VulkanFrameComputeBatch.begin(device, capabilities, r.commandPool);
            recordCommands(
                    batch.commandBuffer(),
                    r,
                    uploadBytes,
                    activeRenderWidth,
                    activeRenderHeight
            );
            batch.finishAndEnqueue(() -> onFrameComplete(
                    fullSceneUpload,
                    frame,
                    submittedMode,
                    historyWriteIndex,
                    submitStartedNanos
            ));
            // Compute and the later world composite are ordered on Minecraft's graphics queue.
            // Associate metadata with the queued output, not the older completion callback.
            r.outputFrame = frame;
            r.outputRayDistance = RendererSettings.rayDistance();
        } catch (Throwable failure) {
            inFlight = false;
            sceneUploadRequired |= fullSceneUpload;
            TotemLumenClient.LOGGER.error("P12 one-bounce GI frame submission failed", failure);
        }
    }

    public static void tickLifecycle(Minecraft client) {
        if (client.level == null || !RendererSettings.rendererEnabled()) {
            ready = false;
            if (resources != null) {
                if (inFlight) {
                    resetRequested = true;
                } else {
                    destroyResourcesIfSafe();
                }
            }
        }
    }

    public static DebugMode cycleMode() {
        DebugMode[] values = DebugMode.values();
        return setMode(values[(mode.ordinal() + 1) % values.length]);
    }

    public static DebugMode cyclePerformanceProbeMode() {
        int current = -1;
        for (int i = 0; i < PERFORMANCE_PROBE_MODES.length; i++) {
            if (PERFORMANCE_PROBE_MODES[i] == mode) {
                current = i;
                break;
            }
        }
        return setMode(PERFORMANCE_PROBE_MODES[(current + 1) % PERFORMANCE_PROBE_MODES.length]);
    }

    public static DebugMode setMode(DebugMode nextMode) {
        if (nextMode == null) throw new IllegalArgumentException("nextMode is required");
        DebugMode previous = mode;
        mode = nextMode;
        if (!historyCompatible(mode, previous)) {
            historyValid = false;
        }
        performanceProbeMode = mode;
        performanceProbeWarmup = 0;
        performanceProbeSamples = 0;
        performanceProbeAccumulatedNanos = 0L;
        TotemLumenClient.LOGGER.info(
                "Performance probe RESET: mode={}, render={}x{}, giSamples={}, shadowSamples={}, reflections={}",
                mode.label(),
                activeRenderWidth,
                activeRenderHeight,
                RendererSettings.giQuality().samples(),
                RendererSettings.shadowQuality().samples(),
                RendererSettings.reflectionsEnabled()
        );
        return mode;
    }

    public static DebugMode mode() {
        return mode;
    }

    public static boolean readyForWorldTakeover() {
        Resources r = resources;
        return RendererSettings.rendererEnabled()
                && P12FullBasePipeline.ready()
                && ready
                && r != null
                && !r.view.isClosed();
    }

    /**
     * Presents the latest completed Totem Lumen frame directly into Minecraft's main world target.
     * This is intentionally independent of HUD visibility; F1 must hide only HUD/GUI, never the
     * ray-traced world itself.
     */
    public static void presentToWorldTarget() {
        if (!readyForWorldTakeover()) return;

        Resources r = resources;
        RenderTarget target = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        if (target == null || target.getColorTextureView() == null) return;

        try (RenderPass pass = RenderSystem.getDevice()
                .createCommandEncoder()
                .createRenderPass(
                        () -> "Totem Lumen world takeover",
                        RenderPassLayouts.COLOR_ONLY,
                        target.getColorTextureView(),
                        Optional.empty()
                )) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(RenderPipelines.TRACY_BLIT, pass.activeSubpass()));
            pass.setUniform(
                    "InSampler",
                    r.view,
                    RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
            );
            pass.draw(3, 1, 0, 0);
        }

        if (!worldTakeoverLogged) {
            worldTakeoverLogged = true;
            TotemLumenClient.LOGGER.info(
                    "Totem Lumen WORLD TAKEOVER active: vanilla level drawing skipped, output={}x{}, HUD remains independent",
                    activeRenderWidth,
                    activeRenderHeight
            );
        }
    }

    public static void presentHybridTerrain(CameraRenderState camera) {
        Resources r = resources;
        if (!HybridTerrainPolicy.ENABLED || !readyForWorldTakeover() || r.outputFrame == null) return;
        HybridTerrainRenderer.render(camera, r.view, r.outputFrame, cameraBasis(r.outputFrame),
                r.width, r.height, r.outputRayDistance);
    }

    public static void drawHud(GuiGraphicsExtractor graphics) {
        if (!RendererSettings.rendererEnabled()) return;
        Resources r = resources;
        if (!P12FullBasePipeline.ready() || !ready || r == null || r.view.isClosed()) {
            // No Totem composite here: leaving the HUD untouched exposes Minecraft's normal
            // world render as the intentional startup/recompile fallback.
            P5WorldDebugComposite.drawHud(graphics);
            return;
        }

        graphics.blit(
                r.view,
                RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST),
                0,
                0,
                graphics.guiWidth(),
                graphics.guiHeight(),
                0.0f,
                activeRenderWidth / (float) r.width,
                0.0f,
                activeRenderHeight / (float) r.height
        );
    }

    public static void shutdown() {
        ready = false;
        if (inFlight) {
            resetRequested = true;
        } else {
            destroyResourcesIfSafe();
        }
    }

    private static void onFrameComplete(
            boolean fullSceneUpload,
            FrameSnapshot submittedFrame,
            DebugMode submittedMode,
            int historyWriteIndex,
            long submitStartedNanos
    ) {
        inFlight = false;
        ready = true;
        // GPU 完成後才公布這份相機、模式和歷史索引；提早切換會讓下一幀讀到還在寫入的結果。
        lastCompletedFrame = submittedFrame;
        lastCompletedMode = submittedMode;
        if (usesTemporalHistory(submittedMode)) {
            historyReadIndex = historyWriteIndex;
            historyValid = true;
        } else {
            historyValid = false;
        }

        recordPerformanceProbe(submittedMode, submitStartedNanos);

        if (!firstFrameLogged) {
            firstFrameLogged = true;
            TotemLumenClient.LOGGER.info(
                    "P5 stable GPU lookup READY: {}x{}, slots={}/{}, lookupEntries={}/{}, lookupLoadFactor={}, lookupMaxProbe={}, mode={}, sceneUpload={}",
                    resources == null ? 0 : resources.width,
                    resources == null ? 0 : resources.height,
                    SLOT_ALLOCATOR.usedSlots(), SLOT_ALLOCATOR.capacity(),
                    lastLookupSize, LOOKUP_CAPACITY,
                    String.format(java.util.Locale.ROOT, "%.3f", lastLookupLoadFactor),
                    lastLookupMaxProbe,
                    submittedMode.label(), fullSceneUpload
            );
            TotemLumenClient.LOGGER.info(
                    "P6 hard shadow debug READY: secondary DDA visibility ray active toward fixed directional test light"
            );
        }
        if (!p7Logged && fullSceneUpload) {
            p7Logged = true;
            TotemLumenClient.LOGGER.info(
                    "P7 local light lists READY: lights={}, populatedLists={}/{}, maxLightsPerSection={}/{}, mode={}",
                    lastLightCount,
                    lastPopulatedLightLists,
                    SLOT_ALLOCATOR.usedSlots(),
                    lastMaxLightsPerSection,
                    GpuSectionLightLists.MAX_LIGHTS_PER_SECTION,
                    submittedMode.label()
            );
        }
        if (!p8Logged && fullSceneUpload) {
            p8Logged = true;
            TotemLumenClient.LOGGER.info(
                    "P8 emissive materials READY: emissiveMaterials={}, coloredLights={}, mode={}",
                    lastEmissiveMaterialCount,
                    lastLightCount,
                    submittedMode.label()
            );
        }
        if (!p9Logged) {
            p9Logged = true;
            TotemLumenClient.LOGGER.info(
                    "P9 soft shadows READY: samples={}, angularRadius={}, mode={}",
                    SOFT_SHADOW_SAMPLES,
                    SOFT_SHADOW_ANGULAR_RADIUS,
                    submittedMode.label()
            );
        }
        if (!p10Logged) {
            p10Logged = true;
            TotemLumenClient.LOGGER.info(
                    "P10 temporal history READY: pingPongBuffers=2, recordWords={}, historyWeight={}, rotatingSamples={}, mode={}",
                    HISTORY_RECORD_WORDS,
                    TEMPORAL_HISTORY_WEIGHT,
                    SOFT_SHADOW_SAMPLES,
                    submittedMode.label()
            );
        }
        if (!p11Logged) {
            p11Logged = true;
            TotemLumenClient.LOGGER.info(
                    "P11 spatial denoise READY: radius={}, kernel=3x3, edgeTests=material+normal+voxel, mode={}",
                    SPATIAL_DENOISE_RADIUS,
                    submittedMode.label()
            );
        }
        if (!p12Logged) {
            p12Logged = true;
            TotemLumenClient.LOGGER.info(
                    "P12 one-bounce GI READY: bounceSamplesPerFrame=1, maxDistance={}, strength={}, progressiveHistoryMaxSamples={}, spatial=true, mode={}",
                    GI_MAX_DISTANCE,
                    GI_STRENGTH,
                    GI_HISTORY_MAX_SAMPLES,
                    submittedMode.label()
            );
        }
        if (resetRequested) {
            resetRequested = false;
            destroyResourcesIfSafe();
        }
    }

    private static void recordPerformanceProbe(DebugMode submittedMode, long submitStartedNanos) {
        if (submittedMode != performanceProbeMode) {
            performanceProbeMode = submittedMode;
            performanceProbeWarmup = 0;
            performanceProbeSamples = 0;
            performanceProbeAccumulatedNanos = 0L;
        }

        long elapsedNanos = Math.max(0L, System.nanoTime() - submitStartedNanos);
        if (performanceProbeWarmup < PERFORMANCE_PROBE_WARMUP_FRAMES) {
            performanceProbeWarmup++;
            return;
        }

        performanceProbeAccumulatedNanos += elapsedNanos;
        performanceProbeSamples++;
        if (performanceProbeSamples < PERFORMANCE_PROBE_SAMPLE_FRAMES) return;

        double averageMs = performanceProbeAccumulatedNanos
                / (double) performanceProbeSamples
                / 1_000_000.0;
        double effectiveFps = averageMs <= 0.0 ? 0.0 : 1000.0 / averageMs;
        TotemLumenClient.LOGGER.info(
                "Performance probe RESULT: mode={}, render={}x{}, avgSubmitToCompleteMs={}, effectiveTotemFps={}, giSamples={}, shadowSamples={}, reflections={}, lookupEntries={}/{}, lookupLoadFactor={}, lookupMaxProbe={}, p17PackMs={}, p17UploadBytes={}",
                submittedMode.label(),
                activeRenderWidth,
                activeRenderHeight,
                String.format(java.util.Locale.ROOT, "%.3f", averageMs),
                String.format(java.util.Locale.ROOT, "%.1f", effectiveFps),
                RendererSettings.giQuality().samples(),
                RendererSettings.shadowQuality().samples(),
                RendererSettings.reflectionsEnabled(),
                lastLookupSize,
                LOOKUP_CAPACITY,
                String.format(java.util.Locale.ROOT, "%.3f", lastLookupLoadFactor),
                lastLookupMaxProbe,
                String.format(
                        java.util.Locale.ROOT,
                        "%.3f",
                        P17DynamicEntityGpuUploader.lastPackNanos() / 1_000_000.0
                ),
                P17DynamicEntityGpuUploader.lastUploadBytes()
        );
        performanceProbeSamples = 0;
        performanceProbeAccumulatedNanos = 0L;
    }

    private static List<SectionSnapshot> selectResidentSections(FrameSnapshot frame) {
        int viewportWidth = Math.max(1, Minecraft.getInstance().getWindow().getWidth());
        int viewportHeight = Math.max(1, Minecraft.getInstance().getWindow().getHeight());
        return ResidentSectionSelector.select(
                SceneExtractionBridge.scene().sectionSnapshots(),
                frame,
                Set.copyOf(RESIDENT_KEYS),
                MAX_SECTIONS,
                viewportWidth / (double) viewportHeight,
                RESIDENT_HOLD_DISTANCE
        );
    }

    private static long sectionSignature(List<SectionSnapshot> sections) {
        long hash = 0xcbf29ce484222325L;
        for (SectionSnapshot snapshot : sections) {
            hash ^= snapshot.key().x();
            hash *= 0x100000001b3L;
            hash ^= snapshot.key().y();
            hash *= 0x100000001b3L;
            hash ^= snapshot.key().z();
            hash *= 0x100000001b3L;
            hash ^= snapshot.revision();
            hash *= 0x100000001b3L;
        }
        return hash;
    }

    private static void syncStableSlots(List<SectionSnapshot> sections) {
        Set<SectionKey> selected = new HashSet<>();
        for (SectionSnapshot snapshot : sections) selected.add(snapshot.key());

        for (SectionKey resident : List.copyOf(RESIDENT_KEYS)) {
            if (!selected.contains(resident)) {
                SLOT_ALLOCATOR.remove(resident);
                RESIDENT_KEYS.remove(resident);
            }
        }
        for (SectionSnapshot snapshot : sections) {
            SLOT_ALLOCATOR.apply(snapshot);
            RESIDENT_KEYS.add(snapshot.key());
        }
    }

    private static void resetSceneSlots() {
        SLOT_ALLOCATOR.clear();
        RESIDENT_KEYS.clear();
        historyValid = false;
        historyReadIndex = -1;
        lastCompletedFrame = null;
        lastCompletedMode = null;
        lastLookupSize = 0;
        lastLookupMaxProbe = 0;
        lastLookupLoadFactor = 0.0;
        lastLightCount = 0;
        lastMaxLightsPerSection = 0;
        lastPopulatedLightLists = 0;
        lastEmissiveMaterialCount = 0;
        lastRuntimeTuningRevision = Long.MIN_VALUE;
        lastAnimationSignature = Long.MIN_VALUE;
        p7Logged = false;
        p8Logged = false;
        p9Logged = false;
        p10Logged = false;
        p11Logged = false;
        p12Logged = false;
    }

    private static void packHeader(
            ByteBuffer buffer,
            FrameSnapshot frame,
            Resources resources,
            int sectionCount,
            DebugMode debugMode,
            FrameSnapshot previousFrame,
            int historyReadIndex,
            int historyWriteIndex,
            int renderWidth,
            int renderHeight
    ) {
        putWord(buffer, 1, sectionCount);
        putWord(buffer, 2, LOOKUP_CAPACITY);
        putWord(buffer, 3, resources.pixelBaseWord);
        putWord(buffer, 4, renderWidth);
        putWord(buffer, 5, renderHeight);
        putWord(buffer, 6, MAX_STEPS);
        putWord(buffer, 7, Float.floatToRawIntBits((float) RendererSettings.rayDistance()));
        putWord(buffer, 8, Float.floatToRawIntBits((float) frame.cameraX()));
        putWord(buffer, 9, Float.floatToRawIntBits((float) frame.cameraY()));
        putWord(buffer, 10, Float.floatToRawIntBits((float) frame.cameraZ()));

        float[][] basis = cameraBasis(frame);
        putVec3(buffer, 11, basis[0]);
        putVec3(buffer, 14, basis[1]);
        putVec3(buffer, 17, basis[2]);
        putWord(buffer, 20, Float.floatToRawIntBits((float) Math.tan(Math.toRadians(frame.fovDegrees()) * 0.5)));
        putWord(buffer, 21, Float.floatToRawIntBits(renderWidth / (float) renderHeight));
        putWord(buffer, 22, debugMode.shaderValue);
        putWord(buffer, 24, historyReadIndex < 0 ? 0 : resources.historyBaseWord(historyReadIndex));
        putWord(buffer, 25, resources.historyBaseWord(historyWriteIndex));
        putWord(buffer, 26, previousFrame == null ? 0 : 1);

        if (previousFrame == null) {
            for (int word = 27; word <= 40; word++) putWord(buffer, word, 0);
        } else {
            putWord(buffer, 27, Float.floatToRawIntBits((float) previousFrame.cameraX()));
            putWord(buffer, 28, Float.floatToRawIntBits((float) previousFrame.cameraY()));
            putWord(buffer, 29, Float.floatToRawIntBits((float) previousFrame.cameraZ()));
            float[][] previousBasis = cameraBasis(previousFrame);
            putVec3(buffer, 30, previousBasis[0]);
            putVec3(buffer, 33, previousBasis[1]);
            putVec3(buffer, 36, previousBasis[2]);
            putWord(
                    buffer,
                    39,
                    Float.floatToRawIntBits((float) Math.tan(Math.toRadians(previousFrame.fovDegrees()) * 0.5))
            );
            putWord(buffer, 40, Float.floatToRawIntBits(renderWidth / (float) renderHeight));
        }
        putWord(buffer, 41, (int) frame.frameIndex());
        putWord(buffer, 42, RendererSettings.reflectionBounces());
        putWord(buffer, 43, Float.floatToRawIntBits((float) RendererSettings.reflectionDistance()));
        putWord(buffer, 44, RendererSettings.giQuality().samples());
        putWord(buffer, 45, RendererSettings.shadowQuality().samples());
        boolean reflectionPassActive = RendererSettings.reflectionsEnabled()
                && P16MultipassReflection.readyFor(resources.scene);
        putWord(buffer, 46, reflectionPassActive ? 1 : 0);
        putWord(buffer, 47, RendererSettings.waterReflections() ? 1 : 0);
        putWord(buffer, 48, RendererSettings.temporalQuality().historySamples());
        putWord(buffer, 49, Float.floatToRawIntBits(RendererSettings.temporalQuality().directHistoryWeight()));
        putWord(buffer, 50, RendererSettings.denoiseQuality().radius());
        putWord(buffer, 51, resources.width);
        // P14/P17/P18 CPU packers and shaders locate their tails using words 51/52.
        // Include the depth plane here as well as in allocation, or it overwrites model data.
        putWord(buffer, 52, HybridTerrainPolicy.outputRows(resources.height, HybridTerrainPolicy.ENABLED));
        putWord(buffer, 53, (int) currentAnimationTick(frame));

        RendererRuntimeTuningRegistry.ensureLoaded(Minecraft.getInstance().getResourceManager());
        var tuning = RendererRuntimeTuningRegistry.current();
        putWord(buffer, 54, Float.floatToRawIntBits(tuning.localLightGain()));
        putWord(buffer, 55, Float.floatToRawIntBits(tuning.reflectionSpreadScale()));
        putWord(buffer, 56, Float.floatToRawIntBits(tuning.reflectionRoughnessEnergy()));
        putWord(buffer, 57, Float.floatToRawIntBits(tuning.reflectionDielectricEnergy()));
        putWord(buffer, 58, Float.floatToRawIntBits(tuning.reflectionMetalEnergy()));
        putWord(buffer, 59, Float.floatToRawIntBits(tuning.reflectionNormalBias()));
        putWord(buffer, 60, Float.floatToRawIntBits(tuning.reflectionDirectionBias()));
        putWord(buffer, 61, tuning.transmissionMaxLayers());
        putWord(buffer, 62, Float.floatToRawIntBits(tuning.transmissionExitEpsilon()));
        putWord(buffer, 63, Float.floatToRawIntBits(tuning.transmissionMinScalar()));
        putWord(buffer, 64, Float.floatToRawIntBits(tuning.waterTintMix()));
        putWord(buffer, 65, Float.floatToRawIntBits(tuning.waterTransmissionScalar()));
        putWord(buffer, 66, Float.floatToRawIntBits(tuning.waterFallbackR()));
        putWord(buffer, 67, Float.floatToRawIntBits(tuning.waterFallbackG()));
        putWord(buffer, 68, Float.floatToRawIntBits(tuning.waterFallbackB()));
        putWord(buffer, 69, Float.floatToRawIntBits(tuning.waterMaterialR()));
        putWord(buffer, 70, Float.floatToRawIntBits(tuning.waterMaterialG()));
        putWord(buffer, 71, Float.floatToRawIntBits(tuning.waterMaterialB()));
        putWord(buffer, 72, Float.floatToRawIntBits(tuning.lavaMaterialR()));
        putWord(buffer, 73, Float.floatToRawIntBits(tuning.lavaMaterialG()));
        putWord(buffer, 74, Float.floatToRawIntBits(tuning.lavaMaterialB()));
        putWord(buffer, 75, Float.floatToRawIntBits(tuning.otherFluidR()));
        putWord(buffer, 76, Float.floatToRawIntBits(tuning.otherFluidG()));
        putWord(buffer, 77, Float.floatToRawIntBits(tuning.otherFluidB()));
        putWord(buffer, 78, Float.floatToRawIntBits(tuning.lavaEmissionR()));
        putWord(buffer, 79, Float.floatToRawIntBits(tuning.lavaEmissionG()));
        putWord(buffer, 80, Float.floatToRawIntBits(tuning.lavaEmissionB()));
        putWord(buffer, 81, Float.floatToRawIntBits(tuning.lavaEmissionStrength()));
        putWord(buffer, 82, Float.floatToRawIntBits(tuning.localAmbient()));
        putWord(buffer, 83, Float.floatToRawIntBits(tuning.surfaceEmissionGain()));
        putWord(buffer, 84, Float.floatToRawIntBits(tuning.giDisplayGain()));
        putWord(buffer, 85, Float.floatToRawIntBits(tuning.waterReflectionRoughness()));
        putWord(buffer, 86, Float.floatToRawIntBits(tuning.lavaReflectionRoughness()));
        putWord(buffer, 87, Float.floatToRawIntBits(tuning.waterReflectionScale()));
        putWord(buffer, 88, Float.floatToRawIntBits(tuning.lavaReflectionScale()));
        putWord(buffer, 89, Float.floatToRawIntBits(tuning.entityEmissiveGain()));
        float vanillaGamma = Minecraft.getInstance().options.gamma().get().floatValue();
        int vanillaGammaBits = Float.floatToRawIntBits(vanillaGamma);
        putWord(buffer, 90, vanillaGammaBits);
        if (vanillaGammaBits != lastUploadedGammaBits) {
            lastUploadedGammaBits = vanillaGammaBits;
            TotemLumenClient.LOGGER.info(
                    "Vulkan vanilla gamma upload: value={}, reflectionPassActive={}",
                    vanillaGamma,
                    reflectionPassActive
            );
        }
        for (int word = 91; word < HEADER_WORDS; word++) putWord(buffer, word, 0);
        putWord(buffer, 91, RendererSettings.entityRayTracingEnabled() ? 1 : 0);
        putWord(buffer, 92, RendererSettings.localLightQuality().ordinal());
        putWord(buffer, 93, Math.min(
                ClientHeldLightState.captured().size(),
                GpuSectionLightLists.RESERVED_DYNAMIC_LIGHTS
        ));
        // The split post-lighting pass owns final-linear history resolve and gamma whenever
        // its scene binding is ready. Reflection remains independently controlled by word 46.
        putWord(buffer, 94, P16MultipassReflection.readyFor(resources.scene) ? 1 : 0);
    }

    private static long currentAnimationTick(FrameSnapshot frame) {
        return Minecraft.getInstance().level == null
                ? frame.frameIndex()
                : Minecraft.getInstance().level.getGameTime();
    }

    private static void packLookupSectionsAndLights(ByteBuffer buffer, List<SectionSnapshot> sections) {
        GpuSectionLookupTable lookup = new GpuSectionLookupTable(LOOKUP_CAPACITY);
        for (SectionSnapshot snapshot : sections) {
            int slot = SLOT_ALLOCATOR.slotFor(snapshot.key());
            if (slot < 0) {
                throw new IllegalStateException("Missing stable GPU slot for " + snapshot.key());
            }
            lookup.put(snapshot.key().x(), snapshot.key().y(), snapshot.key().z(), slot);
            int voxelOffset = VOXEL_BASE_WORD + slot * SectionVoxelData.VOXEL_COUNT;
            int[] materialIds = snapshot.voxels().copyMaterialIds();
            for (int voxel = 0; voxel < materialIds.length; voxel++) {
                putWord(buffer, voxelOffset + voxel, materialIds[voxel]);
            }
        }
        lookup.writeTo(buffer, LOOKUP_BASE_WORD);
        lastLookupSize = lookup.size();
        lastLookupMaxProbe = lookup.maxProbe();
        lastLookupLoadFactor = lookup.loadFactor();

        for (int word = SECTION_LIGHT_COUNT_BASE_WORD; word < STATIC_DATA_END_WORD; word++) {
            putWord(buffer, word, 0);
        }

        var materialDefinitions = SceneExtractionBridge.materials().snapshot();
        if (materialDefinitions.size() > MAX_MATERIALS) {
            throw new IllegalStateException(
                    "P8 material table capacity exceeded: " + materialDefinitions.size() + "/" + MAX_MATERIALS
            );
        }
        putWord(buffer, 23, materialDefinitions.size());
        lastEmissiveMaterialCount = 0;
        for (int materialId = 0; materialId < materialDefinitions.size(); materialId++) {
            var material = materialDefinitions.get(materialId);
            int base = MATERIAL_EMISSION_BASE_WORD + materialId * MATERIAL_EMISSION_WORDS_PER_RECORD;
            putWord(buffer, base, Float.floatToRawIntBits(material.emissionR()));
            putWord(buffer, base + 1, Float.floatToRawIntBits(material.emissionG()));
            putWord(buffer, base + 2, Float.floatToRawIntBits(material.emissionB()));
            putWord(buffer, base + 3, Float.floatToRawIntBits(material.emissionLevel() / 15.0f));
            putWord(buffer, base + 4, Float.floatToRawIntBits(material.transmissionR()));
            putWord(buffer, base + 5, Float.floatToRawIntBits(material.transmissionG()));
            putWord(buffer, base + 6, Float.floatToRawIntBits(material.transmissionB()));
            putWord(buffer, base + 7, Float.floatToRawIntBits(material.opacity()));
            putWord(buffer, base + 8, Float.floatToRawIntBits(material.indexOfRefraction()));
            putWord(buffer, base + 9, Float.floatToRawIntBits(material.roughness()));
            putWord(buffer, base + 10, Float.floatToRawIntBits(material.metallic()));
            putWord(buffer, base + 11, material.flags());
            putWord(buffer, base + 12, Float.floatToRawIntBits(material.lightRadiusScale()));
            putWord(buffer, base + 13, Float.floatToRawIntBits(material.lightIntensityScale()));
            putWord(buffer, base + 14, Float.floatToRawIntBits(material.reflectionScale()));
            putWord(buffer, base + 15, material.lightEmitterAnchor());
            if (material.emissionLevel() > 0) {
                lastEmissiveMaterialCount++;
            }
        }

        var lightLists = GpuSectionLightLists.build(
                sections,
                MAX_SECTIONS,
                SLOT_ALLOCATOR::slotFor,
                (GpuSectionLightLists.EmissionResolver) materialId -> {
                    if (materialId < 0 || materialId >= materialDefinitions.size()) {
                        return new GpuSectionLightLists.Emission(0, 0.0f, 0.0f, 0.0f);
                    }
                    var material = materialDefinitions.get(materialId);
                    return new GpuSectionLightLists.Emission(
                            material.emissionLevel(),
                            material.emissionR(),
                            material.emissionG(),
                            material.emissionB(),
                            material.lightRadiusScale(),
                            material.lightIntensityScale(),
                            material.pointLightEmitter(),
                            material.lightEmitterX(),
                            material.lightEmitterY(),
                            material.lightEmitterZ()
                    );
                },
                gameplayRgbLights()
        );

        int[] counts = lightLists.countsBySlot();
        int[][] indices = lightLists.indicesBySlot();
        for (int slot = 0; slot < MAX_SECTIONS; slot++) {
            putWord(buffer, SECTION_LIGHT_COUNT_BASE_WORD + slot, counts[slot]);
            for (int localIndex = 0; localIndex < counts[slot]; localIndex++) {
                putWord(
                        buffer,
                        SECTION_LIGHT_INDEX_BASE_WORD + slot * GpuSectionLightLists.MAX_LIGHTS_PER_SECTION + localIndex,
                        indices[slot][localIndex]
                );
            }
        }

        List<GpuSectionLightLists.PointLight> lights = lightLists.lights();
        for (int lightIndex = 0; lightIndex < lights.size(); lightIndex++) {
            GpuSectionLightLists.PointLight light = lights.get(lightIndex);
            int base = LIGHT_DATA_BASE_WORD + lightIndex * LIGHT_WORDS_PER_RECORD;
            putWord(buffer, base, Float.floatToRawIntBits(light.x()));
            putWord(buffer, base + 1, Float.floatToRawIntBits(light.y()));
            putWord(buffer, base + 2, Float.floatToRawIntBits(light.z()));
            putWord(buffer, base + 3, Float.floatToRawIntBits(light.radius()));
            putWord(buffer, base + 4, Float.floatToRawIntBits(light.r()));
            putWord(buffer, base + 5, Float.floatToRawIntBits(light.g()));
            putWord(buffer, base + 6, Float.floatToRawIntBits(light.b()));
            float encodedIntensity = light.pointEmitter()
                    ? -Math.max(light.intensity(), Float.MIN_NORMAL)
                    : light.intensity();
            putWord(buffer, base + 7, Float.floatToRawIntBits(encodedIntensity));
        }

        lastLightCount = lights.size();
        lastMaxLightsPerSection = lightLists.maxLightsInSection();
        lastPopulatedLightLists = lightLists.populatedLists();
        if (RendererSettings.renderProfile() == RendererSettings.RenderProfile.MINECRAFT_RGB) {
            TotemLumenClient.LOGGER.info(
                    "RGB world lights uploaded: fieldRevision={}, gpuLights={}, sourceSections={}",
                    ClientGameplayLightField.revision(),
                    gameplayRgbLights().size(),
                    ClientGameplayLightField.snapshotForGpu(
                            Minecraft.getInstance().level.dimension().identifier().toString()
                    ).size()
            );
        }
    }

    /**
     * Converts the RGB world field into the same GPU point-light records used by the main
     * lighting pass. The nearest cells are retained so the field participates in scene lighting
     * without exhausting the existing global-light budget.
     */
    private static void packHeldLights(ByteBuffer buffer, List<ClientHeldLightState.Light> lights) {
        for (int index = 0; index < GpuSectionLightLists.RESERVED_DYNAMIC_LIGHTS; index++) {
            int base = HELD_LIGHT_BASE_WORD + index * LIGHT_WORDS_PER_RECORD;
            if (index >= lights.size()) {
                for (int word = 0; word < LIGHT_WORDS_PER_RECORD; word++) putWord(buffer, base + word, 0);
                continue;
            }
            ClientHeldLightState.Light light = lights.get(index);
            putWord(buffer, base, Float.floatToRawIntBits((float) light.x()));
            putWord(buffer, base + 1, Float.floatToRawIntBits((float) light.y()));
            putWord(buffer, base + 2, Float.floatToRawIntBits((float) light.z()));
            putWord(buffer, base + 3, Float.floatToRawIntBits(light.radius()));
            putWord(buffer, base + 4, Float.floatToRawIntBits(light.red()));
            putWord(buffer, base + 5, Float.floatToRawIntBits(light.green()));
            putWord(buffer, base + 6, Float.floatToRawIntBits(light.blue()));
            putWord(buffer, base + 7, Float.floatToRawIntBits(1.35f));
        }
    }

    private static List<GpuSectionLightLists.PointLight> gameplayRgbLights() {
        if (RendererSettings.renderProfile() != RendererSettings.RenderProfile.MINECRAFT_RGB) {
            return List.of();
        }
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || client.player == null) {
            return List.of();
        }
        String dimension = client.level.dimension().identifier().toString();
        List<ClientGameplayLightField.GpuSection> field =
                ClientGameplayLightField.snapshotForGpu(dimension);
        if (field.isEmpty()) {
            return List.of();
        }
        PriorityQueue<GpuRgbCandidate> nearest = new PriorityQueue<>(
                192,
                java.util.Comparator.comparingDouble(GpuRgbCandidate::distanceSquared).reversed()
        );
        for (ClientGameplayLightField.GpuSection section : field) {
            char[] values = section.values();
            for (int index = 0; index < values.length; index++) {
                int packed = values[index];
                int maximum = PackedRgbLight.maxChannel(packed);
                if (maximum <= 0) {
                    continue;
                }
                int x = section.x() * 16 + (index & 15);
                int y = section.y() * 16 + ((index >>> 8) & 15);
                int z = section.z() * 16 + ((index >>> 4) & 15);
                double dx = x + 0.5 - client.player.getX();
                double dy = y + 0.5 - client.player.getY();
                double dz = z + 0.5 - client.player.getZ();
                GpuSectionLightLists.PointLight light = new GpuSectionLightLists.PointLight(
                        x + 0.5f,
                        y + 0.5f,
                        z + 0.5f,
                        Math.max(2.0f, maximum + 0.5f),
                        Math.min(2.0f, maximum / 15.0f * 1.35f),
                        PackedRgbLight.hueRed(packed) / 15.0f,
                        PackedRgbLight.hueGreen(packed) / 15.0f,
                        PackedRgbLight.hueBlue(packed) / 15.0f,
                        x,
                        y,
                        z,
                        true
                );
                GpuRgbCandidate candidate = new GpuRgbCandidate(
                        light,
                        dx * dx + dy * dy + dz * dz
                );
                if (nearest.size() < 192) {
                    nearest.add(candidate);
                } else if (candidate.distanceSquared() < nearest.peek().distanceSquared()) {
                    nearest.poll();
                    nearest.add(candidate);
                }
            }
        }
        return nearest.stream()
                .sorted(java.util.Comparator.comparingDouble(GpuRgbCandidate::distanceSquared))
                .map(GpuRgbCandidate::light)
                .toList();
    }

    private record GpuRgbCandidate(
            GpuSectionLightLists.PointLight light,
            double distanceSquared
    ) {
    }

    private static float[][] cameraBasis(FrameSnapshot frame) {
        return new float[][]{
                rotate(frame, 1.0f, 0.0f, 0.0f),
                rotate(frame, 0.0f, 1.0f, 0.0f),
                rotate(frame, 0.0f, 0.0f, -1.0f)
        };
    }

    private static float[] rotate(FrameSnapshot frame, float vx, float vy, float vz) {
        float qx = frame.rotationX();
        float qy = frame.rotationY();
        float qz = frame.rotationZ();
        float qw = frame.rotationW();
        float tx = 2.0f * (qy * vz - qz * vy);
        float ty = 2.0f * (qz * vx - qx * vz);
        float tz = 2.0f * (qx * vy - qy * vx);
        float rx = vx + qw * tx + (qy * tz - qz * ty);
        float ry = vy + qw * ty + (qz * tx - qx * tz);
        float rz = vz + qw * tz + (qx * ty - qy * tx);
        float length = (float) Math.sqrt(rx * rx + ry * ry + rz * rz);
        if (length < 0.000001f) return new float[]{vx, vy, vz};
        return new float[]{rx / length, ry / length, rz / length};
    }

    private static void putVec3(ByteBuffer buffer, int base, float[] value) {
        putWord(buffer, base, Float.floatToRawIntBits(value[0]));
        putWord(buffer, base + 1, Float.floatToRawIntBits(value[1]));
        putWord(buffer, base + 2, Float.floatToRawIntBits(value[2]));
    }

    private static void putWord(ByteBuffer buffer, int wordIndex, int value) {
        buffer.putInt(wordIndex * Integer.BYTES, value);
    }

    private static void flushTail(VulkanOwnedBuffer upload, long offset, long bytes) {
        if (offset >= 0L && bytes > 0L) upload.flush(offset, bytes);
    }

    private static void recordCommands(
            VkCommandBuffer commandBuffer,
            Resources r,
            int uploadBytes,
            int renderWidth,
            int renderHeight
    ) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkBufferCopy.Buffer uploadCopy = VkBufferCopy.calloc(1, stack);
            uploadCopy.get(0).srcOffset(0).dstOffset(0).size(uploadBytes);
            VK10.vkCmdCopyBuffer(commandBuffer, r.upload.vkBuffer(), r.scene.vkBuffer(), uploadCopy);

            // Moving hand lights occupy a tiny dedicated tail; static voxels and per-section
            // lists remain untouched, avoiding full-scene uploads or temporal-history resets.
            copyTail(commandBuffer, r.upload.vkBuffer(), r.scene.vkBuffer(),
                    HELD_LIGHT_BYTE_OFFSET, HELD_LIGHT_COPY_BYTES);

            if (P17DynamicEntityGpuUploader.consumeCopyPending()) {
                copyTail(
                        commandBuffer,
                        r.upload.vkBuffer(),
                        r.scene.vkBuffer(),
                        P17DynamicEntityGpuUploader.lastContiguousByteOffset(),
                        P17DynamicEntityGpuUploader.lastContiguousCopyBytes()
                );
            }

            // 先讓上傳與先前的 shader 寫入對 compute 可見，運算完成後再讓複製指令讀取像素。缺少任一方向的同步都可能顯示舊值。
            VkBufferMemoryBarrier.Buffer uploadToCompute = VkBufferMemoryBarrier.calloc(1, stack);
            uploadToCompute.get(0)
                    .sType$Default()
                    .srcAccessMask(VK10.VK_ACCESS_TRANSFER_WRITE_BIT | VK10.VK_ACCESS_SHADER_WRITE_BIT)
                    .dstAccessMask(VK10.VK_ACCESS_SHADER_READ_BIT | VK10.VK_ACCESS_SHADER_WRITE_BIT)
                    .srcQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED)
                    .buffer(r.scene.vkBuffer())
                    .offset(0)
                    .size(r.totalBytes);
            VK10.vkCmdPipelineBarrier(
                    commandBuffer,
                    VK10.VK_PIPELINE_STAGE_TRANSFER_BIT | VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    0, null, uploadToCompute, null
            );

            VK10.vkCmdBindPipeline(commandBuffer, VK10.VK_PIPELINE_BIND_POINT_COMPUTE, r.program.pipeline());
            VK10.vkCmdBindDescriptorSets(
                    commandBuffer,
                    VK10.VK_PIPELINE_BIND_POINT_COMPUTE,
                    r.program.pipelineLayout(),
                    0,
                    stack.longs(r.program.descriptorSet()),
                    null
            );
            VK10.vkCmdDispatch(commandBuffer, (renderWidth + 7) / 8, (renderHeight + 7) / 8, 1);

            long pixelOffset = (long) r.pixelBaseWord * Integer.BYTES;
            VkBufferMemoryBarrier.Buffer computeToCopy = VkBufferMemoryBarrier.calloc(1, stack);
            computeToCopy.get(0)
                    .sType$Default()
                    .srcAccessMask(VK10.VK_ACCESS_SHADER_WRITE_BIT)
                    .dstAccessMask(VK10.VK_ACCESS_TRANSFER_READ_BIT)
                    .srcQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED)
                    .buffer(r.scene.vkBuffer())
                    .offset(pixelOffset)
                    .size((long) renderWidth * HybridTerrainPolicy.outputRows(renderHeight, HybridTerrainPolicy.ENABLED) * Integer.BYTES);
            VK10.vkCmdPipelineBarrier(
                    commandBuffer,
                    VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    VK10.VK_PIPELINE_STAGE_TRANSFER_BIT,
                    0, null, computeToCopy, null
            );

            VkImageMemoryBarrier.Buffer imageForCopy = VkImageMemoryBarrier.calloc(1, stack);
            imageForCopy.get(0)
                    .sType$Default()
                    .srcAccessMask(ready ? VK10.VK_ACCESS_SHADER_READ_BIT : 0)
                    .dstAccessMask(VK10.VK_ACCESS_TRANSFER_WRITE_BIT)
                    .oldLayout(VK10.VK_IMAGE_LAYOUT_GENERAL)
                    .newLayout(VK10.VK_IMAGE_LAYOUT_GENERAL)
                    .srcQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED)
                    .image(r.vkImage);
            imageForCopy.get(0).subresourceRange()
                    .aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(1).baseArrayLayer(0).layerCount(1);
            VK10.vkCmdPipelineBarrier(
                    commandBuffer,
                    ready ? VK10.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT : VK10.VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,
                    VK10.VK_PIPELINE_STAGE_TRANSFER_BIT,
                    0, null, null, imageForCopy
            );

            VkBufferImageCopy.Buffer copy = VkBufferImageCopy.calloc(1, stack);
            copy.get(0)
                    .bufferOffset(pixelOffset)
                    .bufferRowLength(renderWidth)
                    .bufferImageHeight(HybridTerrainPolicy.outputRows(renderHeight, HybridTerrainPolicy.ENABLED));
            copy.get(0).imageSubresource()
                    .aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT)
                    .mipLevel(0).baseArrayLayer(0).layerCount(1);
            copy.get(0).imageOffset().set(0, 0, 0);
            copy.get(0).imageExtent().set(renderWidth,
                    HybridTerrainPolicy.outputRows(renderHeight, HybridTerrainPolicy.ENABLED), 1);
            VK10.vkCmdCopyBufferToImage(
                    commandBuffer, r.scene.vkBuffer(), r.vkImage,
                    VK10.VK_IMAGE_LAYOUT_GENERAL, copy
            );

            VkImageMemoryBarrier.Buffer imageReady = VkImageMemoryBarrier.calloc(1, stack);
            imageReady.get(0)
                    .sType$Default()
                    .srcAccessMask(VK10.VK_ACCESS_TRANSFER_WRITE_BIT)
                    .dstAccessMask(VK10.VK_ACCESS_SHADER_READ_BIT)
                    .oldLayout(VK10.VK_IMAGE_LAYOUT_GENERAL)
                    .newLayout(VK10.VK_IMAGE_LAYOUT_GENERAL)
                    .srcQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED)
                    .image(r.vkImage);
            imageReady.get(0).subresourceRange()
                    .aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(1).baseArrayLayer(0).layerCount(1);
            VK10.vkCmdPipelineBarrier(
                    commandBuffer,
                    VK10.VK_PIPELINE_STAGE_TRANSFER_BIT,
                    VK10.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                    0, null, null, imageReady
            );
        }
    }

    private static void destroyResourcesIfSafe() {
        // 世界切換或尺寸改變都可能要求重建。仍有命令在飛行時保留整組資源，等完成回呼後再解除場景綁定與釋放。
        if (resources == null || inFlight) return;
        Resources old = resources;
        resources = null;
        P12FullBasePipeline.detach(old.scene);
        closeQuietly(old.view);
        closeQuietly(old.texture);
        closeQuietly(old.program);
        closeQuietly(old.upload);
        closeQuietly(old.scene);
        closeQuietly(old.commandPool);
        resetSceneSlots();
        ready = false;
        sceneUploadRequired = true;
        sceneSignature = Long.MIN_VALUE;
        lastSubmittedFrame = -1;
        dimensionId = null;
        lastSettingsRevision = Long.MIN_VALUE;
        lastRgbFieldRevision = Long.MIN_VALUE;
        activeRenderWidth = 0;
        activeRenderHeight = 0;
        worldTakeoverLogged = false;
    }

    private static void copyTail(
            VkCommandBuffer commandBuffer,
            long sourceBuffer,
            long destinationBuffer,
            long offset,
            long bytes
    ) {
        if (offset < 0L || bytes <= 0L) return;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkBufferCopy.Buffer copy = VkBufferCopy.calloc(1, stack);
            copy.get(0)
                    .srcOffset(offset)
                    .dstOffset(offset)
                    .size(bytes);
            VK10.vkCmdCopyBuffer(commandBuffer, sourceBuffer, destinationBuffer, copy);
        }
    }

    private static void closeQuietly(AutoCloseable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (Exception exception) {
            TotemLumenClient.LOGGER.warn("Failed to close P12 one-bounce GI resource", exception);
        }
    }

    private static final class Resources {
        final int width;
        final int height;
        final int history0BaseWord;
        final int history1BaseWord;
        final int pixelBaseWord;
        final int pixelBytes;
        final int totalBytes;
        final VulkanOwnedBuffer upload;
        final VulkanOwnedBuffer scene;
        final VulkanComputeProgram program;
        final VulkanFrameCommandPool commandPool;
        final GpuTexture texture;
        final GpuTextureView view;
        final long vkImage;
        FrameSnapshot outputFrame;
        int outputRayDistance;

        private Resources(
                int width,
                int height,
                int history0BaseWord,
                int history1BaseWord,
                int pixelBaseWord,
                int pixelBytes,
                int totalBytes,
                VulkanOwnedBuffer upload,
                VulkanOwnedBuffer scene,
                VulkanComputeProgram program,
                VulkanFrameCommandPool commandPool,
                GpuTexture texture,
                GpuTextureView view,
                long vkImage
        ) {
            this.width = width;
            this.height = height;
            this.history0BaseWord = history0BaseWord;
            this.history1BaseWord = history1BaseWord;
            this.pixelBaseWord = pixelBaseWord;
            this.pixelBytes = pixelBytes;
            this.totalBytes = totalBytes;
            this.upload = upload;
            this.scene = scene;
            this.program = program;
            this.commandPool = commandPool;
            this.texture = texture;
            this.view = view;
            this.vkImage = vkImage;
        }

        int historyBaseWord(int index) {
            return index == 0 ? history0BaseWord : history1BaseWord;
        }

        static Resources create(VulkanDevice device, int width, int height) {
            int pixelCount = Math.multiplyExact(width, height);
            int historyWords = Math.multiplyExact(pixelCount, HISTORY_RECORD_WORDS);
            int history0BaseWord = STATIC_DATA_END_WORD;
            int history1BaseWord = Math.addExact(history0BaseWord, historyWords);
            int pixelBaseWord = Math.addExact(history1BaseWord, historyWords);
            int outputRows = HybridTerrainPolicy.outputRows(height, HybridTerrainPolicy.ENABLED);
            int outputWords = Math.multiplyExact(width, outputRows);
            int pixelBytes = Math.multiplyExact(outputWords, Integer.BYTES);
            int totalWords = Math.addExact(pixelBaseWord, outputWords);
            int totalBytes = Math.multiplyExact(totalWords, Integer.BYTES);

            VulkanOwnedBuffer upload = null;
            VulkanOwnedBuffer scene = null;
            VulkanComputeProgram program = null;
            VulkanFrameCommandPool commandPool = null;
            GpuTexture texture = null;
            GpuTextureView view = null;
            try {
                upload = VulkanOwnedBuffer.createUpload(device, totalBytes);
                scene = VulkanOwnedBuffer.createStorage(device, totalBytes);
                program = VulkanComputeProgram.create(device, "totem_lumen_p12_one_bounce_gi.comp", VoxelRayTracingShader.SOURCE, scene);
                commandPool = new VulkanFrameCommandPool(device);
                texture = RenderSystem.getDevice().createTexture(
                        "Totem Lumen P12 one-bounce GI target",
                        GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                        GpuFormat.RGBA8_UNORM,
                        width, outputRows, 1, 1
                );
                view = RenderSystem.getDevice().createTextureView(texture);
                if (!(texture instanceof VulkanGpuTexture vulkanTexture)) {
                    throw new IllegalStateException("P12 one-bounce GI target is not backed by VulkanGpuTexture");
                }
                return new Resources(
                        width,
                        height,
                        history0BaseWord,
                        history1BaseWord,
                        pixelBaseWord,
                        pixelBytes,
                        totalBytes,
                        upload,
                        scene,
                        program,
                        commandPool,
                        texture,
                        view,
                        vulkanTexture.vkImage()
                );
            } catch (Throwable failure) {
                // Program creation may already have started asynchronous P12/P16 binding.
                P12FullBasePipeline.detach(scene);
                closeQuietly(view);
                closeQuietly(texture);
                closeQuietly(program);
                closeQuietly(upload);
                closeQuietly(scene);
                closeQuietly(commandPool);
                throw failure;
            }
        }
    }
}
