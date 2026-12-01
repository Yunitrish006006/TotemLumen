package dev.totem.lumen.world;

/** 方塊光源的 RGBA 色頻與強度，各為 0～15；內建自動規則可沿用方塊狀態的亮度。 */
public record LightingWorldRule(int emissionR, int emissionG, int emissionB, int gameplayStrength) {
    public static final int USE_BLOCK_STATE = -1;

    public LightingWorldRule {
        if (emissionR < 0 || emissionR > 15 || emissionG < 0 || emissionG > 15
                || emissionB < 0 || emissionB > 15) {
            throw new IllegalArgumentException("emission RGB must contain integers in [0, 15]");
        }
        if (gameplayStrength < USE_BLOCK_STATE || gameplayStrength > 15) {
            throw new IllegalArgumentException("gameplay strength must be -1 or an integer in [0, 15]");
        }
    }

    public int gameplayStrengthOr(int blockStateEmission) {
        return gameplayStrength == USE_BLOCK_STATE ? blockStateEmission : gameplayStrength;
    }
}
