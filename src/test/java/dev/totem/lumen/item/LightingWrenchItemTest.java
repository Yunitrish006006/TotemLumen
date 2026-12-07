package dev.totem.lumen.item;

import dev.totem.lumen.network.LightingWrenchPackets;
import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LightingWrenchItemTest {
    @Test
    void eachNewToolOwnsAPersistentPackIncludingColorsAtZeroStrength() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // The standalone test has no server resource reload to bind vanilla item component defaults.
        var stick = Items.STICK.builtInRegistryHolder();
        if (!stick.areComponentsBound()) stick.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
        var stack = LightingWrenchItem.create();
        var other = stack.copy();
        var torch = Identifier.withDefaultNamespace("torch");
        var draft = LightingWrenchItem.draft(stack).with(torch, 0xF370);
        draft.write(stack);
        draft.write(stack);
        assertEquals(4, stack.get(DataComponents.LORE).lines().size());
        var ops = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY)
                .createSerializationContext(NbtOps.INSTANCE);
        var saved = ItemStack.CODEC.encodeStart(ops, stack).getOrThrow();
        var loaded = ItemStack.CODEC.parse(ops, saved).getOrThrow();
        assertTrue(LightingWrenchItem.isWrench(loaded));
        assertEquals(draft, LightingWrenchItem.draft(loaded));
        assertEquals(0xF370, LightingWrenchItem.pack(draft.rules().get(torch), 15));
        var second = LightingWrenchItem.draft(other);
        assertNotEquals(draft.id(), second.id());
        assertTrue(second.rules().isEmpty());
        assertFalse(LightingWrenchItem.isWrench(new ItemStack(Items.STICK)));
    }

    @Test
    void editorPacketsCarryUnsignedRgbaAndServerIssuedSession() {
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), null);
        try {
            UUID session = UUID.randomUUID();
            var open = new LightingWrenchPackets.Open(session, Identifier.withDefaultNamespace("torch"), 0xFA01);
            var edit = new LightingWrenchPackets.Edit(session, 0xFFFF);
            LightingWrenchPackets.Open.CODEC.encode(buf, open);
            LightingWrenchPackets.Edit.CODEC.encode(buf, edit);
            LightingWrenchPackets.Action.CODEC.encode(buf, new LightingWrenchPackets.Action(true));
            assertEquals(open, LightingWrenchPackets.Open.CODEC.decode(buf));
            assertEquals(edit, LightingWrenchPackets.Edit.CODEC.decode(buf));
            assertTrue(LightingWrenchPackets.Action.CODEC.decode(buf).save());
            assertFalse(buf.isReadable());
        } finally {
            buf.release();
        }
    }
}
