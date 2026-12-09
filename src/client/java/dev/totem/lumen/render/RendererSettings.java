package dev.totem.lumen.render;

import dev.totem.lumen.TotemLumenClient;
import dev.totem.lumen.profile.lumia.LumiaPreparation;
import dev.totem.lumen.integration.RasterLightingScene;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicLong;

/** Persistent client-side renderer quality settings. */
public final class RendererSettings {
    public enum RenderProfile {
        MINECRAFT_PURE,
        MINECRAFT_RGB,
        TOTEM_LUMEN,
        LUMIA;

        static RenderProfile parse(String value, RenderProfile fallback) {
            if ("RASTER_RAY".equals(value)) {
                // Removed profile: keep the world accessible with RGB lighting.
                return RenderProfile.MINECRAFT_RGB;
            }
            if ("MINECRAFT".equals(value)) {
                // Alpha 59's Minecraft profile already meant vanilla plus RGB lighting.
                return RenderProfile.MINECRAFT_RGB;
            }
            try {
                return RenderProfile.valueOf(value);
            } catch (IllegalArgumentException ignored) {
                return fallback;
            }
        }

        public RenderProfile next() {
            var profiles = selectableProfiles();
            return profiles.get((profiles.indexOf(this) + 1) % profiles.size());
        }
    }

    public enum RgbSampling {
        FOLLOW_SMOOTH_LIGHTING, PER_FACE, PER_VERTEX
    }

    public enum GiQuality {
        LOW(1),
        BALANCED(2),
        HIGH(3);

        private final int samples;

        GiQuality(int samples) {
            this.samples = samples;
        }

        public int samples() {
            return samples;
        }

        public GiQuality next() {
            GiQuality[] values = values();
            return values[(ordinal() + 1) % values.length];
        }
    }

    public enum Quality {
        LOW(1),
        BALANCED(2),
        HIGH(4);

        private final int samples;

        Quality(int samples) {
            this.samples = samples;
        }

        public int samples() {
            return samples;
        }

        public Quality next() {
            Quality[] values = values();
            return values[(ordinal() + 1) % values.length];
        }
    }

    public enum InternalResolution {
        // Percentage still controls small/windowed viewports. The pixel budget prevents fullscreen
        // from multiplying RT work by 4-6x just because the desktop framebuffer is larger.
        LOW(0.50f, 50, 512 * 288),
        BALANCED(0.67f, 67, 768 * 432),
        HIGH(1.00f, 100, 1280 * 720);

        private final float scale;
        private final int percent;
        private final int maxPixels;

        InternalResolution(float scale, int percent, int maxPixels) {
            this.scale = scale;
            this.percent = percent;
            this.maxPixels = maxPixels;
        }

        public int targetWidth(int viewportWidth, int viewportHeight) {
            int safeViewportWidth = Math.max(1, viewportWidth);
            int safeViewportHeight = Math.max(1, viewportHeight);

            int scaledWidth = Math.max(1, Math.round(safeViewportWidth * scale));
            int scaledHeight = Math.max(1, Math.round(safeViewportHeight * scale));
            long scaledPixels = (long) scaledWidth * scaledHeight;
            if (scaledPixels <= maxPixels) {
                return scaledWidth;
            }

            double reduction = Math.sqrt(maxPixels / (double) scaledPixels);
            return Math.max(1, (int) Math.floor(scaledWidth * reduction));
        }

        public int maxPixels() {
            return maxPixels;
        }

        public int percent() {
            return percent;
        }

        public InternalResolution next() {
            InternalResolution[] values = values();
            return values[(ordinal() + 1) % values.length];
        }
    }

    public enum TemporalQuality {
        OFF(0, 0.0f),
        FAST(16, 0.65f),
        STABLE(64, 0.80f);

        private final int historySamples;
        private final float directHistoryWeight;

        TemporalQuality(int historySamples, float directHistoryWeight) {
            this.historySamples = historySamples;
            this.directHistoryWeight = directHistoryWeight;
        }

        public int historySamples() {
            return historySamples;
        }

        public float directHistoryWeight() {
            return directHistoryWeight;
        }

        public TemporalQuality next() {
            TemporalQuality[] values = values();
            return values[(ordinal() + 1) % values.length];
        }
    }

    public enum DenoiseQuality {
        OFF(0),
        FAST(1),
        QUALITY(2);

        private final int radius;

        DenoiseQuality(int radius) {
            this.radius = radius;
        }

        public int radius() {
            return radius;
        }

        public DenoiseQuality next() {
            DenoiseQuality[] values = values();
            return values[(ordinal() + 1) % values.length];
        }
    }

    public enum LocalLightQuality {
        OFF,
        LOW,
        FULL;

        public LocalLightQuality next() {
            LocalLightQuality[] values = values();
            return values[(ordinal() + 1) % values.length];
        }
    }

    private static final Path CONFIG_PATH = FabricLoader.getInstance()
            .getConfigDir()
            .resolve("totem-lumen.properties");
    private static final AtomicLong REVISION = new AtomicLong();

    private static final List<RenderProfile> STABLE_PROFILES = List.of(RenderProfile.MINECRAFT_PURE, RenderProfile.MINECRAFT_RGB);
    private static final List<RenderProfile> ALL_PROFILES = List.of(RenderProfile.values());
    private static volatile boolean betaRendering;
    // Persist the player's preference while its pipelines are being prepared.
    private static volatile RenderProfile renderProfile = RenderProfile.MINECRAFT_RGB;
    private static final String RGB_AMBIENT_PREFIX = "rgbAmbient.";
    private static final String RGB_AMBIENT_COLOR_PREFIX = "rgbAmbientColor.";
    private static final Map<String, Integer> rgbAmbientColors = new HashMap<>();
    private static final Map<String, Integer> rgbAmbientOverrides = new HashMap<>();
    private static volatile boolean rgbMaterialTransmission = true;
    private static volatile RgbSampling rgbSampling = RgbSampling.FOLLOW_SMOOTH_LIGHTING;
    private static GiQuality giQuality = GiQuality.BALANCED;
    private static Quality shadowQuality = Quality.BALANCED;
    private static int rayDistance = 64;
    private static InternalResolution internalResolution = InternalResolution.BALANCED;
    private static boolean reflectionsEnabled = true;
    private static boolean waterReflections = true;
    private static boolean lumiaGlassRefraction = true;
    private static boolean lumiaGlassReflections = true;
    private static boolean lumiaWaterLighting = true;
    private static boolean detailedBlockShapes = true;
    private static volatile int lumiaSunUpdateHz; // Zero samples the sun every rendered frame.
    private static boolean entityRayTracingEnabled = true;
    private static LocalLightQuality localLightQuality = LocalLightQuality.FULL;
    private static int reflectionBounces = 1;
    private static int reflectionDistance = 64;
    private static TemporalQuality temporalQuality = TemporalQuality.STABLE;
    private static DenoiseQuality denoiseQuality = DenoiseQuality.FAST;

    private RendererSettings() {
    }

    public static synchronized void initialize() {
        if (!Files.isRegularFile(CONFIG_PATH)) return;

        Properties properties = new Properties();
        try (InputStream input = Files.newInputStream(CONFIG_PATH)) {
            properties.load(input);
            betaRendering = parseBoolean(properties, "betaRendering", false);
            String savedProfile = properties.getProperty("renderProfile");
            if (savedProfile != null) {
                renderProfile = RenderProfile.parse(savedProfile, renderProfile);
            } else {
                // Alpha 57 and earlier stored only rendererEnabled. Preserve the user's choice.
                renderProfile = parseBoolean(properties, "rendererEnabled", true)
                        ? RenderProfile.TOTEM_LUMEN
                        : RenderProfile.MINECRAFT_PURE;
            }
            ensureAvailableProfile();
            rgbMaterialTransmission = parseBoolean(properties, "rgbMaterialTransmission",
                    parseBoolean(properties, "rgbMovingBlockShadows", parseBoolean(properties, "rgbDoorShadows", true)));
            rgbAmbientColors.clear();
            rgbAmbientOverrides.clear();
            for (String key : properties.stringPropertyNames()) {
                if (key.startsWith(RGB_AMBIENT_COLOR_PREFIX)) {
                    String hex = properties.getProperty(key);
                    if (hex.matches("[0-9a-fA-F]{3}")) {
                        rgbAmbientColors.put(key.substring(RGB_AMBIENT_COLOR_PREFIX.length()), Integer.parseInt(hex, 16));
                    }
                    continue;
                }
                if (!key.startsWith(RGB_AMBIENT_PREFIX)) continue;
                String dimension = key.substring(RGB_AMBIENT_PREFIX.length());
                int percent = parseInt(properties, key, defaultRgbAmbientPercent(dimension));
                rgbAmbientOverrides.put(dimension, Math.clamp(percent, 0, 100));
            }
            rgbSampling = parseEnum(properties, "rgbSampling", RgbSampling.class, RgbSampling.FOLLOW_SMOOTH_LIGHTING);
            giQuality = parseEnum(properties, "giQuality", GiQuality.class, giQuality);
            shadowQuality = parseEnum(properties, "shadowQuality", Quality.class, shadowQuality);
            rayDistance = sanitizeRayDistance(parseInt(properties, "rayDistance", rayDistance));
            internalResolution = parseEnum(
                    properties,
                    "internalResolution",
                    InternalResolution.class,
                    internalResolution
            );

            int legacyBounces = sanitizeBounces(parseInt(properties, "reflectionBounces", reflectionBounces));
            boolean legacyEnabled = legacyBounces > 0;
            reflectionsEnabled = parseBoolean(properties, "reflectionsEnabled", legacyEnabled);
            waterReflections = parseBoolean(properties, "waterReflections", waterReflections);
            lumiaGlassRefraction = parseBoolean(properties, "lumiaGlassRefraction", true);
            lumiaGlassReflections = parseBoolean(properties, "lumiaGlassReflections", true);
            lumiaWaterLighting = parseBoolean(properties, "lumiaWaterLighting", true);
            lumiaSunUpdateHz = switch (parseInt(properties, "lumiaSunUpdateHz", 0)) {
                case 60 -> 60;
                case 30 -> 30;
                default -> 0;
            };
            detailedBlockShapes = parseBoolean(properties, "detailedBlockShapes", true);
            entityRayTracingEnabled = parseBoolean(
                    properties,
                    "entityRayTracingEnabled",
                    entityRayTracingEnabled
            );
            localLightQuality = parseEnum(
                    properties,
                    "localLightQuality",
                    LocalLightQuality.class,
                    localLightQuality
            );
            reflectionBounces = Math.max(1, legacyBounces);
            reflectionDistance = sanitizeReflectionDistance(
                    parseInt(properties, "reflectionDistance", reflectionDistance)
            );
            temporalQuality = parseEnum(
                    properties,
                    "temporalQuality",
                    TemporalQuality.class,
                    temporalQuality
            );
            denoiseQuality = parseEnum(
                    properties,
                    "denoiseQuality",
                    DenoiseQuality.class,
                    denoiseQuality
            );
            TotemLumenClient.LOGGER.info(
                    "Loaded renderer settings: renderProfile={}, gi={}, shadows={}, rayDistance={}, resolution={}, reflections={}, waterReflections={}, entityRayTracing={}, localLights={}, reflectionBounces={}, reflectionDistance={}, temporal={}, denoise={}",
                    renderProfile,
                    giQuality,
                    shadowQuality,
                    rayDistance,
                    internalResolution,
                    reflectionsEnabled,
                    waterReflections,
                    entityRayTracingEnabled,
                    localLightQuality,
                    reflectionBounces,
                    reflectionDistance,
                    temporalQuality,
                    denoiseQuality
            );
        } catch (IOException failure) {
            TotemLumenClient.LOGGER.warn("Failed to read Totem Lumen renderer settings; using defaults", failure);
        }
    }

    public static long revision() {
        return REVISION.get();
    }

    public static RenderProfile preferredRenderProfile() {
        return renderProfile;
    }

    public static RenderProfile renderProfile() {
        RenderProfile preferred = renderProfile;
        // 玩家上次選的是偏好模式。管線還在準備時用原生模式畫出世界，保留偏好值，等準備完成便能切回。
        if (!ProfilePreparation.ready(preferred)) {
            return RenderProfile.MINECRAFT_PURE;
        }
        return preferred;
    }

    public static synchronized boolean rendererEnabled() {
        // Only the prepared, active Totem profile takes over world rendering.
        return renderProfile() == RenderProfile.TOTEM_LUMEN;
    }

    public static boolean lumiaEnabled() {
        return renderProfile() == RenderProfile.LUMIA;
    }

    /** Legacy compatibility for callers that still think in terms of an enable toggle. */
    public static synchronized boolean toggleRendererEnabled() {
        if (betaRendering) {
            setRenderProfile(rendererEnabled() ? RenderProfile.MINECRAFT_PURE.ordinal() : RenderProfile.TOTEM_LUMEN.ordinal());
        }
        return rendererEnabled();
    }

    public static boolean betaRendering() {
        return betaRendering;
    }

    public static synchronized void toggleBetaRendering() {
        betaRendering = !betaRendering;
        LumiaPreparation.invalidate();
        ensureAvailableProfile();
        changed();
    }

    public static List<RenderProfile> availableProfiles() {
        return betaRendering ? ALL_PROFILES : STABLE_PROFILES;
    }

    private static List<RenderProfile> selectableProfiles() {
        if (!betaRendering) return STABLE_PROFILES;
        return ALL_PROFILES.stream().filter(ProfilePreparation::ready).toList();
    }

    private static void ensureAvailableProfile() {
        if (!availableProfiles().contains(renderProfile)) renderProfile = RenderProfile.MINECRAFT_RGB;
    }

    public static synchronized RenderProfile cycleRenderProfile() {
        return cycleRenderProfile(1);
    }

    public static synchronized RenderProfile cycleRenderProfile(int steps) {
        var profiles = selectableProfiles();
        int current = profiles.indexOf(renderProfile());
        RenderProfile next = profiles.get(Math.floorMod(current + steps % profiles.size(), profiles.size()));
        return setRenderProfile(availableProfiles().indexOf(next));
    }

    public static synchronized RenderProfile setRenderProfile(int index) {
        var profiles = availableProfiles();
        RenderProfile requested = profiles.get(Math.clamp(index, 0, profiles.size() - 1));
        if (!ProfilePreparation.ready(requested)) {
            return renderProfile();
        }
        renderProfile = requested;
        changed();
        return renderProfile;
    }

    public static synchronized GiQuality giQuality() {
        return giQuality;
    }

    public static synchronized Quality shadowQuality() {
        return shadowQuality;
    }

    public static synchronized int rayDistance() {
        return rayDistance;
    }

    public static synchronized InternalResolution internalResolution() {
        return internalResolution;
    }

    public static synchronized boolean reflectionsEnabled() {
        return reflectionsEnabled;
    }

    public static synchronized boolean waterReflections() {
        return waterReflections;
    }

    public static synchronized boolean lumiaGlassRefraction() {
        return lumiaGlassRefraction;
    }

    public static synchronized void toggleLumiaGlassRefraction() {
        lumiaGlassRefraction = !lumiaGlassRefraction;
        changed();
    }

    public static synchronized boolean lumiaGlassReflections() {
        return lumiaGlassReflections;
    }

    public static synchronized void toggleLumiaGlassReflections() {
        lumiaGlassReflections = !lumiaGlassReflections;
        changed();
    }

    public static synchronized boolean lumiaWaterLighting() {
        return lumiaWaterLighting;
    }

    public static synchronized void toggleLumiaWaterLighting() {
        lumiaWaterLighting = !lumiaWaterLighting;
        changed();
    }

    private static int defaultRgbAmbientPercent(String dimension) {
        return switch (dimension) {
            case "minecraft:the_nether" -> 8;
            case "minecraft:the_end" -> 4;
            default -> 0;
        };
    }

    public static synchronized int rgbAmbientPercent(String dimension) {
        return rgbAmbientOverrides.getOrDefault(dimension, defaultRgbAmbientPercent(dimension));
    }

    private static int defaultRgbAmbientColor(String dimension) {
        return switch (dimension) {
            case "minecraft:the_nether" -> 0xfb8;
            case "minecraft:the_end" -> 0xcaf;
            default -> 0xfff;
        };
    }

    public static synchronized int rgbAmbientColor(String dimension) {
        return rgbAmbientColors.getOrDefault(dimension, defaultRgbAmbientColor(dimension));
    }

    public static synchronized boolean setRgbAmbient(String dimension, int percent, int color) {
        if (color < 0 || color > 0xfff) throw new IllegalArgumentException("Expected RGB444 ambient color");
        int bounded = Math.clamp(percent, 0, 100);
        if (bounded == rgbAmbientPercent(dimension) && color == rgbAmbientColor(dimension)) return false;
        if (bounded == defaultRgbAmbientPercent(dimension)) rgbAmbientOverrides.remove(dimension);
        else rgbAmbientOverrides.put(dimension, bounded);
        if (color == defaultRgbAmbientColor(dimension)) rgbAmbientColors.remove(dimension);
        else rgbAmbientColors.put(dimension, color);
        save();
        return true;
    }

    public static boolean rgbMaterialTransmission() {
        return rgbMaterialTransmission;
    }

    public static synchronized void toggleRgbMaterialTransmission() {
        rgbMaterialTransmission = !rgbMaterialTransmission;
        save();
    }

    public static RgbSampling rgbSampling() {
        return rgbSampling;
    }

    public static synchronized void cycleRgbSampling() {
        rgbSampling = switch (rgbSampling) {
            case FOLLOW_SMOOTH_LIGHTING -> RgbSampling.PER_FACE;
            case PER_FACE -> RgbSampling.PER_VERTEX;
            case PER_VERTEX -> RgbSampling.FOLLOW_SMOOTH_LIGHTING;
        };
        save();
    }

    public static int lumiaSunUpdateHz() {
        return lumiaSunUpdateHz;
    }

    public static synchronized void cycleLumiaSunUpdateHz() {
        lumiaSunUpdateHz = switch (lumiaSunUpdateHz) {
            case 0 -> 60;
            case 60 -> 30;
            default -> 0;
        };
        // Sampling cadence takes effect on the next frame without rebuilding the scene.
        save();
    }

    public static synchronized boolean detailedBlockShapes() {
        return detailedBlockShapes;
    }

    public static synchronized boolean toggleDetailedBlockShapes() {
        detailedBlockShapes = !detailedBlockShapes;
        LumiaPreparation.invalidate();
        // Discard the old voxel format even if a prepared shader variant is reused next frame.
        if (preferredRenderProfile() == RenderProfile.LUMIA) RasterLightingScene.clear();
        changed();
        return detailedBlockShapes;
    }

    public static synchronized boolean entityRayTracingEnabled() {
        return entityRayTracingEnabled;
    }

    public static synchronized LocalLightQuality localLightQuality() {
        return localLightQuality;
    }

    public static synchronized int reflectionBounces() {
        return reflectionBounces;
    }

    public static synchronized int reflectionDistance() {
        return reflectionDistance;
    }

    public static synchronized TemporalQuality temporalQuality() {
        return temporalQuality;
    }

    public static synchronized DenoiseQuality denoiseQuality() {
        return denoiseQuality;
    }

    public static synchronized GiQuality cycleGiQuality() {
        giQuality = giQuality.next();
        changed();
        return giQuality;
    }

    public static synchronized GiQuality setGiQuality(int index) {
        giQuality = GiQuality.values()[Math.max(0, Math.min(GiQuality.values().length - 1, index))];
        changed();
        return giQuality;
    }

    public static synchronized Quality cycleShadowQuality() {
        return setShadowQuality(shadowQuality.next().ordinal());
    }

    public static synchronized Quality setShadowQuality(int index) {
        Quality next = Quality.values()[Math.clamp(index, 0, Quality.values().length - 1)];
        if ((next == Quality.LOW) != (shadowQuality == Quality.LOW)) LumiaPreparation.invalidate();
        shadowQuality = next;
        changed();
        return shadowQuality;
    }

    public static synchronized int cycleRayDistance() {
        rayDistance = switch (rayDistance) {
            case 32 -> 64;
            case 64 -> 96;
            case 96 -> 128;
            default -> 32;
        };
        changed();
        return rayDistance;
    }

    public static synchronized int setRayDistanceIndex(int index) {
        rayDistance = new int[]{32, 64, 96, 128}[Math.max(0, Math.min(3, index))];
        changed();
        return rayDistance;
    }

    public static synchronized InternalResolution cycleInternalResolution() {
        internalResolution = internalResolution.next();
        changed();
        return internalResolution;
    }

    public static synchronized InternalResolution setInternalResolution(int index) {
        internalResolution = InternalResolution.values()[Math.max(0, Math.min(InternalResolution.values().length - 1, index))];
        changed();
        return internalResolution;
    }

    public static synchronized boolean toggleReflectionsEnabled() {
        LumiaPreparation.invalidate();
        reflectionsEnabled = !reflectionsEnabled;
        changed();
        return reflectionsEnabled;
    }

    public static synchronized boolean toggleWaterReflections() {
        waterReflections = !waterReflections;
        changed();
        return waterReflections;
    }

    public static synchronized boolean toggleEntityRayTracing() {
        entityRayTracingEnabled = !entityRayTracingEnabled;
        changed();
        return entityRayTracingEnabled;
    }

    public static synchronized LocalLightQuality cycleLocalLightQuality() {
        return setLocalLightQuality(localLightQuality.next());
    }

    public static synchronized LocalLightQuality setLocalLightQuality(LocalLightQuality next) {
        if ((next == LocalLightQuality.OFF) != (localLightQuality == LocalLightQuality.OFF)) LumiaPreparation.invalidate();
        localLightQuality = next;
        changed();
        return localLightQuality;
    }

    public static synchronized int cycleReflectionBounces() {
        reflectionBounces = reflectionBounces == 1 ? 2 : 1;
        changed();
        return reflectionBounces;
    }

    public static synchronized int cycleReflectionDistance() {
        reflectionDistance = reflectionDistance == 16 ? 32 : (reflectionDistance == 32 ? 64 : 16);
        changed();
        return reflectionDistance;
    }

    public static synchronized int setReflectionDistanceIndex(int index) {
        return setReflectionDistance(new int[]{16, 32, 64}[Math.max(0, Math.min(2, index))]);
    }

    public static synchronized TemporalQuality cycleTemporalQuality() {
        temporalQuality = temporalQuality.next();
        changed();
        return temporalQuality;
    }

    public static synchronized TemporalQuality setTemporalQuality(int index) {
        temporalQuality = TemporalQuality.values()[Math.max(0, Math.min(TemporalQuality.values().length - 1, index))];
        changed();
        return temporalQuality;
    }

    public static synchronized DenoiseQuality cycleDenoiseQuality() {
        denoiseQuality = denoiseQuality.next();
        changed();
        return denoiseQuality;
    }

    public static synchronized DenoiseQuality setDenoiseQuality(int index) {
        denoiseQuality = DenoiseQuality.values()[Math.max(0, Math.min(DenoiseQuality.values().length - 1, index))];
        changed();
        return denoiseQuality;
    }

    public static synchronized int setReflectionBounces(int value) {
        int sanitized = sanitizeBounces(value);
        if ((sanitized > 0) != reflectionsEnabled) LumiaPreparation.invalidate();
        if (sanitized == 0) {
            reflectionsEnabled = false;
            reflectionBounces = 1;
        } else {
            reflectionsEnabled = true;
            reflectionBounces = sanitized;
        }
        changed();
        return sanitized;
    }

    public static synchronized int setReflectionDistance(int value) {
        reflectionDistance = sanitizeReflectionDistance(value);
        changed();
        return reflectionDistance;
    }

    // 設定生效時同時增加版本並存檔，讓依賴設定的快取能偵測變化，也讓重開遊戲後能還原選擇。
    private static void changed() {
        REVISION.incrementAndGet();
        save();
    }

    private static int sanitizeBounces(int value) {
        return Math.max(0, Math.min(2, value));
    }

    private static int sanitizeReflectionDistance(int value) {
        if (value <= 16) return 16;
        if (value <= 32) return 32;
        return 64;
    }

    private static int sanitizeRayDistance(int value) {
        if (value <= 32) return 32;
        if (value <= 64) return 64;
        if (value <= 96) return 96;
        return 128;
    }

    private static int parseInt(Properties properties, String key, int fallback) {
        try {
            return Integer.parseInt(properties.getProperty(key, Integer.toString(fallback)));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static boolean parseBoolean(Properties properties, String key, boolean fallback) {
        String value = properties.getProperty(key);
        return value == null ? fallback : Boolean.parseBoolean(value);
    }

    private static <E extends Enum<E>> E parseEnum(
            Properties properties,
            String key,
            Class<E> type,
            E fallback
    ) {
        String value = properties.getProperty(key);
        if (value == null) return fallback;
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException ignored) {
            return fallback;
        }
    }

    private static void save() {
        Properties properties = new Properties();
        properties.setProperty("betaRendering", Boolean.toString(betaRendering));
        properties.setProperty("rgbMaterialTransmission", Boolean.toString(rgbMaterialTransmission));
        rgbAmbientColors.forEach((dimension, color) ->
                properties.setProperty(RGB_AMBIENT_COLOR_PREFIX + dimension, "%03x".formatted(color)));
        rgbAmbientOverrides.forEach((dimension, percent) ->
                properties.setProperty(RGB_AMBIENT_PREFIX + dimension, percent.toString()));
        properties.setProperty("rgbSampling", rgbSampling.name());
        properties.setProperty("renderProfile", renderProfile.name());
        properties.setProperty("rendererEnabled", Boolean.toString(rendererEnabled()));
        properties.setProperty("giQuality", giQuality.name());
        properties.setProperty("shadowQuality", shadowQuality.name());
        properties.setProperty("rayDistance", Integer.toString(rayDistance));
        properties.setProperty("internalResolution", internalResolution.name());
        properties.setProperty("reflectionsEnabled", Boolean.toString(reflectionsEnabled));
        properties.setProperty("waterReflections", Boolean.toString(waterReflections));
        properties.setProperty("lumiaGlassRefraction", Boolean.toString(lumiaGlassRefraction));
        properties.setProperty("lumiaGlassReflections", Boolean.toString(lumiaGlassReflections));
        properties.setProperty("lumiaWaterLighting", Boolean.toString(lumiaWaterLighting));
        properties.setProperty("lumiaSunUpdateHz", Integer.toString(lumiaSunUpdateHz));
        properties.setProperty("detailedBlockShapes", Boolean.toString(detailedBlockShapes));
        properties.setProperty("entityRayTracingEnabled", Boolean.toString(entityRayTracingEnabled));
        properties.setProperty("localLightQuality", localLightQuality.name());
        properties.setProperty("reflectionBounces", Integer.toString(reflectionBounces));
        properties.setProperty("reflectionDistance", Integer.toString(reflectionDistance));
        properties.setProperty("temporalQuality", temporalQuality.name());
        properties.setProperty("denoiseQuality", denoiseQuality.name());

        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            try (OutputStream output = Files.newOutputStream(CONFIG_PATH)) {
                properties.store(output, "Totem Lumen renderer settings");
            }
        } catch (IOException failure) {
            TotemLumenClient.LOGGER.warn("Failed to save Totem Lumen renderer settings", failure);
        }
    }
}
