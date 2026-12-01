package dev.totem.lumen.gameplay.light;

/** Shared vanilla fallback colors used by both gameplay lighting and the client material resolver. */
public final class DefaultEmissionColors {
    private static final EmissionColor SOUL = new EmissionColor(0.28f, 0.78f, 1.0f);
    private static final EmissionColor SOUL_LANTERN = new EmissionColor(0.26f, 0.76f, 1.0f);
    private static final EmissionColor REDSTONE = new EmissionColor(1.0f, 0.18f, 0.06f);
    private static final EmissionColor NETHER_PORTAL = new EmissionColor(0.64f, 0.16f, 1.0f);
    private static final EmissionColor MAGMA_BLOCK = new EmissionColor(1.0f, 0.50f, 0.22f);
    private static final EmissionColor LAVA = new EmissionColor(1.0f, 0.32f, 0.08f);
    private static final EmissionColor OCHRE_FROGLIGHT = new EmissionColor(1.0f, 0.76f, 0.35f);
    private static final EmissionColor VERDANT_FROGLIGHT = new EmissionColor(0.58f, 1.0f, 0.62f);
    private static final EmissionColor PEARLESCENT_FROGLIGHT = new EmissionColor(1.0f, 0.62f, 0.92f);
    private static final EmissionColor SEA = new EmissionColor(0.62f, 0.90f, 1.0f);
    private static final EmissionColor END_ROD = new EmissionColor(0.88f, 0.84f, 1.0f);
    private static final EmissionColor GLOWSTONE = new EmissionColor(1.0f, 0.78f, 0.42f);
    private static final EmissionColor SHROOMLIGHT = new EmissionColor(1.0f, 0.48f, 0.18f);
    private static final EmissionColor TORCH = new EmissionColor(1.0f, 0.64f, 0.34f);
    private static final EmissionColor GLOW_LICHEN = new EmissionColor(0.32f, 1.0f, 0.73f);
    private static final EmissionColor WARM = new EmissionColor(1.0f, 0.55f, 0.22f);

    private DefaultEmissionColors() {
    }

    // 缺少方塊專屬規則時，由方塊 ID 選出預設色；發光強度由呼叫端另行套用。
    public static EmissionColor forBlock(String sourceId, int emission) {
        if (emission <= 0) {
            return EmissionColor.BLACK;
        }
        if (sourceId.equals("minecraft:nether_portal")) return NETHER_PORTAL;
        if (sourceId.equals("minecraft:furnace") || sourceId.equals("minecraft:blast_furnace")
                || sourceId.equals("minecraft:smoker")) return TORCH;
        if (sourceId.equals("minecraft:glow_lichen")) return GLOW_LICHEN;
        if (sourceId.equals("minecraft:soul_lantern")) return SOUL_LANTERN;
        if (sourceId.contains("soul_")) return SOUL;
        if (sourceId.contains("redstone_torch")) return REDSTONE;
        if (sourceId.contains("redstone_ore")) return REDSTONE;
        if (sourceId.equals("minecraft:magma_block")) return MAGMA_BLOCK;
        if (sourceId.contains("lava") || sourceId.contains("magma")) return LAVA;
        if (sourceId.contains("ochre_froglight")) return OCHRE_FROGLIGHT;
        if (sourceId.contains("verdant_froglight")) return VERDANT_FROGLIGHT;
        if (sourceId.contains("pearlescent_froglight")) return PEARLESCENT_FROGLIGHT;
        if (sourceId.contains("sea_lantern") || sourceId.contains("conduit")) return SEA;
        if (sourceId.contains("end_rod")) return END_ROD;
        if (sourceId.contains("glowstone")) return GLOWSTONE;
        if (sourceId.contains("shroomlight")) return SHROOMLIGHT;
        if (sourceId.contains("torch")) return TORCH;
        if (sourceId.contains("fire")
                || sourceId.contains("lantern")
                || sourceId.contains("campfire")
                || sourceId.contains("jack_o_lantern")) {
            return WARM;
        }
        return BlockTextureColor.forBlock(sourceId);
    }
}
