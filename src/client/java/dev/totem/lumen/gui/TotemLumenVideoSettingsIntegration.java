package dev.totem.lumen.gui;

import dev.totem.lumen.integration.ClientGameplayLightPredictor;
import dev.totem.lumen.mixin.OptionsSubScreenAccessor;
import dev.totem.lumen.profile.rgb.VanillaRgbLighting;
import dev.totem.lumen.render.RendererSettings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.OptionsList;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import net.minecraft.network.chat.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Injects Totem Lumen controls directly into Minecraft's native "Quality & Performance" section.
 *
 * <p>No separate Totem or rendering category is created. The render-profile selector occupies the
 * first row of the native quality section. Minecraft profile keeps vanilla quality options; Totem
 * Lumen profile filters replaced vanilla renderer controls and inserts Totem-specific RT controls
 * in the same section.</p>
 */
public final class TotemLumenVideoSettingsIntegration {
    private TotemLumenVideoSettingsIntegration() {
    }

    /** Retained as a stable client-init entry point; the actual UI injection is mixin-driven. */
    public static void initialize() {
    }

    public static void addDisplayControls(VideoSettingsScreen screen, OptionsList list) {
        Minecraft client = Minecraft.getInstance();
        Button packs = Button.builder(
                Component.translatable("screen.totem-lumen.server_packs.entry"),
                ignored -> client.gui.setScreen(new ServerLightingPacksScreen(screen))
        ).bounds(0, 0, 310, 20).build();
        list.addBig(packs);
        list.addBig(settingButton(
                () -> Component.translatable("screen.totem-lumen.beta_rendering",
                        Component.translatable(RendererSettings.betaRendering() ? "options.on" : "options.off")),
                RendererSettings::toggleBetaRendering,
                () -> reopenVideoSettings(client, screen)
        ));
    }

    // 依選取的繪圖模式組裝畫質控制項，將操作交給 RendererSettings，選單上可調整的效果才能對應到實際的繪製路徑。
    public static void addQualityControls(
            VideoSettingsScreen screen,
            OptionsList list
    ) {
        Minecraft client = Minecraft.getInstance();

        boolean showPreparation = RendererSettings.betaRendering();
        var profileSlider = new RenderProfileSlider(0, 0, showPreparation ? 310 : 150,
                () -> reopenVideoSettings(client, screen));

        Button diagnosticsButton = Button.builder(
                Component.translatable("screen.totem-lumen.diagnostics"),
                ignored -> client.gui.setScreen(new TotemLumenDiagnosticsScreen(screen))
        ).bounds(0, 0, 150, 20).build();

        if (showPreparation) {
            list.addBig(profileSlider);
            list.addSmall(profileStatusWidget(client, RendererSettings.RenderProfile.TOTEM_LUMEN),
                    profileStatusWidget(client, RendererSettings.RenderProfile.LUMIA));
            list.addBig(diagnosticsButton);
        } else {
            list.addSmall(profileSlider, diagnosticsButton);
        }

        if (RendererSettings.preferredRenderProfile() == RendererSettings.RenderProfile.MINECRAFT_RGB) {
            list.addBig(settingButton(() -> Component.translatable("screen.totem-lumen.rgb.sampling",
                            Component.translatable("screen.totem-lumen.rgb.sampling."
                                    + RendererSettings.rgbSampling().name().toLowerCase(java.util.Locale.ROOT))),
                    RendererSettings::cycleRgbSampling, () -> {
                        if (client.level != null) client.levelExtractor.allChanged();
                    }));
            var transmission = booleanSettingButton("screen.totem-lumen.rgb.material_transmission",
                    RendererSettings::rgbMaterialTransmission, () -> {
                        RendererSettings.toggleRgbMaterialTransmission();
                        ClientGameplayLightPredictor.transmissionChanged();
                    });
            transmission.setTooltip(Tooltip.create(Component.translatable("screen.totem-lumen.rgb.material_transmission.hint")));
            list.addBig(transmission);
            addRgbAmbientControls(client, list);
            return;
        }

        if (RendererSettings.preferredRenderProfile() == RendererSettings.RenderProfile.LUMIA) {
            list.addSmall(settingButton(
                            () -> Component.translatable("screen.totem-lumen.shadow_quality",
                                    Component.translatable(RendererSettings.shadowQuality() == RendererSettings.Quality.LOW
                                            ? "screen.totem-lumen.quality.low" : "screen.totem-lumen.lumia.standard")),
                            () -> RendererSettings.setShadowQuality((RendererSettings.shadowQuality() == RendererSettings.Quality.LOW
                                    ? RendererSettings.Quality.BALANCED : RendererSettings.Quality.LOW).ordinal())),
                    settingButton(() -> Component.translatable("screen.totem-lumen.local_light_quality",
                                    Component.translatable(RendererSettings.localLightQuality() == RendererSettings.LocalLightQuality.OFF
                                            ? "options.off" : "options.on")),
                            () -> RendererSettings.setLocalLightQuality(
                                    RendererSettings.localLightQuality() == RendererSettings.LocalLightQuality.OFF
                                            ? RendererSettings.LocalLightQuality.FULL : RendererSettings.LocalLightQuality.OFF)));
            Button glassReflections = booleanSettingButton("screen.totem-lumen.lumia.glass_reflections",
                    RendererSettings::lumiaGlassReflections, RendererSettings::toggleLumiaGlassReflections);
            Button waterReflections = settingButton(TotemLumenVideoSettingsScreen::waterReflectionsLabel,
                    RendererSettings::toggleWaterReflections);
            Runnable refreshReflections = () -> refreshReflectionControls(glassReflections, waterReflections);
            list.addSmall(settingButton(TotemLumenVideoSettingsScreen::reflectionsEnabledLabel,
                            RendererSettings::toggleReflectionsEnabled, refreshReflections),
                    settingButton(TotemLumenVideoSettingsScreen::entityRayTracingLabel,
                            RendererSettings::toggleEntityRayTracing));
            list.addSmall(booleanSettingButton("screen.totem-lumen.lumia.glass_refraction",
                            RendererSettings::lumiaGlassRefraction, RendererSettings::toggleLumiaGlassRefraction),
                    glassReflections);
            list.addSmall(booleanSettingButton("screen.totem-lumen.lumia.water_lighting",
                            RendererSettings::lumiaWaterLighting, RendererSettings::toggleLumiaWaterLighting),
                    waterReflections);
            refreshReflections.run();
            list.addBig(settingButton(() -> Component.translatable("screen.totem-lumen.lumia.block_shapes",
                            Component.translatable(RendererSettings.detailedBlockShapes()
                                    ? "screen.totem-lumen.lumia.block_shapes.model" : "screen.totem-lumen.lumia.block_shapes.cell")),
                    RendererSettings::toggleDetailedBlockShapes));
            list.addBig(settingButton(() -> {
                int hz = RendererSettings.lumiaSunUpdateHz();
                Component rate = hz == 0
                        ? Component.translatable("screen.totem-lumen.lumia.sun_update_rate.every_frame")
                        : Component.translatable("screen.totem-lumen.lumia.sun_update_rate.hz", hz);
                return Component.translatable("screen.totem-lumen.lumia.sun_update_rate", rate);
            }, RendererSettings::cycleLumiaSunUpdateHz));
            return;
        }

        if (RendererSettings.preferredRenderProfile() != RendererSettings.RenderProfile.TOTEM_LUMEN) {
            return;
        }

        RendererSettingSlider giQualitySlider = settingSlider(
                RendererSettings.GiQuality.values().length - 1,
                () -> RendererSettings.giQuality().ordinal(),
                RendererSettings::setGiQuality,
                index -> TotemLumenVideoSettingsScreen.giQualityLabel(RendererSettings.GiQuality.values()[index])
        );
        RendererSettingSlider shadowQualitySlider = settingSlider(
                RendererSettings.Quality.values().length - 1,
                () -> RendererSettings.shadowQuality().ordinal(),
                RendererSettings::setShadowQuality,
                index -> TotemLumenVideoSettingsScreen.shadowQualityLabel(RendererSettings.Quality.values()[index])
        );
        list.addSmall(giQualitySlider, shadowQualitySlider);

        RendererSettingSlider rayDistanceSlider = settingSlider(
                3,
                () -> rayDistanceIndex(RendererSettings.rayDistance()),
                RendererSettings::setRayDistanceIndex,
                index -> TotemLumenVideoSettingsScreen.rayDistanceLabel(new int[]{32, 64, 96, 128}[index])
        );
        RendererSettingSlider internalResolutionSlider = settingSlider(
                RendererSettings.InternalResolution.values().length - 1,
                () -> RendererSettings.internalResolution().ordinal(),
                RendererSettings::setInternalResolution,
                index -> TotemLumenVideoSettingsScreen.internalResolutionLabel(RendererSettings.InternalResolution.values()[index])
        );
        list.addSmall(rayDistanceSlider, internalResolutionSlider);

        AbstractWidget[] reflectionControls = new AbstractWidget[2];
        Button reflectionsEnabledButton = settingButton(
                TotemLumenVideoSettingsScreen::reflectionsEnabledLabel,
                RendererSettings::toggleReflectionsEnabled,
                () -> refreshReflectionControls(reflectionControls)
        );
        Button waterReflectionsButton = settingButton(
                TotemLumenVideoSettingsScreen::waterReflectionsLabel,
                RendererSettings::toggleWaterReflections
        );
        list.addSmall(reflectionsEnabledButton, waterReflectionsButton);

        Button entityRayTracingButton = settingButton(
                TotemLumenVideoSettingsScreen::entityRayTracingLabel,
                RendererSettings::toggleEntityRayTracing
        );
        Button localLightQualityButton = settingButton(
                TotemLumenVideoSettingsScreen::localLightQualityLabel,
                RendererSettings::cycleLocalLightQuality
        );
        list.addSmall(localLightQualityButton, entityRayTracingButton);

        RendererSettingSlider reflectionBouncesSlider = settingSlider(
                1,
                () -> RendererSettings.reflectionBounces() - 1,
                index -> RendererSettings.setReflectionBounces(index + 1),
                index -> TotemLumenVideoSettingsScreen.reflectionBouncesLabel(index + 1)
        );
        RendererSettingSlider reflectionDistanceSlider = settingSlider(
                2,
                () -> reflectionDistanceIndex(RendererSettings.reflectionDistance()),
                RendererSettings::setReflectionDistanceIndex,
                index -> TotemLumenVideoSettingsScreen.reflectionDistanceLabel(new int[]{16, 32, 64}[index])
        );
        list.addSmall(reflectionBouncesSlider, reflectionDistanceSlider);

        RendererSettingSlider temporalQualitySlider = settingSlider(
                RendererSettings.TemporalQuality.values().length - 1,
                () -> RendererSettings.temporalQuality().ordinal(),
                RendererSettings::setTemporalQuality,
                index -> TotemLumenVideoSettingsScreen.temporalQualityLabel(RendererSettings.TemporalQuality.values()[index])
        );
        RendererSettingSlider denoiseQualitySlider = settingSlider(
                RendererSettings.DenoiseQuality.values().length - 1,
                () -> RendererSettings.denoiseQuality().ordinal(),
                RendererSettings::setDenoiseQuality,
                index -> TotemLumenVideoSettingsScreen.denoiseQualityLabel(RendererSettings.DenoiseQuality.values()[index])
        );
        list.addSmall(temporalQualitySlider, denoiseQualitySlider);

        reflectionControls[0] = reflectionBouncesSlider;
        reflectionControls[1] = reflectionDistanceSlider;

        refreshReflectionControls(reflectionControls);
    }

    private static void addRgbAmbientControls(Minecraft client, OptionsList list) {
        var dimensions = new LinkedHashSet<>(List.of("minecraft:overworld", "minecraft:the_nether", "minecraft:the_end"));
        var connection = client.getConnection();
        if (connection != null) {
            connection.levels().stream().map(key -> key.identifier().toString()).sorted().forEach(dimensions::add);
        }
        for (String id : dimensions) {
            Component name = switch (id) {
                case "minecraft:overworld" -> Component.translatable("screen.totem-lumen.rgb.ambient.overworld");
                case "minecraft:the_nether" -> Component.translatable("screen.totem-lumen.rgb.ambient.nether");
                case "minecraft:the_end" -> Component.translatable("screen.totem-lumen.rgb.ambient.end");
                default -> Component.literal(id);
            };
            String key = "screen.totem-lumen.rgb.ambient";
            list.addBig(new OptionInstance<>(key,
                    OptionInstance.cachedConstantTooltip(Component.translatable(key + ".hint")),
                    (caption, value) -> Component.translatable(key + ".value", caption, name, value),
                    new OptionInstance.IntRange(0, 100, false), RendererSettings.rgbAmbientPercent(id), value -> {
                        RendererSettings.setRgbAmbientPercent(id, value);
                        if (client.level != null && client.level.dimension().identifier().toString().equals(id)) {
                            VanillaRgbLighting.updateSkyPalette(client.level);
                            client.levelExtractor.allChanged();
                        }
                    }));
        }
    }

    private static Button booleanSettingButton(String key, BooleanSupplier enabled, Runnable toggle) {
        return settingButton(() -> Component.translatable(key,
                Component.translatable(enabled.getAsBoolean() ? "options.on" : "options.off")), toggle);
    }

    private static Button settingButton(Supplier<Component> labelSupplier, Runnable action) {
        return settingButton(labelSupplier, action, () -> {
        });
    }

    private static Button settingButton(
            Supplier<Component> labelSupplier,
            Runnable action,
            Runnable afterAction
    ) {
        Button[] buttonRef = new Button[1];
        buttonRef[0] = Button.builder(labelSupplier.get(), ignored -> {
            action.run();
            buttonRef[0].setMessage(labelSupplier.get());
            afterAction.run();
        }).bounds(0, 0, 150, 20).build();
        return buttonRef[0];
    }

    private static RendererSettingSlider settingSlider(
            int maximumIndex,
            java.util.function.IntSupplier currentIndex,
            java.util.function.IntConsumer applyIndex,
            java.util.function.Function<Integer, Component> label
    ) {
        return new RendererSettingSlider(0, 0, 150, 20, maximumIndex, currentIndex, applyIndex, label);
    }

    private static void refreshReflectionControls(AbstractWidget... controls) {
        boolean enabled = RendererSettings.reflectionsEnabled();
        for (AbstractWidget control : controls) {
            if (control != null) control.active = enabled;
        }
    }

    private static int rayDistanceIndex(int value) {
        return value <= 32 ? 0 : value <= 64 ? 1 : value <= 96 ? 2 : 3;
    }

    private static int reflectionDistanceIndex(int value) {
        return value <= 16 ? 0 : value <= 32 ? 1 : 2;
    }

    private static StringWidget profileStatusWidget(Minecraft client, RendererSettings.RenderProfile profile) {
        return new StringWidget(150, 20, RenderProfileSlider.preparationMessage(profile), client.font) {
            @Override
            public Component getMessage() {
                return RenderProfileSlider.preparationMessage(profile);
            }
        };
    }

    private static void reopenVideoSettings(
            Minecraft client,
            VideoSettingsScreen screen
    ) {
        OptionsSubScreenAccessor accessor = (OptionsSubScreenAccessor) screen;
        client.gui.setScreen(new VideoSettingsScreen(
                accessor.totemLumen$getLastScreen(),
                client,
                accessor.totemLumen$getOptions()
        ));
    }
}
