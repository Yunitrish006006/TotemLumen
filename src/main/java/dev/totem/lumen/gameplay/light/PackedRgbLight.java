package dev.totem.lumen.gameplay.light;

/** 將一格遊戲光照存成 16 位元；由低位到高位依序為 R、G、B、A，各佔 4 位元。RGB 保存色彩比例，A 保存光照強度。 */
public final class PackedRgbLight {
    // 常數
    public static final int MAX_CHANNEL = 15;
    public static final int MASK = 0xF;

    // 共用工具

    /** 將單一數值限制在 4 位元可表示的 0～15，低於下限取 0，高於上限取 15。 */
    private static int clamp(int value) {
        return Math.max(0, Math.min(MAX_CHANNEL, value));
    }

    // 建構子

    /** 限制此工具類別的實例化；呼叫端直接使用靜態方法處理光值。 */
    private PackedRgbLight() {
    }

    // 光值編碼

    /** 將三個尚未乘上 A 的色頻與強度 A 各自限制在 0～15，再打包為一個光值。強度為零或三色皆為零時回傳 0。 */
    public static char packRgba(int red, int green, int blue, int alpha) {
        int boundedAlpha = clamp(alpha);
        if (boundedAlpha == 0 || (red <= 0 && green <= 0 && blue <= 0)) {
            return 0;
        }
        return (char) (clamp(red) | (clamp(green) << 4)
                | (clamp(blue) << 8) | (boundedAlpha << 12));
    }

    /**
     * 把 0～1 的發光顏色與 0～15 的光源強度換成打包光值。以最亮色頻為基準保存三色比例，
     * 並以「最亮色頻 × 光源強度」四捨五入為 A，使較暗的輸入顏色也保留原有亮度差異。
     */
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

    /**
     * 將混色後三個「色頻 × A」乘積（0～225）除以選定的輸出強度（1～15）。
     * 寫回 4 位元色頻時才四捨五入，以保留比較乘積時的精度。
     */
    private static char packProducts(int redProduct, int greenProduct, int blueProduct, int intensity) {
        int half = intensity / 2;
        return packRgba(
                (redProduct + half) / intensity,
                (greenProduct + half) / intensity,
                (blueProduct + half) / intensity,
                intensity
        );
    }

    // 色頻與強度讀取

    /** 讀出儲存的紅色色頻（0～15），供需要原始色彩比例的運算使用。 */
    public static int hueRed(int packed) {
        return packed & MASK;
    }

    /** 讀出儲存的綠色色頻（0～15），供需要原始色彩比例的運算使用。 */
    public static int hueGreen(int packed) {
        return (packed >>> 4) & MASK;
    }

    /** 讀出儲存的藍色色頻（0～15），供需要原始色彩比例的運算使用。 */
    public static int hueBlue(int packed) {
        return (packed >>> 8) & MASK;
    }

    /** 從最高 4 位元讀出光照強度 A（0～15），供衰減與亮度換算使用。 */
    public static int alpha(int packed) {
        return (packed >>> 12) & MASK;
    }

    /** 直接回傳封裝的光照強度 A，等同 {@link #alpha(int)}。即使三色的實際亮度都比 A 小，仍回傳 A。 */
    public static int maxChannel(int packed) {
        return alpha(packed);
    }

    /** 回傳套用光照強度後的紅光亮度，將「紅色色頻 × A ÷ 15」四捨五入為 0～15 的整數。 */
    public static int red(int packed) {
        return (hueRed(packed) * alpha(packed) + 7) / 15;
    }

    /** 回傳套用光照強度後的綠光亮度，將「綠色色頻 × A ÷ 15」四捨五入為 0～15 的整數。 */
    public static int green(int packed) {
        return (hueGreen(packed) * alpha(packed) + 7) / 15;
    }

    /** 回傳套用光照強度後的藍光亮度，將「藍色色頻 × A ÷ 15」四捨五入為 0～15 的整數。 */
    public static int blue(int packed) {
        return (hueBlue(packed) * alpha(packed) + 7) / 15;
    }

    // 光照運算

    /**
     * 合併兩個打包光值：每個色頻分別選取較大的「色頻 × A」乘積，輸出 A 取兩者中較大的強度。
     * 若其中一筆已包含全部結果，直接沿用該筆；否則到寫回時才將三色取整。
     */
    public static char componentMax(int left, int right) {
        if (left == 0) return (char) right;
        if (right == 0 || left == right) return (char) left;
        int leftIntensity = alpha(left);
        int rightIntensity = alpha(right);
        int leftRed = hueRed(left) * leftIntensity;
        int leftGreen = hueGreen(left) * leftIntensity;
        int leftBlue = hueBlue(left) * leftIntensity;
        int rightRed = hueRed(right) * rightIntensity;
        int rightGreen = hueGreen(right) * rightIntensity;
        int rightBlue = hueBlue(right) * rightIntensity;
        if (leftIntensity >= rightIntensity
                && leftRed >= rightRed && leftGreen >= rightGreen && leftBlue >= rightBlue) {
            return (char) left;
        }
        if (rightIntensity >= leftIntensity
                && rightRed >= leftRed && rightGreen >= leftGreen && rightBlue >= leftBlue) {
            return (char) right;
        }
        return packProducts(
                Math.max(leftRed, rightRed),
                Math.max(leftGreen, rightGreen),
                Math.max(leftBlue, rightBlue),
                Math.max(leftIntensity, rightIntensity)
        );
    }

    /** 降低光照強度 A，每次至少扣 1 級。仍有強度時保留原本的 RGB 色彩比例，強度耗盡時回傳 0。 */
    public static char attenuate(int packed, int amount) {
        int loss = Math.max(1, amount);
        int remaining = alpha(packed) - loss;
        if (remaining <= 0) {
            return 0;
        }
        return (char) ((packed & 0x0FFF) | (remaining << 12));
    }

    /** 將三色的實際亮度分別乘上對應的方塊光感光係數，取最大值作為這組感光規則下的有效亮度。 */
    public static float effectiveBrightness(int packed, GameplayLightSensitivity sensitivity) {
        return Math.max(
                red(packed) * sensitivity.blockRed(),
                Math.max(
                        green(packed) * sensitivity.blockGreen(),
                        blue(packed) * sensitivity.blockBlue()
                )
        );
    }
}
