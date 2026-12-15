package dev.totem.lumen.profile.lumia;

import com.mojang.blaze3d.pipeline.PipelineBuilder;
import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.ShaderSource;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import dev.totem.lumen.mixin.LumiaPipelineCacheAccessor;
import dev.totem.lumen.render.ProfilePreparation.Status;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Exercises 26.4 pipeline/subpass keys, delayed native discovery, and cache retirement. */
final class LumiaPreparationVerifier {
    private LumiaPreparationVerifier() {}

    static void verify() throws Exception {
        var deviceField = RenderSystem.class.getDeclaredField("DEVICE");
        var builderField = RenderSystem.class.getDeclaredField("PIPELINE_BUILDER");
        deviceField.setAccessible(true);
        builderField.setAccessible(true);
        var previousDevice = deviceField.get(null);
        var previousBuilder = builderField.get(null);
        var device = (GpuDevice) Proxy.newProxyInstance(GpuDevice.class.getClassLoader(),
                new Class<?>[]{GpuDevice.class}, (proxy, method, arguments) -> {
                    throw new UnsupportedOperationException(method.toString());
                });
        var requests = new ArrayList<CompletableFuture<CompiledRenderPipeline.Pending>>();
        var keys = new ArrayList<PipelineCache.Key>();
        var builder = new TestBuilder(device, requests, keys);
        deviceField.set(null, device);
        builderField.set(null, builder);
        try {
            var cache = new TestCache(builder);
            LumiaPreparation.replaceCache(cache);
            tick();
            require(Status.IDLE);
            if (!requests.isEmpty()) throw new AssertionError("Empty native cache must wait for terrain");

            var source = ChunkSectionLayer.SOLID.pipeline(false, false, false, false, null, false);
            var pass = RenderPassLayouts.COLOR_DEPTH.subpass(0);
            var feature = RenderPipelines.LEASH;
            cache.insert(new PipelineCache.Key(feature, pass), new Result());
            cache.insert(new PipelineCache.Key(source, pass), new Result());
            tick();
            require(Status.PREPARING);
            if (requests.size() != 1 || LumiaPreparation.progress().completed() != 0)
                throw new AssertionError("Expected one bounded background compile");
            if (keys.getFirst().pipeline().getLocation().getPath().contains("lumia_leash"))
                throw new AssertionError("Optional entity pipeline delayed terrain readiness");
            var stale = new Result();
            LumiaPreparation.invalidate();
            requests.getFirst().complete(() -> stale);
            tick();
            if (!stale.closed || requests.size() != 2)
                throw new AssertionError("Invalidated compile must be closed and rescheduled");
            finishPending(requests);
            require(Status.READY);
            var optional = LumiaActors.variant(feature, 0);
            if (optional == feature || LumiaActors.variant(feature, pass, 0) != feature)
                throw new AssertionError("Unfinished feature must use the native pipeline");
            if (requests.getLast().isDone())
                throw new AssertionError("Expected a pending optional feature after base readiness");
            var shaded = LumiaPipelines.drawVariant(source, 0);
            if (!cache.totemLumen$compiled().containsKey(new PipelineCache.Key(shaded, pass)))
                throw new AssertionError("Terrain variant was not installed for its native subpass");
            if (!cache.totemLumen$compiled().containsKey(new PipelineCache.Key(
                    LumiaProbeCache.pipelineFor(false), LumiaProbeCache.PROBE_LAYOUT.subpass(0))))
                throw new AssertionError("Probe pipeline must use its own subpass");

            // The same source pipeline under another subpass must create another cache key.
            var otherPass = RenderPassLayouts.COLOR_ONLY.subpass(0);
            cache.insert(new PipelineCache.Key(source, otherPass), new Result());
            int before = requests.size();
            tick();
            require(Status.READY);
            if (requests.size() == before) throw new AssertionError("New native subpass was not prepared");
            if (LumiaPreparation.installed(shaded, otherPass))
                throw new AssertionError("Unprepared subpass must not be selected");
            finishPending(requests);
            require(Status.READY);
            if (!cache.totemLumen$compiled().containsKey(new PipelineCache.Key(shaded, otherPass)))
                throw new AssertionError("Pipeline cache reused a different subpass");
            for (int guard = 0; guard < 100 && LumiaActors.variant(feature, pass, 0) == feature; guard++) {
                for (var future : requests) future.complete(Result::new);
                tick();
            }
            if (LumiaActors.variant(feature, pass, 0) != optional)
                throw new AssertionError("Completed feature did not replace native pipeline");
            if (LumiaActors.variant(feature, otherPass, 0) != feature)
                throw new AssertionError("Feature escaped into an unprepared subpass");

            LumiaPreparation.invalidate();
            tick();
            require(Status.READY);
            if (requests.stream().anyMatch(future -> !future.isDone()))
                throw new AssertionError("Cached variants should not be recompiled");

            var replacement = new TestCache(builder);
            replacement.insert(new PipelineCache.Key(source, pass), new Result());
            LumiaPreparation.replaceCache(replacement);
            tick();
            var retired = new Result();
            requests.getLast().complete(() -> retired);
            LumiaPreparation.replaceCache(null);
            if (!retired.closed || replacement.totemLumen$compiled().size() != 1)
                throw new AssertionError("Retired cache leaked a pending compile");
            require(Status.IDLE);
        } finally {
            for (var future : requests) future.complete(CompiledRenderPipeline.Pending.NULL);
            LumiaPreparation.replaceCache(null);
            builderField.set(null, previousBuilder);
            deviceField.set(null, previousDevice);
            builder.close();
        }
    }

    private static void finishPending(ArrayList<CompletableFuture<CompiledRenderPipeline.Pending>> requests) {
        for (int guard = 0; guard < 100 && LumiaPreparation.progress() != null; guard++) {
            for (var future : requests) future.complete(Result::new);
            tick();
        }
    }

    private static void tick() { LumiaPreparation.tick(true, () -> 0); }
    private static void require(Status expected) {
        if (LumiaPreparation.status() != expected)
            throw new AssertionError("Expected " + expected + ", got " + LumiaPreparation.status());
    }

    private static final class Result implements CompiledRenderPipeline {
        private boolean closed;
        public void close() { closed = true; }
        public boolean isClosed() { return closed; }
    }

    private static final class TestBuilder extends PipelineBuilder {
        private final ArrayList<CompletableFuture<CompiledRenderPipeline.Pending>> requests;
        private final ArrayList<PipelineCache.Key> keys;
        TestBuilder(GpuDevice device, ArrayList<CompletableFuture<CompiledRenderPipeline.Pending>> requests,
                    ArrayList<PipelineCache.Key> keys) {
            super(device);
            this.requests = requests;
            this.keys = keys;
        }
        @Override public CompletableFuture<CompiledRenderPipeline.Pending> compilePipeline(
                RenderPipeline pipeline, RenderPassLayout.Subpass subpass, ShaderSource source, Executor executor) {
            keys.add(new PipelineCache.Key(pipeline, subpass));
            var future = new CompletableFuture<CompiledRenderPipeline.Pending>();
            requests.add(future);
            return future;
        }
    }

    private static final class TestCache extends PipelineCache implements LumiaPipelineCacheAccessor {
        private final TestBuilder builder;
        private final Map<PipelineCache.Key, CompiledRenderPipeline> compiled;
        @SuppressWarnings("unchecked")
        TestCache(TestBuilder builder) throws ReflectiveOperationException {
            super(builder, null);
            this.builder = builder;
            var field = PipelineCache.class.getDeclaredField("cache");
            field.setAccessible(true);
            compiled = (Map<PipelineCache.Key, CompiledRenderPipeline>) field.get(this);
        }
        public PipelineBuilder totemLumen$pipelineBuilder() { return builder; }
        public ShaderSource totemLumen$shaderSource() { return null; }
        public Map<PipelineCache.Key, CompiledRenderPipeline> totemLumen$compiled() { return compiled; }
    }
}
