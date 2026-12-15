package dev.totem.lumen.world;

import dev.totem.lumen.TotemLumen;
import dev.totem.lumen.item.LightingWrenchItem;
import dev.totem.lumen.gameplay.light.ServerGameplayLightingManager;
import dev.totem.lumen.gameplay.light.ServerHeldLightManager;
import dev.totem.lumen.gameplay.light.ServerLightingViewService;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.DataPackConfig;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;
import java.util.function.Predicate;

/** Server-thread preview stack and world data packs authored by lighting wrenches. */
public final class WrenchLightingPacks {
    private static final String PREFIX = "totem-lumen-wrench-";
    private static final Pattern PACK_ID = Pattern.compile("file[/:]" + PREFIX
            + "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    record Preview(UUID pack, Map<Identifier, LightingWorldRule> rules, Map<Identifier, RgbAmbient> ambient,
                   Predicate<ItemStack> matches) {
        Preview(UUID pack, Map<Identifier, LightingWorldRule> rules, Map<Identifier, RgbAmbient> ambient) {
            this(pack, Map.copyOf(rules), Map.copyOf(ambient), LightingWrenchItem.packMatcher(pack));
        }

        boolean stillCarried(Container inventory, ItemStack cursor) {
            return matches.test(cursor) || inventory.hasAnyMatching(matches);
        }
    }
    private static final LinkedHashMap<UUID, Preview> previews = new LinkedHashMap<>();
    private static volatile Map<Identifier, LightingWorldRule> overlay = Map.of();
    private static volatile Map<Identifier, RgbAmbient> ambientOverlay = Map.of();
    // Reloads are asynchronous, and two overlapping reloads can apply in the wrong order.
    private static boolean saving;

    private WrenchLightingPacks() {}

    private static String metadata(UUID pack, int format) {
        return "{\"pack\":{\"min_format\":" + format + ",\"max_format\":" + format
                + ",\"description\":\"Totem Lumen lighting wrench " + pack + "\"}}\n";
    }

    public static boolean isWrenchPack(String repositoryId) {
        return repositoryId != null && PACK_ID.matcher(repositoryId).matches();
    }

    static Map<Identifier, LightingWorldRule> overlay() {
        return overlay;
    }

    public static Map<Identifier, RgbAmbient> ambientOverlay() {
        return ambientOverlay;
    }

    public static boolean toggle(MinecraftServer server, UUID player, UUID pack,
                                 Map<Identifier, LightingWorldRule> rules, Map<Identifier, RgbAmbient> ambient) {
        Preview current = previews.get(player);
        if (current != null && current.pack().equals(pack)) {
            disconnect(server, player);
            return false;
        }
        preview(server, player, pack, rules, ambient);
        return true;
    }

    public static void preview(MinecraftServer server, UUID player, UUID pack,
                               Map<Identifier, LightingWorldRule> rules, Map<Identifier, RgbAmbient> ambient) {
        update(server, player, new Preview(pack, rules, ambient));
    }

    public static void disconnect(MinecraftServer server, UUID player) {
        if (previews.containsKey(player)) update(server, player, null);
    }

    /** End-of-tick ownership covers drops, inventory commands, creative deletion and transfers alike. */
    public static void discardLostPreviews(MinecraftServer server) {
        if (previews.isEmpty()) return;
        var missing = previews.entrySet().stream().filter(entry -> {
            var player = server.getPlayerList().getPlayer(entry.getKey());
            return player == null || !entry.getValue().stillCarried(player.getInventory(), player.containerMenu.getCarried());
        }).map(Map.Entry::getKey).toList();
        missing.forEach(owner -> disconnect(server, owner));
    }

    private static void update(MinecraftServer server, UUID player, Preview next) {
        var previousBlocks = overlay;
        if (!setPreview(player, next)) return;
        if (previousBlocks != overlay) {
            ServerGameplayLightingManager.refreshWorldRules(server);
            ServerHeldLightManager.forceResync();
        }
        TotemLumen.broadcastLightingRules(server);
        ServerLightingViewService.broadcast(server);
    }

    static boolean setPreview(UUID player, Preview next) {
        var candidates = new LinkedHashMap<>(previews);
        candidates.remove(player);
        if (next != null) candidates.put(player, next);
        var merged = new LinkedHashMap<Identifier, LightingWorldRule>();
        var mergedAmbient = new LinkedHashMap<Identifier, RgbAmbient>();
        candidates.values().forEach(preview -> {
            merged.putAll(preview.rules());
            mergedAmbient.putAll(preview.ambient());
        });
        Map<Identifier, LightingWorldRule> previous = overlay;
        boolean changed = !previous.equals(merged);
        if (changed) {
            overlay = Map.copyOf(merged);
            try {
                EffectiveLightingRules.rebuild();
            } catch (RuntimeException invalid) {
                overlay = previous;
                throw invalid;
            }
        }
        boolean ambientChanged = !ambientOverlay.equals(mergedAmbient);
        if (ambientChanged) ambientOverlay = Map.copyOf(mergedAmbient);
        previews.clear();
        previews.putAll(candidates);
        return changed || ambientChanged;
    }

    static void reset() {
        previews.clear();
        overlay = Map.of();
        ambientOverlay = Map.of();
        saving = false;
    }

    /** New packs are available in the selector. Updating an enabled pack keeps its priority. */
    public static CompletableFuture<Void> save(MinecraftServer server, UUID pack,
                                                Map<Identifier, LightingWorldRule> rules, Map<Identifier, RgbAmbient> ambient) {
        if (saving) return CompletableFuture.failedFuture(new IOException("Lighting pack save in progress"));
        if (rules.isEmpty() && ambient.isEmpty()) return CompletableFuture.failedFuture(new IOException("Empty lighting pack"));
        var repository = server.getPackRepository();
        List<String> selected = repository.getSelectedPacks().stream().map(Pack::getId).toList();
        Installed change;
        try {
            change = install(server.getWorldPath(LevelResource.DATAPACK_DIR), pack, rules, ambient);
        } catch (IOException | RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
        saving = true;
        CompletableFuture<Void> reload;
        boolean enabled = selected.contains("file/" + PREFIX + pack) || selected.contains("file:" + PREFIX + pack);
        try {
            repository.reload();
            String folder = change.destination().getFileName().toString();
            String packId = repository.getPack("file/" + folder) != null ? "file/" + folder : "file:" + folder;
            if (repository.getPack(packId) == null) throw new IOException("Minecraft did not recognize the saved lighting pack");
            if (enabled) {
                reload = server.reloadResources(selected);
            } else {
                var world = server.getWorldData();
                var config = world.getDataConfiguration();
                if (!config.dataPacks().getDisabled().contains(packId)) {
                    // On startup Minecraft would otherwise discover this folder as a new, auto-enabled pack.
                    var disabled = new ArrayList<>(config.dataPacks().getDisabled());
                    disabled.add(packId);
                    world.setDataConfiguration(new WorldDataConfiguration(
                            new DataPackConfig(config.dataPacks().getEnabled(), disabled), config.enabledFeatures()));
                }
                reload = CompletableFuture.completedFuture(null);
            }
        } catch (Exception failure) {
            reload = CompletableFuture.failedFuture(failure);
        }
        return reload.<CompletableFuture<Void>>handleAsync((unused, failure) -> {
            if (failure == null) {
                change.cleanup();
                return CompletableFuture.completedFuture(null);
            }
            try {
                change.restore();
                repository.reload();
                if (enabled) {
                    return server.reloadResources(repository.getSelectedPacks().stream().map(Pack::getId).toList())
                            .handle((ignored, restoreFailure) -> {
                                if (restoreFailure != null) failure.addSuppressed(restoreFailure);
                                throw new java.util.concurrent.CompletionException(failure);
                            });
                }
            } catch (Exception restoreFailure) {
                failure.addSuppressed(restoreFailure);
            }
            return CompletableFuture.failedFuture(failure);
        }, server).thenCompose(result -> result).whenCompleteAsync((unused, failure) -> saving = false, server);
    }

    record Installed(Path transaction, Path destination) {
        void restore() throws IOException {
            Path backup = transaction.resolve("backup");
            Files.move(destination, transaction.resolve("rejected"), StandardCopyOption.ATOMIC_MOVE);
            if (Files.exists(backup)) {
                try {
                    Files.move(backup, destination, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException failure) {
                    try {
                        Files.move(transaction.resolve("rejected"), destination, StandardCopyOption.ATOMIC_MOVE);
                    } catch (IOException fallbackFailure) {
                        failure.addSuppressed(fallbackFailure);
                    }
                    throw failure;
                }
            }
            cleanup();
        }

        void cleanup() {
            try (var paths = Files.walk(transaction)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            } catch (IOException failure) {
                TotemLumen.LOGGER.warn("Could not remove lighting wrench transaction {}", transaction, failure);
            }
        }
    }

    static Installed install(Path datapacks, UUID pack, Map<Identifier, LightingWorldRule> rules,
                             Map<Identifier, RgbAmbient> ambient) throws IOException {
        Files.createDirectories(datapacks);
        Path destination = datapacks.resolve(PREFIX + pack);
        Path transaction = Files.createTempDirectory(datapacks.getParent(), ".totem-lumen-wrench-");
        var change = new Installed(transaction, destination);
        Path backup = transaction.resolve("backup");
        try {
            Path staging = Files.createDirectory(transaction.resolve("pack"));
            String metadata = metadata(pack, 129);
            if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
                Path manifest = destination.resolve("pack.mcmeta");
                if (!Files.isDirectory(destination, LinkOption.NOFOLLOW_LINKS)
                        || !Files.isRegularFile(manifest, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("Existing data pack does not belong to this wrench");
                }
                String existingMetadata = Files.readString(manifest);
                // 26.3 wrote format 121 with exactly this pack-specific description. Do not
                // treat other versions or merely similar metadata as proof of ownership.
                if (!existingMetadata.equals(metadata) && !existingMetadata.equals(metadata(pack, 121))) {
                    throw new IOException("Existing data pack has unrecognized metadata (including possible overlays)"
                            + " or does not belong to this wrench");
                }
                boolean migrate = existingMetadata.equals(metadata(pack, 121));
                // Keep additional files installed by the world owner when updating this pack.
                try (var contents = Files.walk(destination)) {
                    for (Path file : contents.toList()) {
                        Path relative = destination.relativize(file);
                        if (migrate && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                                && relative.getNameCount() > 0 && relative.getName(0).toString().equals("data")
                                && !isKnownWrenchRule(relative)) {
                            throw new IOException("Cannot upgrade legacy lighting wrench pack automatically: "
                                    + "unrecognized game data " + relative);
                        }
                        Path target = staging.resolve(relative);
                        if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) Files.createDirectories(target);
                        else if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) Files.copy(file, target);
                        else throw new IOException("Invalid file in lighting wrench data pack");
                    }
                }
            }
            Files.writeString(staging.resolve("pack.mcmeta"), metadata);
            updateIndex(staging, ".wrench-rules", "totem_lumen/lighting", rules.keySet());
            updateIndex(staging, ".wrench-ambient", RgbAmbient.DIRECTORY, ambient.keySet());
            for (var entry : ambient.entrySet()) {
                Path file = rulePath(staging, RgbAmbient.DIRECTORY, entry.getKey());
                Files.createDirectories(file.getParent());
                Files.writeString(file, entry.getValue().toJson() + "\n");
            }
            for (var entry : rules.entrySet()) {
                Path file = rulePath(staging, "totem_lumen/lighting", entry.getKey());
                LightingWorldRule rule = entry.getValue();
                if (rule.gameplayStrength() < 0) throw new IOException("Missing wrench alpha");
                Files.createDirectories(file.getParent());
                Files.writeString(file, "{\"emission_color\":[" + rule.emissionR() + "," + rule.emissionG()
                        + "," + rule.emissionB() + "," + rule.gameplayStrength() + "]}\n");
            }
            if (Files.exists(destination)) Files.move(destination, backup, StandardCopyOption.ATOMIC_MOVE);
            Files.move(staging, destination, StandardCopyOption.ATOMIC_MOVE);
            return change;
        } catch (IOException | RuntimeException failure) {
            if (Files.exists(backup)) {
                try {
                    Files.move(backup, destination, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException restoreFailure) {
                    failure.addSuppressed(restoreFailure);
                    throw failure;
                }
            }
            change.cleanup();
            throw failure;
        }
    }

    private static boolean isKnownWrenchRule(Path relative) {
        return relative.getNameCount() >= 5
                && relative.getName(2).toString().equals("totem_lumen")
                && (relative.getName(3).toString().equals("lighting")
                    || relative.getName(3).toString().equals("rgb_ambient"))
                && relative.getFileName().toString().endsWith(".json");
    }

    private static void updateIndex(Path staging, String name, String directory,
                                    java.util.Set<Identifier> rules) throws IOException {
        Path index = staging.resolve(name);
        if (Files.exists(index)) {
            for (String key : Files.readAllLines(index)) {
                Identifier id = Identifier.tryParse(key);
                if (id == null) throw new IOException("Invalid wrench rule index");
                if (!rules.contains(id)) Files.deleteIfExists(rulePath(staging, directory, id));
            }
        }
        Files.write(index, rules.stream().map(Identifier::toString).sorted().toList());
    }

    private static Path rulePath(Path staging, String directory, Identifier id) throws IOException {
        Path data = staging.resolve("data");
        Path dir = data.resolve(id.getNamespace()).resolve(directory);
        Path file = dir.resolve(id.getPath() + ".json").normalize();
        if (!dir.normalize().startsWith(data) || !file.startsWith(dir)) throw new IOException("Invalid wrench rule path");
        return file;
    }
}
