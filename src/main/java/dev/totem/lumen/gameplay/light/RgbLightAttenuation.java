package dev.totem.lumen.gameplay.light;

import dev.totem.lumen.world.DoorPanel;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/**
 * 計算光傳播時要減少的強度 A。伺服器光場與 Minecraft RGB 客戶端預測使用方塊遮光衰減；
 * 另外提供依距離計算衰減的函式。RGBA 的 RGB 色頻在衰減時會保留。
 */
public final class RgbLightAttenuation {
    /** 距離計算的倍率，也由 VoxelRayTracingShader 注入光追 shader。 */
    public static final float RADIAL_DISTANCE_SCALE = 1.20f;
    /** 六個正交與十二個雙軸斜向步進；目前由 RgbLightAttenuationTest 驗證。 */
    public static final List<Step> ROUND_STEPS = List.of(
            new Step(-1, 0, 0, 1.0f), new Step(1, 0, 0, 1.0f),
            new Step(0, -1, 0, 1.0f), new Step(0, 1, 0, 1.0f),
            new Step(0, 0, -1, 1.0f), new Step(0, 0, 1, 1.0f),
            new Step(-1, -1, 0, 1.4142135f), new Step(-1, 1, 0, 1.4142135f),
            new Step(1, -1, 0, 1.4142135f), new Step(1, 1, 0, 1.4142135f),
            new Step(-1, 0, -1, 1.4142135f), new Step(-1, 0, 1, 1.4142135f),
            new Step(1, 0, -1, 1.4142135f), new Step(1, 0, 1, 1.4142135f),
            new Step(0, -1, -1, 1.4142135f), new Step(0, -1, 1, 1.4142135f),
            new Step(0, 1, -1, 1.4142135f), new Step(0, 1, 1, 1.4142135f)
    );

    // 型別

    /** 保存一個相鄰位置的座標偏移與步進距離，供 ROUND_STEPS 表示方向。 */
    public record Step(int x, int y, int z, float distance) {
        /** 當步進同時沿兩軸以上移動時回傳 true；目前沒有找到呼叫端。 */
        public boolean diagonal() {
            return Math.abs(x) + Math.abs(y) + Math.abs(z) > 1;
        }
    }

    /** 工具類別使用靜態函式，呼叫端不需要建立物件。 */
    private RgbLightAttenuation() {
    }

    public static boolean propagationChanged(BlockState before, BlockState after) {
        return before.getLightDampening() != after.getLightDampening()
                || DoorPanel.face(before) != DoorPanel.face(after);
    }

    /** The caller checks the outgoing face once per flood node. Check the incoming face here. */
    public static char enter(int packed, BlockState destination, Direction travel, float multiplier) {
        return DoorPanel.face(destination) == travel.getOpposite()
                ? 0 : attenuate(packed, destination, multiplier);
    }

    /** 以倍率 1 計算進入目的方塊後的光值；此多載目前沒有正式程式呼叫端。 */
    public static char attenuate(int packed, BlockState destination) {
        return attenuate(packed, destination, 1.0f);
    }

    /**
     * 依目的方塊遮光值和倍率計算 A 的損失，回傳衰減後的 RGBA。
     * 伺服器 GameplayLightSource、客戶端 RGB 預測與手持光場使用此方法。
     */
    public static char attenuate(int packed, BlockState destination, float multiplier) {
        return attenuate(packed, destination.getLightDampening(), multiplier);
    }

    public static char attenuate(int packed, int dampening, float multiplier) {
        if (packed == 0) return 0;
        return PackedRgbLight.attenuate(packed,
                scaledLoss(attenuationLoss(PackedRgbLight.alpha(packed), dampening), multiplier));
    }

    /** 依前後距離計算衰減，使用預設倍率 1；RgbLightAttenuationTest 用來驗證。 */
    public static char attenuateRounded(int packed, float previousDistance, float nextDistance) {
        return attenuateRounded(packed, previousDistance, nextDistance, 1.0f);
    }

    /**
     * 依前後距離和倍率計算 A 的損失，回傳衰減後的 RGBA；呼叫端另行處理方塊遮擋。
     * 測試及 ClientRgbVisualLightSource 的距離衰減封裝使用此方法。
     */
    public static char attenuateRounded(int packed, float previousDistance, float nextDistance,
                                        float multiplier) {
        if (packed == 0) return 0;
        return PackedRgbLight.attenuate(
                packed,
                scaledLoss(roundedAttenuationLoss(PackedRgbLight.alpha(packed),
                        previousDistance, nextDistance), multiplier)
        );
    }

    /** 供兩種 attenuate 方法套用衰減倍率；四捨五入後至少扣 1，避免光無限傳播。 */
    private static int scaledLoss(int loss, float multiplier) {
        return Math.max(1, Math.round(loss * multiplier));
    }

    /**
     * 根據目前 A 和目的方塊遮光值算出基本損失，供 attenuate 和 RGB 預測使用。
     * 至少扣 1；當 A 除以 5 的餘數為 3 時再多扣 1。
     */
    public static int attenuationLoss(int alpha, int dampening) {
        int loss = Math.max(1, dampening);
        if (alpha % 5 == 3) loss++;
        return loss;
    }

    /**
     * 根據前後距離跨過的整數級數估算基本損失，供 attenuateRounded 和距離衰減測試使用。
     * 至少扣 1；當 A 除以 5 的餘數為 3 時再多扣 1。
     */
    public static int roundedAttenuationLoss(int alpha, float previousDistance, float nextDistance) {
        int loss = Math.max(1,
                (int) Math.floor(nextDistance + 0.0001f)
                        - (int) Math.floor(previousDistance + 0.0001f));
        if (alpha % 5 == 3) loss++;
        return loss;
    }

    /** 計算方塊遮光值中超過基本 1 級衰減的額外損失；目前沒有正式程式呼叫端。 */
    public static int obstaclePenalty(BlockState state) {
        return Math.max(0, Math.max(1, state.getLightDampening()) - 1);
    }

    /** 計算光源到目標座標的直線距離並乘上倍率 1.20；目前由 RgbLightAttenuationTest 驗證。 */
    public static float radialDistance(
            int originX, int originY, int originZ,
            int x, int y, int z
    ) {
        float dx = x - originX;
        float dy = y - originY;
        float dz = z - originZ;
        return (float) Math.sqrt(dx * dx + dy * dy + dz * dz) * RADIAL_DISTANCE_SCALE;
    }

}
