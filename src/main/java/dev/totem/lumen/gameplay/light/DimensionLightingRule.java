package dev.totem.lumen.gameplay.light;

/** Server gameplay ambient-light rule for one dimension. */
public record DimensionLightingRule(
        int red,
        int green,
        int blue,
        int alpha,
        boolean affectsSpawning
) {
    public DimensionLightingRule {
        if ((red | green | blue | alpha) < 0
                || red > PackedRgbLight.MAX_CHANNEL
                || green > PackedRgbLight.MAX_CHANNEL
                || blue > PackedRgbLight.MAX_CHANNEL
                || alpha > PackedRgbLight.MAX_CHANNEL) {
            throw new IllegalArgumentException("environment RGBA channels must be integers in [0, 15]");
        }
    }

    /** 直接打包維度設定的色頻與強度，供伺服器生怪判定使用。 */
    public int packedEnvironment() {
        return PackedRgbLight.packRgba(red, green, blue, alpha);
    }
}
