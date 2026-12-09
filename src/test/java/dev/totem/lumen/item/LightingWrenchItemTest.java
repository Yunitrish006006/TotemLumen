package dev.totem.lumen.item;

import dev.totem.lumen.network.LightingWrenchPackets;
import dev.totem.lumen.world.RgbAmbient;
import java.util.Map;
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
        assertFalse(other.has(DataComponents.CUSTOM_DATA));
        var draft = LightingWrenchItem.draft(stack).with(torch, 0xF370)
                .withAmbient(Identifier.withDefaultNamespace("overworld"), new RgbAmbient(0xdef, 0));
        draft.write(stack);
        draft.write(stack);
        assertEquals(5, stack.get(DataComponents.LORE).lines().size());
        var ops = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY)
                .createSerializationContext(NbtOps.INSTANCE);
        var saved = ItemStack.CODEC.encodeStart(ops, stack).getOrThrow();
        var loaded = ItemStack.CODEC.parse(ops, saved).getOrThrow();
        assertTrue(LightingWrenchItem.isWrench(loaded));
        assertEquals(draft, LightingWrenchItem.draft(loaded));
        assertEquals(0xF370, LightingWrenchItem.pack(draft.rules().get(torch), 15));
        var legacy = loaded.copy();
        net.minecraft.world.item.component.CustomData.update(DataComponents.CUSTOM_DATA, legacy, tag ->
                tag.getCompoundOrEmpty("totem_lumen_wrench").remove("ambient"));
        assertEquals(draft.rules(), LightingWrenchItem.draft(legacy).rules());
        assertEquals(draft.id(), LightingWrenchItem.draft(legacy).id());
        assertTrue(LightingWrenchItem.draft(legacy).ambient().isEmpty());
        var matcher = LightingWrenchItem.packMatcher(draft.id());
        assertTrue(matcher.test(loaded.copy()));
        assertTrue(matcher.test(legacy));
        assertFalse(matcher.test(other));
        assertFalse(other.has(DataComponents.CUSTOM_DATA));
        var second = LightingWrenchItem.draft(other);
        assertFalse(matcher.test(other));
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
            var reset = new LightingWrenchPackets.Reset(session, 750);
            var resetValue = new LightingWrenchPackets.ResetValue(session, 750, 0xFE10);
            LightingWrenchPackets.Reset.CODEC.encode(buf, reset);
            LightingWrenchPackets.ResetValue.CODEC.encode(buf, resetValue);
            assertEquals(reset, LightingWrenchPackets.Reset.CODEC.decode(buf));
            assertEquals(resetValue, LightingWrenchPackets.ResetValue.CODEC.decode(buf));
            var dimension = Identifier.withDefaultNamespace("the_end");
            var ambient = new RgbAmbient(0xcaf, 4);
            var resetAmbient = new LightingWrenchPackets.ResetAmbient(session, 810, dimension);
            var ambientValue = new LightingWrenchPackets.ResetAmbientValue(session, 810, dimension, ambient);
            LightingWrenchPackets.ResetAmbient.CODEC.encode(buf, resetAmbient);
            LightingWrenchPackets.ResetAmbientValue.CODEC.encode(buf, ambientValue);
            assertEquals(resetAmbient, LightingWrenchPackets.ResetAmbient.CODEC.decode(buf));
            assertEquals(ambientValue, LightingWrenchPackets.ResetAmbientValue.CODEC.decode(buf));
            var openAmbient = new LightingWrenchPackets.OpenAmbient(session, Map.of(dimension, ambient));
            var editAmbient = new LightingWrenchPackets.EditAmbient(session, dimension, ambient);
            LightingWrenchPackets.OpenAmbient.CODEC.encode(buf, openAmbient);
            LightingWrenchPackets.EditAmbient.CODEC.encode(buf, editAmbient);
            assertEquals(openAmbient, LightingWrenchPackets.OpenAmbient.CODEC.decode(buf));
            assertEquals(editAmbient, LightingWrenchPackets.EditAmbient.CODEC.decode(buf));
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
