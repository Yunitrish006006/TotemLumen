package dev.totem.lumen.gui;

import dev.totem.lumen.item.LightingWrenchItem;
import dev.totem.lumen.network.LightingWrenchPackets;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;

import java.awt.Color;

/** Edits one type of light source in the held wrench. Nothing is submitted until Preview. */
public final class LightingWrenchScreen extends Screen {
    private static final String PREFIX = "screen.totem-lumen.wrench.";
    private static final String[] CHANNEL_NAMES = {"red", "green", "blue", "strength"};
    private static final Identifier WHEEL = Identifier.fromNamespaceAndPath("totem-lumen", "wrench/color_wheel");
    private float hue;
    private float saturation;
    private int resetRequestId;
    private boolean awaitingReset;
    private Button previewButton;
    private final LightingWrenchPackets.Open target;
    private final int[] channels = new int[4];
    private final RendererSettingSlider[] sliders = new RendererSettingSlider[4];
    private int left;
    private int top;
    private int panelWidth;
    private int paletteSize;
    private int controlHeight;

    private static int rgb(int red, int green, int blue) {
        return 0xFF000000 | red * 17 << 16 | green * 17 << 8 | blue * 17;
    }

    private int colorBrightness() {
        return Math.max(channels[0], Math.max(channels[1], channels[2]));
    }

    private void syncWheel() {
        if (colorBrightness() == 0) return;
        float[] hsv = Color.RGBtoHSB(channels[0] * 17, channels[1] * 17, channels[2] * 17, null);
        if (hsv[1] > 0) hue = hsv[0];
        saturation = hsv[1];
    }

    private void finishResetWait() {
        awaitingReset = false;
        previewButton.active = true;
    }

    private void setWheelColor(int level) {
        finishResetWait();
        int rgb = Color.HSBtoRGB(hue, saturation, level / 15f);
        for (int i = 0; i < 3; i++) {
            channels[i] = Math.round(((rgb >>> (16 - i * 8)) & 255) / 17f);
            sliders[i].refreshValue();
        }
    }

    private void setChannel(int channel, int value) {
        finishResetWait();
        channels[channel] = value;
        if (channel < 3) syncWheel();
    }

    private void loadRgba(int rgba) {
        for (int ch = 0; ch < channels.length; ch++) {
            channels[ch] = (rgba >>> (12 - 4 * ch)) & 15;
        }
        hue = saturation = 0;
        syncWheel();
    }

    public LightingWrenchScreen(LightingWrenchPackets.Open target) {
        super(Component.translatable("item.totem-lumen.lighting_wrench"));
        this.target = target;
        loadRgba(target.rgba());
    }

    @Override
    protected void init() {
        panelWidth = Math.min(312, width - 16);
        left = (width - panelWidth) / 2;
        int cell = Math.clamp(Math.min((height - 92) / 16, (panelWidth - 130) / 16), 2, 7);
        paletteSize = cell * 16;
        int sliderHeight = Math.clamp((height - 84) / 5 - 2, 12, 20);
        int sliderStep = sliderHeight + 2;
        controlHeight = Math.max(paletteSize, 5 * sliderStep);
        top = Math.max(0, (height - controlHeight - 84) / 2);
        int y = top + 38;
        addRenderableWidget(new Wheel(left, y, paletteSize));
        int grayX = left + paletteSize + 4;
        int grayWidth = Math.max(9, cell * 2);
        addRenderableWidget(new Grayscale(grayX, y, grayWidth, paletteSize));
        int sliderX = grayX + grayWidth + 8;
        int sliderWidth = left + panelWidth - sliderX;
        for (int ch = 0; ch < channels.length; ch++) {
            int channel = ch;
            sliders[ch] = addRenderableWidget(new RendererSettingSlider(sliderX, y + ch * sliderStep,
                    sliderWidth, sliderHeight, 15, () -> channels[channel], value -> setChannel(channel, value),
                    value -> Component.translatable("screen.totem-lumen.rule_editor." + CHANNEL_NAMES[channel], value)) {
                @Override
                public boolean keyPressed(KeyEvent event) {
                    if (canChangeValue && (event.isLeft() || event.isRight())) {
                        setChannel(channel, Math.clamp(channels[channel] + (event.isRight() ? 1 : -1), 0, 15));
                        refreshValue();
                        return true;
                    }
                    return super.keyPressed(event);
                }
            });
        }
        Button reset = addRenderableWidget(Button.builder(Component.translatable(PREFIX + "reset"), ignored -> requestReset())
                .bounds(sliderX, y + 4 * sliderStep, sliderWidth, sliderHeight).build());
        reset.active = ClientPlayNetworking.canSend(LightingWrenchPackets.Reset.TYPE);
        int half = (panelWidth - 4) / 2;
        int buttonsY = y + controlHeight + 23;
        previewButton = addRenderableWidget(Button.builder(Component.translatable(PREFIX + "apply"), ignored -> apply())
                .bounds(left, buttonsY, half, 20).build());
        previewButton.active = !awaitingReset;
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), ignored -> onClose())
                .bounds(left + half + 4, buttonsY, panelWidth - half - 4, 20).build());
    }

    private void requestReset() {
        awaitingReset = true;
        previewButton.active = false;
        ClientPlayNetworking.send(new LightingWrenchPackets.Reset(target.session(), ++resetRequestId));
    }

    public void acceptReset(LightingWrenchPackets.ResetValue reply) {
        if (!awaitingReset || !target.session().equals(reply.session()) || resetRequestId != reply.requestId()) return;
        finishResetWait();
        loadRgba(reply.rgba());
        for (var slider : sliders) slider.refreshValue();
    }

    private void apply() {
        int rgba = channels[0] << 12 | channels[1] << 8 | channels[2] << 4 | channels[3];
        if (ClientPlayNetworking.canSend(LightingWrenchPackets.Edit.TYPE)) {
            ClientPlayNetworking.send(new LightingWrenchPackets.Edit(target.session(), rgba));
        }
        onClose();
    }

    @Override
    public void tick() {
        if (minecraft.player == null || !LightingWrenchItem.isWrench(minecraft.player.getMainHandItem())) {
            onClose();
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.centeredText(font, title, width / 2, top, 0xFFFFFFFF);
        var block = BuiltInRegistries.BLOCK.getValue(target.block());
        Component name = block == null ? Component.literal(target.block().toString()) : block.getName();
        graphics.centeredText(font, name, width / 2, top + 12, 0xFFDDDDDD);
        graphics.text(font, Component.translatable(PREFIX + "palette"), left, top + 26, 0xFFCCCCCC);

        int row = top + 38 + controlHeight + 6;
        Component preview = Component.translatable(PREFIX + "preview");
        graphics.text(font, preview, left, row, 0xFFEEEEEE);
        int swatch = left + font.width(preview) + 7;
        int color = 0xFF000000 | (channels[0] * 17 * channels[3] / 15) << 16
                | (channels[1] * 17 * channels[3] / 15) << 8 | (channels[2] * 17 * channels[3] / 15);
        graphics.fill(swatch, row - 1, left + panelWidth, row + 10, color);
        graphics.outline(swatch, row - 1, left + panelWidth - swatch, 11, 0xFFAAAAAA);
    }

    private final class Wheel extends AbstractWidget {
        Wheel(int x, int y, int size) {
            super(x, y, size, size, Component.translatable(PREFIX + "palette"));
        }

        private double cursorX() { return saturation * Math.sin(hue * Math.TAU); }
        private double cursorY() { return -saturation * Math.cos(hue * Math.TAU); }

        @Override
        protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            int level = colorBrightness();
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, WHEEL, getX(), getY(),
                    getWidth(), getHeight(), rgb(level, level, level));
            double radius = getWidth() * .5;
            int x = getX() + (int) Math.round(radius + cursorX() * (radius - .5));
            int y = getY() + (int) Math.round(radius + cursorY() * (radius - .5));
            graphics.outline(x - 3, y - 3, 7, 7, 0xFF111111);
            graphics.outline(x - 2, y - 2, 5, 5, 0xFFFFFFFF);
            if (isFocused()) graphics.outline(getX() - 1, getY() - 1, getWidth() + 2, getHeight() + 2, 0xFFFFFFFF);
        }

        private void select(double x, double y) {
            double angle = Math.atan2(x, -y) / Math.TAU;
            hue = (float) (angle - Math.floor(angle));
            saturation = (float) Math.min(1, Math.hypot(x, y));
            setWheelColor(colorBrightness());
        }

        private void pick(MouseButtonEvent event, boolean dragging) {
            double radius = getWidth() * .5;
            double x = (event.x() - getX() - radius) / radius;
            double y = (event.y() - getY() - radius) / radius;
            if (dragging || Math.hypot(x, y) <= 1) select(x, y);
        }

        @Override public void onClick(MouseButtonEvent event, boolean doubleClick) { pick(event, false); }
        @Override protected void onDrag(MouseButtonEvent event, double dx, double dy) { pick(event, true); }

        @Override
        public boolean keyPressed(KeyEvent event) {
            double step = 1.0 / 15;
            if (event.isLeft()) select(cursorX() - step, cursorY());
            else if (event.isRight()) select(cursorX() + step, cursorY());
            else if (event.isUp()) select(cursorX(), cursorY() - step);
            else if (event.isDown()) select(cursorX(), cursorY() + step);
            else return super.keyPressed(event);
            return true;
        }

        @Override protected void updateWidgetNarration(NarrationElementOutput output) { defaultButtonNarrationText(output); }
    }

    private final class Grayscale extends AbstractWidget {
        Grayscale(int x, int y, int width, int height) {
            super(x, y, width, height, Component.translatable(PREFIX + "grayscale"));
            setTooltip(net.minecraft.client.gui.components.Tooltip.create(getMessage()));
        }

        @Override
        protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            int cell = getHeight() / 16;
            for (int row = 0; row < 16; row++) {
                int y = getY() + row * cell;
                int level = 15 - row;
                graphics.fill(getX(), y, getX() + getWidth(), y + cell, rgb(level, level, level));
            }
            graphics.outline(getX() - 1, getY() - 1, getWidth() + 2, getHeight() + 2,
                    isFocused() ? 0xFFFFFFFF : 0xFF777777);
            if (channels[0] == channels[1] && channels[1] == channels[2]) {
                int y = getY() + (15 - colorBrightness()) * cell;
                graphics.outline(getX() - 1, y - 1, getWidth() + 2, cell + 2, 0xFF111111);
                graphics.outline(getX(), y, getWidth(), cell, 0xFFFFFFFF);
            }
        }

        private void select(int level) {
            saturation = 0;
            setWheelColor(Math.clamp(level, 0, 15));
        }

        private void pick(MouseButtonEvent event) {
            select(15 - (int) Math.floor((event.y() - getY()) / (getHeight() / 16)));
        }

        @Override public void onClick(MouseButtonEvent event, boolean doubleClick) { pick(event); }
        @Override protected void onDrag(MouseButtonEvent event, double dx, double dy) { pick(event); }

        @Override
        public boolean keyPressed(KeyEvent event) {
            if (event.isUp()) select(colorBrightness() + 1);
            else if (event.isDown()) select(colorBrightness() - 1);
            else return super.keyPressed(event);
            return true;
        }

        @Override protected void updateWidgetNarration(NarrationElementOutput output) { defaultButtonNarrationText(output); }
    }
}
