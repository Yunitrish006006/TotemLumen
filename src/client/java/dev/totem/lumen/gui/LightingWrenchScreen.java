package dev.totem.lumen.gui;

import dev.totem.lumen.item.LightingWrenchItem;
import dev.totem.lumen.network.LightingWrenchPackets;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;

/** Edits one type of light source in the held wrench. Nothing is submitted until Preview. */
public final class LightingWrenchScreen extends Screen {
    private static final String PREFIX = "screen.totem-lumen.wrench.";
    private static final String[] CHANNEL_NAMES = {"red", "green", "blue", "strength"};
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

    public LightingWrenchScreen(LightingWrenchPackets.Open target) {
        super(Component.translatable("item.totem-lumen.lighting_wrench"));
        this.target = target;
        for (int ch = 0; ch < channels.length; ch++) {
            channels[ch] = (target.rgba() >>> (12 - 4 * ch)) & 15;
        }
    }

    @Override
    protected void init() {
        panelWidth = Math.min(312, width - 16);
        left = (width - panelWidth) / 2;
        int cell = Math.clamp(Math.min((height - 92) / 16, (panelWidth - 130) / 16), 2, 7);
        paletteSize = cell * 16;
        int sliderHeight = Math.clamp((height - 84) / 4 - 2, 12, 20);
        int sliderStep = sliderHeight + 2;
        controlHeight = Math.max(paletteSize, 4 * sliderStep);
        top = Math.max(0, (height - controlHeight - 84) / 2);
        int y = top + 38;
        addRenderableWidget(new Palette(left, y, paletteSize, paletteSize, false));
        int grayX = left + paletteSize + 4;
        int grayWidth = Math.max(9, cell * 2);
        addRenderableWidget(new Palette(grayX, y, grayWidth, paletteSize, true));
        int sliderX = grayX + grayWidth + 8;
        int sliderWidth = left + panelWidth - sliderX;
        for (int ch = 0; ch < channels.length; ch++) {
            int channel = ch;
            sliders[ch] = addRenderableWidget(new RendererSettingSlider(sliderX, y + ch * sliderStep,
                    sliderWidth, sliderHeight, 15, () -> channels[channel], value -> channels[channel] = value,
                    value -> Component.translatable("screen.totem-lumen.rule_editor." + CHANNEL_NAMES[channel], value)) {
                @Override
                public boolean keyPressed(KeyEvent event) {
                    if (canChangeValue && (event.isLeft() || event.isRight())) {
                        channels[channel] = Math.clamp(channels[channel] + (event.isRight() ? 1 : -1), 0, 15);
                        refreshValue();
                        return true;
                    }
                    return super.keyPressed(event);
                }
            });
        }
        int half = (panelWidth - 4) / 2;
        int buttonsY = y + controlHeight + 23;
        addRenderableWidget(Button.builder(Component.translatable(PREFIX + "apply"), ignored -> apply())
                .bounds(left, buttonsY, half, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), ignored -> onClose())
                .bounds(left + half + 4, buttonsY, panelWidth - half - 4, 20).build());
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

    /** The color grid uses the current blue channel. The adjacent grayscale strip spans all three channels. */
    private final class Palette extends AbstractWidget {
        private final boolean grayscale;

        Palette(int x, int y, int width, int height, boolean grayscale) {
            super(x, y, width, height, Component.translatable(PREFIX + (grayscale ? "grayscale" : "palette")));
            this.grayscale = grayscale;
            if (grayscale) setTooltip(net.minecraft.client.gui.components.Tooltip.create(getMessage()));
        }

        @Override
        protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            int cell = getHeight() / 16;
            for (int row = 0; row < 16; row++) {
                int y = getY() + row * cell;
                if (grayscale) {
                    int level = 15 - row;
                    graphics.fill(getX(), y, getX() + getWidth(), y + cell, rgb(level, level, level));
                    continue;
                }
                for (int red = 0; red < 16; red++) {
                    int x = getX() + red * cell;
                    graphics.fill(x, y, x + cell, y + cell, rgb(red, 15 - row, channels[2]));
                }
            }
            int x = grayscale ? getX() : getX() + channels[0] * cell;
            int y = getY() + (15 - channels[1]) * cell;
            graphics.outline(getX() - 1, getY() - 1, getWidth() + 2, getHeight() + 2,
                    isFocused() ? 0xFFFFFFFF : 0xFF777777);
            if (grayscale && (channels[0] != channels[1] || channels[1] != channels[2])) return;
            int markerWidth = grayscale ? getWidth() : cell;
            graphics.outline(x - 1, y - 1, markerWidth + 2, cell + 2, 0xFF111111);
            graphics.outline(x, y, markerWidth, cell, 0xFFFFFFFF);
        }

        private void select(int red, int green) {
            channels[1] = Math.clamp(green, 0, 15);
            channels[0] = grayscale ? channels[1] : Math.clamp(red, 0, 15);
            if (grayscale) {
                channels[2] = channels[1];
                sliders[2].refreshValue();
            }
            sliders[0].refreshValue();
            sliders[1].refreshValue();
        }

        private void pick(MouseButtonEvent event) {
            int cell = getHeight() / 16;
            select((int) Math.floor((event.x() - getX()) / cell),
                    15 - (int) Math.floor((event.y() - getY()) / cell));
        }

        @Override public void onClick(MouseButtonEvent event, boolean doubleClick) { pick(event); }
        @Override protected void onDrag(MouseButtonEvent event, double dx, double dy) { pick(event); }

        @Override
        public boolean keyPressed(KeyEvent event) {
            if (!grayscale && event.isLeft()) select(channels[0] - 1, channels[1]);
            else if (!grayscale && event.isRight()) select(channels[0] + 1, channels[1]);
            else if (event.isUp()) select(channels[0], channels[1] + 1);
            else if (event.isDown()) select(channels[0], channels[1] - 1);
            else return super.keyPressed(event);
            return true;
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            defaultButtonNarrationText(output);
        }
    }
}
