package dev.totem.lumen.gameplay.light;

/** 將一格遊戲光照存成 16 位元；由低位到高位依序為 R、G、B、A，各佔 4 位元。RGB 保存色彩比例，A 保存光照強度。伺服器光場與客戶端預測會共用這種格式。 */
public final class PackedRgbLight {
    // 常數
    public static final int MAX_CHANNEL = 15;
    public static final int MASK = 0xF;

    // 共用工具

    /** 供打包光值時檢查輸入，將數值限制在 4 位元可表示的 0～15，避免超出範圍的值影響相鄰色頻。 */
    private static int clamp(int value) {
        return Math.max(0, Math.min(MAX_CHANNEL, value));
    }

    // 建構子

    /** 限制此工具類別的實例化；光值由各個靜態方法直接處理。 */
    private PackedRgbLight() {
    }

    // 光值編碼

    /** 將光源或維度規則的 RGB 色彩比例和 A 強度打包成一個光值，交給光場儲存、擴散和同步。每個輸入限制在 0～15；A 不大於零或三色均不大於零時回傳 0。 */
    public static char packRgba(int red, int green, int blue, int alpha) {
        if (alpha <= 0 || (red <= 0 && green <= 0 && blue <= 0)) {
            return 0;
        }
        return (char) (clamp(red) | (clamp(green) << 4)
                | (clamp(blue) << 8) | (clamp(alpha) << 12));
    }

    /**
     * 供 componentMax 在兩道光混合後寫回光場。將三個「色頻 × A」乘積（0～225）除以選定的輸出強度（1～15）。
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

    /** 讀出儲存的紅色色頻（0～15），供混光比較和顯示色相使用。回傳值尚未乘上 A。 */
    public static int hueRed(int packed) {
        return packed & MASK;
    }

    /** 讀出儲存的綠色色頻（0～15），供混光比較和顯示色相使用。回傳值尚未乘上 A。 */
    public static int hueGreen(int packed) {
        return (packed >>> 4) & MASK;
    }

    /** 讀出儲存的藍色色頻（0～15），供混光比較和顯示色相使用。回傳值尚未乘上 A。 */
    public static int hueBlue(int packed) {
        return (packed >>> 8) & MASK;
    }

    /** 從最高 4 位元讀出光照強度 A（0～15），供光照衰減、混光與亮度換算使用。 */
    public static int alpha(int packed) {
        return (packed >>> 12) & MASK;
    }

    /** 提供需要判斷光照強度的呼叫端使用，直接回傳 A，等同 {@link #alpha(int)}。即使三色的實際亮度都比 A 小，仍回傳 A。 */
    public static int maxChannel(int packed) {
        return alpha(packed);
    }

    /** 顯示用的色頻亮度保留色頻乘上強度的精度，兩個輸入皆為 0～15。 */
    public static float normalizedChannel(int hue, int alpha) {
        return (hue * alpha) / 225.0f;
    }

    /** 供顯示與生怪判定讀取實際紅光亮度；將「紅色色頻 × A ÷ 15」四捨五入為 0～15 的整數。 */
    public static int red(int packed) {
        return (hueRed(packed) * alpha(packed) + 7) / 15;
    }

    /** 供顯示與生怪判定讀取實際綠光亮度；將「綠色色頻 × A ÷ 15」四捨五入為 0～15 的整數。 */
    public static int green(int packed) {
        return (hueGreen(packed) * alpha(packed) + 7) / 15;
    }

    /** 供顯示與生怪判定讀取實際藍光亮度；將「藍色色頻 × A ÷ 15」四捨五入為 0～15 的整數。 */
    public static int blue(int packed) {
        return (hueBlue(packed) * alpha(packed) + 7) / 15;
    }

    // 光照運算

    /**
     * 供兩道光照到同一格時合併光值。每個色頻分別選取較大的「色頻 × A」乘積，輸出 A 取兩者中較大的強度。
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

    /** 供光線擴散到鄰格時降低強度 A。amount 每次至少扣 1 級；仍有強度時保留 RGB 色彩比例，強度耗盡時回傳 0。 */
    public static char attenuate(int packed, int amount) {
        int loss = Math.max(1, amount);
        int remaining = alpha(packed) - loss;
        if (remaining <= 0) {
            return 0;
        }
        return (char) ((packed & 0x0FFF) | (remaining << 12));
    }

    /**
     * 計算生物對方塊光感受到的亮度，供伺服器判斷怪物生成位置是否夠暗。
     * red、green、blue 先將各色頻乘上光照強度 A；再依生物對各色的敏感程度調整，
     * 取三色中感受到的最大值。呼叫端會將結果四捨五入，並與生成門檻比較。
     */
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
