package dev.totem.lumen.profile.rgb;

import dev.totem.lumen.integration.*;

import dev.totem.lumen.render.RendererSettings;
import dev.totem.lumen.gameplay.light.DefaultEmissionColors;
import dev.totem.lumen.gameplay.light.EmissionColor;
import dev.totem.lumen.world.LightingWorldRule;
import dev.totem.lumen.world.DoorPanel;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.util.Mth;
import dev.totem.lumen.gameplay.light.PackedRgbLight;
import com.mojang.blaze3d.vertex.QuadInstance;
import net.minecraft.util.ARGB;
import net.minecraft.util.LightCoordsUtil;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.MutableQuadView;
import java.util.concurrent.atomic.AtomicInteger;

/** Resolves the client-local RGB field for Minecraft's terrain geometry. */
public final class VanillaRgbLighting {
    private static final AtomicInteger DIAGNOSTIC_LOGS = new AtomicInteger();
    private static final AtomicInteger INDIGO_DIAGNOSTIC_LOGS = new AtomicInteger();
    private static final ThreadLocal<float[]> RGB_SAMPLE = ThreadLocal.withInitial(() -> new float[3]);
    private static final ThreadLocal<float[]> INCIDENT_RGB = ThreadLocal.withInitial(() -> new float[3]);
    private static final ThreadLocal<BlockPos.MutableBlockPos> NEIGHBOR_POS =
            ThreadLocal.withInitial(BlockPos.MutableBlockPos::new);
    /** Immutable per-tick snapshot read by parallel terrain-mesh workers. */
    private static volatile SkyPalette skyPalette = new SkyPalette(0.92f, 0.96f, 1.0f, 1.0f, 0.0f, 0xfff, 1.0f, 1.0f, null);

    private static boolean samplePerVertex() {
        return switch (RendererSettings.rgbSampling()) {
            case PER_FACE -> false;
            case PER_VERTEX -> true;
            case FOLLOW_SMOOTH_LIGHTING -> Minecraft.getInstance().options.ambientOcclusion().get();
        };
    }

    static void sampleFace(ClientGameplayLightField.LocalLookup light, BlockPos pos,
                                   Direction face, int center, float[] out) {
        int outside = face == null ? 0 : light.packedAtCurrentDimension(
                pos.getX() + face.getStepX(), pos.getY() + face.getStepY(), pos.getZ() + face.getStepZ());
        int packed = PackedRgbLight.componentMax(center, outside);
        int alpha = PackedRgbLight.alpha(packed);
        out[0] = PackedRgbLight.normalizedChannel(PackedRgbLight.hueRed(packed), alpha);
        out[1] = PackedRgbLight.normalizedChannel(PackedRgbLight.hueGreen(packed), alpha);
        out[2] = PackedRgbLight.normalizedChannel(PackedRgbLight.hueBlue(packed), alpha);
    }

    /** Nearest cell center on the visible side of a closed panel. Tangential interpolation stays smooth. */
    record PanelSide(Direction toward, double limit, boolean interiorPanelFace, boolean exteriorPanelFace) {
        static PanelSide forFace(Direction panel, Direction face, BlockPos panelPos, boolean ownPanel) {
            if (panel == null || face == null || (ownPanel && face.getAxis() != panel.getAxis())) return null;
            boolean exterior = ownPanel && face == panel;
            Direction toward = exterior ? panel : panel.getOpposite();
            var axis = panel.getAxis();
            double center = axis.choose(panelPos.getX(), panelPos.getY(), panelPos.getZ()) + .5;
            if (exterior) center += panel.getAxisDirection().getStep();
            return new PanelSide(toward, center, ownPanel && !exterior, exterior);
        }

        double clamp(double coordinate) {
            return toward.getAxisDirection() == Direction.AxisDirection.POSITIVE
                    ? Math.max(coordinate, limit) : Math.min(coordinate, limit);
        }
    }

    private static Direction closedPanel(BlockState state) {
        var panel = DoorPanel.face(state);
        return panel != null && !state.getValue(BlockStateProperties.OPEN) ? panel : null;
    }

    private static PanelSide panelSide(BlockAndTintGetter world, BlockState state, BlockPos pos,
                                       Direction face, boolean perVertex) {
        if (face == null) return null;
        Direction panel = closedPanel(state);
        if (panel != null) return PanelSide.forFace(panel, face, pos, true);
        if (!perVertex) return null;
        // Floor, ceiling and jamb border the door cell too. Keep their edge vertices
        // from importing light across the panel into an otherwise dark doorway.
        var neighbor = NEIGHBOR_POS.get().setWithOffset(pos, face);
        return PanelSide.forFace(closedPanel(world.getBlockState(neighbor)), face, neighbor, false);
    }

    static void sampleTerrainVertex(double x, double y, double z, PanelSide side,
                                    ClientGameplayLightField.LocalLookup light, float[] out) {
        if (side != null) {
            switch (side.toward.getAxis()) {
                case X -> x = side.clamp(x);
                case Y -> y = side.clamp(y);
                case Z -> z = side.clamp(z);
            }
        }
        sampleRgbAt(x, y, z, light, out);
        if (side != null && side.interiorPanelFace) {
            // An opaque door cell can be dark even when illuminated from the room.
            // Its inward face receives incident light from the next cell on this same side.
            float[] incident = INCIDENT_RGB.get();
            sampleRgbAt(x + side.toward.getStepX(), y + side.toward.getStepY(),
                    z + side.toward.getStepZ(), light, incident);
            for (int i = 0; i < 3; i++) out[i] = Math.max(out[i], incident[i]);
        }
    }

    private VanillaRgbLighting() {
    }

    public static int surfaceColor(BlockAndTintGetter world, BlockState state, BlockPos pos) {
        if (RendererSettings.renderProfile() != RendererSettings.RenderProfile.MINECRAFT_RGB) {
            return 0xFFFFFFFF;
        }

        String sourceId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        int packed = ClientGameplayLightField.packedAtCurrentDimension(pos);
        if (packed != 0) {
            return 0xFF000000
                    | (toChannel(PackedRgbLight.hueRed(packed), 15) << 16)
                    | (toChannel(PackedRgbLight.hueGreen(packed), 15) << 8)
                    | toChannel(PackedRgbLight.hueBlue(packed), 15);
        }

        if (state.getLightEmission() <= 0) {
            return 0xFFFFFFFF;
        }
        LightingWorldRule rule = ClientLightingWorldRules.ruleFor(sourceId);
        EmissionColor color = rule == null
                ? DefaultEmissionColors.forBlock(sourceId, state.getLightEmission())
                : new EmissionColor(rule.emissionR() / 15.0f, rule.emissionG() / 15.0f, rule.emissionB() / 15.0f);

        return 0xFF000000
                | (toChannel(color.red()) << 16)
                | (toChannel(color.green()) << 8)
                | toChannel(color.blue());
    }

    /** Writes RGB illumination into terrain vertex color while preserving texture and alpha. */
    public static void applySurfaceTint(
            QuadInstance instance,
            BlockAndTintGetter world,
            BlockState state,
            BlockPos pos,
            BakedQuad quad,
            Direction faceDirection
    ) {
        if (RendererSettings.renderProfile() != RendererSettings.RenderProfile.MINECRAFT_RGB) {
            return;
        }
        if (DIAGNOSTIC_LOGS.get() < 8) {
            int logIndex = DIAGNOSTIC_LOGS.getAndIncrement();
            if (logIndex < 8) {
                dev.totem.lumen.TotemLumen.LOGGER.info(
                        "RGB quad entered: pos={}, face={}, state={}, color=0x{}",
                        pos, faceDirection, BuiltInRegistries.BLOCK.getKey(state.getBlock()),
                        Integer.toHexString(instance.getColor(0))
                );
            }
        }
        int packed = ClientGameplayLightField.packedAtCurrentDimension(pos);
        boolean fire = ClientRgbVisualLightSource.isFire(state);
        if (fire) packed = PackedRgbLight.componentMax(packed, ClientRgbVisualLightSource.packedFor(state));
        boolean emissive = state.emissiveRendering() || state.getLightEmission() > 0;
        int skyLight = emissive ? fallbackSky(world, pos, faceDirection) : 0;
        float red;
        float green;
        float blue;
        float fallbackRed;
        float fallbackGreen;
        float fallbackBlue;
        if (packed != 0) {
            red = PackedRgbLight.normalizedChannel(PackedRgbLight.hueRed(packed), PackedRgbLight.alpha(packed));
            green = PackedRgbLight.normalizedChannel(PackedRgbLight.hueGreen(packed), PackedRgbLight.alpha(packed));
            blue = PackedRgbLight.normalizedChannel(PackedRgbLight.hueBlue(packed), PackedRgbLight.alpha(packed));
            fallbackRed = red;
            fallbackGreen = green;
            fallbackBlue = blue;
        } else if (!fire && state.getLightEmission() > 0) {
            String sourceId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
            LightingWorldRule rule = ClientLightingWorldRules.ruleFor(sourceId);
            EmissionColor color = rule == null
                    ? DefaultEmissionColors.forBlock(sourceId, state.getLightEmission())
                    : new EmissionColor(rule.emissionR() / 15.0f, rule.emissionG() / 15.0f, rule.emissionB() / 15.0f);
            red = color.red();
            green = color.green();
            blue = color.blue();
            float emission = (rule == null ? state.getLightEmission()
                    : rule.gameplayStrengthOr(state.getLightEmission())) / 15.0f;
            fallbackRed = red * emission;
            fallbackGreen = green * emission;
            fallbackBlue = blue * emission;
        } else {
            red = 0.0f;
            green = 0.0f;
            blue = 0.0f;
            fallbackRed = 0.0f;
            fallbackGreen = 0.0f;
            fallbackBlue = 0.0f;
        }

        // Sky light and block light share one terrain-light budget. A sunlit surface should
        // not become brighter just because a torch is placed beside it.
        SkyPalette palette = skyPalette;
        float blockGain = ClientLightingWorldRules.tuning().brightnessMultiplier();
        int rgbLightmap = LightCoordsUtil.FULL_BRIGHT;
        if (DIAGNOSTIC_LOGS.get() < 8) {
            int logIndex = DIAGNOSTIC_LOGS.getAndIncrement();
            if (logIndex < 8) {
                dev.totem.lumen.TotemLumen.LOGGER.info(
                        "RGB quad hook active: pos={}, face={}, packed=0x{}, sky={}, "
                                + "color=0x{}, lightmap=0x{}",
                        pos, faceDirection, Integer.toHexString(packed), skyLight,
                        Integer.toHexString(instance.getColor(0)),
                        Integer.toHexString(rgbLightmap)
                );
            }
        }
        boolean skyLit = false;
        ClientGameplayLightField.LocalLookup light = ClientGameplayLightField.localSampler();
        boolean perVertex = samplePerVertex();
        float[] blockRgb = RGB_SAMPLE.get();
        PanelSide side = panelSide(world, state, pos, faceDirection, perVertex);
        if (!perVertex) sampleFace(light, pos, faceDirection, side != null && side.exteriorPanelFace ? 0 : packed, blockRgb);
        for (int vertex = 0; vertex < 4; vertex++) {
            if (perVertex) {
                var vertexPos = quad.position(vertex);
                sampleTerrainVertex(pos.getX() + vertexPos.x(), pos.getY() + vertexPos.y(),
                        pos.getZ() + vertexPos.z(), side, light, blockRgb);
            }
            float blockRed = blockRgb[0];
            float blockGreen = blockRgb[1];
            float blockBlue = blockRgb[2];
            if (fire) {
                blockRed = Math.max(blockRed, fallbackRed);
                blockGreen = Math.max(blockGreen, fallbackGreen);
                blockBlue = Math.max(blockBlue, fallbackBlue);
            } else if (blockRed == 0.0f && blockGreen == 0.0f && blockBlue == 0.0f
                    && state.getLightEmission() > 0) {
                blockRed = fallbackRed;
                blockGreen = fallbackGreen;
                blockBlue = fallbackBlue;
            }
            blockGreen = RgbSurfaceLightMath.torchGreen(blockRed, blockGreen, blockBlue);
            float vertexSky = RgbSkyLightMath.vertexSkyLevel(
                    instance.getLightCoords(vertex), skyLight, emissive
            );
            skyLit |= vertexSky > 0.0f;
            red = palette.illumination(0, vertexSky, blockRed, blockGain);
            green = palette.illumination(1, vertexSky, blockGreen, blockGain);
            blue = palette.illumination(2, vertexSky, blockBlue, blockGain);
            int source = instance.getColor(vertex);
            int tintedRed = litChannel(ARGB.red(source), red);
            int tintedGreen = litChannel(ARGB.green(source), green);
            int tintedBlue = litChannel(ARGB.blue(source), blue);
            instance.setColor(vertex, ARGB.color(
                    ARGB.alpha(source), tintedRed, tintedGreen, tintedBlue
            ));
            // A full-bright lookup is neutral here: all spatial block and sky brightness is
            // already in the RGB vertex channels, so the vanilla scalar lightmap cannot add
            // white block light a second time.
            instance.setLightCoords(vertex, rgbLightmap);
        }
        if (skyLit) {
            ClientGameplayLightField.noteSkyLitSurface(pos);
        }
    }

    /** Indigo's native terrain path stores the prepared quad in MutableQuadView, not QuadInstance. */
    public static void applySurfaceTint(
            MutableQuadView quad,
            BlockAndTintGetter world,
            BlockState state,
            BlockPos pos,
            Direction faceDirection
    ) {
        if (RendererSettings.renderProfile() != RendererSettings.RenderProfile.MINECRAFT_RGB) {
            return;
        }
        ClientGameplayLightField.LocalLookup light = ClientGameplayLightField.localSampler();
        boolean emissive = quad.emissive() || state.emissiveRendering() || state.getLightEmission() > 0;
        int skyLight = emissive ? fallbackSky(world, pos, faceDirection) : 0;
        float fallbackRed = 0.0f;
        float fallbackGreen = 0.0f;
        float fallbackBlue = 0.0f;
        boolean fire = ClientRgbVisualLightSource.isFire(state);
        if (fire) {
            int source = ClientRgbVisualLightSource.packedFor(state);
            fallbackRed = PackedRgbLight.red(source) / 15.0f;
            fallbackGreen = PackedRgbLight.green(source) / 15.0f;
            fallbackBlue = PackedRgbLight.blue(source) / 15.0f;
        } else if (state.getLightEmission() > 0) {
            String sourceId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
            LightingWorldRule rule = ClientLightingWorldRules.ruleFor(sourceId);
            EmissionColor color = rule == null
                    ? DefaultEmissionColors.forBlock(sourceId, state.getLightEmission())
                    : new EmissionColor(rule.emissionR() / 15.0f, rule.emissionG() / 15.0f, rule.emissionB() / 15.0f);
            float emission = (rule == null ? state.getLightEmission()
                    : rule.gameplayStrengthOr(state.getLightEmission())) / 15.0f;
            fallbackRed = color.red() * emission;
            fallbackGreen = color.green() * emission;
            fallbackBlue = color.blue() * emission;
        }
        SkyPalette palette = skyPalette;
        float blockGain = ClientLightingWorldRules.tuning().brightnessMultiplier();
        boolean perVertex = samplePerVertex();
        if (INDIGO_DIAGNOSTIC_LOGS.get() < 4 && INDIGO_DIAGNOSTIC_LOGS.getAndIncrement() < 4) {
            dev.totem.lumen.TotemLumenClient.LOGGER.info(
                    "RGB Indigo terrain active: pos={}, center=0x{}, vertexSampling={}",
                    pos, Integer.toHexString(light.packedAtCurrentDimension(pos)), perVertex
            );
        }
        float[] blockRgb = RGB_SAMPLE.get();
        // Fabric custom quads may omit both nominal and cull faces. The geometric light face
        // is still available for selecting the incident side of a panel.
        Direction panelDirection = faceDirection == null ? quad.lightFace() : faceDirection;
        PanelSide side = panelSide(world, state, pos, panelDirection, perVertex);
        if (!perVertex) sampleFace(light, pos, side == null ? faceDirection : panelDirection,
                side != null && side.exteriorPanelFace ? 0 : light.packedAtCurrentDimension(pos), blockRgb);
        boolean skyLit = false;
        for (int vertex = 0; vertex < 4; vertex++) {
            if (perVertex) {
                sampleTerrainVertex(pos.getX() + quad.x(vertex), pos.getY() + quad.y(vertex),
                        pos.getZ() + quad.z(vertex), side, light, blockRgb);
            }
            float blockRed = blockRgb[0];
            float blockGreen = blockRgb[1];
            float blockBlue = blockRgb[2];
            if (fire) {
                blockRed = Math.max(blockRed, fallbackRed);
                blockGreen = Math.max(blockGreen, fallbackGreen);
                blockBlue = Math.max(blockBlue, fallbackBlue);
            } else if (blockRed == 0.0f && blockGreen == 0.0f && blockBlue == 0.0f
                    && state.getLightEmission() > 0) {
                blockRed = fallbackRed;
                blockGreen = fallbackGreen;
                blockBlue = fallbackBlue;
            }
            blockGreen = RgbSurfaceLightMath.torchGreen(blockRed, blockGreen, blockBlue);
            float vertexSky = RgbSkyLightMath.vertexSkyLevel(
                    quad.lightmap(vertex), skyLight, emissive
            );
            skyLit |= vertexSky > 0.0f;
            int source = quad.color(vertex);
            quad.color(vertex, ARGB.color(
                    ARGB.alpha(source),
                    litChannel(ARGB.red(source), palette.illumination(0, vertexSky, blockRed, blockGain)),
                    litChannel(ARGB.green(source), palette.illumination(1, vertexSky, blockGreen, blockGain)),
                    litChannel(ARGB.blue(source), palette.illumination(2, vertexSky, blockBlue, blockGain))
            ));
            quad.lightmap(vertex, LightCoordsUtil.FULL_BRIGHT);
        }
        if (skyLit) {
            ClientGameplayLightField.noteSkyLitSurface(pos);
        }
    }

    /** Samples RGB light at a surface vertex, interpolating effective channels without repacking. */
    static void sampleRgbAt(
            double worldX, double worldY, double worldZ,
            ClientGameplayLightField.LocalLookup light, float[] out
    ) {
        double sampleX = worldX - 0.5;
        double sampleY = worldY - 0.5;
        double sampleZ = worldZ - 0.5;
        int baseX = (int) Math.floor(sampleX);
        int baseY = (int) Math.floor(sampleY);
        int baseZ = (int) Math.floor(sampleZ);
        float fractionX = (float) (sampleX - baseX);
        float fractionY = (float) (sampleY - baseY);
        float fractionZ = (float) (sampleZ - baseZ);
        out[0] = 0.0f;
        out[1] = 0.0f;
        out[2] = 0.0f;
        // 頂點可以落在兩個方塊之間。依三軸距離混合鄰近八格的 RGB，表面跨過方塊邊界時亮度才能平順變化。
        if (light.interpolationSectionEmpty(baseX, baseY, baseZ)) return;
        for (int dy = 0; dy <= 1; dy++) {
            float weightY = dy == 0 ? 1.0f - fractionY : fractionY;
            if (weightY <= 0.0f) continue;
            for (int dz = 0; dz <= 1; dz++) {
                float weightZ = dz == 0 ? 1.0f - fractionZ : fractionZ;
                if (weightZ <= 0.0f) continue;
                for (int dx = 0; dx <= 1; dx++) {
                    float weightX = dx == 0 ? 1.0f - fractionX : fractionX;
                    float weight = weightX * weightY * weightZ;
                    if (weight <= 0.0f) continue;
                    int packed = light.packedAtCurrentDimension(
                            baseX + dx, baseY + dy, baseZ + dz
                    );
                    if (packed == 0) continue;
                    int alpha = PackedRgbLight.alpha(packed);
                    out[0] += weight * PackedRgbLight.normalizedChannel(PackedRgbLight.hueRed(packed), alpha);
                    out[1] += weight * PackedRgbLight.normalizedChannel(PackedRgbLight.hueGreen(packed), alpha);
                    out[2] += weight * PackedRgbLight.normalizedChannel(PackedRgbLight.hueBlue(packed), alpha);
                }
            }
        }
    }

    private static int toChannel(float value) {
        return Math.max(0, Math.min(255, Math.round(value * 255.0f)));
    }

    private static int litChannel(int source, float illumination) {
        return Math.max(0, Math.min(255, Math.round(source * Math.min(1.0f, illumination))));
    }

    public static int modelTint(double x, double y, double z, int skyLevel, int emissionFloor) {
        float[] rgb = RGB_SAMPLE.get();
        sampleRgbAt(x, y, z, ClientGameplayLightField.localSampler(), rgb);
        rgb[1] = RgbSurfaceLightMath.torchGreen(rgb[0], rgb[1], rgb[2]);
        SkyPalette palette = skyPalette;
        float gain = ClientLightingWorldRules.tuning().brightnessMultiplier();
        float floor = emissionFloor / 15.0f;
        return ARGB.color(255,
                litChannel(255, Math.max(floor, palette.illumination(0, skyLevel, rgb[0], gain))),
                litChannel(255, Math.max(floor, palette.illumination(1, skyLevel, rgb[1], gain))),
                litChannel(255, Math.max(floor, palette.illumination(2, skyLevel, rgb[2], gain))));
    }

    public static void updateSkyPalette(ClientLevel level) {
        double gamma = Minecraft.getInstance().options.gamma().get();
        float brightnessGain = 1f + 0.16f * (float) gamma;
        float timeFactor = Math.max(0.0f, (15.0f - level.getSkyDarken()) / 15.0f);
        String dimension = level.dimension().identifier().toString();
        var rule = ClientLightingWorldRules.ambient(level.dimension().identifier());
        float ambient = rule.percent() / 100f;
        int ambientColor = rule.color();
        if ("minecraft:the_nether".equals(dimension)) {
            skyPalette = new SkyPalette(1.0f, 0.34f, 0.16f, timeFactor, ambient, ambientColor, 0.0f, brightnessGain, null);
        } else if ("minecraft:the_end".equals(dimension)) {
            skyPalette = new SkyPalette(0.58f, 0.48f, 1.0f, timeFactor, ambient, ambientColor, 0.0f, brightnessGain, null);
        } else {
            float daylight = daylight(level);
            float night = 1.0f - daylight;
            DaylightMap map = null;
            if (level.dimension().equals(net.minecraft.world.level.Level.OVERWORLD)) {
                float blend = DaylightMap.dayWeight(level.getOverworldClockTime());
                if (blend > 0) {
                    var probe = Minecraft.getInstance().gameRenderer.mainCamera().attributeProbe();
                    map = new DaylightMap(blend, probe.getValue(EnvironmentAttributes.SKY_LIGHT_FACTOR, 1f),
                            probe.getValue(EnvironmentAttributes.SKY_LIGHT_COLOR, 1f),
                            probe.getValue(EnvironmentAttributes.AMBIENT_LIGHT_COLOR, 1f), (float) gamma);
                }
            }
            skyPalette = new SkyPalette(
                    0.28f * night + daylight,
                    0.38f * night + daylight,
                    0.82f * night + daylight,
                    timeFactor,
                    ambient, ambientColor,
                    daylight, brightnessGain, map
            );
        }
    }

    // Ordinary quads already carry smoothed sky coordinates from Minecraft.
    // Emissive geometry needs a world sample because its lightmap may be full-bright.
    private static int fallbackSky(BlockAndTintGetter world, BlockPos pos, Direction face) {
        int center = world.getBrightness(LightLayer.SKY, pos);
        return center == 15 || face == null ? center
                : Math.max(center, world.getBrightness(LightLayer.SKY, pos.relative(face)));
    }

    /** A coarse sky epoch for the RGB terrain mesh; ordinary ticks do not remesh the world. */
    public static int skyRefreshKey(ClientLevel level) {
        if (!"minecraft:overworld".equals(level.dimension().identifier().toString())) {
            return 0;
        }
        SkyPalette palette = skyPalette;
        if (palette.map != null && palette.map.weight == 1f) return palette.map.refreshKey;
        int key = (level.getSkyDarken() << 5) | Math.round(palette.daylight * 12.0f);
        return palette.map == null ? key : 31 * key + palette.map.refreshKey;
    }

    private static float daylight(ClientLevel level) {
        long time = Math.floorMod(level.getOverworldClockTime(), 24_000L);
        double sunAngle = (time - 6_000.0) * (Math.PI * 2.0 / 24_000.0);
        return (float) Math.max(0.0, Math.cos(sunAngle));
    }

    record SkyPalette(float red, float green, float blue, float timeFactor,
                              float ambientStrength, int ambientColor, float daylight, float brightnessGain, DaylightMap map) {
        float illumination(int channel, float level, float block, float gain) {
            float ambient = ambientStrength * ((ambientColor >> (8 - 4 * channel)) & 15) / 15f;
            float sky = level * timeFactor / 15f;
            block *= brightnessGain;
            float tint = channel == 0 ? red : channel == 1 ? green : blue;
            if (map == null || level <= 0) {
                return RgbSurfaceLightMath.illumination(ambient, block, brightnessGain * tint * sky, sky * daylight, gain);
            }
            float coverage = Mth.lerp(map.weight, sky * daylight, level / 15f * map.coverage);
            float artificial = RgbSurfaceLightMath.illumination(ambient, block, 0, coverage, gain);
            float sunlight = Mth.lerp(map.weight, ambient + brightnessGain * tint * sky, map.at(channel, level));
            return Math.max(artificial, sunlight);
        }
    }

    private static int toChannel(int value, int maximum) {
        return maximum <= 0 ? 255 : Math.max(0, Math.min(255, Math.round(value * 255.0f / maximum)));
    }
}
