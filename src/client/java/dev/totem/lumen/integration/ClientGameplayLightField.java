package dev.totem.lumen.integration;

import dev.totem.lumen.network.GameplayLightSectionsPayload;
import dev.totem.lumen.gameplay.light.PackedRgbLight;
import dev.totem.lumen.gameplay.light.RgbLightGpuRecordLayout;
import net.minecraft.core.BlockPos;

import java.util.LinkedHashSet;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Client-local RGB field used by the vanilla renderer profile. */
public final class ClientGameplayLightField {
    private static final AtomicInteger DIAGNOSTIC_LOGS = new AtomicInteger();
    private static final Map<Key, char[]> SECTIONS = new ConcurrentHashMap<>();
    private static final Map<String, Long> SERVER_REVISIONS = new ConcurrentHashMap<>();
    /** Local prediction is preferred until the matching stable server section arrives. */
    private static final Map<Key, char[]> LOCAL_SECTIONS = new ConcurrentHashMap<>();
    /** A server section can only be overlaid by a local world change after its last packet. */
    private static final Set<Key> authoritativeSections = new java.util.HashSet<>();
    private static final Map<Key, Long> speculativeSections = new HashMap<>();
    private static final ArrayDeque<SpeculativeExpiry> speculationExpiries = new ArrayDeque<>();
    private static final int MAX_SPECULATIVE_TICKS = 200;
    private static long predictionTick;
    private static volatile String activeDimension = "minecraft:overworld";
    private static volatile long revision;
    /** Terrain workers repeatedly sample nearby voxels in the same 16³ light section. */
    private static final ThreadLocal<LocalLookup> localLookup = ThreadLocal.withInitial(LocalLookup::new);
    private static boolean rebuildRequested;
    private static int quietTicks;
    private static long lastRebuildTick = Long.MIN_VALUE;
    private static String snapshotDimension;
    private static long snapshotRevision = Long.MIN_VALUE;
    private static List<GpuSection> snapshotCache = List.of();
    private static GpuSnapshot combinedGpuSnapshot;
    private static String combinedGpuDimension;
    private static long combinedGpuFieldRevision = Long.MIN_VALUE;
    private static ClientHeldLightField.Snapshot combinedGpuHeldSnapshot;
    private static long combinedGpuGeneration;
    private static final LinkedHashSet<SectionCoordinate> dirtySections = new LinkedHashSet<>();
    /** Lower-priority daylight refreshes must not delay a newly placed or removed RGB source. */
    private static final LinkedHashSet<SectionCoordinate> skyDirtySections = new LinkedHashSet<>();
    private static final int SKY_SECTIONS_PER_TICK = 12;
    private static final Set<SectionCoordinate> skyAffectedSections = ConcurrentHashMap.newKeySet();
    private static final ThreadLocal<SkyNote> lastSkyNote = new ThreadLocal<>();
    private static volatile int skyRegistryEpoch;
    private static boolean immediateUploadRequested;

    private ClientGameplayLightField() {
    }

    public static void setActiveDimension(String dimension) {
        activeDimension = dimension;
    }

    public static synchronized void apply(GameplayLightSectionsPayload payload) {
        String dimension = payload.dimension().toString();
        long previousRevision = SERVER_REVISIONS.getOrDefault(dimension, -1L);
        // 完整同步可以分成多包並共用版本號，只丟棄更舊的版本；若擋掉相同版本，後續區段就收不到了。
        if (payload.revision() < previousRevision) {
            return;
        }
        SERVER_REVISIONS.put(dimension, payload.revision());
        if (DIAGNOSTIC_LOGS.get() < 4) {
            int logIndex = DIAGNOSTIC_LOGS.getAndIncrement();
            if (logIndex < 4) {
                dev.totem.lumen.TotemLumenClient.LOGGER.info(
                        "RGB field packet: dimension={}, revision={}, sections={}, fullSync={}",
                        dimension, payload.revision(), payload.sections().size(), payload.fullSync()
                );
            }
        }
        if (payload.fullSync()) {
            SECTIONS.forEach((key, values) -> {
                if (key.dimension.equals(dimension)) markSectionReplacement(key, values, null);
            });
            LOCAL_SECTIONS.forEach((key, values) -> {
                if (key.dimension.equals(dimension)) markSectionReplacement(key, values, null);
            });
            SECTIONS.keySet().removeIf(key -> key.dimension.equals(dimension));
            LOCAL_SECTIONS.keySet().removeIf(key -> key.dimension.equals(dimension));
            authoritativeSections.removeIf(key -> key.dimension.equals(dimension));
            speculativeSections.keySet().removeIf(key -> key.dimension.equals(dimension));
        }
        for (GameplayLightSectionsPayload.Section section : payload.sections()) {
            Key key = new Key(dimension, section.x(), section.y(), section.z());
            // 伺服器已算完這個區段。撤下暫時預測時保留舊值，與封包中的新值逐一比對，才能找出哪些網格要重畫。
            authoritativeSections.add(key);
            speculativeSections.remove(key);
            char[] previous = LOCAL_SECTIONS.remove(key);
            if (previous == null) previous = SECTIONS.get(key);
            char[] values = section.values();
            markSectionReplacement(key, previous, values);
            boolean empty = true;
            for (char value : values) {
                if (value != 0) {
                    empty = false;
                    break;
                }
            }
            if (empty) {
                SECTIONS.remove(key);
            } else {
                SECTIONS.put(key, values.clone());
            }
        }
        rebuildRequested = true;
        quietTicks = 0;
        revision++;
        invalidateSnapshot();
    }

    public static int packedAt(String dimension, BlockPos pos) {
        return packedAt(dimension, pos.getX(), pos.getY(), pos.getZ());
    }

    public static int packedAtCurrentDimension(BlockPos pos) {
        return packedAtCurrentDimension(pos.getX(), pos.getY(), pos.getZ());
    }

    public static int packedAtCurrentDimension(int x, int y, int z) {
        return localLookup.get().packedAtCurrentDimension(x, y, z);
    }

    private static int packedAt(String dimension, int x, int y, int z) {
        char[] values = localSectionValues(
                dimension, Math.floorDiv(x, 16), Math.floorDiv(y, 16), Math.floorDiv(z, 16)
        );
        if (values == null) {
            return 0;
        }
        return values[((y & 15) << 8) | ((z & 15) << 4) | (x & 15)];
    }

    private static char[] localSectionValues(String dimension, int x, int y, int z) {
        return localLookup.get().sectionValues(dimension, x, y, z);
    }

    /** Obtain once per terrain quad instead of doing a ThreadLocal lookup for every RGB sample. */
    static LocalLookup localSampler() {
        return localLookup.get();
    }

    public static synchronized void clear() {
        SECTIONS.clear();
        SERVER_REVISIONS.clear();
        LOCAL_SECTIONS.clear();
        authoritativeSections.clear();
        speculativeSections.clear();
        speculationExpiries.clear();
        predictionTick = 0L;
        activeDimension = "minecraft:overworld";
        dirtySections.clear();
        skyDirtySections.clear();
        clearSkyAffected();
        rebuildRequested = true;
        quietTicks = 0;
        lastRebuildTick = Long.MIN_VALUE;
        immediateUploadRequested = false;
        revision++;
        invalidateSnapshot();
    }

    public static synchronized void clearDimension(String dimension) {
        SECTIONS.keySet().removeIf(key -> key.dimension.equals(dimension));
        SERVER_REVISIONS.remove(dimension);
        LOCAL_SECTIONS.keySet().removeIf(key -> key.dimension.equals(dimension));
        authoritativeSections.removeIf(key -> key.dimension.equals(dimension));
        speculativeSections.keySet().removeIf(key -> key.dimension.equals(dimension));
        dirtySections.removeIf(section -> section.dimension.equals(dimension));
        skyDirtySections.removeIf(section -> section.dimension.equals(dimension));
        skyAffectedSections.removeIf(section -> section.dimension.equals(dimension));
        skyRegistryEpoch++;
        rebuildRequested = true;
        quietTicks = 0;
        revision++;
        invalidateSnapshot();
    }

    public static synchronized long revision() {
        return revision;
    }

    public static boolean hasServerField(String dimension) {
        return SERVER_REVISIONS.containsKey(dimension);
    }

    /** Requests one coalesced vanilla chunk-mesh rebuild after the next RGB update settles. */
    public static synchronized void requestRebuild() {
        rebuildRequested = true;
        quietTicks = 0;
    }

    /** Requests one next-frame overlay upload for a user-visible source change. */
    public static synchronized void requestImmediateUpload() {
        immediateUploadRequested = true;
    }

    public static synchronized boolean consumeImmediateUploadRequest() {
        boolean requested = immediateUploadRequested;
        immediateUploadRequested = false;
        return requested;
    }

    public static synchronized boolean consumeRebuildRequest(long currentTick) {
        if (!rebuildRequested) {
            return false;
        }
        // invalidateCompiledGeometry rebuilds the complete vanilla section set. RGB updates can
        // arrive in many packets while the server is converging, so coalesce them into a bounded
        // refresh cadence instead of repeatedly stalling the render thread during world entry.
        if (lastRebuildTick != Long.MIN_VALUE && currentTick - lastRebuildTick < 40L) {
            return false;
        }
        if (++quietTicks < 3) {
            return false;
        }
        rebuildRequested = false;
        quietTicks = 0;
        lastRebuildTick = currentTick;
        return true;
    }

    /** Drains RGB sections whose vanilla chunk meshes must be re-extracted. */
    public static synchronized List<SectionCoordinate> drainDirtySections(String dimension) {
        return drainDirtySections(dimension, Integer.MAX_VALUE, Integer.MAX_VALUE);
    }

    /** Drains a bounded number of dirty sections so propagation cannot monopolize a frame. */
    public static synchronized List<SectionCoordinate> drainDirtySections(String dimension, int limit) {
        return drainDirtySections(dimension, limit, SKY_SECTIONS_PER_TICK);
    }

    /** Reserve half of the tick for nearby source changes while a dimension sync is in flight. */
    public static synchronized List<SectionCoordinate> drainDirtySectionsNear(String dimension, BlockPos camera, int limit) {
        if (limit < 2 || dirtySections.size() <= limit) return drainDirtySections(dimension, limit);
        int x = camera.getX() >> 4, y = camera.getY() >> 4, z = camera.getZ() >> 4;
        List<SectionCoordinate> result = new ArrayList<>();
        var center = new SectionCoordinate(dimension, x, y, z);
        if (dirtySections.remove(center)) result.add(center);
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1 && result.size() < limit / 2; dx++) {
                    var section = new SectionCoordinate(dimension, x + dx, y + dy, z + dz);
                    if (dirtySections.remove(section)) result.add(section);
                }
            }
        }
        skyDirtySections.removeAll(result);
        result.addAll(drainDirtySections(dimension, limit - result.size()));
        return result;
    }

    public static synchronized int pendingDirtySectionCount() {
        return dirtySections.size();
    }

    public static synchronized int pendingSkyDirtySectionCount() {
        return skyDirtySections.size();
    }

    private static List<SectionCoordinate> drainDirtySections(String dimension, int limit, int skyLimit) {
        List<SectionCoordinate> result = new ArrayList<>();
        var iterator = dirtySections.iterator();
        while (iterator.hasNext() && result.size() < limit) {
            SectionCoordinate section = iterator.next();
            if (section.dimension.equals(dimension)) {
                result.add(section);
                iterator.remove();
                skyDirtySections.remove(section);
            }
        }
        int skyDrained = 0;
        iterator = skyDirtySections.iterator();
        while (iterator.hasNext() && result.size() < limit && skyDrained < skyLimit) {
            SectionCoordinate section = iterator.next();
            if (section.dimension.equals(dimension)) {
                result.add(section);
                iterator.remove();
                skyDrained++;
            }
        }
        return result;
    }

    /** Queues a bounded mesh refresh when changing profiles, including sections without RGB sources. */
    public static synchronized void markSectionDirty(String dimension, int x, int y, int z) {
        SectionCoordinate section = new SectionCoordinate(dimension, x, y, z);
        skyDirtySections.remove(section);
        dirtySections.add(section);
    }

    /** Rebuilds baked RGB skylight gradually, after source-driven geometry changes. */
    public static synchronized void markSkySectionDirty(String dimension, int x, int y, int z) {
        SectionCoordinate section = new SectionCoordinate(dimension, x, y, z);
        if (!dirtySections.contains(section)) {
            skyDirtySections.add(section);
        }
    }

    /** Worker-safe registration of meshes whose vertex colors contain baked sky RGB. */
    public static void noteSkyLitSurface(BlockPos pos) {
        String dimension = activeDimension;
        int x = Math.floorDiv(pos.getX(), 16);
        int y = Math.floorDiv(pos.getY(), 16);
        int z = Math.floorDiv(pos.getZ(), 16);
        int epoch = skyRegistryEpoch;
        SkyNote previous = lastSkyNote.get();
        if (previous != null && previous.epoch == epoch
                && previous.section.dimension.equals(dimension)
                && previous.section.x == x && previous.section.y == y
                && previous.section.z == z) {
            return;
        }
        SectionCoordinate section = new SectionCoordinate(dimension, x, y, z);
        lastSkyNote.set(new SkyNote(epoch, section));
        skyAffectedSections.add(section);
    }

    public static List<SectionCoordinate> skyAffectedSections(String dimension) {
        return skyAffectedSections.stream()
                .filter(section -> section.dimension.equals(dimension))
                .toList();
    }

    public static void clearSkyAffected() {
        skyAffectedSections.clear();
        skyRegistryEpoch++;
    }

    public static int colorAt(String dimension, BlockPos pos) {
        return packedAt(dimension, pos);
    }

    /** Immutable upload snapshot for the future vanilla block RenderPipeline RGB buffer. */
    public static synchronized List<GpuSection> snapshotForGpu(String dimension) {
        if (dimension.equals(snapshotDimension) && snapshotRevision == revision) {
            return snapshotCache;
        }
        Map<Key, char[]> merged = new java.util.HashMap<>();
        for (Map.Entry<Key, char[]> entry : SECTIONS.entrySet()) {
            if (entry.getKey().dimension.equals(dimension)) {
                merged.put(entry.getKey(), entry.getValue());
            }
        }
        for (Map.Entry<Key, char[]> entry : LOCAL_SECTIONS.entrySet()) {
            if (entry.getKey().dimension.equals(dimension)) {
                merged.put(entry.getKey(), entry.getValue());
            }
        }
        List<GpuSection> result = new ArrayList<>();
        for (Map.Entry<Key, char[]> entry : merged.entrySet()) {
            Key key = entry.getKey();
            result.add(new GpuSection(key.x, key.y, key.z, entry.getValue().clone()));
        }
        result.sort(Comparator
                .comparingInt(GpuSection::x)
                .thenComparingInt(GpuSection::y)
                .thenComparingInt(GpuSection::z));
        snapshotDimension = dimension;
        snapshotRevision = revision;
        snapshotCache = List.copyOf(result);
        return snapshotCache;
    }

    /**
     * 擷取固定方塊及手持光的同一份 GPU 上傳資料。手持光以已發布的不可變快照為準，
     * 方塊光依照本機預測優先的規則選取，兩者在每格套用與地形取樣相同的混光。
     */
    public static synchronized GpuSnapshot gpuSnapshot(String dimension) {
        if (dimension == null) throw new IllegalArgumentException("dimension is required");
        ClientHeldLightField.Snapshot held = ClientHeldLightField.visible;
        if (combinedGpuSnapshot != null && dimension.equals(combinedGpuDimension)
                && combinedGpuFieldRevision == revision && combinedGpuHeldSnapshot == held) {
            return combinedGpuSnapshot;
        }

        Map<Key, char[]> merged = new HashMap<>();
        for (GpuSection section : snapshotForGpu(dimension)) {
            merged.put(new Key(dimension, section.x(), section.y(), section.z()), section.values().clone());
        }
        if (dimension.equals(held.dimension())) {
            held.sections().forEach((sectionKey, heldValues) -> {
                Key key = new Key(dimension, net.minecraft.core.SectionPos.x(sectionKey),
                        net.minecraft.core.SectionPos.y(sectionKey), net.minecraft.core.SectionPos.z(sectionKey));
                char[] placed = merged.get(key);
                if (placed == null) {
                    merged.put(key, heldValues.clone());
                } else {
                    for (int index = 0; index < placed.length; index++) {
                        placed[index] = PackedRgbLight.componentMax(placed[index], heldValues[index]);
                    }
                }
            });
        }

        List<GpuFieldSection> sections = new ArrayList<>(merged.size());
        for (Map.Entry<Key, char[]> entry : merged.entrySet()) {
            Key key = entry.getKey();
            sections.add(new GpuFieldSection(key.x, key.y, key.z, entry.getValue()));
        }
        sections.sort(Comparator.comparingInt(GpuFieldSection::x)
                .thenComparingInt(GpuFieldSection::y)
                .thenComparingInt(GpuFieldSection::z));
        combinedGpuDimension = dimension;
        combinedGpuFieldRevision = revision;
        combinedGpuHeldSnapshot = held;
        combinedGpuSnapshot = new GpuSnapshot(++combinedGpuGeneration, sections);
        return combinedGpuSnapshot;
    }

    /** 每次內容或維度更新時產生新 generation，讓上傳端辨認變更。 */
    public record GpuSnapshot(long generation, List<GpuFieldSection> sections) {
        public GpuSnapshot {
            sections = List.copyOf(sections);
        }
    }

    /** 一個區段的上傳資料，建構與讀取時皆複製陣列以保護快照。 */
    public record GpuFieldSection(int x, int y, int z, char[] values) {
        public GpuFieldSection {
            if (values == null || values.length != GameplayLightSectionsPayload.VOXEL_COUNT) {
                throw new IllegalArgumentException("RGB GPU section must contain 4096 cells");
            }
            values = values.clone();
        }

        @Override
        public char[] values() {
            return values.clone();
        }
    }

    public static synchronized java.nio.ByteBuffer encodeGpuSnapshot(String dimension) {
        return RgbLightGpuRecordLayout.encode(snapshotForGpu(dimension).stream()
                .map(section -> new RgbLightGpuRecordLayout.Section(
                        section.x(), section.y(), section.z(), section.values()
                ))
                .toList());
    }

    public record GpuSection(int x, int y, int z, char[] values) {
        public GpuSection {
            if (values == null || values.length != GameplayLightSectionsPayload.VOXEL_COUNT) {
                throw new IllegalArgumentException("RGB GPU section must contain 4096 cells");
            }
            values = values.clone();
        }

    }

    public record SectionCoordinate(String dimension, int x, int y, int z) {
    }

    /** Permit a local edit to predict until the server next publishes each affected section. */
    public static synchronized void markSpeculativeRegion(
            String dimension, int minX, int minY, int minZ, int maxX, int maxY, int maxZ
    ) {
        for (int y = Math.floorDiv(minY, 16); y <= Math.floorDiv(maxY, 16); y++) {
            for (int z = Math.floorDiv(minZ, 16); z <= Math.floorDiv(maxZ, 16); z++) {
                for (int x = Math.floorDiv(minX, 16); x <= Math.floorDiv(maxX, 16); x++) {
                    Key key = new Key(dimension, x, y, z);
                    long deadline = predictionTick + MAX_SPECULATIVE_TICKS;
                    speculativeSections.put(key, deadline);
                    speculationExpiries.addLast(new SpeculativeExpiry(key, deadline));
                }
            }
        }
    }

    /** Retire a local overlay if no matching server packet arrives within the bounded window. */
    public static synchronized void advancePredictionTick() {
        predictionTick++;
        boolean changed = false;
        while (!speculationExpiries.isEmpty()
                && speculationExpiries.peekFirst().deadline <= predictionTick) {
            SpeculativeExpiry expiry = speculationExpiries.removeFirst();
            Key key = expiry.key;
            if (!speculativeSections.remove(key, expiry.deadline)) {
                continue;
            }
            if (authoritativeSections.contains(key)) {
                char[] previous = LOCAL_SECTIONS.remove(key);
                if (previous != null) {
                    markSectionReplacement(key, previous, SECTIONS.get(key));
                    changed = true;
                }
            }
        }
        finishLocalBatch(changed);
    }

    /** Writes one predicted cell without blocking the client tick on a full GPU snapshot rebuild. */
    public static synchronized boolean setLocalPacked(String dimension, int x, int y, int z, int packed) {
        Key key = new Key(dimension, Math.floorDiv(x, 16), Math.floorDiv(y, 16), Math.floorDiv(z, 16));
        if (authoritativeSections.contains(key) && !speculativeSections.containsKey(key)) {
            return false;
        }
        int index = ((y & 15) << 8) | ((z & 15) << 4) | (x & 15);
        char[] values = LOCAL_SECTIONS.get(key);
        if (values == null) {
            char[] authoritative = SECTIONS.get(key);
            if (authoritative != null) {
                values = authoritative.clone();
                LOCAL_SECTIONS.put(key, values);
                localLookup.remove();
            }
        }
        if (packed == 0) {
            if (values == null || values[index] == 0) {
                return false;
            }
            values[index] = 0;
            boolean any = false;
            for (char value : values) {
                if (value != 0) {
                    any = true;
                    break;
                }
            }
            if (!any && !SECTIONS.containsKey(key)) {
                // Without an authoritative fallback, release an empty prediction section.
                LOCAL_SECTIONS.remove(key);
            }
            markAffectedMeshes(dimension, x, y, z);
            return true;
        }
        if (values == null) {
            values = new char[GameplayLightSectionsPayload.VOXEL_COUNT];
            LOCAL_SECTIONS.put(key, values);
            // A source added inside the current tick must be visible to the same thread's
            // propagation reads before finishLocalBatch publishes the next revision.
            localLookup.remove();
        }
        if (values[index] == (char) packed) {
            return false;
        }
        values[index] = (char) packed;
        markAffectedMeshes(dimension, x, y, z);
        return true;
    }

    /** Baked vertices across a face, edge or corner also sample the incoming network section. */
    private static void markSectionReplacement(Key key, char[] before, char[] after) {
        dirtySections.add(new SectionCoordinate(key.dimension, key.x, key.y, key.z));
        if (before == after) return;
        for (int dy = -1; dy <= 1; dy++)
            for (int dz = -1; dz <= 1; dz++)
                for (int dx = -1; dx <= 1; dx++) {
                    if ((dx | dy | dz) == 0) continue;
                    if (boundaryChanged(before, after, dx, dy, dz)) {
                        dirtySections.add(new SectionCoordinate(key.dimension, key.x + dx, key.y + dy, key.z + dz));
                    }
                }
    }

    private static boolean boundaryChanged(char[] before, char[] after, int dx, int dy, int dz) {
        for (int y = dy > 0 ? 15 : 0; y <= (dy < 0 ? 0 : 15); y++)
            for (int z = dz > 0 ? 15 : 0; z <= (dz < 0 ? 0 : 15); z++)
                for (int x = dx > 0 ? 15 : 0; x <= (dx < 0 ? 0 : 15); x++) {
                    int i = (y << 8) | (z << 4) | x;
                    if ((before == null ? 0 : before[i]) != (after == null ? 0 : after[i])) return true;
                }
        return false;
    }

    /** A vertex on a section edge can interpolate RGB cells from the adjacent section. */
    private static void markAffectedMeshes(String dimension, int x, int y, int z) {
        int sectionX = Math.floorDiv(x, 16);
        int sectionY = Math.floorDiv(y, 16);
        int sectionZ = Math.floorDiv(z, 16);
        int edgeX = (x & 15) == 0 ? -1 : (x & 15) == 15 ? 1 : 0;
        int edgeY = (y & 15) == 0 ? -1 : (y & 15) == 15 ? 1 : 0;
        int edgeZ = (z & 15) == 0 ? -1 : (z & 15) == 15 ? 1 : 0;
        for (int dy = Math.min(0, edgeY); dy <= Math.max(0, edgeY); dy++) {
            for (int dz = Math.min(0, edgeZ); dz <= Math.max(0, edgeZ); dz++) {
                for (int dx = Math.min(0, edgeX); dx <= Math.max(0, edgeX); dx++) {
                    dirtySections.add(new SectionCoordinate(
                            dimension, sectionX + dx, sectionY + dy, sectionZ + dz
                    ));
                }
            }
        }
    }

    /** Publish one finished correction, never its temporary empty or partly propagated field. */
    public static synchronized boolean replaceLocalRegion(
            String dimension, int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
            Map<SectionCoordinate, char[]> staged
    ) {
        boolean changed = false;
        for (int sectionY = Math.floorDiv(minY, 16); sectionY <= Math.floorDiv(maxY, 16); sectionY++) {
            for (int sectionZ = Math.floorDiv(minZ, 16); sectionZ <= Math.floorDiv(maxZ, 16); sectionZ++) {
                for (int sectionX = Math.floorDiv(minX, 16); sectionX <= Math.floorDiv(maxX, 16); sectionX++) {
                    Key key = new Key(dimension, sectionX, sectionY, sectionZ);
                    if (authoritativeSections.contains(key) && !speculativeSections.containsKey(key)) {
                        continue;
                    }
                    char[] previous = LOCAL_SECTIONS.get(key);
                    char[] authoritative = SECTIONS.get(key);
                    char[] replacement = staged.get(new SectionCoordinate(dimension, sectionX, sectionY, sectionZ));
                    char[] base = previous != null ? previous : authoritative;
                    if (base == null && replacement == null) continue;
                    char[] next = base == null
                            ? new char[GameplayLightSectionsPayload.VOXEL_COUNT]
                            : base.clone();
                    boolean sectionChanged = false;
                    for (int y = Math.max(minY, sectionY * 16); y <= Math.min(maxY, sectionY * 16 + 15); y++) {
                        for (int z = Math.max(minZ, sectionZ * 16); z <= Math.min(maxZ, sectionZ * 16 + 15); z++) {
                            for (int x = Math.max(minX, sectionX * 16); x <= Math.min(maxX, sectionX * 16 + 15); x++) {
                                int index = ((y & 15) << 8) | ((z & 15) << 4) | (x & 15);
                                char packed = replacement == null ? 0 : replacement[index];
                                if (next[index] != packed) {
                                    next[index] = packed;
                                    markAffectedMeshes(dimension, x, y, z);
                                    sectionChanged = true;
                                }
                            }
                        }
                    }
                    if (!sectionChanged) continue;
                    boolean any = false;
                    for (char value : next) {
                        if (value != 0) { any = true; break; }
                    }
                    if (any || authoritative != null) LOCAL_SECTIONS.put(key, next);
                    else LOCAL_SECTIONS.remove(key);
                    changed = true;
                }
            }
        }
        finishLocalBatch(changed);
        return changed;
    }

    public static synchronized int localPackedAt(String dimension, int x, int y, int z) {
        char[] values = localSectionValues(
                dimension, Math.floorDiv(x, 16), Math.floorDiv(y, 16), Math.floorDiv(z, 16)
        );
        return values == null ? 0 : values[((y & 15) << 8) | ((z & 15) << 4) | (x & 15)];
    }

    public static synchronized int serverPackedAt(String dimension, int x, int y, int z) {
        char[] values = SECTIONS.get(new Key(
                dimension, Math.floorDiv(x, 16), Math.floorDiv(y, 16), Math.floorDiv(z, 16)
        ));
        return values == null ? 0 : values[((y & 15) << 8) | ((z & 15) << 4) | (x & 15)];
    }

    public static synchronized void clearLocal() {
        speculativeSections.clear();
        speculationExpiries.clear();
        if (LOCAL_SECTIONS.isEmpty()) {
            return;
        }
        LOCAL_SECTIONS.forEach((key, values) -> markSectionReplacement(key, values, SECTIONS.get(key)));
        LOCAL_SECTIONS.clear();
        revision++;
        invalidateSnapshot();
    }

    /** Discard only the unloaded chunk's cached prediction, leaving distant RGB light intact. */
    public static synchronized void clearLocalChunk(String dimension, int chunkX, int chunkZ) {
        boolean changed = false;
        for (Key key : List.copyOf(LOCAL_SECTIONS.keySet())) {
            if (key.dimension.equals(dimension) && key.x == chunkX && key.z == chunkZ) {
                markSectionReplacement(key, LOCAL_SECTIONS.remove(key), SECTIONS.get(key));
                changed = true;
            }
        }
        speculativeSections.keySet().removeIf(key -> key.dimension.equals(dimension)
                && key.x == chunkX && key.z == chunkZ);
        finishLocalBatch(changed);
        skyAffectedSections.removeIf(section -> section.dimension.equals(dimension)
                && section.x == chunkX && section.z == chunkZ);
        skyDirtySections.removeIf(section -> section.dimension.equals(dimension)
                && section.x == chunkX && section.z == chunkZ);
        skyRegistryEpoch++;
    }

    public static synchronized void finishLocalBatch(boolean changed) {
        if (changed) {
            revision++;
            invalidateSnapshot();
        }
    }

    private static void invalidateSnapshot() {
        snapshotDimension = null;
        snapshotRevision = Long.MIN_VALUE;
        snapshotCache = List.of();
        combinedGpuSnapshot = null;
        combinedGpuDimension = null;
        combinedGpuHeldSnapshot = null;
        combinedGpuFieldRevision = Long.MIN_VALUE;
    }

    private record Key(String dimension, int x, int y, int z) {
    }

    private record SpeculativeExpiry(Key key, long deadline) {
    }

    static final class LocalLookup {
        private String dimension;
        private int x;
        private int y;
        private int z;
        private long revision = Long.MIN_VALUE;
        private char[] values;

        private ClientHeldLightField.Snapshot heldSnapshot;
        private long heldSectionKey = Long.MIN_VALUE;
        private char[] heldValues;

        int packedAtCurrentDimension(int x, int y, int z) {
            String dim = activeDimension;
            int sx = x >> 4, sy = y >> 4, sz = z >> 4;
            char[] section = sectionValues(dim, sx, sy, sz);
            int index = ((y & 15) << 8) | ((z & 15) << 4) | (x & 15);
            char placed = section == null ? 0 : section[index];
            var snapshot = ClientHeldLightField.visible;
            if (snapshot.sections().isEmpty() || !snapshot.dimension().equals(dim)) return placed;
            long key = net.minecraft.core.SectionPos.asLong(sx, sy, sz);
            if (heldSnapshot != snapshot || heldSectionKey != key) {
                heldSnapshot = snapshot;
                heldSectionKey = key;
                heldValues = snapshot.sections().get(key);
            }
            return heldValues == null ? placed : PackedRgbLight.componentMax(placed, heldValues[index]);
        }

        // The interpolation footprint is at most two cells on each axis. At a section
        // boundary the caller must still sample both sides, including held lighting.
        boolean interpolationSectionEmpty(int x, int y, int z) {
            if ((x & 15) == 15 || (y & 15) == 15 || (z & 15) == 15) return false;
            String dim = activeDimension;
            int sx = x >> 4, sy = y >> 4, sz = z >> 4;
            if (sectionValues(dim, sx, sy, sz) != null) return false;
            var held = ClientHeldLightField.visible;
            return held.sections().isEmpty() || !held.dimension().equals(dim)
                    || !held.sections().containsKey(net.minecraft.core.SectionPos.asLong(sx, sy, sz));
        }

        int packedAtCurrentDimension(BlockPos pos) {
            return packedAtCurrentDimension(pos.getX(), pos.getY(), pos.getZ());
        }

        private char[] sectionValues(String dimension, int x, int y, int z) {
            long currentRevision = ClientGameplayLightField.revision;
            if (revision != currentRevision || this.x != x || this.y != y || this.z != z
                    || !dimension.equals(this.dimension)) {
                this.dimension = dimension;
                this.x = x;
                this.y = y;
                this.z = z;
                Key key = new Key(dimension, x, y, z);
                values = LOCAL_SECTIONS.get(key);
                if (values == null) {
                    values = SECTIONS.get(key);
                }
                revision = currentRevision;
            }
            return values;
        }
    }

    private record SkyNote(int epoch, SectionCoordinate section) {
    }
}
