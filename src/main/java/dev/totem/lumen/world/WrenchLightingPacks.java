package dev.totem.lumen.world;

import dev.totem.lumen.TotemLumen;
import dev.totem.lumen.gameplay.light.ServerGameplayLightingManager;
import dev.totem.lumen.gameplay.light.ServerHeldLightManager;
import dev.totem.lumen.gameplay.light.ServerLightingViewService;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.repository.Pack;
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

/** Server-thread preview stack and world data packs authored by lighting wrenches. */
public final class WrenchLightingPacks {
    private static final String PREFIX = "totem-lumen-wrench-";
    private static final Pattern PACK_ID = Pattern.compile("file[/:]" + PREFIX
            + "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    record Preview(UUID pack, Map<Identifier, LightingWorldRule> rules) {}
    private static final LinkedHashMap<UUID, Preview> previews = new LinkedHashMap<>();
    private static volatile Map<Identifier, LightingWorldRule> overlay = Map.of();
    // Reloads are asynchronous, and two overlapping reloads can apply in the wrong order.
    private static boolean saving;

    private WrenchLightingPacks() {}

    public static boolean isWrenchPack(String repositoryId) {
        return repositoryId != null && PACK_ID.matcher(repositoryId).matches();
    }

    static Map<Identifier, LightingWorldRule> overlay() {
        return overlay;
    }

    public static boolean toggle(MinecraftServer server, UUID player, UUID pack,
                                 Map<Identifier, LightingWorldRule> rules) {
        Preview current = previews.get(player);
        if (current != null && current.pack().equals(pack)) {
            disconnect(server, player);
            return false;
        }
        preview(server, player, pack, rules);
        return true;
    }

    public static void preview(MinecraftServer server, UUID player, UUID pack,
                               Map<Identifier, LightingWorldRule> rules) {
        update(server, player, new Preview(pack, Map.copyOf(rules)));
    }

    public static void disconnect(MinecraftServer server, UUID player) {
        if (previews.containsKey(player)) update(server, player, null);
    }

    private static void update(MinecraftServer server, UUID player, Preview next) {
        if (!setPreview(player, next)) return;
        ServerGameplayLightingManager.refreshWorldRules(server);
        ServerHeldLightManager.forceResync();
        TotemLumen.broadcastLightingRules(server);
        ServerLightingViewService.broadcast(server);
    }

    static boolean setPreview(UUID player, Preview next) {
        var candidates = new LinkedHashMap<>(previews);
        candidates.remove(player);
        if (next != null) candidates.put(player, next);
        var merged = new LinkedHashMap<Identifier, LightingWorldRule>();
        candidates.values().forEach(preview -> merged.putAll(preview.rules()));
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
        previews.clear();
        previews.putAll(candidates);
        return changed;
    }

    static void reset() {
        previews.clear();
        overlay = Map.of();
        saving = false;
    }

    /** New packs are available in the selector. Updating an enabled pack keeps its priority. */
    public static CompletableFuture<Void> save(MinecraftServer server, UUID pack,
                                                Map<Identifier, LightingWorldRule> rules) {
        if (saving) return CompletableFuture.failedFuture(new IOException("Lighting pack save in progress"));
        if (rules.isEmpty()) return CompletableFuture.failedFuture(new IOException("Empty lighting pack"));
        var repository = server.getPackRepository();
        List<String> selected = repository.getSelectedPacks().stream().map(Pack::getId).toList();
        Installed change;
        try {
            change = install(server.getWorldPath(LevelResource.DATAPACK_DIR), pack, rules);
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

    static Installed install(Path datapacks, UUID pack, Map<Identifier, LightingWorldRule> rules) throws IOException {
        Files.createDirectories(datapacks);
        Path destination = datapacks.resolve(PREFIX + pack);
        Path transaction = Files.createTempDirectory(datapacks.getParent(), ".totem-lumen-wrench-");
        var change = new Installed(transaction, destination);
        Path backup = transaction.resolve("backup");
        try {
            Path staging = Files.createDirectory(transaction.resolve("pack"));
            String metadata = "{\"pack\":{\"min_format\":121,\"max_format\":121,\"description\":\"Totem Lumen lighting wrench "
                    + pack + "\"}}\n";
            if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
                Path manifest = destination.resolve("pack.mcmeta");
                if (!Files.isDirectory(destination, LinkOption.NOFOLLOW_LINKS)
                        || !Files.isRegularFile(manifest, LinkOption.NOFOLLOW_LINKS)
                        || !Files.readString(manifest).equals(metadata)) {
                    throw new IOException("Existing data pack does not belong to this wrench");
                }
                // Keep additional files installed by the world owner when updating this pack.
                try (var contents = Files.walk(destination)) {
                    for (Path file : contents.toList()) {
                        Path target = staging.resolve(destination.relativize(file));
                        if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) Files.createDirectories(target);
                        else if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) Files.copy(file, target);
                        else throw new IOException("Invalid file in lighting wrench data pack");
                    }
                }
            }
            Files.writeString(staging.resolve("pack.mcmeta"), metadata);
            Path authored = staging.resolve(".wrench-rules");
            if (Files.exists(authored)) {
                for (String key : Files.readAllLines(authored)) {
                    Identifier id = Identifier.tryParse(key);
                    if (id == null) throw new IOException("Invalid wrench rule index");
                    if (!rules.containsKey(id)) Files.deleteIfExists(rulePath(staging, id));
                }
            }
            Files.write(authored, rules.keySet().stream().map(Identifier::toString).sorted().toList());
            for (var entry : rules.entrySet()) {
                Path file = rulePath(staging, entry.getKey());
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

    private static Path rulePath(Path staging, Identifier id) throws IOException {
        Path data = staging.resolve("data");
        Path dir = data.resolve(id.getNamespace()).resolve("totem_lumen/lighting");
        Path file = dir.resolve(id.getPath() + ".json").normalize();
        if (!dir.normalize().startsWith(data) || !file.startsWith(dir)) throw new IOException("Invalid wrench rule path");
        return file;
    }
}
