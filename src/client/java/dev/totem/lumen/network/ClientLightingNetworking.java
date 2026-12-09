package dev.totem.lumen.network;

import dev.totem.lumen.TotemLumenClient;
import dev.totem.lumen.gui.ClientServerLightingViewState;
import dev.totem.lumen.gui.LightingWrenchScreen;
import dev.totem.lumen.gui.RgbAmbientScreen;
import dev.totem.lumen.item.LightingWrenchItem;
import dev.totem.lumen.integration.ClientGameplayLightField;
import dev.totem.lumen.integration.ClientGameplayLightPredictor;
import dev.totem.lumen.integration.ClientHeldLightState;
import dev.totem.lumen.integration.ClientLightingWorldRules;
import dev.totem.lumen.integration.EntityRenderGeometryCache;
import dev.totem.lumen.integration.FluidRenderGeometryCache;
import dev.totem.lumen.integration.RasterLightingScene;
import dev.totem.lumen.integration.SceneExtractionBridge;
import dev.totem.lumen.render.RendererCompileProgressNotifier;
import dev.totem.lumen.render.RendererSettings;
import dev.totem.lumen.profile.rgb.VanillaRgbLighting;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/** Installs the client receivers and scopes synchronized lighting state to a connection. */
public final class ClientLightingNetworking {
    private ClientLightingNetworking() {}

    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(LightingWrenchPackets.OpenAmbient.TYPE, (payload, context) -> {
            var client = context.client();
            if (client.player != null && LightingWrenchItem.isWrench(client.player.getMainHandItem())
                    && client.gui.screen() == null) {
                client.gui.setScreen(RgbAmbientScreen.selectDimension(client, payload));
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(LightingWrenchPackets.ResetAmbientValue.TYPE, (payload, context) -> {
            if (context.client().gui.screen() instanceof RgbAmbientScreen editor) editor.acceptReset(payload);
        });
        ClientPlayNetworking.registerGlobalReceiver(LightingWrenchPackets.ResetValue.TYPE, (payload, context) -> {
            if (context.client().gui.screen() instanceof LightingWrenchScreen editor) editor.acceptReset(payload);
        });
        ClientPlayNetworking.registerGlobalReceiver(LightingWrenchPackets.Open.TYPE, (payload, context) -> {
            var client = context.client();
            var screen = client.gui.screen();
            if (client.player != null && LightingWrenchItem.isWrench(client.player.getMainHandItem())
                    && (screen == null || screen instanceof LightingWrenchScreen)) {
                client.gui.setScreen(new LightingWrenchScreen(payload));
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(LightingWorldRulesPayload.TYPE,
                (payload, context) -> applyWorldRules(payload));
        ClientPlayNetworking.registerGlobalReceiver(RgbAmbientPayload.TYPE, (payload, context) -> {
            var client = context.client();
            var dimension = client.level == null ? null : client.level.dimension().identifier();
            var previous = dimension == null ? null : ClientLightingWorldRules.ambient(dimension);
            ClientLightingWorldRules.applyAmbient(payload.rules());
            if (dimension != null && !ClientLightingWorldRules.ambient(dimension).equals(previous)
                    && RendererSettings.renderProfile() == RendererSettings.RenderProfile.MINECRAFT_RGB) {
                VanillaRgbLighting.updateSkyPalette(client.level);
                client.levelExtractor.allChanged();
            }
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
        // 離線時清除這次連線的光源、規則與預測。這個回呼可能在網路執行緒上執行，GPU 資源由用戶端生命週期回呼回收。
        ClientPlayConnectionEvents.DISCONNECT.register((listener, client) -> {
            // This callback can run on Netty. Raster scene/GPU cleanup belongs to the
            // client tick/level-change/CLIENT_STOPPING hooks, never this network callback.
            if (ClientLightingWorldRules.reset()) {
                TotemLumenClient.LOGGER.info("Cleared server-authoritative lighting world rules after disconnect");
            }
            ClientGameplayLightField.clear();
            ClientHeldLightState.clear();
            ClientServerLightingViewState.clear();
            ClientGameplayLightPredictor.clear();
            FluidRenderGeometryCache.clear();
            EntityRenderGeometryCache.clear();
            RendererCompileProgressNotifier.reset();
        });
    }

    private static void applyWorldRules(LightingWorldRulesPayload payload) {
        // 伺服器規則改變後，舊材質快照與預測光值可能已經過期；通知正在使用對應資料的繪圖路徑重算。
        if (ClientLightingWorldRules.apply(payload.rules(), payload.tuning())) {
            SceneExtractionBridge.refreshLightingWorldRules();
            if (RasterLightingScene.active()) {
                RasterLightingScene.requestRefresh();
            }
            if (RendererSettings.renderProfile() == RendererSettings.RenderProfile.MINECRAFT_RGB) {
                ClientGameplayLightPredictor.requestRebuild();
            }
        }
        TotemLumenClient.LOGGER.info("Applied {} server-authoritative lighting world rule(s)", payload.rules().size());
    }
}
