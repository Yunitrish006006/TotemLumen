package dev.totem.lumen.mixin;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ByteBufferBuilder.class)
public interface ByteBufferBuilderAccessor {
    @Accessor("pointer") long totemLumen$pointer();
    @Accessor("writeOffset") long totemLumen$writeOffset();
}
