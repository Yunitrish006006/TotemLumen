package dev.totem.lumen.integration;

import dev.totem.lumen.TotemLumenClient;
import dev.totem.lumen.material.MaterialRegistry;
import dev.totem.lumen.render.RendererBootstrap;
import dev.totem.lumen.render.RendererState;
import dev.totem.lumen.render.RendererSettings;
import dev.totem.lumen.scene.FrameSnapshot;
import dev.totem.lumen.scene.RayScene;
import dev.totem.lumen.scene.SceneUpdate;
import dev.totem.lumen.scene.SceneUpdateQueue;
import dev.totem.lumen.scene.SectionCoordinates;
import dev.totem.lumen.scene.SectionKey;
import dev.totem.lumen.scene.SectionSnapshot;
import dev.totem.lumen.scene.SectionVoxelData;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Minecraft/Fabric extraction boundary. Mutable Minecraft objects are read only inside callbacks;
 * the queue receives Totem Lumen-owned immutable/copy-owned values.
 */
public final class SceneExtractionBridge {
    private static final int MAX_PRIORITY_SECTION_SNAPSHOTS_PER_EXTRACTION = 8;
    private static final int MAX_BACKGROUND_SECTION_SNAPSHOTS_PER_EXTRACTION = 1;

    private static final SceneUpdateQueue UPDATE_QUEUE = new SceneUpdateQueue();
    private static final RayScene SCENE = new RayScene();
    private static final MaterialRegistry MATERIALS = new MaterialRegistry();
    private static final Set<SectionKey> PRIORITY_SECTION_SNAPSHOTS = new LinkedHashSet<>();
    private static final Set<SectionKey> BACKGROUND_SECTION_SNAPSHOTS = new LinkedHashSet<>();
    private static final Object SNAPSHOT_LOCK = new Object();
    private static final AtomicLong EXTRACTION_FRAMES = new AtomicLong();
    private static final AtomicLong SECTION_REVISIONS = new AtomicLong();
    private static final AtomicReference<FrameSnapshot> LATEST_FRAME = new AtomicReference<>();

    private static boolean initialized;
    private static long clientTicks;
    private static long lastReportedDroppedUpdates;
    private static boolean trackingActive;
    private static Iterator<BlockPos.MutableBlockPos> catchupChunks = Collections.emptyIterator();

    private SceneExtractionBridge() {
    }

    public static void initialize() {
        if (initialized) {
            return;
        }
        initialized = true;

        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((minecraft, level) -> onLevelChanged(level));
        ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> onChunkLoaded(level, chunk));
        ClientChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> onChunkUnloaded(level, chunk));
        LevelExtractionEvents.END_EXTRACTION.register(SceneExtractionBridge::endExtraction);

        TotemLumenClient.LOGGER.info("P1/P2 scene extraction bridge registered");
    }

    public static void tick() {
        boolean active = sceneTrackingEnabled();
        if (trackingActive != active) {
            trackingActive = active;
            onLevelChanged(Minecraft.getInstance().level);
        }
        if (!sceneTrackingEnabled()) {
            return;
        }

        SCENE.applyPending(UPDATE_QUEUE);
        // Events are ignored while inactive. On reactivation rebuild from currently loaded chunks,
        // at most eight lookups per tick; never reuse sections from an inactive world generation.
        var level = Minecraft.getInstance().level;
        for (int n = 0; level != null && n < 8 && catchupChunks.hasNext(); n++) {
            var pos = catchupChunks.next();
            var chunk = level.getChunkSource().getChunk(pos.getX(), pos.getZ(), ChunkStatus.FULL, false);
            if (chunk != null) onChunkLoaded(level, chunk);
        }
        clientTicks++;

        long dropped = UPDATE_QUEUE.droppedCount();
        if (dropped != lastReportedDroppedUpdates) {
            TotemLumenClient.LOGGER.warn(
                    "Scene update queue dropped {} update(s); pending={}, loadedChunks={}, dirtySections={}",
                    dropped - lastReportedDroppedUpdates,
                    UPDATE_QUEUE.pendingCount(),
                    SCENE.loadedChunkCount(),
                    SCENE.dirtySectionCount()
            );
            lastReportedDroppedUpdates = dropped;
        }

        if (clientTicks % 600 == 0 && SCENE.activeDimension() != null) {
            FrameSnapshot frame = LATEST_FRAME.get();
            TotemLumenClient.LOGGER.debug(
                    "CPU scene: dimension={}, chunks={}, sections={}, dirty={}, materials={}, snapshotBacklog={}, prioritySnapshots={}, frame={}",
                    SCENE.activeDimension(),
                    SCENE.loadedChunkCount(),
                    SCENE.populatedSectionCount(),
                    SCENE.dirtySectionCount(),
                    MATERIALS.size(),
                    pendingSnapshotCount(),
                    prioritySnapshotCount(),
                    frame == null ? -1 : frame.frameIndex()
            );
        }
    }

    /**
     * Re-resolves currently populated sections after a server lighting-rule snapshot changes.
     * Work is deliberately fed into the existing one-section-per-extraction background budget so a
     * data-pack reload does not turn into a large synchronous client hitch.
     */
    public static void refreshLightingWorldRules() {
        if (!sceneTrackingEnabled()) {
            return;
        }

        int scheduled = 0;
        for (SectionSnapshot snapshot : SCENE.sectionSnapshots()) {
            scheduleBackgroundSnapshot(snapshot.key());
            scheduled++;
        }

        TotemLumenClient.LOGGER.info(
                "Queued {} populated section(s) for lighting world-rule refresh",
                scheduled
        );
    }

    /**
     * Re-extracts block-state model geometry after Minecraft swaps its baked model set (resource
     * reload). Existing mesh ids stay valid while the same bounded snapshot queue refreshes sections.
     */
    public static void refreshModelGeometry() {
        if (!sceneTrackingEnabled()) {
            return;
        }

        int scheduled = 0;
        for (SectionSnapshot snapshot : SCENE.sectionSnapshots()) {
            scheduleBackgroundSnapshot(snapshot.key());
            scheduled++;
        }

        TotemLumenClient.LOGGER.info(
                "Queued {} populated section(s) for P14C block-model geometry refresh",
                scheduled
        );
    }

    private static void onChunkLoaded(ClientLevel level, LevelChunk chunk) {
        if (!sceneTrackingEnabled()) {
            return;
        }

        String dimensionId = dimensionId(level);
        var pos = chunk.getPos();
        offer(new SceneUpdate.ChunkLoaded(
                UPDATE_QUEUE.nextSequence(), dimensionId, pos.x(), pos.z()
        ));

        LevelChunkSection[] sections = chunk.getSections();
        for (int index = 0; index < sections.length; index++) {
            if (!sections[index].hasOnlyAir()) {
                scheduleBackgroundSnapshot(new SectionKey(
                        dimensionId,
                        pos.x(),
                        chunk.getSectionYFromSectionIndex(index),
                        pos.z()
                ));
            }
        }
    }

    private static void onChunkUnloaded(ClientLevel level, LevelChunk chunk) {
        if (!sceneTrackingEnabled()) {
            return;
        }

        String dimensionId = dimensionId(level);
        var pos = chunk.getPos();
        removePendingSnapshotsForChunk(dimensionId, pos.x(), pos.z());
        offer(new SceneUpdate.ChunkUnloaded(
                UPDATE_QUEUE.nextSequence(), dimensionId, pos.x(), pos.z()
        ));
    }

    /** Called from the LevelRenderer mixin. The position is copied immediately and never retained. */
    public static void onBlockChanged(BlockPos pos, int updateFlags) {
        if (!sceneTrackingEnabled()) {
            return;
        }

        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            return;
        }

        String dimensionId = dimensionId(level);
        offer(new SceneUpdate.BlockChanged(
                UPDATE_QUEUE.nextSequence(),
                dimensionId,
                pos.getX(),
                pos.getY(),
                pos.getZ(),
                updateFlags
        ));
        SectionCoordinates.forDirtyHalo(
                dimensionId,
                pos.getX(),
                pos.getY(),
                pos.getZ(),
                SceneExtractionBridge::schedulePrioritySnapshot
        );
    }

    private static void endExtraction(LevelExtractionContext context) {
        // Native/raster profiles do not consume full Totem voxel/model snapshots.
        if (!RendererSettings.rendererEnabled() || !sceneTrackingEnabled()) {
            return;
        }

        captureFrame(context);
        processSectionSnapshots(context);
    }

    private static void captureFrame(LevelExtractionContext context) {
        var camera = context.camera();
        if (!camera.isInitialized()) {
            return;
        }

        var position = camera.position();
        var rotation = camera.rotation();
        long frameIndex = EXTRACTION_FRAMES.incrementAndGet();

        // 在擷取階段複製這一幀的相機資料，錄製 GPU 指令時才不用再向 Minecraft 查詢會變動的相機。
        LATEST_FRAME.set(new FrameSnapshot(
                frameIndex,
                dimensionId(context.level()),
                position.x,
                position.y,
                position.z,
                rotation.x(),
                rotation.y(),
                rotation.z(),
                rotation.w(),
                camera.getFov(),
                camera.isDetached()
        ));
    }

    private static void processSectionSnapshots(LevelExtractionContext context) {
        String activeDimension = dimensionId(context.level());

        // 玩家剛編輯的區段與背景載入各有每幀額度。附近的變更能先出現，大量編輯時背景區段也能繼續重建。
        for (int processed = 0; processed < MAX_PRIORITY_SECTION_SNAPSHOTS_PER_EXTRACTION; processed++) {
            SectionKey key = pollPrioritySnapshot();
            if (key == null) {
                break;
            }
            rebuildScheduledSection(context, activeDimension, key);
        }

        for (int processed = 0; processed < MAX_BACKGROUND_SECTION_SNAPSHOTS_PER_EXTRACTION; processed++) {
            SectionKey key = pollBackgroundSnapshot();
            if (key == null) {
                break;
            }
            rebuildScheduledSection(context, activeDimension, key);
        }
    }

    private static void rebuildScheduledSection(
            LevelExtractionContext context,
            String activeDimension,
            SectionKey key
    ) {
        if (!key.dimensionId().equals(activeDimension)) {
            return;
        }

        LevelChunk chunk = context.level().getChunkSource().getChunk(
                key.x(), key.z(), ChunkStatus.FULL, false
        );
        if (chunk == null) {
            return;
        }

        int sectionIndex = chunk.getSectionIndexFromSectionY(key.y());
        LevelChunkSection[] sections = chunk.getSections();
        if (sectionIndex < 0 || sectionIndex >= sections.length) {
            return;
        }

        LevelChunkSection section = sections[sectionIndex];
        // 在這裡把活的 BlockState 轉成材質與幾何代碼。一旦排入 SectionRebuilt，後段只需要這份區段資料。
        int[] materialIds = new int[SectionVoxelData.VOXEL_COUNT];
        if (!section.hasOnlyAir()) {
            int baseX = key.x() << 4;
            int baseY = key.y() << 4;
            int baseZ = key.z() << 4;
            for (int localY = 0; localY < SectionVoxelData.SIZE; localY++) {
                for (int localZ = 0; localZ < SectionVoxelData.SIZE; localZ++) {
                    for (int localX = 0; localX < SectionVoxelData.SIZE; localX++) {
                        var blockState = section.getBlockState(localX, localY, localZ);
                        int materialId = MATERIALS.idFor(MinecraftMaterialResolver.resolve(blockState));
                        BlockPos worldPos = new BlockPos(baseX + localX, baseY + localY, baseZ + localZ);
                        int geometryCode = MinecraftBlockModelMeshResolver.geometryCode(
                                blockState,
                                context.level(),
                                worldPos
                        );
                        materialIds[SectionVoxelData.index(localX, localY, localZ)] =
                                SectionVoxelData.packVoxelWord(materialId, geometryCode);
                    }
                }
            }
        }

        SectionSnapshot snapshot = new SectionSnapshot(
                key,
                SECTION_REVISIONS.incrementAndGet(),
                new SectionVoxelData(materialIds)
        );
        offer(new SceneUpdate.SectionRebuilt(UPDATE_QUEUE.nextSequence(), snapshot));
    }

    private static void onLevelChanged(ClientLevel level) {
        UPDATE_QUEUE.clear();
        SCENE.apply(new SceneUpdate.LevelCleared(UPDATE_QUEUE.nextSequence()));
        catchupChunks = Collections.emptyIterator();
        LATEST_FRAME.set(null);
        synchronized (SNAPSHOT_LOCK) {
            PRIORITY_SECTION_SNAPSHOTS.clear();
            BACKGROUND_SECTION_SNAPSHOTS.clear();
        }

        if (!sceneTrackingEnabled()) {
            return;
        }

        if (level == null) {
            offer(new SceneUpdate.LevelCleared(UPDATE_QUEUE.nextSequence()));
            TotemLumenClient.LOGGER.info("Totem Lumen scene detached from client level");
            return;
        }

        String dimensionId = dimensionId(level);
        offer(new SceneUpdate.LevelChanged(UPDATE_QUEUE.nextSequence(), dimensionId));
        var client = Minecraft.getInstance();
        if (client.player != null) {
            int radius = Math.min(32, Math.max(2, client.options.renderDistance().get() + 1));
            var center = client.player.chunkPosition();
            catchupChunks = BlockPos.spiralAround(new BlockPos(center.x(), 0, center.z()), radius,
                    Direction.EAST, Direction.SOUTH).iterator();
        }
        TotemLumenClient.LOGGER.info("Totem Lumen scene attached to {}", dimensionId);
    }

    private static void scheduleBackgroundSnapshot(SectionKey key) {
        synchronized (SNAPSHOT_LOCK) {
            if (!PRIORITY_SECTION_SNAPSHOTS.contains(key)) {
                BACKGROUND_SECTION_SNAPSHOTS.add(key);
            }
        }
    }

    private static void schedulePrioritySnapshot(SectionKey key) {
        synchronized (SNAPSHOT_LOCK) {
            BACKGROUND_SECTION_SNAPSHOTS.remove(key);
            PRIORITY_SECTION_SNAPSHOTS.add(key);
        }
    }

    private static SectionKey pollPrioritySnapshot() {
        synchronized (SNAPSHOT_LOCK) {
            return pollFirst(PRIORITY_SECTION_SNAPSHOTS);
        }
    }

    private static SectionKey pollBackgroundSnapshot() {
        synchronized (SNAPSHOT_LOCK) {
            return pollFirst(BACKGROUND_SECTION_SNAPSHOTS);
        }
    }

    private static SectionKey pollFirst(Set<SectionKey> snapshots) {
        Iterator<SectionKey> iterator = snapshots.iterator();
        if (!iterator.hasNext()) {
            return null;
        }
        SectionKey next = iterator.next();
        iterator.remove();
        return next;
    }

    private static void removePendingSnapshotsForChunk(String dimensionId, int chunkX, int chunkZ) {
        synchronized (SNAPSHOT_LOCK) {
            PRIORITY_SECTION_SNAPSHOTS.removeIf(key ->
                    key.dimensionId().equals(dimensionId) && key.x() == chunkX && key.z() == chunkZ
            );
            BACKGROUND_SECTION_SNAPSHOTS.removeIf(key ->
                    key.dimensionId().equals(dimensionId) && key.x() == chunkX && key.z() == chunkZ
            );
        }
    }

    private static int pendingSnapshotCount() {
        synchronized (SNAPSHOT_LOCK) {
            return PRIORITY_SECTION_SNAPSHOTS.size() + BACKGROUND_SECTION_SNAPSHOTS.size();
        }
    }

    private static int prioritySnapshotCount() {
        synchronized (SNAPSHOT_LOCK) {
            return PRIORITY_SECTION_SNAPSHOTS.size();
        }
    }

    private static String dimensionId(ClientLevel level) {
        ResourceKey<Level> key = level.dimension();
        return key.identifier().toString();
    }

    private static void offer(SceneUpdate update) {
        if (!UPDATE_QUEUE.offer(update)) {
            TotemLumenClient.LOGGER.warn("Scene update queue is full; dropping {}", update.getClass().getSimpleName());
        }
    }

    private static boolean sceneTrackingEnabled() {
        return RendererSettings.rendererEnabled() && RendererBootstrap.state() != RendererState.DISABLED_NON_VULKAN;
    }

    public static RayScene scene() {
        return SCENE;
    }

    public static MaterialRegistry materials() {
        return MATERIALS;
    }

    public static long extractionFrameCount() {
        return EXTRACTION_FRAMES.get();
    }

    public static FrameSnapshot latestFrame() {
        return LATEST_FRAME.get();
    }
}
