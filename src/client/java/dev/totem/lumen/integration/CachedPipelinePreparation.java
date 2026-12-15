package dev.totem.lumen.integration;

import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import dev.totem.lumen.TotemLumenClient;
import dev.totem.lumen.mixin.LumiaPipelineCacheAccessor;
import dev.totem.lumen.render.ProfilePreparation.Status;
import net.minecraft.util.Util;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/** Client-thread state, with one native asynchronous compile borrowing the live cache's shader sources. */
public final class CachedPipelinePreparation {
    private final String name;

    private volatile Status status = Status.IDLE;
    private volatile boolean readyOnce;
    private volatile PipelineCache cache;
    private final ArrayDeque<PipelineCache.Key> remaining = new ArrayDeque<>();
    private long generation;
    private int variantCount;
    private Set<PipelineCache.Key> observedSources = Set.of();
    private Compile active;
    private long activeStartedNanos;
    private boolean slowCompileLogged;

    private record Compile(long generation, PipelineCache.Key key,
                           CompletableFuture<CompiledRenderPipeline.Pending> future) {}

    public CachedPipelinePreparation(String name) { this.name = name; }

    public Status status() {
        if (!currentDevice(cache)) return Status.IDLE;
        // A late dynamic variant must not deactivate an already selected profile.
        return readyOnce ? Status.READY : status;
    }

    /** Counts cache hits and installed pipelines. The pending native future is still outstanding. */
    public record Progress(int completed, int total) {}

    public Progress progress() {
        if (!currentDevice(cache) || status != Status.PREPARING) return null;
        return new Progress(variantCount - remaining.size() - (active == null ? 0 : 1), variantCount);
    }

    public boolean busy() { return active != null || status == Status.PREPARING; }

    public boolean installed(PipelineCache.Key key) {
        return currentDevice(cache) && ((LumiaPipelineCacheAccessor) cache).totemLumen$compiled().get(key) != null;
    }

    public void invalidate() {
        generation++;
        remaining.clear();
        readyOnce = false;
        status = Status.IDLE;
    }

    public void replaceCache(PipelineCache next) {
        if (cache == next) return;
        invalidate();
        // Reload/shutdown is about to free the native shaderc include pointers and possibly the device.
        // Only this lifetime boundary waits. Ordinary ticks and settings changes never wait for a compile.
        if (active != null) finish();
        cache = next;
    }

    private static boolean currentDevice(PipelineCache cache) {
        if (cache == null) return false;
        if (RenderSystem.tryGetDevice() == null) return false;
        try {
            return ((LumiaPipelineCacheAccessor) cache).totemLumen$pipelineBuilder()
                    == RenderSystem.getPipelineBuilder();
        } catch (IllegalStateException notInitialized) {
            return false;
        }
    }

    public void tick(boolean enabled, Function<Set<PipelineCache.Key>, Collection<PipelineCache.Key>> variants) {
        if (active != null) {
            if (!active.future().isDone()) {
                long elapsed = System.nanoTime() - activeStartedNanos;
                if (!slowCompileLogged && elapsed >= 30_000_000_000L) {
                    slowCompileLogged = true;
                    TotemLumenClient.LOGGER.warn("{} pipeline compile still pending after {} ms: pipeline={}, remaining={}",
                            name, elapsed / 1_000_000L, active.key().pipeline().getLocation(), remaining.size());
                }
                return;
            }
            finish();
        }
        if (!enabled || !currentDevice(cache) || status == Status.FAILED) return;

        var access = (LumiaPipelineCacheAccessor) cache;
        try {
            var sources = Set.copyOf(access.totemLumen$compiled().keySet());
            if (status == Status.READY && sources.equals(observedSources)) return;
            if (status == Status.READY) status = Status.IDLE;
            if (status == Status.IDLE) {
                remaining.addAll(variants.apply(sources));
                // Dynamic 26.4 terrain pipelines may not exist until the world draws.
                // An empty source set means wait for those native pipelines, not READY.
                if (remaining.isEmpty()) return;
                variantCount = remaining.size();
                status = Status.PREPARING;
                TotemLumenClient.LOGGER.info("Preparing {} {} pipelines in the background", variantCount, name);
            }
            while (!remaining.isEmpty()) {
                var key = remaining.removeFirst();
                if (access.totemLumen$compiled().get(key) != null) continue;
                var future = access.totemLumen$pipelineBuilder().compilePipeline(
                        key.pipeline(), key.subpass(), access.totemLumen$shaderSource(), Util.backgroundExecutor());
                active = new Compile(generation, key, future);
                activeStartedNanos = System.nanoTime();
                slowCompileLogged = false;
                return;
            }
            // Native dynamic pipelines can appear while an earlier batch is compiling.
            // Reconcile against the latest cache before reporting readiness.
            var latest = Set.copyOf(access.totemLumen$compiled().keySet());
            var expected = variants.apply(latest);
            if (expected.isEmpty()) {
                status = Status.IDLE;
                return;
            }
            for (var key : expected) {
                if (!access.totemLumen$compiled().containsKey(key)) remaining.addLast(key);
            }
            if (!remaining.isEmpty()) {
                variantCount += remaining.size();
                return;
            }
            observedSources = latest;
            readyOnce = true;
            status = Status.READY;
            TotemLumenClient.LOGGER.info("{} pipelines ready ({})", name, variantCount);
        } catch (RuntimeException e) {
            fail(e);
        }
    }

    private void finish() {
        var job = active;
        active = null;
        try {
            var compiled = job.future().join().finishCompile();
            if (compiled == null) throw new IllegalStateException("Could not compile " + job.key().pipeline().getLocation());
            if (job.generation() == generation && currentDevice(cache)
                    && ((LumiaPipelineCacheAccessor) cache).totemLumen$compiled().get(job.key()) == null) {
                cache.insert(job.key(), compiled);
            } else {
                compiled.close();
            }
        } catch (RuntimeException e) {
            if (job.generation() == generation) fail(e);
        }
    }

    private void fail(RuntimeException failure) {
        remaining.clear();
        status = Status.FAILED;
        TotemLumenClient.LOGGER.error("{} pipeline preparation failed", name, failure);
    }
}
