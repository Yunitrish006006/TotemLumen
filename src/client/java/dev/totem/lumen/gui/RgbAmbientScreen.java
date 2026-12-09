package dev.totem.lumen.gui;

import dev.totem.lumen.item.LightingWrenchItem;
import dev.totem.lumen.network.LightingWrenchPackets;
import dev.totem.lumen.world.RgbAmbient;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.resources.Identifier;
import net.minecraft.network.chat.Component;

import java.util.UUID;
import java.util.function.IntConsumer;

/** Edits one dimension in the held wrench's lighting pack. */
public final class RgbAmbientScreen extends Screen {
    // The chooser can reopen the same dimension within a single server editing session.
    private static int nextResetRequestId;
    private Integer pendingResetRequestId;
    private Button previewButton;
    private final Screen parent;
    private final UUID session;
    private final Identifier dimension;
    private int percent;
    private int red;
    private int green;
    private int blue;

    public static Screen selectDimension(Minecraft client, LightingWrenchPackets.OpenAmbient target) {
        return new OptionsSubScreen(null, client.options, Component.translatable("screen.totem-lumen.wrench.ambient")) {
            @Override
            protected void addOptions() {
                for (var id : target.dimensions().keySet().stream().sorted().toList()) {
                    Component name = switch (id.toString()) {
                        case "minecraft:overworld" -> Component.translatable("screen.totem-lumen.rgb.ambient.overworld");
                        case "minecraft:the_nether" -> Component.translatable("screen.totem-lumen.rgb.ambient.nether");
                        case "minecraft:the_end" -> Component.translatable("screen.totem-lumen.rgb.ambient.end");
                        default -> Component.literal(id.toString());
                    };
                    var title = Component.translatable("screen.totem-lumen.rgb.ambient.dimension", name);
                    list.addBig(Button.builder(name, button -> minecraft.gui.setScreen(new RgbAmbientScreen(
                            this, title, target.session(), id, target.dimensions().get(id)))).width(310).build());
                }
            }

            @Override
            public boolean isPauseScreen() {
                return false;
            }

            @Override
            public void tick() {
                if (!holdingWrench(minecraft)) onClose();
            }
        };
    }

    private static boolean holdingWrench(Minecraft client) {
        return client.player != null && LightingWrenchItem.isWrench(client.player.getMainHandItem());
    }

    private RgbAmbientScreen(Screen parent, Component title, UUID session, Identifier dimension, RgbAmbient initial) {
        super(title);
        this.parent = parent;
        this.session = session;
        this.dimension = dimension;
        loadAmbient(initial);
    }

    private void loadAmbient(RgbAmbient ambient) {
        percent = ambient.percent();
        int color = ambient.color();
        red = (color >> 8) & 15;
        green = (color >> 4) & 15;
        blue = color & 15;
    }

    @Override
    protected void init() {
        int w = Math.min(250, width - 20);
        int x = (width - w) / 2;
        int y = height / 2 - 70;
        addSlider(x, y, w, "screen.totem-lumen.rgb.ambient.intensity", 100, percent, v -> percent = v);
        addSlider(x, y + 22, w, "screen.totem-lumen.rule_editor.red", 15, red, v -> red = v);
        addSlider(x, y + 44, w, "screen.totem-lumen.rule_editor.green", 15, green, v -> green = v);
        addSlider(x, y + 66, w, "screen.totem-lumen.rule_editor.blue", 15, blue, v -> blue = v);
        Button reset = addRenderableWidget(Button.builder(Component.translatable("screen.totem-lumen.rgb.ambient.restore"),
                ignored -> requestReset()).bounds(x, y + 111, w, 20).build());
        reset.active = ClientPlayNetworking.canSend(LightingWrenchPackets.ResetAmbient.TYPE);
        int half = (w - 4) / 2;
        previewButton = addRenderableWidget(Button.builder(Component.translatable("screen.totem-lumen.wrench.apply"), ignored -> apply())
                .bounds(x, y + 134, half, 20).build());
        previewButton.active = pendingResetRequestId == null;
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), ignored -> onClose())
                .bounds(x + half + 4, y + 134, w - half - 4, 20).build());
    }

    private void addSlider(int x, int y, int width, String key, int max, int value, IntConsumer setter) {
        var option = new OptionInstance<>(key, OptionInstance.noTooltip(),
                (caption, selected) -> Component.translatable(key, selected),
                new OptionInstance.IntRange(0, max), value, selected -> {
                    setter.accept(selected);
                    pendingResetRequestId = null;
                    previewButton.active = true;
                });
        addRenderableWidget(option.createButton(minecraft.options, x, y, width));
    }

    private void requestReset() {
        pendingResetRequestId = ++nextResetRequestId;
        previewButton.active = false;
        ClientPlayNetworking.send(new LightingWrenchPackets.ResetAmbient(session, pendingResetRequestId, dimension));
    }

    public void acceptReset(LightingWrenchPackets.ResetAmbientValue reply) {
        if (pendingResetRequestId == null || pendingResetRequestId != reply.requestId()
                || !session.equals(reply.session()) || !dimension.equals(reply.dimension())) return;
        pendingResetRequestId = null;
        loadAmbient(reply.ambient());
        rebuildWidgets();
    }

    private void apply() {
        int color = (red << 8) | (green << 4) | blue;
        if (holdingWrench(minecraft) && ClientPlayNetworking.canSend(LightingWrenchPackets.EditAmbient.TYPE)) {
            ClientPlayNetworking.send(new LightingWrenchPackets.EditAmbient(session, dimension, new RgbAmbient(color, percent)));
        }
        minecraft.gui.setScreen(null);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.centeredText(font, title, width / 2, height / 2 - 89, 0xFFFFFFFF);
        var label = Component.translatable("screen.totem-lumen.rgb.ambient.preview");
        int left = (width - Math.min(250, width - 20)) / 2;
        int y = height / 2 + 24;
        graphics.text(font, label, left, y + 1, 0xFFFFFFFF);
        int x = left + font.width(label) + 8;
        int tint = 0xFF000000 | ((red * 17) << 16) | ((green * 17) << 8) | blue * 17;
        graphics.fill(x, y, width - left, y + 12, tint);
        graphics.outline(x, y, width - left - x, 12, 0xFFAAAAAA);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void tick() {
        if (!holdingWrench(minecraft)) minecraft.gui.setScreen(null);
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(parent);
    }
}
