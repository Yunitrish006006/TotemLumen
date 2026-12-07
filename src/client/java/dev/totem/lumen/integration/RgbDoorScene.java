package dev.totem.lumen.integration;

import dev.totem.lumen.TotemLumenClient;
import dev.totem.lumen.gameplay.light.GameplayLightSource;
import dev.totem.lumen.gameplay.light.PackedRgbLight;
import dev.totem.lumen.render.RendererSettings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.LongConsumer;

/** Client-thread extraction of the state-driven and animated material geometry near RGB light. */
public final class RgbDoorScene {
    // A colored sample can survive two cells past the source falloff when neighboring mesh samples blend.
    private static final int INTERPOLATION_FRINGE = 2;
    private static final int RAY_RANGE = PackedRgbLight.MAX_CHANNEL + INTERPOLATION_FRINGE;
    private static final int RECEIVER_RANGE = RAY_RANGE + 1; // includes the exposed-side sampling offset
    private static final int SCAN_BUDGET = 12;
    private static final int ENTITY_BUDGET = 32;
    private static final Map<Long, TreeMap<Integer, List<Panel>>> cells = new HashMap<>();
    private static final LinkedHashSet<BlockPos> edited = new LinkedHashSet<>();
    private static final Set<BlockPos> reoriented = new HashSet<>();
    private static final Map<Integer, FallingBlockEntity> falling = new TreeMap<>();
    private static Map<Long, List<Panel>> fallingSections = Map.of();
    private static final LinkedHashSet<BlockPos> pistons = new LinkedHashSet<>();
    private static final LinkedHashSet<BlockPos> animated = new LinkedHashSet<>();
    private static final Set<Long> pendingSections = new HashSet<>();
    private static final Geometry AIR = new Geometry(null, List.of());
    private static final Map<Long, List<Panel>> panels = new HashMap<>();
    private static final Map<Long, Geometry> geometry = new HashMap<>();
    private static final Map<Long, Integer> receiverDemand = new HashMap<>();
    private static final Map<Long, Integer> captureDemand = new HashMap<>();
    private static final LinkedHashSet<Long> chunkQueue = new LinkedHashSet<>();
    private static final Set<Long> dirtyMeshes = new HashSet<>();
    private static final LinkedHashSet<Long> panelQueue = new LinkedHashSet<>();
    private static final LinkedHashSet<Long> geometryQueue = new LinkedHashSet<>();
    private static final ThreadLocal<Cursor> cursor = ThreadLocal.withInitial(Cursor::new);
    private static final Snapshot EMPTY = new Snapshot(0, Map.of(), Map.of(), Set.of(), List.of());
    private static volatile Snapshot snapshot = EMPTY;
    private static ClientLevel level;
    private static List<Source> held = List.of();
    private static boolean authoritative;
    private static boolean changed;
    private static volatile boolean rulesChanged;
    private static long version;
    private static long captures;

    public record Panel(double x, double y, double z, BlockState state, RgbMaterialGeometry material) {
        Bounds cells() {
            var box = material.envelope();
            return new Bounds((int)Math.floor(x + box.minX), (int)Math.floor(y + box.minY), (int)Math.floor(z + box.minZ),
                    (int)Math.floor(x + box.maxX), (int)Math.floor(y + box.maxY), (int)Math.floor(z + box.maxZ));
        }
    }
    public record Source(double x, double y, double z, int packed, BlockState owner) {
        public Source(double x, double y, double z, int packed) { this(x, y, z, packed, null); }

        public boolean owns(Panel panel) {
            return owner != null && owner == panel.state && x == panel.x + .5 && y == panel.y + .5 && z == panel.z + .5;
        }
    }
    private record Geometry(byte[] dampening, List<Source> sources) {}
    private record Snapshot(long version, Map<Long, List<Panel>> panels, Map<Long, Geometry> geometry, Set<Long> receivers, List<Source> held) {}
    private static final class Cursor {
        long version, section, visited;
        boolean relevant;
        final Local[] tiles = new Local[64];
    }

    public static final class Local {
        private final List<Panel> panels;
        private final List<Source> sources;
        private final Geometry[] sections;
        private final int minX, minY, minZ, width, height, depth;

        private Local(List<Panel> panels, List<Source> sources, Geometry[] sections, int minX, int minY, int minZ, int width, int height, int depth) {
            this.panels = List.copyOf(panels);
            this.sources = List.copyOf(sources);
            this.sections = sections;
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.width = width;
            this.height = height;
            this.depth = depth;
        }

        public List<Panel> panels() { return panels; }
        public List<Source> sources() { return sources; }

        public int dampening(int x, int y, int z) {
            int dx = (x >> 4) - minX, dy = (y >> 4) - minY, dz = (z >> 4) - minZ;
            if ((dx | dy | dz) < 0 || dx >= width || dy >= height || dz >= depth) return 15;
            Geometry cell = sections[(dy * depth + dz) * width + dx];
            if (cell == null) return 15;
            return cell.dampening == null ? 0 : cell.dampening[((y & 15) << 8) | ((z & 15) << 4) | (x & 15)];
        }
    }

    private record Bounds(int x0, int y0, int z0, int x1, int y1, int z1) {
        static Bounds of(List<Panel> panels) {
            if (panels.isEmpty()) return null;
            int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE;
            int x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
            for (Panel p : panels) {
                var bounds = p.cells();
                x0 = Math.min(x0, bounds.x0); y0 = Math.min(y0, bounds.y0); z0 = Math.min(z0, bounds.z0);
                x1 = Math.max(x1, bounds.x1); y1 = Math.max(y1, bounds.y1); z1 = Math.max(z1, bounds.z1);
            }
            return new Bounds(x0, y0, z0, x1, y1, z1);
        }

        boolean reaches(int radius, int sx, int sy, int sz) {
            int dx = Math.max(0, Math.max(x0 - ((sx << 4) + 15), (sx << 4) - x1));
            int dy = Math.max(0, Math.max(y0 - ((sy << 4) + 15), (sy << 4) - y1));
            int dz = Math.max(0, Math.max(z0 - ((sz << 4) + 15), (sz << 4) - z1));
            return dx + dy + dz <= radius;
        }

        void visit(int radius, LongConsumer consumer) {
            for (int sy = (y0 - radius) >> 4; sy <= (y1 + radius) >> 4; sy++)
                for (int sz = (z0 - radius) >> 4; sz <= (z1 + radius) >> 4; sz++)
                    for (int sx = (x0 - radius) >> 4; sx <= (x1 + radius) >> 4; sx++)
                        if (reaches(radius, sx, sy, sz)) consumer.accept(SectionPos.asLong(sx, sy, sz));
        }
    }

    private static void around(long section, int radius, LongConsumer visit) {
        for (int dy = -radius; dy <= radius; dy++)
            for (int dz = -radius; dz <= radius; dz++)
                for (int dx = -radius; dx <= radius; dx++)
                    visit.accept(SectionPos.offset(section, dx, dy, dz));
    }

    private static boolean adjustDemand(Map<Long, Integer> counts, long key, int delta) {
        int updated = counts.getOrDefault(key, 0) + delta;
        if (updated == 0) counts.remove(key); else counts.put(key, updated);
        return updated == 0 || (updated == 1 && delta > 0);
    }

    private static int gap(int pos, int min, int max) {
        return Math.max(0, Math.max(min - pos, pos - max));
    }

    // The mesher samples up to either boundary of the tile and offsets towards the exposed face.
    private static boolean canReach(Source source, int x, int y, int z) {
        int distance = gap((int)Math.floor(source.x), x - 1, x + 4)
                + gap((int)Math.floor(source.y), y - 1, y + 4)
                + gap((int)Math.floor(source.z), z - 1, z + 4);
        return distance <= PackedRgbLight.alpha(source.packed) + INTERPOLATION_FRINGE;
    }

    private RgbDoorScene() {}

    public static Local local(BlockPos pos) {
        return local(pos.getX(), pos.getY(), pos.getZ());
    }

    public static Local local(int x, int y, int z) {
        Snapshot current = snapshot;
        if (current.panels.isEmpty()) return null;
        int sx = x >> 4, sy = y >> 4, sz = z >> 4;
        long section = SectionPos.asLong(sx, sy, sz);
        Cursor cached = cursor.get();
        if (cached.version != current.version || cached.section != section) {
            cached.version = current.version;
            cached.section = section;
            cached.relevant = current.receivers.contains(section);
            cached.visited = 0;
            Arrays.fill(cached.tiles, null);
        }
        if (!cached.relevant) return null;
        // Cache the 64 contiguous 4³ tiles during a section build. Dense source fields are filtered
        // once per tile, and worker threads never hold entire old world snapshots across reloads.
        int index = ((y & 12) << 2) | (z & 12) | ((x & 12) >> 2);
        long bit = 1L << index;
        if ((cached.visited & bit) == 0) {
            cached.tiles[index] = gather(current, x & ~3, y & ~3, z & ~3);
            cached.visited |= bit;
        }
        return cached.tiles[index];
    }

    private static Local gather(Snapshot current, int x, int y, int z) {
        int x0 = (x - 1 - RAY_RANGE) >> 4, x1 = (x + 4 + RAY_RANGE) >> 4;
        int y0 = (y - 1 - RAY_RANGE) >> 4, y1 = (y + 4 + RAY_RANGE) >> 4;
        int z0 = (z - 1 - RAY_RANGE) >> 4, z1 = (z + 4 + RAY_RANGE) >> 4;
        ArrayList<Panel> visible = null;
        // The owner of a translated piston payload or extended lid can fall in an adjacent section.
        for (int sy = y0 - 1; sy <= y1 + 1; sy++) for (int sz = z0 - 1; sz <= z1 + 1; sz++) for (int sx = x0 - 1; sx <= x1 + 1; sx++) {
            var list = current.panels.get(SectionPos.asLong(sx, sy, sz));
            if (list == null) continue;
            for (Panel panel : list) {
                var b = panel.cells();
                int distance = Math.max(0, Math.max(x-1-b.x1, b.x0-x-4)) + Math.max(0, Math.max(y-1-b.y1, b.y0-y-4))
                        + Math.max(0, Math.max(z-1-b.z1, b.z0-z-4));
                if (distance > RAY_RANGE) continue;
                if (visible == null) visible = new ArrayList<>();
                visible.add(panel);
            }
        }
        if (visible == null) return null;
        var sources = new ArrayList<Source>();
        int width = x1 - x0 + 1, height = y1 - y0 + 1, depth = z1 - z0 + 1;
        Geometry[] sections = new Geometry[width * height * depth];
        int i = 0;
        for (int sy = y0; sy <= y1; sy++) for (int sz = z0; sz <= z1; sz++) for (int sx = x0; sx <= x1; sx++) {
            Geometry data = current.geometry.get(SectionPos.asLong(sx, sy, sz));
            sections[i++] = data;
            if (data != null) for (Source source : data.sources) {
                if (canReach(source, x, y, z)) sources.add(source);
            }
        }
        for (Source source : current.held) {
            if (canReach(source, x, y, z) && !sources.contains(source)) sources.add(source);
        }
        return sources.isEmpty() ? null : new Local(visible, sources, sections, x0, y0, z0, width, height, depth);
    }

    public static void clear() {
        level = null;
        cells.clear();
        edited.clear();
        reoriented.clear();
        falling.clear();
        fallingSections = Map.of();
        pistons.clear();
        animated.clear();
        pendingSections.clear();
        RgbMovingMaterials.clear();
        RgbAnimatedMaterial.clear();
        panels.clear();
        geometry.clear();
        receiverDemand.clear();
        captureDemand.clear();
        captures = 0;
        chunkQueue.clear();
        panelQueue.clear();
        geometryQueue.clear();
        dirtyMeshes.clear();
        held = List.of();
        changed = false;
        snapshot = EMPTY;
    }

    public static void entityChanged(Entity entity, ClientLevel world, boolean loaded) {
        if (world != level || !(entity instanceof FallingBlockEntity block)) return;
        if (loaded) falling.put(entity.getId(), block); else falling.remove(entity.getId());
    }

    public static void chunkChanged(ClientLevel world, LevelChunk chunk, boolean loaded) {
        if (world != level) return;
        long column = SectionPos.asLong(chunk.getPos().x(), 0, chunk.getPos().z());
        if (loaded) {
            chunkQueue.add(column);
            return;
        }
        chunkQueue.remove(column);
        int cx = chunk.getPos().x(), cz = chunk.getPos().z();
        RgbAnimatedMaterial.releaseChunk(cx, cz);
        reoriented.removeIf(p -> p.getX() >> 4 == cx && p.getZ() >> 4 == cz);
        edited.removeIf(p -> p.getX() >> 4 == cx && p.getZ() >> 4 == cz);
        pistons.removeIf(p -> p.getX() >> 4 == cx && p.getZ() >> 4 == cz);
        animated.removeIf(p -> p.getX() >> 4 == cx && p.getZ() >> 4 == cz);
        for (int i = 0; i < chunk.getSections().length; i++) {
            long key = SectionPos.offset(column, 0, chunk.getSectionYFromSectionIndex(i), 0);
            panelQueue.remove(key);
            cells.remove(key);
            pendingSections.remove(key);
            replacePanels(key, List.of());
            geometryQueue.remove(key);
            if (geometry.remove(key) != null) geometryChanged(key);
        }
    }

    private static void discoverChunk(long column) {
        var chunk = level.getChunkSource().getChunk(SectionPos.x(column), SectionPos.z(column), ChunkStatus.FULL, false);
        if (chunk == null) return;
        var layers = chunk.getSections();
        for (int i = 0; i < layers.length; i++) {
            long key = SectionPos.offset(column, 0, chunk.getSectionYFromSectionIndex(i), 0);
            if (panels.containsKey(key) || (!layers[i].hasOnlyAir() && layers[i].maybeHas(RgbMovingMaterials::supports)))
                panelQueue.add(key);
            if (captureDemand.containsKey(key)) geometryQueue.add(key);
        }
    }

    public static void blockChanged(ClientLevel world, BlockPos pos, BlockState before, BlockState after) {
        if (level != world || before == after) return;
        long key = SectionPos.asLong(pos);
        boolean trackedRotation = reoriented.contains(pos);
        if (before.getBlock() != after.getBlock()) reoriented.remove(pos);
        else if (RgbMovingMaterials.reoriented(before, after) && !RgbMovingMaterials.supports(after)) {
            reoriented.add(pos.immutable());
            trackedRotation = true;
        }
        if (trackedRotation || RgbMovingMaterials.supports(before) || RgbMovingMaterials.supports(after)) {
            edited.add(pos.immutable());
            RgbAnimatedMaterial.remove(pos);
        }
        // Fabric emitters can read adjacent block states even when their own block state stays put.
        for (Direction direction : Direction.values()) {
            var neighbor = pos.relative(direction);
            var tracked = cells.get(SectionPos.asLong(neighbor));
            if (tracked != null && tracked.containsKey(cellIndex(neighbor))) edited.add(neighbor);
        }
        if (captureDemand.containsKey(key) && (before.getLightDampening() != after.getLightDampening()
                || before.getLightEmission() != 0 || after.getLightEmission() != 0)) geometryQueue.addFirst(key);
    }

    public static void refreshLightingRules() {
        rulesChanged = true;
    }

    public static void tick(Minecraft client) {
        if (!RendererSettings.rgbMovingBlockShadows()) {
            if (level != null) clear();
            return;
        }
        if (RgbMaterialGeometry.refresh()) {
            // Old frozen poses, state classification and receiver coverage belong to the previous pack.
            dirtyMeshes.addAll(receiverDemand.keySet());
            var previous = Set.copyOf(dirtyMeshes);
            clear();
            dirtyMeshes.addAll(previous);
        }
        if (level != client.level) {
            if (level != null) clear();
            level = client.level;
            var camera = client.getCameraEntity();
            if (camera == null || level == null) { level = null; return; }
            for (Entity entity : level.entitiesForRendering()) entityChanged(entity, level, true);
            int radius = client.options.getEffectiveRenderDistance() + 3;
            int cx = camera.blockPosition().getX() >> 4, cz = camera.blockPosition().getZ() >> 4;
            // Ring order visits near chunks first. Reading chunk contents is deferred to the tick budget.
            for (int r = 0; r <= radius; r++) {
                for (int dz = -r; dz <= r; dz++) {
                    chunkQueue.add(SectionPos.asLong(cx - r, 0, cz + dz));
                    chunkQueue.add(SectionPos.asLong(cx + r, 0, cz + dz));
                }
                for (int dx = 1 - r; dx < r; dx++) {
                    chunkQueue.add(SectionPos.asLong(cx + dx, 0, cz - r));
                    chunkQueue.add(SectionPos.asLong(cx + dx, 0, cz + r));
                }
            }
        }
        if (level == null) return;
        boolean server = ClientGameplayLightField.hasServerField(level.dimension().identifier().toString());
        if (server != authoritative) {
            authoritative = server;
            refreshLightingRules();
        }
        if (rulesChanged) {
            rulesChanged = false;
            geometryQueue.addAll(geometry.keySet());
        }
        updateMovingCells();
        long deadline = System.nanoTime() + 2_000_000L;
        for (int i = 0; i < SCAN_BUDGET; i++) {
            if (!chunkQueue.isEmpty() && (i % 4 == 0 || (panelQueue.isEmpty() && geometryQueue.isEmpty()))) {
                discoverChunk(chunkQueue.removeFirst());
            } else if (!panelQueue.isEmpty() && (geometryQueue.isEmpty() || i % 2 != 0)) {
                long key = panelQueue.removeFirst();
                scanPanels(key, loadedSection(key));
            } else if (!geometryQueue.isEmpty()) {
                long key = geometryQueue.removeFirst();
                var layer = loadedSection(key);
                // Independently queued adjacent sections may also contain panels; publish both together.
                if (layer != null && captureDemand.containsKey(key)) {
                    if (!cells.containsKey(key) || panelQueue.contains(key)) scanPanels(key, layer);
                    if (captureDemand.containsKey(key)) {
                        geometryQueue.remove(key);
                        geometry.put(key, capture(key, layer));
                        geometryChanged(key);
                        captures++;
                    }
                    panelQueue.remove(key);
                }
            } else break;
            if (System.nanoTime() >= deadline) break;
        }
        boolean staticChanged = changed;
        updateHeld();
        if (changed) {
            if (snapshot == EMPTY && !panels.isEmpty()) {
                TotemLumenClient.LOGGER.info("RGB moving material shadows active: modelSections={}, geometrySections={}, captures={}, queuedSections={}",
                        panels.size(), geometry.size(), captures, geometryQueue.size());
            }
            snapshot = panels.isEmpty() ? EMPTY : new Snapshot(++version,
                    staticChanged ? Map.copyOf(panels) : snapshot.panels,
                    staticChanged ? Map.copyOf(geometry) : snapshot.geometry,
                    staticChanged ? Set.copyOf(receiverDemand.keySet()) : snapshot.receivers, held);
            changed = false;
        }
        String dimension = level.dimension().identifier().toString();
        for (long key : dirtyMeshes)
            ClientGameplayLightField.markSectionDirty(dimension, SectionPos.x(key), SectionPos.y(key), SectionPos.z(key));
        dirtyMeshes.clear();
    }

    private static LevelChunkSection loadedSection(long key) {
        var chunk = level.getChunkSource().getChunk(SectionPos.x(key), SectionPos.z(key), ChunkStatus.FULL, false);
        if (chunk == null) return null;
        int i = chunk.getSectionIndexFromSectionY(SectionPos.y(key));
        return i < 0 || i >= chunk.getSections().length ? null : chunk.getSections()[i];
    }

    private static int cellIndex(BlockPos pos) {
        return (pos.getY() & 15) << 8 | (pos.getZ() & 15) << 4 | (pos.getX() & 15);
    }

    private static void updateCell(BlockPos pos, BlockState state) {
        boolean piston = state.is(Blocks.MOVING_PISTON);
        if (piston) pistons.add(pos); else pistons.remove(pos);
        if (RgbAnimatedMaterial.needsTick(level, pos, state)) animated.add(pos); else animated.remove(pos);
        var next = new ArrayList<Panel>();
        if (RgbMovingMaterials.supports(state) || reoriented.contains(pos)) RgbMovingMaterials.capture(level, pos, state, next);
        long section = SectionPos.asLong(pos);
        int index = cellIndex(pos);
        var map = cells.get(section);
        var old = map == null ? null : map.get(index);
        if (next.isEmpty() ? old == null : next.equals(old)) return;
        if (next.isEmpty()) {
            map.remove(index);
            if (map.isEmpty()) cells.remove(section);
        } else {
            cells.computeIfAbsent(section, k -> new TreeMap<>()).put(index, List.copyOf(next));
        }
        if (old == null || next.isEmpty()) {
            if (captureDemand.containsKey(section)) geometryQueue.addFirst(section);
        }
        pendingSections.add(section);
    }

    private static void publishSection(long section) {
        var map = cells.get(section);
        var next = new ArrayList<Panel>();
        if (map != null) map.values().forEach(next::addAll);
        next.addAll(fallingSections.getOrDefault(section, List.of()));
        replacePanels(section, List.copyOf(next));
        pendingSections.remove(section);
    }

    private static void scanPanels(long key, LevelChunkSection layer) {
        if (layer == null) return;
        var existing = cells.get(key);
        if (existing == null && (layer.hasOnlyAir() || !layer.maybeHas(RgbMovingMaterials::supports))) return;
        for (int i = 0; i < 4096; i++) {
            int x = i & 15, z = (i >> 4) & 15, y = i >> 8;
            var state = layer.getBlockState(x, y, z);
            if (!RgbMovingMaterials.supports(state) && (existing == null || !existing.containsKey(i))) continue;
            updateCell(new BlockPos((SectionPos.x(key) << 4) + x, (SectionPos.y(key) << 4) + y,
                    (SectionPos.z(key) << 4) + z), state);
        }
        if (pendingSections.contains(key)) publishSection(key);
    }

    private static void updateMovingCells() {
        // A piston can complete in two ticks. Handle actual state transitions and moving placeholders
        // before background chunk discovery, including a block entity installed after setBlocksDirty.
        for (BlockPos pos : edited) updateCell(pos, level.getBlockState(pos));
        edited.clear();
        for (BlockPos pos : List.copyOf(pistons)) updateCell(pos, level.getBlockState(pos));

        int limit = Math.min(animated.size(), ENTITY_BUDGET);
        long deadline = System.nanoTime() + 2_000_000L;
        for (int i = 0; i < limit; i++) {
            var pos = animated.removeFirst();
            updateCell(pos, level.getBlockState(pos));
            if (System.nanoTime() >= deadline) break;
        }
        updateFallingBlocks();
        for (long key : List.copyOf(pendingSections)) publishSection(key);
    }

    private static void updateFallingBlocks() {
        if (falling.isEmpty() && fallingSections.isEmpty()) return;
        var next = new HashMap<Long, List<Panel>>();
        for (var entity : falling.values()) {
            var state = entity.getBlockState();
            if (entity.isRemoved() || state.getRenderShape() != RenderShape.MODEL
                    || level.getBlockState(entity.blockPosition()) == state) continue;
            // Matches FallingBlockRenderer's independent biome/model context and random seed.
            var context = BlockPos.containing(entity.getX(), entity.getBoundingBox().maxY, entity.getZ());
            var material = RgbMaterialGeometry.capture(state, context, entity.getStartPos());
            if (material == null) continue;
            var panel = new Panel(entity.getX() - .5, entity.getY(), entity.getZ() - .5, state, material);
            long owner = SectionPos.asLong(entity.blockPosition());
            next.computeIfAbsent(owner, key -> new ArrayList<>()).add(panel);
        }
        for (long section : fallingSections.keySet()) {
            if (!next.containsKey(section)) pendingSections.add(section);
        }
        next.forEach((section, models) -> {
            if (!models.equals(fallingSections.get(section))) pendingSections.add(section);
        });
        fallingSections = next;
    }

    private static void replacePanels(long key, List<Panel> next) {
        var before = panels.getOrDefault(key, List.of());
        if (before.equals(next)) return;
        if (next.isEmpty()) panels.remove(key); else panels.put(key, next);
        changed = true;
        Bounds oldBounds = Bounds.of(before), newBounds = Bounds.of(next);
        if (oldBounds != null) oldBounds.visit(RECEIVER_RANGE, dirtyMeshes::add);
        if (newBounds != null) newBounds.visit(RECEIVER_RANGE, dirtyMeshes::add);
        if (java.util.Objects.equals(oldBounds, newBounds)) return;
        updateCoverage(oldBounds, newBounds, -1);
        updateCoverage(newBounds, oldBounds, 1);
        if (!next.isEmpty()) geometryQueue.addFirst(key);
    }

    private static void updateCoverage(Bounds area, Bounds overlapping, int delta) {
        if (area == null) return;
        area.visit(RECEIVER_RANGE, key -> {
            if (overlapping == null || !overlapping.reaches(RECEIVER_RANGE, SectionPos.x(key), SectionPos.y(key), SectionPos.z(key)))
                adjustDemand(receiverDemand, key, delta);
        });
        // A receiver can lie on the far side of one panel and have another emitter behind it.
        int radius = RECEIVER_RANGE * 2;
        area.visit(radius, key -> {
            if (overlapping != null && overlapping.reaches(radius, SectionPos.x(key), SectionPos.y(key), SectionPos.z(key))) return;
            if (!adjustDemand(captureDemand, key, delta)) return;
            if (delta > 0) geometryQueue.add(key);
            else { geometry.remove(key); geometryQueue.remove(key); }
        });
    }

    private static Geometry capture(long key, LevelChunkSection layer) {
        if (layer.hasOnlyAir()) return AIR;
        byte[] dampening = new byte[4096];
        var sources = new ArrayList<Source>();
        var emissions = new IdentityHashMap<BlockState, Character>();
        var precise = cells.get(key);
        for (int i = 0; i < 4096; i++) {
            int x = i & 15, z = (i >> 4) & 15, y = i >> 8;
            var state = layer.getBlockState(x, y, z);
            // For model hits the segment query already accounts for opacity. Keep fluid attenuation
            // in a waterlogged mechanism without turning its empty space into an opaque cube.
            dampening[i] = (byte)(precise != null && precise.containsKey(i)
                    ? state.getFluidState().createLegacyBlock().getLightDampening() : state.getLightDampening());
            if (state.getLightEmission() == 0) continue;
            char packed = emissions.computeIfAbsent(state, RgbDoorScene::emission);
            if (packed != 0) sources.add(new Source((SectionPos.x(key) << 4) + x + .5,
                    (SectionPos.y(key) << 4) + y + .5, (SectionPos.z(key) << 4) + z + .5, packed, state));
        }
        return new Geometry(dampening, List.copyOf(sources));
    }

    private static void geometryChanged(long section) {
        changed = true;
        around(section, 2, receiver -> { if (receiverDemand.containsKey(receiver)) dirtyMeshes.add(receiver); });
    }

    private static char emission(BlockState state) {
        if (!authoritative) return ClientRgbVisualLightSource.packedFor(state);
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        return GameplayLightSource.packedFor(state, ClientLightingWorldRules.ruleFor(id));
    }

    private static void updateHeld() {
        if (captureDemand.isEmpty() && held.isEmpty()) return;
        var next = new ArrayList<Source>();
        for (var seed : ClientHeldLightField.activeSeeds()) {
            var pos = seed.cell();
            if (captureDemand.containsKey(SectionPos.asLong(pos))) {
                next.add(new Source(pos.getX() + .5, pos.getY() + .5, pos.getZ() + .5, seed.packed()));
            }
        }
        for (BlockPos pos : pistons) {
            var map = cells.get(SectionPos.asLong(pos));
            if (map == null) continue;
            for (var panel : map.getOrDefault(cellIndex(pos), List.of())) {
                if (panel.state.getLightEmission() == 0) continue;
                char packed = emission(panel.state);
                if (packed != 0) next.add(new Source(panel.x + .5, panel.y + .5, panel.z + .5, packed, panel.state));
            }
        }
        for (var list : fallingSections.values()) {
            for (var panel : list) {
                if (panel.state.getLightEmission() == 0) continue;
                char packed = emission(panel.state);
                if (packed != 0) next.add(new Source(panel.x + .5, panel.y + .5, panel.z + .5, packed, panel.state));
            }
        }
        if (held.equals(next)) return;
        for (Source source : held) if (!next.contains(source)) invalidateHeld(source);
        for (Source source : next) if (!held.contains(source)) invalidateHeld(source);
        held = List.copyOf(next);
        changed = true;
    }

    private static void invalidateHeld(Source source) {
        int radius = PackedRgbLight.alpha(source.packed) + INTERPOLATION_FRINGE + 1;
        int x = (int)Math.floor(source.x), y = (int)Math.floor(source.y), z = (int)Math.floor(source.z);
        new Bounds(x, y, z, x, y, z).visit(radius, key -> {
            if (receiverDemand.containsKey(key)) dirtyMeshes.add(key);
        });
    }
}
