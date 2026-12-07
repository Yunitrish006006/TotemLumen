package dev.totem.lumen.integration;

import dev.totem.lumen.profile.rgb.VanillaRgbLighting;

import dev.totem.lumen.TotemLumenClient;
import dev.totem.lumen.gameplay.light.PackedRgbLight;
import dev.totem.lumen.gameplay.light.RgbLightAttenuation;
import dev.totem.lumen.render.RendererSettings;
import dev.totem.lumen.world.DoorPanel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Util;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Client-side prediction of the gameplay RGB field.
 *
 * <p>This intentionally mirrors the server's source scan, 0..15 component-max propagation and
 * block dampening. It only reads already-loaded client chunks and is bounded per client tick.
 * The server keeps the same engine for gameplay, but does not stream this visual field to the
 * client; vanilla block/chunk updates are the client input for the local calculation.</p>
 */
public final class ClientGameplayLightPredictor {
    private static final Direction[] NEIGHBORS = {
            Direction.WEST, Direction.EAST, Direction.DOWN, Direction.UP, Direction.NORTH, Direction.SOUTH
    };
    private static final int CHUNK_RADIUS = 2;
    private static final int WORK_BUDGET = 24_000;
    private static final long TIME_BUDGET_NANOS = 2_000_000L;
    private static final Predicate<BlockState> EMITS_LIGHT = state -> state.getLightEmission() > 0;

    private static final Map<SectionKey, EmitterPreview> emitterPreviews = new LinkedHashMap<>();
    private static final int MAX_EMITTER_PREVIEWS = 128;
    private static final long PREVIEW_BUDGET_NANOS = TIME_BUDGET_NANOS / 2;
    private static long previewNanos;
    private static int previewWork;

    private static final Predicate<BlockState> GROUND_EMITTER =
            state -> ClientRgbVisualLightSource.isFire(state) || state.is(Blocks.MAGMA_BLOCK);
    private static final Predicate<BlockState> NON_LAVA_EMITTER =
            state -> state.getLightEmission() > 0 && !state.is(Blocks.LAVA);

    private static ClientLevel activeLevel;
    private static String activeDimension;
    private static final Map<ChunkKey, ScanTask> scans = new HashMap<>();
    private static final ArrayDeque<ScanTask> pendingScans = new ArrayDeque<>();
    private static final Map<ChunkKey, ChunkSourceState> chunkSourceStates = new HashMap<>();
    private static final Map<ChunkKey, Long> chunkGenerations = new HashMap<>();
    private static final Set<ChunkKey> reseedAfterRuleChange = new HashSet<>();
    private static final Map<BlockKey, Character> sources = new HashMap<>();
    /** Avoid a whole-world source scan for every bounded RGB correction. */
    private static final Map<SectionKey, Set<BlockKey>> sourcesBySection = new HashMap<>();
    // Interactive edits go to the front, priority emitters to the back. Bulk lava stays in its own FIFO.
    private static final ArrayDeque<ImmediatePropagationTask> urgentPropagations = new ArrayDeque<>();
    private static final ArrayDeque<ImmediatePropagationTask> immediatePropagations = new ArrayDeque<>();
    private static final ArrayDeque<RebuildTask> pendingRebuilds = new ArrayDeque<>();
    private static final Set<SectionKey> queuedRebuilds = new HashSet<>();
    private static final Set<SectionKey> nearbyCorrections = new HashSet<>();
    private static long nextChunkGeneration;
    private static final BlockPos.MutableBlockPos mutablePos = new BlockPos.MutableBlockPos();
    private static int centerChunkX;
    private static int centerChunkZ;
    private static boolean centerKnown;
    private static double lastTravelX = Double.NaN, lastTravelZ;
    private static double travelX, travelZ;
    private static int headingTicks;
    private static double lastTravelY, travelY;
    private static int flankCursor, corridorTurn;
    private static boolean serverAuthoritative;
    private static boolean scanAllLoaded;
    private static boolean scanTurn = true;
    private static boolean immediateTurn = true;
    private static int urgentSlices;
    private static boolean changedThisTick;
    private static int loggedSourceEvents;
    private static int loggedInitialScans;
    private static int loggedRebuildInvalidations;
    private static int lastSkyRefreshKey = Integer.MIN_VALUE;
    private static long lastSkyClock = Long.MIN_VALUE;

    private ClientGameplayLightPredictor() {
    }

    public static void clear() {
        NetherRgbMeshWarmup.clear();
        lastTravelX = Double.NaN;
        headingTicks = 0;
        flankCursor = 0;
        corridorTurn = 0;
        activeLevel = null;
        activeDimension = null;
        clearEmitterPreviews();
        scans.clear();
        pendingScans.clear();
        chunkSourceStates.clear();
        chunkGenerations.clear();
        reseedAfterRuleChange.clear();
        sources.clear();
        sourcesBySection.clear();
        clearImmediatePropagations();
        pendingRebuilds.clear();
        queuedRebuilds.clear();
        nearbyCorrections.clear();
        loggedInitialScans = 0;
        loggedRebuildInvalidations = 0;
        centerKnown = false;
        serverAuthoritative = false;
        scanAllLoaded = true;
        scanTurn = true;
        immediateTurn = true;
        lastSkyRefreshKey = Integer.MIN_VALUE;
        lastSkyClock = Long.MIN_VALUE;
        ClientGameplayLightField.clearLocal();
        ClientGameplayLightField.clearSkyAffected();
    }

    public static void onChunkLoaded(ClientLevel level, LevelChunk chunk) {
        activate(level);
        enterServerAuthorityIfAvailable();
        relightMaterialNeighbors(level, chunk.getPos().x(), chunk.getPos().z());
        LocalPlayer player = Minecraft.getInstance().player;
        boolean preview = player != null && nearbyEmitterChunk(chunk, player);
        if (!serverAuthoritative || RendererSettings.rgbMaterialTransmission() || preview || (player != null && nearPlayerChunk(
                chunk.getPos().x(), chunk.getPos().z(), player
        ))) {
            enqueueScan(level, chunk, false);
            if (preview) requestNearbyEmitters(scans.get(new ChunkKey(chunk.getPos().x(), chunk.getPos().z())), player);
        } else {
            bumpChunkGeneration(new ChunkKey(chunk.getPos().x(), chunk.getPos().z()));
        }
    }

    public static void onChunkUnloaded(ClientLevel level, LevelChunk chunk) {
        if (activeLevel != level) {
            return;
        }
        ChunkKey key = new ChunkKey(chunk.getPos().x(), chunk.getPos().z());
        chunkGenerations.remove(key);
        chunkSourceStates.remove(key);
        reseedAfterRuleChange.remove(key);
        ScanTask scan = scans.remove(key);
        if (scan != null) {
            pendingScans.removeFirstOccurrence(scan);
        }
        Map<SectionKey, Region> corrections = new HashMap<>();
        for (BlockKey source : sourcesInChunk(level, key)) {
            removeSource(source);
            Region influence = Region.aroundBlock(level, new BlockPos(source.x, source.y, source.z));
            corrections.merge(SectionKey.fromBlock(source.x, source.y, source.z), influence, Region::union);
        }
        removePropagationsIf(task -> Math.floorDiv(task.source.x, 16) == key.x
                && Math.floorDiv(task.source.z, 16) == key.z);
        ClientGameplayLightField.clearLocalChunk(activeDimension, key.x, key.z);
        corrections.values().forEach(ClientGameplayLightPredictor::scheduleInfluence);
        relightMaterialNeighbors(level, key.x, key.z);
    }

    // Loading or unloading a source-free chunk can open or cut a path from a neighboring emitter.
    private static void relightMaterialNeighbors(ClientLevel level, int chunkX, int chunkZ) {
        if (!RendererSettings.rgbMaterialTransmission() || sourcesBySection.isEmpty()) return;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            if (dx == 0 && dz == 0) continue;
            for (int i = 0; i < level.getSectionsCount(); i++) {
                int y = level.getSectionYFromSectionIndex(i);
                var section = new SectionKey(chunkX + dx, y, chunkZ + dz);
                if (sourcesBySection.containsKey(section)) scheduleInfluence(Region.around(level, section));
            }
        }
    }

    public static void onBlockChanged(ClientLevel level, BlockPos pos, BlockState oldState, BlockState newState) {
        if (!level.isInsideBuildHeight(pos.getY())) {
            return;
        }
        activate(level);
        enterServerAuthorityIfAvailable();
        BlockKey key = new BlockKey(pos.getX(), pos.getY(), pos.getZ());
        // The source scan is intentionally incremental. During that window a torch can be
        // removed before it has entered `sources`; derive the old value from the actual client
        // block state as well, otherwise the stale propagated field is never scheduled for a
        // rebuild and the light remains visible.
        // 掃描可能還沒記下剛被挖掉的火把，因此也從舊方塊算一次光值；漏掉這步會讓預測光留在地形上。
        char oldSource = sources.getOrDefault(key, sourceFor(oldState));
        char nextSource = sourceFor(newState);
        boolean sourceChanged = oldSource != nextSource;
        boolean materialChanged = RgbBlockTransmission.level(oldState) != RgbBlockTransmission.level(newState);
        boolean propagationChanged = materialChanged || RgbLightAttenuation.propagationChanged(oldState, newState);
        // A flame's age can change before its first scan. Indexing it here without
        // seeding it would make both the near scan and the full scan skip propagation.
        if (!sourceChanged && !propagationChanged) return;

        bumpChunkGeneration(new ChunkKey(pos.getX() >> 4, pos.getZ() >> 4));
        if (sourceChanged) {
            if (nextSource == 0) removeSource(key);
            else putSource(key, nextSource);
        }
        if (propagationChanged) ClientHeldLightField.chunkChanged(level, pos.getX() >> 4, pos.getZ() >> 4);
        Region influence = Region.aroundBlock(level, pos);
        boolean panelMoved = DoorPanel.face(oldState) != DoorPanel.face(newState);
        if (materialChanged || panelMoved) {
            // A sliced additive flood can still have nodes on the far side of the old panel.
            // Replace the affected source's whole flood so other branches finish lighting too.
            removePropagationsIf(task -> {
                BlockKey source = task.source;
                if (!influence.contains(source.x, source.y, source.z)) return false;
                scheduleInfluence(Region.aroundBlock(level, new BlockPos(source.x, source.y, source.z)));
                return true;
            });
        }
        ClientGameplayLightField.markSpeculativeRegion(
                activeDimension,
                influence.minX, influence.minY, influence.minZ,
                influence.maxX, influence.maxY, influence.maxZ
        );
        if (sourceChanged && loggedSourceEvents++ < 16) {
            TotemLumenClient.LOGGER.info(
                    "RGBA source changed: pos={}, oldA={}, newA={}, newHue=({},{},{})",
                    pos, PackedRgbLight.alpha(oldSource), PackedRgbLight.alpha(nextSource),
                    PackedRgbLight.hueRed(nextSource), PackedRgbLight.hueGreen(nextSource),
                    PackedRgbLight.hueBlue(nextSource)
            );
        }
        Region affected = sourceChanged ? influence
                : new Region(pos.getX(), pos.getY(), pos.getZ(), pos.getX(), pos.getY(), pos.getZ());
        refreshOverlappingRebuilds(List.of(affected));
        if (sourceChanged) {
            if (oldSource == 0 && nextSource != 0) {
                // Additions follow the vanilla fast path: publish the source and propagate from
                // it immediately. The bounded correction task verifies the settled result.
                ClientGameplayLightField.setLocalPacked(
                        activeDimension, pos.getX(), pos.getY(), pos.getZ(), nextSource
                );
                ClientGameplayLightField.finishLocalBatch(true);
                ClientGameplayLightField.requestImmediateUpload();
                // Flowing lava produces ordinary block updates as it spreads. Keep that
                // background work behind player edits and newly discovered ground emitters.
                boolean flowingLava = level.dimension().equals(Level.NETHER) && newState.is(Blocks.LAVA)
                        && !newState.getFluidState().isSource();
                queueImmediatePropagation(key, nextSource, !flowingLava);
                if (serverAuthoritative && RendererSettings.rgbMaterialTransmission()) scheduleInfluence(influence);
            } else {
                removePropagationsIf(task -> task.source.equals(key));
                // Keep the last complete field visible until the replacement is ready.
                // Clearing the entire influence radius here made other nearby lights blink.
                scheduleInfluence(influence);
                if (NON_LAVA_EMITTER.test(oldState) || NON_LAVA_EMITTER.test(newState)) {
                    prioritizeNearbyCorrection(pos, influence);
                }
                ClientGameplayLightField.requestImmediateUpload();
            }
        } else {
            scheduleInfluence(influence);
            // A closing panel must retire its last open field ahead of background source discovery.
            if (panelMoved) prioritizeNearbyCorrection(pos, influence);
        }
    }

    /** Invalidate even a fully dark field when a new resource pack changes its aperture. */
    public static void transmissionChanged() {
        ClientHeldLightField.clear();
        clearPredictionWork();
    }

    public static void requestRebuild() {
        if (activeLevel == null) {
            return;
        }
        enterServerAuthorityIfAvailable();
        if (serverAuthoritative && !RendererSettings.rgbMaterialTransmission()) {
            // The server will rebuild from the new rules and stream stable sections. Any old
            // local work uses the previous rules and must not overlay those sections later.
            clearPredictionWork();
            return;
        }
        // World-rule snapshots can arrive after the chunk scan. Re-evaluate the live states
        // before rebuilding, or already-placed lights keep their previous data-pack colors.
        Iterator<Map.Entry<BlockKey, Character>> iterator = sources.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<BlockKey, Character> entry = iterator.next();
            BlockKey key = entry.getKey();
            mutablePos.set(key.x, key.y, key.z);
            char current = sourceFor(activeLevel.getBlockState(mutablePos));
            if (current == 0) {
                iterator.remove();
                unindexSource(key);
            } else {
                entry.setValue(current);
            }
        }
        ClientGameplayLightField.clearLocal();
        clearImmediatePropagations();
        pendingRebuilds.clear();
        queuedRebuilds.clear();
        nearbyCorrections.clear();
        reseedAfterRuleChange.clear();
        for (BlockKey source : sources.keySet()) {
            Region influence = Region.aroundBlock(activeLevel, new BlockPos(source.x, source.y, source.z));
            ClientGameplayLightField.markSpeculativeRegion(
                    activeDimension,
                    influence.minX, influence.minY, influence.minZ,
                    influence.maxX, influence.maxY, influence.maxZ
            );
            scheduleInfluence(influence);
            reseedAfterRuleChange.add(new ChunkKey(
                    Math.floorDiv(source.x, 16), Math.floorDiv(source.z, 16)
            ));
        }
        for (ChunkKey chunk : List.copyOf(chunkSourceStates.keySet())) {
            bumpChunkGeneration(chunk);
        }
        clearEmitterPreviews();
        chunkSourceStates.clear();
        // A previous rule may have suppressed an emitter entirely, so it will not be in
        // `sources`. Revisit loaded nearby chunks on the next tick as well.
        centerKnown = false;
        scanAllLoaded = true;
    }

    /** Re-extract already-built terrain when switching between pure and RGB presentation. */
    public static void onProfileChanged(ClientLevel level, LocalPlayer player) {
        activate(level);
        queueLoadedTerrainRefresh(level, player);
    }

    /** Refresh all actually loaded terrain, nearest first, when baked RGB sky lighting changes. */
    private static int queueLoadedTerrainRefresh(ClientLevel level, LocalPlayer player) {
        if (player == null) {
            return 0;
        }
        String dimension = level.dimension().identifier().toString();
        int playerChunkX = Math.floorDiv(player.blockPosition().getX(), 16);
        int playerChunkZ = Math.floorDiv(player.blockPosition().getZ(), 16);
        int viewRadius = Math.min(32, Math.max(2, Minecraft.getInstance().options.renderDistance().get() + 1));
        int queued = 0;
        for (int radius = 0; radius <= viewRadius; radius++) {
            for (int offsetZ = -radius; offsetZ <= radius; offsetZ++) {
                for (int offsetX = -radius; offsetX <= radius; offsetX++) {
                    if (Math.max(Math.abs(offsetX), Math.abs(offsetZ)) != radius) {
                        continue;
                    }
                    int chunkX = playerChunkX + offsetX;
                    int chunkZ = playerChunkZ + offsetZ;
                    LevelChunk chunk = level.getChunkSource().getChunk(
                            chunkX, chunkZ, ChunkStatus.FULL, false
                    );
                    if (chunk == null) {
                        continue;
                    }
                    LevelChunkSection[] sections = chunk.getSections();
                    for (int index = 0; index < sections.length; index++) {
                        if (!sections[index].hasOnlyAir()) {
                            ClientGameplayLightField.markSectionDirty(
                                    dimension, chunkX, chunk.getSectionYFromSectionIndex(index), chunkZ
                            );
                            queued++;
                        }
                    }
                }
            }
        }
        return queued;
    }

    private static int queueSkyAffectedTerrainRefresh(ClientLevel level, LocalPlayer player) {
        if (player == null) {
            return 0;
        }
        String dimension = level.dimension().identifier().toString();
        int playerChunkX = Math.floorDiv(player.blockPosition().getX(), 16);
        int playerChunkZ = Math.floorDiv(player.blockPosition().getZ(), 16);
        int viewRadius = Math.min(32, Math.max(2, Minecraft.getInstance().options.renderDistance().get() + 1));
        List<ClientGameplayLightField.SectionCoordinate> affected = new ArrayList<>(
                ClientGameplayLightField.skyAffectedSections(dimension)
        );
        affected.sort(Comparator.comparingInt(section ->
                Math.max(Math.abs(section.x() - playerChunkX), Math.abs(section.z() - playerChunkZ))
        ));
        int queued = 0;
        for (ClientGameplayLightField.SectionCoordinate section : affected) {
            if (Math.max(Math.abs(section.x() - playerChunkX), Math.abs(section.z() - playerChunkZ))
                    > viewRadius) {
                continue;
            }
            if (level.getChunkSource().getChunk(section.x(), section.z(), ChunkStatus.FULL, false) != null) {
                ClientGameplayLightField.markSkySectionDirty(
                        dimension, section.x(), section.y(), section.z()
                );
                queued++;
            }
        }
        return queued;
    }

    public static void tick(ClientLevel level, LocalPlayer player) {
        long diagnosticStart = System.nanoTime();
        activate(level);
        enterServerAuthorityIfAvailable();
        ClientGameplayLightField.advancePredictionTick();
        if (RendererSettings.renderProfile() == RendererSettings.RenderProfile.MINECRAFT_RGB) {
            int skyKey = VanillaRgbLighting.skyRefreshKey(level);
            long clock = level.getOverworldClockTime();
            long elapsed = lastSkyClock == Long.MIN_VALUE ? 0L
                    : Math.floorMod(clock - lastSkyClock, 24_000L);
            boolean clockJumped = lastSkyClock != Long.MIN_VALUE
                    && Math.min(elapsed, 24_000L - elapsed) > 40L;
            if (lastSkyRefreshKey != Integer.MIN_VALUE
                    && (skyKey != lastSkyRefreshKey || clockJumped)) {
                int queued = queueSkyAffectedTerrainRefresh(level, player);
                TotemLumenClient.LOGGER.info(
                        "RGB sky epoch changed: previous={}, current={}, clockJump={}, terrainSectionsQueued={}",
                        lastSkyRefreshKey, skyKey, clockJumped, queued
                );
            }
            lastSkyRefreshKey = skyKey;
            lastSkyClock = clock;
        } else {
            lastSkyRefreshKey = Integer.MIN_VALUE;
            lastSkyClock = Long.MIN_VALUE;
        }
        if (player != null) {
            int nextChunkX = Math.floorDiv(player.blockPosition().getX(), 16);
            int nextChunkZ = Math.floorDiv(player.blockPosition().getZ(), 16);
            if (!centerKnown || Math.abs(nextChunkX - centerChunkX) > 1 || Math.abs(nextChunkZ - centerChunkZ) > 1) {
                // Loaded chunks retain their source index and light until an edit or unload.
                centerChunkX = nextChunkX;
                centerChunkZ = nextChunkZ;
                centerKnown = true;
                enqueueVisibleChunks(level);
            }
        }

        long start = System.nanoTime() - previewNanos;
        int remaining = WORK_BUDGET - previewWork;
        previewNanos = 0;
        previewWork = 0;
        changedThisTick = false;
        if (player != null) {
            updateTravelHeading(player);
            remaining -= publishEmitterPreviews(player, start + PREVIEW_BUDGET_NANOS);
            if (!scans.isEmpty()) {
                remaining -= primeNearbyGroundLights(player.blockPosition(), start + TIME_BUDGET_NANOS / 4);
                remaining -= primeTravelCorridor(player, start + TIME_BUDGET_NANOS / 2);
            }
        }
        // 讓即時傳播、區塊掃描與校正輪流取得工作量。每 tick 同時限制步數與耗時，避免第一次走進亮區時卡住一整幀。
        while (remaining > 0 && System.nanoTime() - start < TIME_BUDGET_NANOS) {
            int used;
            var ready = nextPropagationQueue();
            ImmediatePropagationTask immediate = ready.peekFirst();
            ScanTask scan = nextScan();
            RebuildTask rebuild = nextReadyRebuild();
            if (immediate != null && (immediateTurn || (scan == null && rebuild == null))) {
                urgentSlices = ready == immediatePropagations ? 0 : Math.min(3, urgentSlices + 1);
                used = immediate.process(Math.min(remaining, 4096));
                if (immediate.complete) {
                    ready.removeFirst();
                }
                immediateTurn = false;
            } else if (scanBeforeRebuild(scan != null, rebuild != null, scanTurn)) {
                used = scan.process(Math.min(remaining, scan.nether ? 512 : 4096));
                if (scan.complete) {
                    finishScan(scan);
                }
                scanTurn = false;
                immediateTurn = true;
            } else if (rebuild != null) {
                used = rebuild.process(Math.min(remaining, 4096));
                if (rebuild.complete()) {
                    boolean published = rebuild.publish();
                    pendingRebuilds.removeFirst();
                    queuedRebuilds.remove(rebuild.anchor);
                    if (published) nearbyCorrections.remove(rebuild.anchor);
                    else if (nearbyCorrections.contains(rebuild.anchor)) rescheduleCoreRebuild(rebuild.anchor);
                    else scheduleCoreRebuild(rebuild.anchor);
                }
                scanTurn = true;
                immediateTurn = true;
            } else {
                break;
            }
            if (used <= 0) {
                break;
            }
            remaining -= used;
        }
        ClientGameplayLightField.finishLocalBatch(changedThisTick);
        RgbLatencyDiagnostics.recordPredictor(
                System.nanoTime() - diagnosticStart,
                WORK_BUDGET - remaining,
                scans.size(),
                pendingRebuilds.size(),
                immediatePropagations.size() + urgentPropagations.size()
        );
    }

    private static boolean scanBeforeRebuild(boolean hasScan, boolean hasRebuild, boolean scanTurn) {
        return hasScan && (scanTurn || !hasRebuild);
    }

    /** Build-time guard: old-world scans must progress alongside correction and immediate work. */
    static void verifyScanScheduling() {
        if (!scanBeforeRebuild(true, true, true)
                || scanBeforeRebuild(true, true, false)
                || !scanBeforeRebuild(true, false, false)
                || scanBeforeRebuild(false, true, true)) {
            throw new IllegalStateException("RGB chunk scans must alternate with region rebuilds");
        }
    }

    /** Build-time guard for overlapping correction regions across chunk boundaries. */
    static void verifyRebuildOverlap() {
        if (activeLevel != null || !pendingRebuilds.isEmpty() || !queuedRebuilds.isEmpty()) {
            throw new IllegalStateException("RGB rebuild verifier requires an unused predictor");
        }
        Region light = new Region(-17, 64, -1, 13, 94, 29);
        if (!light.intersects(new Region(13, 75, 0, 30, 90, 20))
                || light.intersects(new Region(14, 75, 0, 30, 90, 20))) {
            throw new IllegalStateException("RGB rebuilds must invalidate all overlapping light influence");
        }
        SectionKey anchor = new SectionKey(-1, 4, 0);
        try {
            var task = new RebuildTask(anchor, light);
            pendingRebuilds.addLast(task);
            queuedRebuilds.add(anchor);
            if (refreshOverlappingRebuilds(List.of(light)) != 0 || pendingRebuilds.peekFirst() != task) {
                throw new IllegalStateException("Unstarted RGB rebuilds must retain their queue position");
            }
            task.started = true;
            if (refreshOverlappingRebuilds(List.of(new Region(14, 75, 0, 30, 90, 20))) != 0
                    || pendingRebuilds.size() != 1
                    || refreshOverlappingRebuilds(List.of(new Region(13, 75, 0, 30, 90, 20))) != 1
                    || !pendingRebuilds.isEmpty()) {
                throw new IllegalStateException("Stale RGB rebuilds must be invalidated on overlap");
            }
        } finally {
            pendingRebuilds.clear();
            queuedRebuilds.clear();
            nearbyCorrections.clear();
        }
    }

    /** Build-time guard for the first visible RGB sample from an existing-world emitter. */
    static void verifyDiscoveredSourceFastPath() {
        if (activeLevel != null || !sources.isEmpty() || !immediatePropagations.isEmpty()) {
            throw new IllegalStateException("RGB loaded-source verifier requires an unused predictor");
        }
        String previousDimension = activeDimension;
        BlockKey source = new BlockKey(-17, 64, 3);
        char packed = (char) 0xF321;
        try {
            activeDimension = "minecraft:overworld";
            publishDiscoveredSource(source, packed, false);
            if (ClientGameplayLightField.localPackedAt(activeDimension, source.x, source.y, source.z) != packed
                    || immediatePropagations.size() != 1) {
                throw new IllegalStateException("Existing RGB sources must seed the field before rebuild");
            }
        } finally {
            clearImmediatePropagations();
            ClientGameplayLightField.clearLocal();
            activeDimension = previousDimension;
            changedThisTick = false;
        }
    }

    /** Build-time guard: a newly placed source must not wait behind loaded-world emitters. */
    static void verifyLocalSourcePriority() {
        if (activeLevel != null || !immediatePropagations.isEmpty()) {
            throw new IllegalStateException("RGB source-priority verifier requires an unused predictor");
        }
        BlockKey discovered = new BlockKey(0, 64, 0);
        BlockKey placed = new BlockKey(1, 64, 0);
        try {
            queueImmediatePropagation(discovered, (char) 0xF321, false);
            BlockKey fire = new BlockKey(2, 64, 0);
            queueScannedEmitter(fire, (char) 0xF321, 0);
            queueImmediatePropagation(placed, (char) 0xF321, true);
            urgentSlices = 3;
            if (nextPropagationQueue() != urgentPropagations || !urgentPropagations.removeFirst().source.equals(placed)
                    || nextPropagationQueue() != immediatePropagations) {
                throw new IllegalStateException("Player edits take priority and bulk lava must get a work slice");
            }
            urgentSlices = 0;
            if (nextPropagationQueue() != urgentPropagations || !urgentPropagations.removeFirst().source.equals(fire)
                    || !immediatePropagations.peekFirst().source.equals(discovered)) {
                throw new IllegalStateException("Local RGB edits must precede background emitters");
            }
        } finally {
            clearImmediatePropagations();
        }
    }

    private static void activate(ClientLevel level) {
        String dimension = level.dimension().identifier().toString();
        if (activeLevel == level && dimension.equals(activeDimension)) {
            return;
        }
        clear();
        activeLevel = level;
        activeDimension = dimension;
    }

    private static void enterServerAuthorityIfAvailable() {
        if (serverAuthoritative || activeDimension == null
                || !ClientGameplayLightField.hasServerField(activeDimension)) {
            return;
        }
        serverAuthoritative = true;
        clearPredictionWork();
    }

    private static void clearPredictionWork() {
        clearEmitterPreviews();
        scans.clear();
        pendingScans.clear();
        chunkSourceStates.clear();
        chunkGenerations.clear();
        reseedAfterRuleChange.clear();
        sources.clear();
        sourcesBySection.clear();
        clearImmediatePropagations();
        pendingRebuilds.clear();
        queuedRebuilds.clear();
        nearbyCorrections.clear();
        centerKnown = false;
        scanAllLoaded = true;
        ClientGameplayLightField.clearLocal();
    }

    private static boolean nearPlayerChunk(int chunkX, int chunkZ, LocalPlayer player) {
        int playerChunkX = Math.floorDiv(player.blockPosition().getX(), 16);
        int playerChunkZ = Math.floorDiv(player.blockPosition().getZ(), 16);
        return Math.abs(chunkX - playerChunkX) <= CHUNK_RADIUS
                && Math.abs(chunkZ - playerChunkZ) <= CHUNK_RADIUS;
    }

    private static boolean nearbyEmitterChunk(LevelChunk chunk, LocalPlayer player) {
        if (Math.abs(chunk.getPos().x() - player.chunkPosition().x()) > 5
                || Math.abs(chunk.getPos().z() - player.chunkPosition().z()) > 5) return false;
        int center = chunk.getSectionIndex(player.blockPosition().getY());
        var sections = chunk.getSections();
        for (int i = Math.max(0, center - 1); i <= Math.min(sections.length - 1, center + 1); i++) {
            if (sections[i].maybeHas(EMITS_LIGHT)) return true;
        }
        return false;
    }

    private static void requestNearbyEmitters(ScanTask scan, LocalPlayer player) {
        if (scan == null) return;
        int center = scan.chunk.getSectionIndex(player.blockPosition().getY());
        requestEmitterPreview(scan, center);
        requestEmitterPreview(scan, center - 1);
        requestEmitterPreview(scan, center + 1);
    }

    private static void enqueueVisibleChunks(ClientLevel level) {
        // addFirst in outer-to-inner order puts the player's own chunk ahead of the
        // potentially large FIFO accumulated while an existing world was loading.
        var player = Minecraft.getInstance().player;
        boolean includeLoaded = scanAllLoaded && RendererSettings.rgbMaterialTransmission();
        scanAllLoaded = false;
        int radiusLimit = player != null ? 5 : CHUNK_RADIUS;
        if (includeLoaded && player != null) radiusLimit = Minecraft.getInstance().options.getEffectiveRenderDistance() + 3;
        for (int radius = radiusLimit; radius >= 0; radius--) {
            for (int offsetZ = -radius; offsetZ <= radius; offsetZ++) {
                for (int offsetX = -radius; offsetX <= radius; offsetX++) {
                    if (Math.max(Math.abs(offsetX), Math.abs(offsetZ)) != radius) {
                        continue;
                    }
                    int chunkX = centerChunkX + offsetX;
                    int chunkZ = centerChunkZ + offsetZ;
                    LevelChunk chunk = level.getChunkSource().getChunk(chunkX, chunkZ, ChunkStatus.FULL, false);
                    if (chunk == null) continue;
                    boolean preview = player != null && nearbyEmitterChunk(chunk, player);
                    if (includeLoaded || radius <= CHUNK_RADIUS || preview) {
                        enqueueScan(level, chunk, true);
                        if (preview) requestNearbyEmitters(scans.get(new ChunkKey(chunkX, chunkZ)), player);
                    }
                }
            }
        }
    }

    private static void enqueueScan(ClientLevel level, LevelChunk chunk, boolean priority) {
        ChunkKey key = new ChunkKey(chunk.getPos().x(), chunk.getPos().z());
        if (priority
                && chunkSourceStates.get(key) == ChunkSourceState.READY
                && !reseedAfterRuleChange.contains(key)) {
            return;
        }
        ScanTask old = scans.get(key);
        if (priority && old != null && old.chunk == chunk
                && chunkSourceStates.get(key) == ChunkSourceState.SCANNING) {
            pendingScans.removeFirstOccurrence(old);
            pendingScans.addFirst(old);
            return;
        }
        bumpChunkGeneration(key);
        chunkSourceStates.put(key, ChunkSourceState.SCANNING);
        if (old != null) {
            old.cancelled = true;
        }
        // A rescan must not remove still-present emitters before the scan finishes. Doing so
        // temporarily drops their RGB contribution and makes lights flash as chunks are revisited.
        ScanTask scan = new ScanTask(level, chunk);
        if (old != null) scan.earlySources.addAll(old.earlySources);
        scans.put(key, scan);
        if (priority) {
            pendingScans.addFirst(scan);
        } else {
            pendingScans.addLast(scan);
        }
    }

    // A nearby flame may lie across a chunk border while the main scanner is busy with lava.
    // Give the player's immediate surroundings a bounded slice of the existing tick budget.
    private static int primeNearbyGroundLights(BlockPos player, long deadline) {
        int used = 0;
        for (int cz = (player.getZ() - 8) >> 4; cz <= (player.getZ() + 8) >> 4; cz++) {
            for (int cx = (player.getX() - 8) >> 4; cx <= (player.getX() + 8) >> 4; cx++) {
                ScanTask scan = scans.get(new ChunkKey(cx, cz));
                if (scan == null) continue;
                if (System.nanoTime() >= deadline) return used;
                used += scan.primeNearby(player, 128, deadline);
            }
        }
        return used;
    }

    private static void updateTravelHeading(LocalPlayer player) {
        double dx = player.getX() - lastTravelX, dz = player.getZ() - lastTravelZ;
        travelY = Double.isNaN(lastTravelX) ? 0 : Math.clamp(player.getY() - lastTravelY, -1.5, 1.5);
        lastTravelY = player.getY();
        lastTravelX = player.getX();
        lastTravelZ = player.getZ();
        double speed = Math.hypot(dx, dz);
        if (speed >= 0.02 && speed <= 12) {
            travelX = dx / speed;
            travelZ = dz / speed;
            headingTicks = 5;
        } else if (speed == 0 && headingTicks > 0) {
            headingTicks--;
        } else {
            double yaw = Math.toRadians(player.getYRot());
            travelX = -Math.sin(yaw);
            travelZ = Math.cos(yaw);
            headingTicks = 0;
        }
    }

    // Only probe chunks already received. Keep a separate cursor so turning or crossing
    // a chunk border doesn't restart the immediate scan or disturb the full scan queue.
    private static int primeTravelCorridor(LocalPlayer player, long deadline) {
        int used = 0;
        var origin = player.blockPosition();
        int y = origin.getY() + (int) Math.round(travelY * 12);
        // Include the current column on descents. Probe ahead, then sweep both sides
        // over successive ticks so a sharp turn can reuse earlier discovery.
        int first = corridorTurn++ & 3;
        long corridorDeadline = deadline - TIME_BUDGET_NANOS / 12;
        for (int i = 0; i < 4 && System.nanoTime() < corridorDeadline; i++) {
            int distance = ((first + i) & 3) * 16;
            int x = (int) Math.floor(player.getX() + travelX * distance);
            int z = (int) Math.floor(player.getZ() + travelZ * distance);
            ScanTask scan = scans.get(new ChunkKey(x >> 4, z >> 4));
            if (scan != null) used += scan.primeAhead(y, corridorDeadline, 1024);
        }
        for (int i = 0; i < 8 && System.nanoTime() < deadline; i++) {
            int slot = flankCursor++;
            if (flankCursor == 49) flankCursor = 0;
            int cx = (origin.getX() >> 4) + slot % 7 - 3;
            int cz = (origin.getZ() >> 4) + slot / 7 - 3;
            var scan = scans.get(new ChunkKey(cx, cz));
            if (scan != null) used += scan.primeAhead(y, deadline, 512);
        }
        return used;
    }

    // Extract immutable section data on the client thread. Workers only locate possible
    // emitters; block rules, propagation and publishing always run against live client state.
    private record EmitterPreview(ScanTask scan, int index, CompletableFuture<EmitterPositions> positions) {}

    private record EmitterPositions(BitSet regular, BitSet lava) {}
    private static final int LAVA_PREVIEW_WORK = 32;

    private static void clearEmitterPreviews() {
        emitterPreviews.values().forEach(task -> task.positions.cancel(false));
        emitterPreviews.clear();
        previewNanos = 0;
        previewWork = 0;
    }

    private static void requestEmitterPreview(ScanTask scan, int index) {
        if (index < 0 || index >= scan.sections.length || scan.previewRequested.get(index)
                || emitterPreviews.size() >= MAX_EMITTER_PREVIEWS) return;
        var section = scan.sections[index];
        // Leave worker slots for small, distinct lights during a lava-ocean chunk burst.
        if (emitterPreviews.size() >= MAX_EMITTER_PREVIEWS / 2 && !section.maybeHas(NON_LAVA_EMITTER)) return;
        scan.previewRequested.set(index);
        if (!section.maybeHas(EMITS_LIGHT)) return;
        var snapshot = section.getStates().copy();
        var positions = CompletableFuture.supplyAsync(() -> {
            var regular = new BitSet();
            var lava = new BitSet();
            for (int i = 0; i < 4096; i++) {
                int x = i & 15, y = i >> 8, z = i >> 4 & 15;
                var state = snapshot.get(x, y, z);
                if (!EMITS_LIGHT.test(state)) continue;
                if (!state.is(Blocks.LAVA)) regular.set(i);
                else if (x == 0 || y == 0 || z == 0 || x == 15 || y == 15 || z == 15
                        || snapshot.get(x - 1, y, z) != state || snapshot.get(x + 1, y, z) != state
                        || snapshot.get(x, y - 1, z) != state || snapshot.get(x, y + 1, z) != state
                        || snapshot.get(x, y, z - 1) != state || snapshot.get(x, y, z + 1) != state) lava.set(i);
            }
            return new EmitterPositions(regular, lava);
        }, Util.backgroundExecutor());
        var key = new SectionKey(scan.chunkKey.x, scan.chunk.getSectionYFromSectionIndex(index), scan.chunkKey.z);
        var previous = emitterPreviews.put(key, new EmitterPreview(scan, index, positions));
        if (previous != null) previous.positions.cancel(false);
    }

    // Region extraction runs before worker-side vertex tinting. Never wait for a future.
    public static void previewEmitterSection(ClientLevel level, int cx, int sy, int cz) {
        if (!Minecraft.getInstance().isSameThread() || level != activeLevel
                || RendererSettings.renderProfile() != RendererSettings.RenderProfile.MINECRAFT_RGB
                || previewNanos >= PREVIEW_BUDGET_NANOS || previewWork >= 4096) return;
        var player = Minecraft.getInstance().player;
        if (player == null || Math.abs(cx - player.chunkPosition().x()) > 5
                || Math.abs(cz - player.chunkPosition().z()) > 5) return;
        long start = System.nanoTime();
        var chunkKey = new ChunkKey(cx, cz);
        var scan = scans.get(chunkKey);
        int index = level.getSectionIndexFromSectionY(sy);
        if (scan == null) {
            // A visible canopy or cavern can lie outside the player's three prefetch layers.
            if (chunkSourceStates.get(chunkKey) == ChunkSourceState.READY) return;
            var chunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
            if (chunk == null || index < 0 || index >= chunk.getSections().length
                    || !chunk.getSections()[index].maybeHas(EMITS_LIGHT)) return;
            enqueueScan(level, chunk, false);
            scan = scans.get(chunkKey);
        }
        requestEmitterPreview(scan, index);
        var key = new SectionKey(cx, sy, cz);
        var task = emitterPreviews.get(key);
        if (task != null && task.scan == scan && task.positions.isDone()) {
            int seeds = scan.earlySources.size();
            previewWork += publishEmitters(task, false, start + PREVIEW_BUDGET_NANOS - previewNanos, 4096 - previewWork);
            if (scan.earlySources.size() != seeds) ClientGameplayLightField.finishLocalBatch(true);
        }
        previewNanos += System.nanoTime() - start;
    }

    private static int publishEmitterPreviews(LocalPlayer player, long deadline) {
        int work = 0;
        if (emitterPreviews.isEmpty()) return work;
        var tasks = new ArrayList<>(emitterPreviews.values());
        double cx = player.getX() / 16, cz = player.getZ() / 16;
        tasks.sort(Comparator.comparingDouble(task -> {
            double x = task.scan.chunkKey.x + 0.5 - cx, z = task.scan.chunkKey.z + 0.5 - cz;
            return x * x + z * z - 2 * (x * travelX + z * travelZ);
        }));
        // Reserve a small slice for lava. Extraction only consumes the regular lane.
        long regularDeadline = deadline - PREVIEW_BUDGET_NANOS / 8;
        for (var task : tasks) {
            if (System.nanoTime() >= regularDeadline || work >= 4096) break;
            work += publishEmitters(task, false, regularDeadline, 4096 - work);
        }
        int lavaWork = 0;
        for (var task : tasks) {
            if (System.nanoTime() >= deadline || lavaWork >= LAVA_PREVIEW_WORK) break;
            lavaWork += publishEmitters(task, true, deadline, LAVA_PREVIEW_WORK - lavaWork);
        }
        emitterPreviews.values().removeIf(task -> {
            if (scans.get(task.scan.chunkKey) != task.scan) {
                task.positions.cancel(false);
                return true;
            }
            if (task.positions.isCompletedExceptionally()) return true;
            var result = task.positions.getNow(null);
            return result != null && result.regular.isEmpty() && result.lava.isEmpty();
        });
        return work + lavaWork;
    }

    private static int publishEmitters(EmitterPreview task, boolean lava, long deadline, int budget) {
        if (scans.get(task.scan.chunkKey) != task.scan || task.positions.isCompletedExceptionally()) return 0;
        var result = task.positions.getNow(null);
        if (result == null) return 0;
        var positions = lava ? result.lava : result.regular;
        int used = 0;
        var scan = task.scan;
        var section = scan.sections[task.index];
        int y = scan.chunk.getSectionYFromSectionIndex(task.index) << 4;
        for (int i = positions.nextSetBit(0); i >= 0 && used < budget && System.nanoTime() < deadline;
             i = positions.nextSetBit(i + 1)) {
            positions.clear(i);
            used++;
            int lx = i & 15, ly = i >> 8, lz = (i >> 4) & 15;
            var state = section.getBlockState(lx, ly, lz);
            if (EMITS_LIGHT.test(state) && state.is(Blocks.LAVA) == lava) {
                var pos = new BlockKey(scan.chunkKey.x * 16 + lx, y + ly, scan.chunkKey.z * 16 + lz);
                char packed = sourceFor(state);
                if (!lava) used += scan.seedEarly(pos, packed, Math.min(128, budget - used));
                else if (packed != 0 && !sources.containsKey(pos)) {
                    putSource(pos, packed);
                    scan.earlySources.add(pos);
                    publishDiscoveredSource(pos, packed, false);
                }
            }
        }
        return used;
    }

    private static ScanTask nextScan() {
        while (!pendingScans.isEmpty()) {
            ScanTask scan = pendingScans.peekFirst();
            if (scan.cancelled) {
                pendingScans.removeFirst();
                continue;
            }
            return scan;
        }
        return null;
    }

    private static RebuildTask nextReadyRebuild() {
        // Unready jobs rotate to the tail. A large lava backlog must not use up the
        // tick budget solely checking the same neighboring chunks for readiness.
        int attempts = Math.min(8, pendingRebuilds.size());
        while (attempts-- > 0 && !pendingRebuilds.isEmpty()) {
            RebuildTask task = pendingRebuilds.removeFirst();
            if (task.started || regionSourcesReady(task.region)) {
                pendingRebuilds.addFirst(task);
                return task;
            }
            pendingRebuilds.addLast(task);
        }
        return null;
    }

    private static void finishScan(ScanTask scan) {
        pendingScans.removeFirstOccurrence(scan);
        scans.remove(scan.chunkKey, scan);
        chunkSourceStates.put(scan.chunkKey, ChunkSourceState.READY);
        bumpChunkGeneration(scan.chunkKey);
        boolean reseed = reseedAfterRuleChange.remove(scan.chunkKey);
        Map<BlockKey, Character> observed = new HashMap<>();
        // Live seed values, independent of scan ordering. Keep section borders conservative.
        char[][] lava = new char[scan.sections.length][];
        int interiorLava = 0;
        Map<SectionKey, Region> corrections = new HashMap<>();
        List<Region> changedInfluences = new ArrayList<>();
        for (BlockKey source : scan.discoveredSources) {
            mutablePos.set(source.x, source.y, source.z);
            var state = activeLevel.getBlockState(mutablePos);
            char current = sourceFor(state);
            if (current != 0) {
                if (state.is(Blocks.LAVA)) {
                    int section = scan.chunk.getSectionIndex(source.y);
                    if (lava[section] == null) lava[section] = new char[4096];
                    lava[section][localIndex(source)] = current;
                }
                observed.put(source, current);
            }
        }
        for (BlockKey source : sourcesInChunk(activeLevel, scan.chunkKey)) {
            if (!observed.containsKey(source)) {
                // A block update can add a torch after the scanner has passed its voxel.
                // Recheck live state before treating its absence from the snapshot as removal.
                mutablePos.set(source.x, source.y, source.z);
                char live = sourceFor(activeLevel.getBlockState(mutablePos));
                if (live != 0) {
                    observed.put(source, live);
                    continue;
                }
                removeSource(source);
                Region influence = Region.aroundBlock(activeLevel,
                        new BlockPos(source.x, source.y, source.z));
                changedInfluences.add(influence);
                corrections.merge(SectionKey.fromBlock(source.x, source.y, source.z),
                        influence, Region::union);
            }
        }
        for (Map.Entry<BlockKey, Character> entry : observed.entrySet()) {
            BlockKey source = entry.getKey();
            char current = entry.getValue();
            Character previous = putSource(source, current);
            boolean seededEarly = scan.earlySources.contains(source);
            if (previous == null || previous != current || reseed || seededEarly) {
                if (previous == null || reseed) {
                    // Loaded-world sources need the same fast visual path as newly placed
                    // sources; otherwise their first light waits for a full region rebuild.
                    boolean enclosed = enclosedSource(lava[scan.chunk.getSectionIndex(source.y)], localIndex(source), current);
                    publishDiscoveredSource(source, current, enclosed);
                    if (enclosed) interiorLava++;
                }
                Region influence = Region.aroundBlock(activeLevel,
                        new BlockPos(source.x, source.y, source.z));
                if (previous == null || previous != current || seededEarly) {
                    changedInfluences.add(influence);
                }
                corrections.merge(SectionKey.fromBlock(source.x, source.y, source.z),
                        influence, Region::union);
            }
        }
        // Started rebuilds can hold a stale source snapshot after another scan discovers emitters.
        int invalidated = refreshOverlappingRebuilds(changedInfluences);
        for (Region correction : corrections.values()) {
            scheduleInfluence(correction);
        }
        if (invalidated > 0 && loggedRebuildInvalidations++ < 4) {
            TotemLumenClient.LOGGER.info(
                    "RGB stale rebuilds restarted: chunk=({},{}), count={}",
                    scan.chunkKey.x, scan.chunkKey.z, invalidated
            );
        }
        if (!observed.isEmpty() && loggedInitialScans++ < 4) {
            TotemLumenClient.LOGGER.info(
                    "RGB existing chunk sources discovered: chunk=({},{}), count={}, interiorLavaJobsSkipped={}, earlyEmitters={}",
                    scan.chunkKey.x, scan.chunkKey.z, observed.size(), interiorLava, scan.earlySources.size()
            );
        }
    }

    private static int localIndex(BlockKey source) {
        return ((source.y & 15) << 8) | ((source.z & 15) << 4) | (source.x & 15);
    }

    // Attenuation only reduces a channel. Six equal adjacent sources dominate every first step.
    static boolean enclosedSource(char[] section, int index, char packed) {
        if (section == null || section[index] != packed) return false;
        int x = index & 15, z = (index >> 4) & 15, y = index >> 8;
        return x > 0 && x < 15 && z > 0 && z < 15 && y > 0 && y < 15
                && section[index - 1] == packed && section[index + 1] == packed
                && section[index - 16] == packed && section[index + 16] == packed
                && section[index - 256] == packed && section[index + 256] == packed;
    }

    private static void publishDiscoveredSource(BlockKey source, char packed, boolean enclosed) {
        int oldPacked = getLocalPacked(source.x, source.y, source.z);
        setPacked(source.x, source.y, source.z, PackedRgbLight.componentMax(oldPacked, packed));
        if (!enclosed) queueImmediatePropagation(source, packed, false);
    }

    private static void queueImmediatePropagation(BlockKey source, char packed, boolean localEdit) {
        ImmediatePropagationTask task = new ImmediatePropagationTask(source, packed, localEdit);
        if (localEdit) {
            urgentPropagations.addFirst(task);
        } else {
            immediatePropagations.addLast(task);
        }
    }

    private static int queueScannedEmitter(BlockKey source, char packed, int budget) {
        var task = new ImmediatePropagationTask(source, packed, false);
        // Keep the frontier after lighting the immediate neighborhood so propagation can resume.
        int used = budget > 0 ? task.process(budget) : 0;
        if (!task.complete) urgentPropagations.addLast(task);
        return used;
    }

    private static ArrayDeque<ImmediatePropagationTask> nextPropagationQueue() {
        var first = urgentPropagations.peekFirst();
        if (first == null) return immediatePropagations;
        if (first.localEdit || urgentSlices < 3 || immediatePropagations.isEmpty()) return urgentPropagations;
        return immediatePropagations;
    }

    private static void clearImmediatePropagations() {
        urgentSlices = 0;
        urgentPropagations.clear();
        immediatePropagations.clear();
    }

    private static void removePropagationsIf(Predicate<ImmediatePropagationTask> predicate) {
        urgentPropagations.removeIf(predicate);
        immediatePropagations.removeIf(predicate);
    }

    private static List<BlockKey> sourcesInChunk(ClientLevel level, ChunkKey chunk) {
        List<BlockKey> result = new ArrayList<>();
        for (int index = 0; index < level.getSectionsCount(); index++) {
            int y = level.getSectionYFromSectionIndex(index);
            var entries = sourcesBySection.get(new SectionKey(chunk.x, y, chunk.z));
            if (entries != null) result.addAll(entries);
        }
        return result;
    }

    private static Character putSource(BlockKey key, char packed) {
        Character previous = sources.put(key, packed);
        sourcesBySection.computeIfAbsent(
                SectionKey.fromBlock(key.x, key.y, key.z), ignored -> new HashSet<>()
        ).add(key);
        return previous;
    }

    private static Character removeSource(BlockKey key) {
        Character previous = sources.remove(key);
        if (previous != null) {
            unindexSource(key);
        }
        return previous;
    }

    private static void unindexSource(BlockKey key) {
        SectionKey section = SectionKey.fromBlock(key.x, key.y, key.z);
        Set<BlockKey> entries = sourcesBySection.get(section);
        if (entries != null && entries.remove(key) && entries.isEmpty()) {
            sourcesBySection.remove(section);
        }
    }

    private static List<RebuildTask.Source> sourcesIn(Region region) {
        List<RebuildTask.Source> result = new ArrayList<>();
        for (int sectionY = Math.floorDiv(region.minY, 16); sectionY <= Math.floorDiv(region.maxY, 16); sectionY++) {
            for (int sectionZ = Math.floorDiv(region.minZ, 16); sectionZ <= Math.floorDiv(region.maxZ, 16); sectionZ++) {
                for (int sectionX = Math.floorDiv(region.minX, 16); sectionX <= Math.floorDiv(region.maxX, 16); sectionX++) {
                    Set<BlockKey> entries = sourcesBySection.get(new SectionKey(sectionX, sectionY, sectionZ));
                    if (entries == null) continue;
                    for (BlockKey key : entries) {
                        if (region.contains(key.x, key.y, key.z)) {
                            Character packed = sources.get(key);
                            if (packed != null) result.add(new RebuildTask.Source(key, packed));
                        }
                    }
                }
            }
        }
        result.sort(Comparator
                .comparingInt((RebuildTask.Source source) -> source.position.y)
                .thenComparingInt(source -> source.position.z)
                .thenComparingInt(source -> source.position.x));
        return result;
    }

    /** Deterministic build-time guard for negative-section indexing and source removal. */
    static void verifySourceIndex() {
        if (!sources.isEmpty() || !sourcesBySection.isEmpty()) {
            throw new IllegalStateException("RGB source index verifier requires an unused predictor");
        }
        BlockKey left = new BlockKey(-17, 64, 3);
        BlockKey right = new BlockKey(-16, 64, 3);
        BlockKey distant = new BlockKey(160, 64, 3);
        Region nearby = new Region(-20, 60, 0, -15, 70, 7);
        try {
            putSource(left, (char) 0xF321);
            putSource(right, (char) 0xF456);
            putSource(distant, (char) 0xF789);
            if (sourcesIn(nearby).size() != 2) {
                throw new IllegalStateException("RGB index must return only sources inside the region");
            }
            putSource(right, (char) 0xFABC);
            if (sourcesIn(nearby).stream().noneMatch(source -> source.position.equals(right)
                    && source.packed == (char) 0xFABC)) {
                throw new IllegalStateException("RGB index must reflect source color changes");
            }
            removeSource(left);
            if (sourcesIn(nearby).size() != 1 || sourcesBySection.containsKey(
                    SectionKey.fromBlock(left.x, left.y, left.z))) {
                throw new IllegalStateException("RGB index must remove obsolete source sections");
            }
        } finally {
            sources.clear();
            sourcesBySection.clear();
        }
    }

    private static int refreshOverlappingRebuilds(List<Region> changedInfluences) {
        if (changedInfluences.isEmpty()) {
            return 0;
        }
        Set<SectionKey> stale = new HashSet<>();
        pendingRebuilds.removeIf(task -> {
            if (!task.started) return false; // start() takes the snapshot when work actually begins.
            boolean overlaps = false;
            for (Region influence : changedInfluences) {
                if (task.region.intersects(influence)) {
                    overlaps = true;
                    break;
                }
            }
            if (!overlaps) {
                return false;
            }
            stale.add(task.anchor);
            queuedRebuilds.remove(task.anchor);
            return true;
        });
        stale.forEach(ClientGameplayLightPredictor::rescheduleCoreRebuild);
        return stale.size();
    }

    private static void scheduleInfluence(Region influence) {
        if (activeLevel == null) {
            return;
        }
        for (int sectionY = Math.floorDiv(influence.minY, 16); sectionY <= Math.floorDiv(influence.maxY, 16); sectionY++) {
            for (int sectionZ = Math.floorDiv(influence.minZ, 16); sectionZ <= Math.floorDiv(influence.maxZ, 16); sectionZ++) {
                for (int sectionX = Math.floorDiv(influence.minX, 16); sectionX <= Math.floorDiv(influence.maxX, 16); sectionX++) {
                    scheduleCoreRebuild(new SectionKey(sectionX, sectionY, sectionZ));
                }
            }
        }
    }

    // A removal or hue change needs a full replacement, since additive propagation
    // cannot subtract the old channels. Run visible corrections ahead of bulk discovery.
    private static void prioritizeNearbyCorrection(BlockPos pos, Region influence) {
        var player = Minecraft.getInstance().player;
        if (player == null || !player.blockPosition().closerThan(pos, 32)) return;
        var visible = new ArrayList<RebuildTask>();
        pendingRebuilds.removeIf(task -> {
            var key = task.anchor;
            if (key.x < (influence.minX >> 4) || key.x > (influence.maxX >> 4)
                    || key.y < (influence.minY >> 4) || key.y > (influence.maxY >> 4)
                    || key.z < (influence.minZ >> 4) || key.z > (influence.maxZ >> 4)) return false;
            visible.add(task);
            nearbyCorrections.add(key);
            return true;
        });
        visible.sort(Comparator.comparingDouble(task -> pos.distToCenterSqr(
                task.anchor.x * 16 + 8, task.anchor.y * 16 + 8, task.anchor.z * 16 + 8)));
        for (var task : visible.reversed()) pendingRebuilds.addFirst(task);
    }

    private static void scheduleCoreRebuild(SectionKey anchor) {
        if (activeLevel == null || !loaded(anchor.x * 16, anchor.z * 16)) {
            return;
        }
        if (queuedRebuilds.add(anchor)) {
            pendingRebuilds.addLast(new RebuildTask(anchor, Region.around(activeLevel, anchor)));
        }
    }

    private static void rescheduleCoreRebuild(SectionKey anchor) {
        if (activeLevel == null || !loaded(anchor.x * 16, anchor.z * 16)) {
            nearbyCorrections.remove(anchor);
            return;
        }
        pendingRebuilds.removeIf(task -> task.anchor.equals(anchor));
        queuedRebuilds.remove(anchor);
        if (queuedRebuilds.add(anchor)) {
            var task = new RebuildTask(anchor, Region.around(activeLevel, anchor));
            if (nearbyCorrections.isEmpty() || nearbyCorrections.contains(anchor)) pendingRebuilds.addFirst(task);
            else pendingRebuilds.addLast(task);
        }
    }

    private static boolean regionSourcesReady(Region region) {
        if (serverAuthoritative && !RendererSettings.rgbMaterialTransmission()) {
            // Local work now contains only speculative block edits. The server field supplies
            // all pre-existing emitters, so no client chunk source scan is required.
            return true;
        }
        for (int chunkZ = Math.floorDiv(region.minZ, 16); chunkZ <= Math.floorDiv(region.maxZ, 16); chunkZ++) {
            for (int chunkX = Math.floorDiv(region.minX, 16); chunkX <= Math.floorDiv(region.maxX, 16); chunkX++) {
                if (!loaded(chunkX << 4, chunkZ << 4)) {
                    continue;
                }
                if (chunkSourceStates.get(new ChunkKey(chunkX, chunkZ)) != ChunkSourceState.READY) {
                    return false;
                }
            }
        }
        return true;
    }

    private static Map<ChunkKey, ChunkInputStamp> captureChunkInputs(Region region) {
        Map<ChunkKey, ChunkInputStamp> result = new HashMap<>();
        for (int chunkZ = Math.floorDiv(region.minZ, 16); chunkZ <= Math.floorDiv(region.maxZ, 16); chunkZ++) {
            for (int chunkX = Math.floorDiv(region.minX, 16); chunkX <= Math.floorDiv(region.maxX, 16); chunkX++) {
                ChunkKey key = new ChunkKey(chunkX, chunkZ);
                result.put(key, new ChunkInputStamp(
                        chunkGenerations.getOrDefault(key, 0L),
                        loaded(chunkX << 4, chunkZ << 4),
                        chunkSourceStates.get(key)
                ));
            }
        }
        return result;
    }

    // 分批重建期間玩家仍可能編輯方塊。比對開工時的區塊狀態，呼叫端才能放棄使用過時輸入算出的結果。
    private static boolean chunkInputsCurrent(Map<ChunkKey, ChunkInputStamp> snapshot) {
        for (Map.Entry<ChunkKey, ChunkInputStamp> entry : snapshot.entrySet()) {
            ChunkKey key = entry.getKey();
            ChunkInputStamp current = new ChunkInputStamp(
                    chunkGenerations.getOrDefault(key, 0L),
                    loaded(key.x << 4, key.z << 4),
                    chunkSourceStates.get(key)
            );
            if (!current.equals(entry.getValue())) {
                return false;
            }
        }
        return true;
    }

    private static void bumpChunkGeneration(ChunkKey key) {
        // Unique across unload/reload so an old rebuild cannot match a new chunk by accident.
        chunkGenerations.put(key, ++nextChunkGeneration);
    }

    private static char sourceFor(BlockState state) {
        return serverAuthoritative && RendererSettings.rgbMaterialTransmission()
                ? ClientRgbVisualLightSource.ruleEmission(state) : ClientRgbVisualLightSource.packedFor(state);
    }

    private static int getPacked(int x, int y, int z) {
        return ClientGameplayLightField.localPackedAt(activeDimension, x, y, z);
    }

    private static int getLocalPacked(int x, int y, int z) {
        return ClientGameplayLightField.localPackedAt(activeDimension, x, y, z);
    }

    private static boolean setPacked(int x, int y, int z, int packed) {
        boolean changed = ClientGameplayLightField.setLocalPacked(activeDimension, x, y, z, packed);
        changedThisTick |= changed;
        return changed;
    }

    private static boolean loaded(int x, int z) {
        return activeLevel != null && activeLevel.hasChunkAt(x, z);
    }

    private enum ChunkSourceState {
        SCANNING,
        READY
    }

    private record ChunkInputStamp(long generation, boolean loaded, ChunkSourceState state) {
    }

    private record ChunkKey(int x, int z) {
    }

    private record BlockKey(int x, int y, int z) {
    }

    private record PropagationNode(BlockKey position, int packed) {
    }

    private record SectionKey(int x, int y, int z) {
        static SectionKey fromBlock(int x, int y, int z) {
            return new SectionKey(Math.floorDiv(x, 16), Math.floorDiv(y, 16), Math.floorDiv(z, 16));
        }
    }

    private record Region(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        Region union(Region other) {
            return new Region(
                    Math.min(minX, other.minX), Math.min(minY, other.minY),
                    Math.min(minZ, other.minZ), Math.max(maxX, other.maxX),
                    Math.max(maxY, other.maxY), Math.max(maxZ, other.maxZ)
            );
        }

        static Region aroundBlock(ClientLevel level, BlockPos pos) {
            int radius = PackedRgbLight.MAX_CHANNEL;
            return new Region(
                    pos.getX() - radius,
                    Math.max(level.getMinY(), pos.getY() - radius),
                    pos.getZ() - radius,
                    pos.getX() + radius,
                    Math.min(level.getMaxY() - 1, pos.getY() + radius),
                    pos.getZ() + radius
            );
        }

        static Region around(ClientLevel level, SectionKey anchor) {
            int minY = Math.max(level.getMinY(), anchor.y * 16 - PackedRgbLight.MAX_CHANNEL);
            int maxY = Math.min(level.getMaxY() - 1, anchor.y * 16 + 15 + PackedRgbLight.MAX_CHANNEL);
            return new Region(
                    anchor.x * 16 - PackedRgbLight.MAX_CHANNEL,
                    minY,
                    anchor.z * 16 - PackedRgbLight.MAX_CHANNEL,
                    anchor.x * 16 + 15 + PackedRgbLight.MAX_CHANNEL,
                    maxY,
                    anchor.z * 16 + 15 + PackedRgbLight.MAX_CHANNEL
            );
        }

        int sizeX() { return maxX - minX + 1; }
        int sizeY() { return maxY - minY + 1; }
        int sizeZ() { return maxZ - minZ + 1; }
        long volume() { return (long) sizeX() * sizeY() * sizeZ(); }
        boolean contains(int x, int y, int z) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
        }

        boolean intersects(Region other) {
            return minX <= other.maxX && maxX >= other.minX
                    && minY <= other.maxY && maxY >= other.minY
                    && minZ <= other.maxZ && maxZ >= other.minZ;
        }
    }

    static int[] nearestFirst(int count, int origin) {
        int center = Math.clamp(origin, 0, count - 1);
        int[] order = new int[count];
        order[0] = center;
        int size = 1;
        for (int offset = 1; size < count; offset++) {
            if (center - offset >= 0) order[size++] = center - offset;
            if (center + offset < count) order[size++] = center + offset;
        }
        return order;
    }

    private static final class ScanTask {
        private final ClientLevel level;
        private final LevelChunk chunk;
        private final ChunkKey chunkKey;
        private final LevelChunkSection[] sections;
        private int[] sectionOrder;
        private int playerSection;
        private int[] nearbyLayers;
        private final boolean nether;
        private final List<BlockKey> discoveredSources = new ArrayList<>();
        private final Set<BlockKey> earlySources = new HashSet<>();
        private int sectionIndex;
        private int voxelIndex;
        private boolean cancelled;
        private boolean complete;

        private ScanTask(ClientLevel level, LevelChunk chunk) {
            this.level = level;
            this.chunk = chunk;
            this.chunkKey = new ChunkKey(chunk.getPos().x(), chunk.getPos().z());
            this.sections = chunk.getSections();
            nether = level.dimension().equals(Level.NETHER);
        }

        private Region nearby;
        private BlockPos nearbyOrigin;
        private int[] nearbyHeights;
        private int nearbyCursor;
        private boolean nearbyComplete;

        private int primeNearby(BlockPos player, int budget, long deadline) {
            if (nearbyOrigin == null || Math.abs(player.getX() - nearbyOrigin.getX()) > 4
                    || Math.abs(player.getZ() - nearbyOrigin.getZ()) > 4
                    || Math.abs(player.getY() - nearbyOrigin.getY()) > 2) {
                if (!level.isInsideBuildHeight(player.getY())) return 0;
                nearbyOrigin = player.immutable();
                nearbyCursor = 0;
                nearbyComplete = false;
                int x = chunkKey.x << 4, z = chunkKey.z << 4;
                int y = player.getY();
                nearby = new Region(Math.max(x, player.getX() - 8), Math.max(level.getMinY(), y - 2),
                        Math.max(z, player.getZ() - 8), Math.min(x + 15, player.getX() + 8),
                        Math.min(level.getMaxY() - 1, y + 2), Math.min(z + 15, player.getZ() + 8));
                nearbyHeights = nearestFirst(nearby.sizeY(), y - nearby.minY);
            }
            if (nearbyComplete) return 0;
            int width = nearby.sizeX(), plane = width * nearby.sizeZ(), size = plane * nearby.sizeY();
            int used = 0;
            while (nearbyCursor < size && used < budget) {
                if ((nearbyCursor & 31) == 0 && System.nanoTime() >= deadline) break;
                int i = nearbyCursor++;
                int x = nearby.minX + i % width, z = nearby.minZ + i % plane / width;
                int y = nearby.minY + nearbyHeights[i / plane];
                var state = sections[chunk.getSectionIndex(y)].getBlockState(x & 15, y & 15, z & 15);
                used++;
                if (NON_LAVA_EMITTER.test(state)) {
                    used += seedEarly(new BlockKey(x, y, z), sourceFor(state), Math.min(32, budget - used));
                }
            }
            nearbyComplete = nearbyCursor >= size;
            return used;
        }

        // Keep an independent cursor per section. Changing height or direction never
        // discards a partially scanned layer. Palette misses cost one operation.
        private final BitSet previewRequested = new BitSet();
        private int[] aheadCursors;
        private int[] firstLayer;
        private int primeAhead(int y, long deadline, int budget) {
            if (aheadCursors == null) {
                aheadCursors = new int[sections.length];
                firstLayer = new int[sections.length];
            }
            int center = Math.clamp(chunk.getSectionIndex(y), 0, sections.length - 1);
            // Retry chunks received before the player existed or while the preview queue was full.
            requestEmitterPreview(this, center);
            int used = 0;
            for (int offset = 0; offset <= 4 && used < budget; offset++) {
                int section = center + ((offset & 1) == 0 ? offset / 2 : -(offset + 1) / 2);
                if (section < 0 || section >= sections.length || aheadCursors[section] == 4096) continue;
                var layer = sections[section];
                int baseY = chunk.getSectionYFromSectionIndex(section) << 4;
                if (aheadCursors[section] == 0) {
                    if (!layer.maybeHas(NON_LAVA_EMITTER)) {
                        aheadCursors[section] = 4096;
                        used++;
                        continue;
                    }
                    firstLayer[section] = Math.clamp(y - baseY, 0, 15);
                }
                while (aheadCursors[section] < 4096 && used < budget) {
                    if (System.nanoTime() >= deadline) return used;
                    int end = Math.min(4096, aheadCursors[section] + 64);
                    while (aheadCursors[section] < end && used < budget) {
                        int i = aheadCursors[section]++;
                        int x = i & 15, z = (i >> 4) & 15;
                        int ly = ((i >> 8) + firstLayer[section]) & 15;
                        var state = layer.getBlockState(x, ly, z);
                        used++;
                        if (NON_LAVA_EMITTER.test(state)) {
                            var key = new BlockKey(chunkKey.x * 16 + x, baseY + ly, chunkKey.z * 16 + z);
                            used += seedEarly(key, sourceFor(state), Math.min(128, budget - used));
                        }
                    }
                }
            }
            return used;
        }

        private int seedEarly(BlockKey source, char packed, int budget) {
            if (packed == 0 || sources.containsKey(source)) return 0;
            putSource(source, packed);
            earlySources.add(source);
            if (nether) NetherRgbMeshWarmup.request(source.x, source.y, source.z);
            setPacked(source.x, source.y, source.z, PackedRgbLight.componentMax(getLocalPacked(source.x, source.y, source.z), packed));
            return queueScannedEmitter(source, packed, budget);
        }

        private int[] netherScanOrder() {
            var ground = new java.util.BitSet(sections.length);
            var other = new java.util.BitSet(sections.length);
            for (int i = 0; i < sections.length; i++) {
                if (sections[i].maybeHas(GROUND_EMITTER)) ground.set(i);
                else if (sections[i].maybeHas(NON_LAVA_EMITTER)) other.set(i);
            }
            // Visit every section exactly once even if a palette changes while the scan is pending.
            int[] order = new int[sections.length];
            var player = Minecraft.getInstance().player;
            int y = player == null ? level.getMinY() : player.blockPosition().getY();
            playerSection = chunk.getSectionIndex(y);
            nearbyLayers = nearestFirst(16, Math.floorMod(y, 16));
            int[] byDistance = nearestFirst(sections.length, playerSection);
            int next = 0;
            for (int i : byDistance) if (ground.get(i)) order[next++] = i;
            for (int i : byDistance) if (other.get(i)) order[next++] = i;
            for (int i : byDistance) if (!ground.get(i) && !other.get(i)) order[next++] = i;
            return order;
        }

        private int process(int budget) {
            if (nether && sectionOrder == null) sectionOrder = netherScanOrder();
            int consumed = 0;
            while (sectionIndex < sections.length && consumed < budget) {
                int index = nether ? sectionOrder[sectionIndex] : sectionIndex;
                LevelChunkSection section = sections[index];
                // The section palette can reject non-emissive sections without visiting all
                // 4096 voxels. Most newly loaded terrain sections contain no RGB sources.
                if (section.hasOnlyAir() || !section.maybeHas(EMITS_LIGHT)) {
                    sectionIndex++;
                    voxelIndex = 0;
                    consumed++;
                    continue;
                }
                int sectionY = chunk.getSectionYFromSectionIndex(index);
                while (voxelIndex < 4096 && consumed < budget) {
                    int localX = voxelIndex & 15;
                    int localZ = (voxelIndex >>> 4) & 15;
                    int localY = (voxelIndex >>> 8) & 15;
                    if (nether) {
                        if (index == playerSection) localY = nearbyLayers[localY];
                        else if (index < playerSection) localY = 15 - localY;
                    }
                    BlockState state = section.getBlockState(localX, localY, localZ);
                    if (state.getLightEmission() > 0) {
                        int x = chunkKey.x * 16 + localX;
                        int y = sectionY * 16 + localY;
                        int z = chunkKey.z * 16 + localZ;
                        char packed = sourceFor(state);
                        if (packed != 0) {
                            BlockKey source = new BlockKey(x, y, z);
                            discoveredSources.add(source);
                            if (nether ? !state.is(Blocks.LAVA) : ClientRgbVisualLightSource.isFire(state)) {
                                int nearBudget = GROUND_EMITTER.test(state) ? 7 : 1;
                                consumed += seedEarly(source, packed, Math.min(nearBudget, budget - consumed - 1));
                            }
                        }
                    }
                    voxelIndex++;
                    consumed++;
                }
                if (voxelIndex >= 4096) {
                    sectionIndex++;
                    voxelIndex = 0;
                }
            }
            if (sectionIndex >= sections.length) {
                complete = true;
            }
            return consumed;
        }
    }

    private static final class RebuildTask {
        private static final int SOURCES = 0;
        private static final int PROPAGATE = 1;
        private static final int DONE = 2;

        private final SectionKey anchor;
        private final Region region;
        private List<Source> sourceSnapshot = List.of();
        private Map<ChunkKey, ChunkInputStamp> inputSnapshot = Map.of();
        private boolean started;
        private final ArrayDeque<PropagationNode> queue = new ArrayDeque<>();
        private final Map<ClientGameplayLightField.SectionCoordinate, char[]> staged = new HashMap<>();
        private int phase = SOURCES;
        private int sourceCursor;
        private boolean materialAffected;

        private RebuildTask(SectionKey anchor, Region region) {
            this.anchor = anchor;
            this.region = region;
        }

        private void start() {
            if (started) {
                return;
            }
            sourceSnapshot = sourcesIn(region);
            inputSnapshot = captureChunkInputs(region);
            started = true;
        }

        private int process(int budget) {
            start();
            int consumed = 0;
            while (consumed < budget && phase != DONE) {
                if (phase == SOURCES) {
                    while (sourceCursor < sourceSnapshot.size() && consumed < budget) {
                        Source source = sourceSnapshot.get(sourceCursor++);
                        Character currentSource = sources.get(source.position);
                        if (currentSource == null || currentSource != source.packed) {
                            consumed++;
                            continue;
                        }
                        if (loaded(source.position.x, source.position.z)
                                && setMax(source.position.x, source.position.y, source.position.z, source.packed)) {
                            queue.add(new PropagationNode(source.position, source.packed));
                        }
                        consumed++;
                    }
                    if (sourceCursor >= sourceSnapshot.size()) phase = PROPAGATE;
                } else {
                    while (!queue.isEmpty() && consumed < budget) {
                        PropagationNode current = queue.removeFirst();
                        if (current.packed != 0 && loaded(current.position.x, current.position.z)) {
                            BlockState origin = activeLevel.getBlockState(mutablePos.set(
                                    current.position.x, current.position.y, current.position.z));
                            Direction blocked = ClientRgbVisualLightSource.blockedFace(origin);
                            Direction nativeBlocked = DoorPanel.face(origin);
                            for (Direction travel : NEIGHBORS) {
                                if (travel != blocked) propagate(current, travel, travel == nativeBlocked);
                            }
                        }
                        consumed++;
                    }
                    if (queue.isEmpty()) phase = DONE;
                }
            }
            return consumed;
        }

        private int stagedAt(int x, int y, int z) {
            char[] values = staged.get(new ClientGameplayLightField.SectionCoordinate(
                    activeDimension, Math.floorDiv(x, 16), Math.floorDiv(y, 16), Math.floorDiv(z, 16)
            ));
            return values == null ? 0 : values[((y & 15) << 8) | ((z & 15) << 4) | (x & 15)];
        }

        private boolean setStaged(int x, int y, int z, int packed) {
            int previous = stagedAt(x, y, z);
            if (previous == packed) return false;
            ClientGameplayLightField.SectionCoordinate key = new ClientGameplayLightField.SectionCoordinate(
                    activeDimension, Math.floorDiv(x, 16), Math.floorDiv(y, 16), Math.floorDiv(z, 16)
            );
            char[] values = staged.computeIfAbsent(key, unused -> new char[4096]);
            values[((y & 15) << 8) | ((z & 15) << 4) | (x & 15)] = (char) packed;
            return true;
        }

        private boolean publish() {
            if (!chunkInputsCurrent(inputSnapshot)) {
                return false;
            }
            int minX = anchor.x * 16;
            int minY = Math.max(activeLevel.getMinY(), anchor.y * 16);
            int minZ = anchor.z * 16;
            int maxX = minX + 15;
            int maxY = Math.min(activeLevel.getMaxY() - 1, minY + 15);
            int maxZ = minZ + 15;
            if (serverAuthoritative && RendererSettings.rgbMaterialTransmission()) {
                var section = new ClientGameplayLightField.SectionCoordinate(activeDimension, anchor.x, anchor.y, anchor.z);
                ClientGameplayLightField.replaceMaterialSection(section, materialAffected, staged.get(section));
            }
            ClientGameplayLightField.replaceLocalRegion(
                    activeDimension,
                    minX, minY, minZ,
                    maxX, maxY, maxZ,
                    staged
            );
            return true;
        }

        private void propagate(PropagationNode from, Direction travel, boolean nativeBlocksExit) {
            int x = from.position.x + travel.getStepX();
            int y = from.position.y + travel.getStepY();
            int z = from.position.z + travel.getStepZ();
            if (!region.contains(x, y, z) || !activeLevel.isInsideBuildHeight(y) || !loaded(x, z)) return;
            mutablePos.set(x, y, z);
            BlockState state = activeLevel.getBlockState(mutablePos);
            int transmission = RgbBlockTransmission.level(state);
            float tuning = ClientLightingWorldRules.tuning().attenuationMultiplier();
            int candidate = ClientRgbVisualLightSource.enter(from.packed, state, travel, tuning, transmission);
            if (!materialAffected && (transmission >= 0 || nativeBlocksExit)) {
                int nativeLight = nativeBlocksExit ? 0 : RgbLightAttenuation.enter(from.packed, state, travel, tuning);
                if (candidate != nativeLight) {
                    int previous = stagedAt(x, y, z);
                    materialAffected = PackedRgbLight.componentMax(previous, candidate)
                            != PackedRgbLight.componentMax(previous, nativeLight);
                }
            }
            if (candidate != 0 && setMax(x, y, z, candidate)) {
                queue.add(new PropagationNode(new BlockKey(x, y, z), candidate));
            }
        }

        private boolean setMax(int x, int y, int z, int candidate) {
            int previous = stagedAt(x, y, z);
            int next = PackedRgbLight.componentMax(previous, candidate);
            return next != previous && setStaged(x, y, z, next);
        }

        private record Source(BlockKey position, char packed) {
        }

        private boolean complete() {
            return phase == DONE;
        }
    }

    /** Fast additive propagation used for a newly placed source before a full correction arrives. */
    private static final class ImmediatePropagationTask {
        private final ArrayDeque<PropagationNode> queue = new ArrayDeque<>();
        private final BlockKey source;
        private final char sourcePacked;
        private final boolean localEdit;
        private boolean complete;

        private ImmediatePropagationTask(BlockKey source, char packed, boolean localEdit) {
            this.localEdit = localEdit;
            this.source = source;
            this.sourcePacked = packed;
            queue.add(new PropagationNode(source, packed));
        }

        private int process(int budget) {
            Character currentSource = sources.get(source);
            if (currentSource == null || currentSource != sourcePacked) {
                queue.clear();
                complete = true;
                return 1;
            }
            int consumed = 0;
            while (!queue.isEmpty() && consumed < budget) {
                PropagationNode current = queue.removeFirst();
                if (current.packed != 0 && loaded(current.position.x, current.position.z)) {
                    Direction blocked = ClientRgbVisualLightSource.blockedFace(activeLevel.getBlockState(mutablePos.set(
                            current.position.x, current.position.y, current.position.z)));
                    for (Direction travel : NEIGHBORS) {
                        if (travel != blocked) propagate(current, travel);
                    }
                }
                consumed++;
            }
            complete = queue.isEmpty();
            return consumed;
        }

        private void propagate(PropagationNode from, Direction travel) {
            int x = from.position.x + travel.getStepX();
            int y = from.position.y + travel.getStepY();
            int z = from.position.z + travel.getStepZ();
            if (activeLevel == null || !activeLevel.isInsideBuildHeight(y) || !loaded(x, z)) return;
            mutablePos.set(x, y, z);
            BlockState state = activeLevel.getBlockState(mutablePos);
            int transmission = RgbBlockTransmission.level(state);
            float tuning = ClientLightingWorldRules.tuning().attenuationMultiplier();
            int candidate = ClientRgbVisualLightSource.enter(from.packed, state, travel, tuning, transmission);
            int previous = getLocalPacked(x, y, z);
            int next = PackedRgbLight.componentMax(previous, candidate);
            if (candidate != 0 && next != previous && setPacked(x, y, z, next)) {
                queue.add(new PropagationNode(new BlockKey(x, y, z), candidate));
            }
        }
    }

}
