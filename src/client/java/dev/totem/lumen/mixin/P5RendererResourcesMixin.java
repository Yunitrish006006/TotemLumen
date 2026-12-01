package dev.totem.lumen.mixin;

import dev.totem.lumen.gpu.GpuDynamicEntityScene;
import dev.totem.lumen.gpu.GpuFluidScene;
import dev.totem.lumen.gpu.GpuPbrTextureScene;
import dev.totem.lumen.gpu.GpuPbrSurfaceSetScene;
import dev.totem.lumen.vulkan.P14ModelMeshGpuLayout;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Extends P5 upload/storage allocation with fixed-capacity P14, P17 and P14E scene tails. */
@Mixin(targets = "dev.totem.lumen.vulkan.P5StableLookupRenderer$Resources", remap = false)
public abstract class P5RendererResourcesMixin {
    @Redirect(
            method = "create",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/lang/Math;addExact(II)I",
                    ordinal = 2
            )
    )
    private static int totemLumen$appendGeometryStorage(int pixelBaseWord, int pixelCount) {
        // 原本配置只算到像素區尾端；後面依固定順序預留模型、實體、流體及材質空間。各 uploader 計算起點時依賴此順序。
        int existingWords = Math.addExact(pixelBaseWord, pixelCount);
        int withP14 = Math.addExact(existingWords, P14ModelMeshGpuLayout.MAX_STORAGE_WORDS);
        int withP17 = Math.addExact(withP14, GpuDynamicEntityScene.MAX_STORAGE_WORDS);
        int withP14e = Math.addExact(withP17, GpuFluidScene.MAX_STORAGE_WORDS);
        int withP18Surfaces = Math.addExact(
                withP14e,
                GpuPbrSurfaceSetScene.MAX_STORAGE_WORDS
        );
        return Math.addExact(withP18Surfaces, GpuPbrTextureScene.MAX_STORAGE_WORDS);
    }
}
