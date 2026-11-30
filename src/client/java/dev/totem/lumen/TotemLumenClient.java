package dev.totem.lumen;

import com.mojang.blaze3d.platform.InputConstants;
import dev.totem.lumen.gui.TotemLumenVideoSettingsIntegration;
import dev.totem.lumen.gui.TotemLumenVideoSettingsScreen;
import dev.totem.lumen.gui.ClientServerLightingViewState;
import dev.totem.lumen.integration.ClientLightingWorldRules;
import dev.totem.lumen.integration.ClientGameplayLightField;
import dev.totem.lumen.integration.ClientGameplayLightPredictor;
import dev.totem.lumen.integration.ClientHeldLightState;
import dev.totem.lumen.integration.ClientHeldLightField;
import dev.totem.lumen.integration.EntityRenderGeometryCache;
import dev.totem.lumen.integration.FluidRenderGeometryCache;
import dev.totem.lumen.integration.LabPbrTextureRegistry;
import dev.totem.lumen.integration.MinecraftBlockModelMeshResolver;
import dev.totem.lumen.integration.P13EnvironmentCapture;
import dev.totem.lumen.integration.RgbLatencyDiagnostics;
import dev.totem.lumen.integration.SceneExtractionBridge;
import dev.totem.lumen.integration.NetherRgbSectionRefresh;
import dev.totem.lumen.integration.RasterLightingScene;
import dev.totem.lumen.integration.RasterLightingRenderer;
import dev.totem.lumen.integration.RasterMaterialCapture;
import dev.totem.lumen.integration.VanillaRgbLighting;
import dev.totem.lumen.network.GameplayLightSectionsPayload;
import dev.totem.lumen.network.LightingWorldRulesPayload;
import dev.totem.lumen.network.HeldLightsPayload;
import dev.totem.lumen.network.HeldLightPolicyPayload;
import dev.totem.lumen.network.ServerLightingViewPackets;
import dev.totem.lumen.render.CompileProgressHud;
import dev.totem.lumen.render.RendererBootstrap;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.gui.screens.TitleScreen;
import dev.totem.lumen.render.RendererCompileProgressNotifier;
import dev.totem.lumen.render.RendererSettings;
import dev.totem.lumen.vulkan.P5StableLookupRenderer;
import dev.totem.lumen.vulkan.P5WorldDebugComposite;
import dev.totem.lumen.vulkan.VulkanComputeProgram;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.loader.api.FabricLoader;
import dev.totem.lumen.integration.LumiaPreparation;
import dev.totem.lumen.integration.LumiaScene;
import net.minecraft.client.KeyMapping;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class TotemLumenClient implements ClientModInitializer {
    public static final String MOD_ID = "totem-lumen";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static KeyMapping cycleRenderProfile;
    private static KeyMapping cycleDebugMode;
    private static KeyMapping cyclePerformanceProbe;
    private static boolean rendererRuntimeFailed;
    private static volatile RendererSettings.RenderProfile lastRenderProfile;

    /** Section meshes still carry Lumia metadata until the tick that replaces the view area. */
    public static boolean hasLumiaTerrainMeshes() {
        return lastRenderProfile == RendererSettings.RenderProfile.LUMIA;
    }

    public static boolean scrollRenderProfile(int steps) {
        if (steps == 0 || cycleRenderProfile == null || !cycleRenderProfile.isDown()) {
            return false;
        }
        var profile = RendererSettings.cycleRenderProfile(steps);
        net.minecraft.client.Minecraft.getInstance().player.sendOverlayMessage(
                TotemLumenVideoSettingsScreen.renderProfileLabel(profile)
        );
        return true;
    }

    @Override
    public void onInitializeClient() {
        dev.totem.lumen.integration.IntegratedNetherChunkWarmup.register();
        LOGGER.info("Initializing Totem Lumen");
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
            // The development client otherwise pauses the integrated server as soon as the
            // window loses focus, which can freeze RGB propagation while the client is being
            // launched or inspected. Keep release clients on vanilla behaviour.
            if (FabricLoader.getInstance().isDevelopmentEnvironment()) {
                client.options.pauseOnLostFocus = false;
                LOGGER.info("Development client: pause-on-lost-focus disabled for RGB propagation testing");
            }
        });
        RendererSettings.initialize();
        lastRenderProfile = RendererSettings.renderProfile();

        ClientPlayNetworking.registerGlobalReceiver(LightingWorldRulesPayload.TYPE, (payload, context) -> {
            if (ClientLightingWorldRules.apply(payload.rules(), payload.tuning())) {
                SceneExtractionBridge.refreshLightingWorldRules();
                if (RasterLightingScene.active()) RasterLightingScene.requestRefresh();
                if (RendererSettings.renderProfile() == RendererSettings.RenderProfile.MINECRAFT_RGB) ClientGameplayLightPredictor.requestRebuild();
            }
            LOGGER.info(
                    "Applied {} server-authoritative lighting world rule(s)",
                    payload.rules().size()
            );
        });
        ClientPlayNetworking.registerGlobalReceiver(HeldLightPolicyPayload.TYPE, (payload, context) ->
                ClientHeldLightState.setEnabled(payload.enabled()));
        ClientPlayNetworking.registerGlobalReceiver(HeldLightsPayload.TYPE, (payload, context) ->
                ClientHeldLightState.apply(payload)
        );
        ClientPlayNetworking.registerGlobalReceiver(GameplayLightSectionsPayload.TYPE, (payload, context) ->
                ClientGameplayLightField.apply(payload)
        );
        ClientPlayNetworking.registerGlobalReceiver(ServerLightingViewPackets.Summary.TYPE,
                (payload, context) -> ClientServerLightingViewState.apply(payload));
        ClientPlayNetworking.registerGlobalReceiver(ServerLightingViewPackets.Page.TYPE,
                (payload, context) -> ClientServerLightingViewState.apply(payload));
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            if (client.level != null) {
                String dimensionId = client.level.dimension().identifier().toString();
                ClientGameplayLightField.setActiveDimension(dimensionId);
                FluidRenderGeometryCache.setActiveDimension(dimensionId);
            }
        });
        ClientPlayConnectionEvents.DISCONNECT.register((listener, client) -> {
            // This callback can run on Netty. Raster scene/GPU cleanup belongs to the
            // client tick/level-change/CLIENT_STOPPING hooks, never this network callback.
            if (ClientLightingWorldRules.reset()) {
                LOGGER.info("Cleared server-authoritative lighting world rules after disconnect");
            }
            ClientGameplayLightField.clear();
            ClientHeldLightState.clear();
            ClientServerLightingViewState.clear();
            ClientGameplayLightPredictor.clear();
            FluidRenderGeometryCache.clear();
            EntityRenderGeometryCache.clear();
            RendererCompileProgressNotifier.reset();
        });

        KeyMapping.Category lightingCategory = KeyMapping.Category.register(
                Identifier.fromNamespaceAndPath(MOD_ID, "lighting")
        );
        cycleRenderProfile = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.totem-lumen.cycle_render_profile", InputConstants.Type.KEYBOARD,
                InputConstants.UNKNOWN.getValue(), lightingCategory
        ));
        KeyMapping.Category debugCategory = KeyMapping.Category.register(
                Identifier.fromNamespaceAndPath(MOD_ID, "debug")
        );
        cycleDebugMode = KeyMappingHelper.registerKeyMapping(
                new KeyMapping(
                        "key.totem-lumen.cycle_debug_mode",
                        InputConstants.Type.KEYBOARD,
                        InputConstants.KEY_F8,
                        debugCategory
                )
        );
        cyclePerformanceProbe = KeyMappingHelper.registerKeyMapping(
                new KeyMapping(
                        "key.totem-lumen.cycle_performance_probe",
                        InputConstants.Type.KEYBOARD,
                        InputConstants.KEY_F9,
                        debugCategory
                )
        );

        TotemLumenVideoSettingsIntegration.initialize();
        RendererBootstrap.initialize();
        // Register the environment capture first so its END_EXTRACTION callback runs before the
        // scene bridge constructs the immutable FrameSnapshot for the same frame.
        P13EnvironmentCapture.initialize();
        SceneExtractionBridge.initialize();
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> {
            ClientHeldLightField.clear();
            RasterLightingScene.clear();
            LumiaScene.close();
            RasterLightingRenderer.resetPreparation();
        });
        ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> {
            RasterLightingScene.onChunkChanged(level, chunk.getPos().x(), chunk.getPos().z());
            ClientHeldLightField.chunkChanged(level, chunk.getPos().x(), chunk.getPos().z());
            if (RendererSettings.renderProfile() == RendererSettings.RenderProfile.MINECRAFT_RGB) ClientGameplayLightPredictor.onChunkLoaded(level, chunk);
        });
        ClientChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            RasterLightingScene.onChunkChanged(level, chunk.getPos().x(), chunk.getPos().z());
            ClientHeldLightField.chunkChanged(level, chunk.getPos().x(), chunk.getPos().z());
            if (RendererSettings.renderProfile() == RendererSettings.RenderProfile.MINECRAFT_RGB) ClientGameplayLightPredictor.onChunkUnloaded(level, chunk);
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            dev.totem.lumen.vulkan.VulkanDeferredDestruction.drain();
            LumiaPreparation.tick();
            RasterLightingRenderer.tickPreparation();
            RendererBootstrap.tick();
            RendererSettings.RenderProfile renderProfile = RendererSettings.renderProfile();
            if (renderProfile != lastRenderProfile) {
                ClientHeldLightField.clear();
                ClientGameplayLightPredictor.clear();
                RasterLightingScene.clear();
                LumiaScene.close();
                RasterLightingRenderer.resetPreparation();
                if (client.level != null && (renderProfile == RendererSettings.RenderProfile.LUMIA
                        || lastRenderProfile == RendererSettings.RenderProfile.LUMIA)) {
                    // Reset section tracking before vanilla replaces the view area during extraction.
                    client.levelExtractor.allChanged();
                }
                if (client.level != null && (renderProfile == RendererSettings.RenderProfile.MINECRAFT_RGB
                        || lastRenderProfile == RendererSettings.RenderProfile.MINECRAFT_RGB)) {
                    ClientGameplayLightPredictor.onProfileChanged(client.level, client.player);
                }
                lastRenderProfile = renderProfile;
            }
            if (client.level != null) {
                String dimensionId = client.level.dimension().identifier().toString();
                ClientGameplayLightField.setActiveDimension(dimensionId);
                FluidRenderGeometryCache.setActiveDimension(dimensionId);
                if (renderProfile == RendererSettings.RenderProfile.MINECRAFT_RGB) {
                    VanillaRgbLighting.updateSkyPalette(client.level);
                    ClientHeldLightField.tick(client);
                }
                if (renderProfile == RendererSettings.RenderProfile.MINECRAFT_RGB) ClientGameplayLightPredictor.tick(client.level, client.player);
                long dirtyEnqueueStart = System.nanoTime();
                var camera = client.getCameraEntity();
                var sectionsToRefresh = camera == null ? ClientGameplayLightField.drainDirtySections(dimensionId, 32)
                        : ClientGameplayLightField.drainDirtySectionsNear(dimensionId, camera.blockPosition(), 32);
                for (ClientGameplayLightField.SectionCoordinate section : sectionsToRefresh) {
                    // Re-extract only sections touched by RGB propagation. This updates the
                    // vanilla surface tint without invalidating the entire compiled world.
                    NetherRgbSectionRefresh.refresh(client, section);
                }
                RgbLatencyDiagnostics.recordDirtyDrain(
                        sectionsToRefresh.size(),
                        ClientGameplayLightField.pendingDirtySectionCount(),
                        ClientGameplayLightField.pendingSkyDirtySectionCount(),
                        System.nanoTime() - dirtyEnqueueStart
                );
                if (!RendererSettings.rendererEnabled() || !RendererSettings.entityRayTracingEnabled()) {
                    EntityRenderGeometryCache.clear();
                }
                EntityRenderGeometryCache.prune(
                        dimensionId,
                        client.level.getGameTime()
                );
            }
            // P14C watches Minecraft's model-set identity independently of block updates so a
            // resource-pack reload schedules bounded section re-extraction even in a static world.
            if (RendererSettings.rendererEnabled()) {
                MinecraftBlockModelMeshResolver.checkModelSetReload();
                LabPbrTextureRegistry.tick(client);
            }
            SceneExtractionBridge.tick();
            RasterLightingScene.tick(client);
            RasterLightingRenderer.tickLifecycle(client);
            RasterMaterialCapture.tickLifecycle(client);
            P5StableLookupRenderer.tickLifecycle(client);
            RendererCompileProgressNotifier.tick(client);

            while (cycleDebugMode.consumeClick()) {
                if (!RendererSettings.rendererEnabled()) continue;
                P5StableLookupRenderer.DebugMode mode = P5StableLookupRenderer.cycleMode();
                if (client.player != null) {
                    client.player.sendSystemMessage(Component.literal("Totem Lumen debug: " + mode.label()));
                }
                LOGGER.info("P5 stable lookup debug mode changed to {}", mode.label());
            }
            while (cyclePerformanceProbe.consumeClick()) {
                if (!RendererSettings.rendererEnabled()) continue;
                P5StableLookupRenderer.DebugMode mode = P5StableLookupRenderer.cyclePerformanceProbeMode();
                if (client.player != null) {
                    client.player.sendSystemMessage(Component.literal(
                            "Totem Lumen perf probe: " + mode.label()
                                    + " — keep camera still until the next result is logged"
                    ));
                }
                LOGGER.info("Totem Lumen performance probe mode changed to {}", mode.label());
            }
        });

        // Submit Totem compute after the immutable frame snapshot has been extracted. This must
        // stay outside LevelRenderer.render(): once world takeover is active that vanilla drawing
        // method is cancelled entirely, while extraction continues every frame.
        LevelExtractionEvents.END_EXTRACTION.register(context -> {
            var client = net.minecraft.client.Minecraft.getInstance();
            if (RendererSettings.rendererEnabled() || RendererSettings.lumiaEnabled()) {
                ClientHeldLightState.capture(client, client.getDeltaTracker().getGameTimeDeltaPartialTick(true));
            }
            // The old P5 world bootstrap is now a zero-GPU compatibility gate.
            P5WorldDebugComposite.runOnceOnRenderThread();

            if (rendererRuntimeFailed || !RendererBootstrap.readyForRendering()) {
                return;
            }

            try {
                P5StableLookupRenderer.runOnRenderThread();
            } catch (Throwable failure) {
                // A renderer bootstrap failure must never prevent the player from entering the
                // world. Disable Totem Lumen rendering for this client session and leave vanilla
                // rendering usable while preserving the failure in the log for diagnosis.
                rendererRuntimeFailed = true;
                LOGGER.error(
                        "Totem Lumen persistent renderer failed during world entry; disabling it for this session so Minecraft can continue",
                        failure
                );
            }
        });

        // World presentation is no longer a HUD overlay. LevelRendererTakeoverMixin presents the
        // latest completed Totem frame into the main world target and skips vanilla level drawing.
        // HUD elements remain a separate later phase, so F1 affects only the HUD.
        net.fabricmc.fabric.api.resource.v1.ResourceLoader.get(net.minecraft.server.packs.PackType.CLIENT_RESOURCES)
                .registerReloadListener(Identifier.fromNamespaceAndPath(MOD_ID, "raster_pipelines"),
                        (net.minecraft.server.packs.resources.ResourceManagerReloadListener) manager -> RasterLightingRenderer.reload());
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (screen instanceof TitleScreen) {
                ScreenEvents.afterExtract(screen).register((current, graphics, x, y, delta) ->
                        CompileProgressHud.draw(graphics));
            }
        });
        HudElementRegistry.addLast(
                Identifier.fromNamespaceAndPath(MOD_ID, "compile_progress"),
                (graphics, deltaTracker) -> {
                    if (net.minecraft.client.Minecraft.getInstance().gui.hud.isHidden()) return;
                    int height = CompileProgressHud.draw(graphics);
                    dev.totem.lumen.render.RasterPreparationHud.draw(graphics, height);
                }
        );

        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            RasterLightingScene.clear();
            LumiaScene.close();
            RasterLightingRenderer.reload();
            RasterMaterialCapture.close();
            RendererCompileProgressNotifier.reset();
            ClientGameplayLightPredictor.clear();
            FluidRenderGeometryCache.clear();
            EntityRenderGeometryCache.clear();
            P5StableLookupRenderer.shutdown();
            dev.totem.lumen.vulkan.VulkanDeferredDestruction.drain();
            VulkanComputeProgram.shutdownPipelineCaches();
        });
    }
}
