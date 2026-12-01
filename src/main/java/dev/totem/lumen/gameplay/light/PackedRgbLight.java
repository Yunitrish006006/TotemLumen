package dev.totem.lumen.gameplay.light;

/** RGBA gameplay light in one 16-bit value: straight RGB chroma plus light intensity A. */
public final class PackedRgbLight {
    public static final int MAX_CHANNEL = 15;
    public static final int MASK = 0xF;

    private PackedRgbLight() {
    }

    public static char pack(int red, int green, int blue) {
        red = clamp(red);
        green = clamp(green);
        blue = clamp(blue);
        // 只有輸入缺少 A 時，才用最亮的實際色頻推算強度。
        int intensity = Math.max(red, Math.max(green, blue));
        return intensity == 0 ? 0 : packEffectiveChannels(red, green, blue, intensity);
    }

    // RGB 已含強度。依指定的 A 換回色彩比例，讀取時才能還原同一組實際亮度。
    private static char packEffectiveChannels(int red, int green, int blue, int intensity) {
        return packRgba(
                Math.round(red * 15.0f / intensity),
                Math.round(green * 15.0f / intensity),
                Math.round(blue * 15.0f / intensity),
                intensity
        );
    }

    /** Packs unmultiplied chroma and light intensity; A never changes texture opacity. */
    public static char packRgba(int red, int green, int blue, int alpha) {
        int boundedAlpha = clamp(alpha);
        if (boundedAlpha == 0 || (red <= 0 && green <= 0 && blue <= 0)) {
            return 0;
        }
        return (char) (clamp(red) | (clamp(green) << 4)
                | (clamp(blue) << 8) | (boundedAlpha << 12));
    }

    public static char fromNormalized(EmissionColor color, int strength) {
        int bounded = clamp(strength);
        float maximum = Math.max(color.red(), Math.max(color.green(), color.blue()));
        if (bounded == 0 || maximum <= 0.0f) {
            return 0;
        }
        return packRgba(
                Math.round(color.red() * 15.0f / maximum),
                Math.round(color.green() * 15.0f / maximum),
                Math.round(color.blue() * 15.0f / maximum),
                Math.round(maximum * bounded)
        );
    }

    public static int hueRed(int packed) {
        return packed & MASK;
    }

    public static int hueGreen(int packed) {
        return (packed >>> 4) & MASK;
    }

    public static int hueBlue(int packed) {
        return (packed >>> 8) & MASK;
    }

    public static int alpha(int packed) {
        return (packed >>> 12) & MASK;
    }

    /** Effective red light level after multiplying chroma by A. */
    public static int red(int packed) {
        return (hueRed(packed) * alpha(packed) + 7) / 15;
    }

    public static int green(int packed) {
        return (hueGreen(packed) * alpha(packed) + 7) / 15;
    }

    public static int blue(int packed) {
        return (hueBlue(packed) * alpha(packed) + 7) / 15;
    }

    public static int maxChannel(int packed) {
        return alpha(packed);
    }

    public static char componentMax(int left, int right) {
        if (left == 0) return (char) right;
        if (right == 0 || left == right) return (char) left;
        // 兩格都有光才混合。A 沿用較強的輸入；逐色比較的是兩道光各自實際照出的亮度。
        int leftIntensity = alpha(left);
        int rightIntensity = alpha(right);
        int leftRed = red(left);
        int leftGreen = green(left);
        int leftBlue = blue(left);
        int rightRed = red(right);
        int rightGreen = green(right);
        int rightBlue = blue(right);
        if (leftIntensity >= rightIntensity
                && leftRed >= rightRed && leftGreen >= rightGreen && leftBlue >= rightBlue) {
            return (char) left;
        }
        if (rightIntensity >= leftIntensity
                && rightRed >= leftRed && rightGreen >= leftGreen && rightBlue >= leftBlue) {
            return (char) right;
        }
        return packEffectiveChannels(
                Math.max(leftRed, rightRed),
                Math.max(leftGreen, rightGreen),
                Math.max(leftBlue, rightBlue),
                Math.max(leftIntensity, rightIntensity)
        );
    }

    public static char attenuate(int packed, int amount) {
        int loss = Math.max(1, amount);
        int remaining = alpha(packed) - loss;
        if (remaining <= 0) {
            return 0;
        }
        return (char) ((packed & 0x0FFF) | (remaining << 12));
    }

    public static float effectiveBrightness(int packed, GameplayLightSensitivity sensitivity) {
        return Math.max(
                red(packed) * sensitivity.blockRed(),
                Math.max(
                        green(packed) * sensitivity.blockGreen(),
                        blue(packed) * sensitivity.blockBlue()
                )
        );
    }

    private static int clamp(int value) {
        return Math.max(0, Math.min(MAX_CHANNEL, value));
    }
}
