package dev.totem.lumen.mixin;

import dev.totem.lumen.gui.TotemLumenVideoSettingsIntegration;
import dev.totem.lumen.render.HybridTerrainPolicy;
import dev.totem.lumen.render.RendererSettings;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Arrays;
import java.util.Set;

/** Shows the vanilla controls used by the profile selected in Video Settings. */
@Mixin(VideoSettingsScreen.class)
public abstract class VideoSettingsRenderProfileMixin {
    @Inject(
            method = "addOptions",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/components/OptionsList;addHeader(Lnet/minecraft/network/chat/Component;)V",
                    ordinal = 1,
                    shift = At.Shift.AFTER
            )
    )
    private void totemLumen$addQualitySectionControls(CallbackInfo ci) {
        OptionsSubScreenAccessor accessor = (OptionsSubScreenAccessor) (Object) this;
        TotemLumenVideoSettingsIntegration.addQualityControls(
                (VideoSettingsScreen) (Object) this,
                accessor.totemLumen$getList()
        );
    }

    @Inject(
            method = "addOptions",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/components/OptionsList;addSmall([Lnet/minecraft/client/OptionInstance;)V",
                    ordinal = 0,
                    shift = At.Shift.AFTER
            )
    )
    private void totemLumen$addDisplayLightingControls(CallbackInfo ci) {
        OptionsSubScreenAccessor accessor = (OptionsSubScreenAccessor) (Object) this;
        TotemLumenVideoSettingsIntegration.addDisplayControls(
                (VideoSettingsScreen) (Object) this,
                accessor.totemLumen$getList());
    }

    @Inject(method = "qualityOptions", at = @At("RETURN"), cancellable = true)
    private static void totemLumen$filterQualityOptions(
            Options options,
            CallbackInfoReturnable<OptionInstance<?>[]> cir
    ) {
        OptionInstance<?>[] filtered = filterForSelectedProfile(options, cir.getReturnValue());
        if (Arrays.stream(filtered).noneMatch(option -> option == options.gamma())) {
            filtered = Arrays.copyOf(filtered, filtered.length + 1);
            filtered[filtered.length - 1] = options.gamma();
        }
        cir.setReturnValue(filtered);
    }

    @Inject(method = "displayOptions", at = @At("RETURN"), cancellable = true)
    private static void totemLumen$filterDisplayOptions(
            Options options,
            CallbackInfoReturnable<OptionInstance<?>[]> cir
    ) {
        cir.setReturnValue(
                Arrays.stream(cir.getReturnValue())
                        .filter(option -> option != options.gamma())
                        .toArray(OptionInstance<?>[]::new)
        );
    }

    @Inject(method = "preferenceOptions", at = @At("RETURN"), cancellable = true)
    private static void totemLumen$filterPreferenceOptions(
            Options options,
            CallbackInfoReturnable<OptionInstance<?>[]> cir
    ) {
        cir.setReturnValue(filterForSelectedProfile(options, cir.getReturnValue()));
    }

    private static OptionInstance<?>[] filterForSelectedProfile(
            Options options,
            OptionInstance<?>[] original
    ) {
        Set<OptionInstance<?>> hidden = switch (RendererSettings.preferredRenderProfile()) {
            case MINECRAFT_PURE, MINECRAFT_RGB, RASTER_RAY -> Set.of();
            // Lumia replaces vanilla entity shadow draws while keeping the vanilla world geometry.
            case LUMIA -> Set.of(options.entityShadows());
            // The hybrid compositor still draws the native world underneath its near terrain.
            case TOTEM_LUMEN -> HybridTerrainPolicy.ENABLED ? Set.of() : Set.of(
                    options.ambientOcclusion(),
                    options.cloudStatus(),
                    options.entityShadows(),
                    options.cutoutLeaves(),
                    options.prioritizeChunkUpdates(),
                    options.chunkSectionFadeInTime());
        };
        if (hidden.isEmpty()) return original;
        return Arrays.stream(original)
                .filter(option -> !hidden.contains(option))
                .toArray(OptionInstance<?>[]::new);
    }
}
