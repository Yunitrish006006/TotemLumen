package dev.totem.lumen.network;

import dev.totem.lumen.TotemLumen;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.UUID;

/** Editor values use four literal nibbles in RGBA order, retaining RGB when alpha is zero. */
public final class LightingWrenchPackets {
    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> type(String path) {
        return new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(TotemLumen.MOD_ID, path));
    }

    private LightingWrenchPackets() {}

    public record Open(UUID session, Identifier block, int rgba) implements CustomPacketPayload {
        public static final Type<Open> TYPE = LightingWrenchPackets.type("wrench_open");
        public static final StreamCodec<RegistryFriendlyByteBuf, Open> CODEC =
                CustomPacketPayload.codec(Open::write, Open::new);

        private Open(RegistryFriendlyByteBuf buf) {
            this(buf.readUUID(), buf.readIdentifier(), buf.readUnsignedShort());
        }

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeUUID(session);
            buf.writeIdentifier(block);
            buf.writeShort(rgba);
        }

        @Override public Type<Open> type() { return TYPE; }
    }

    public record Edit(UUID session, int rgba) implements CustomPacketPayload {
        public static final Type<Edit> TYPE = LightingWrenchPackets.type("wrench_edit");
        public static final StreamCodec<RegistryFriendlyByteBuf, Edit> CODEC =
                CustomPacketPayload.codec(Edit::write, Edit::new);

        private Edit(RegistryFriendlyByteBuf buf) {
            this(buf.readUUID(), buf.readUnsignedShort());
        }

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeUUID(session);
            buf.writeShort(rgba);
        }

        @Override public Type<Edit> type() { return TYPE; }
    }

    public record Action(boolean save) implements CustomPacketPayload {
        public static final Type<Action> TYPE = LightingWrenchPackets.type("wrench_action");
        public static final StreamCodec<RegistryFriendlyByteBuf, Action> CODEC =
                CustomPacketPayload.codec(Action::write, Action::new);

        private Action(RegistryFriendlyByteBuf buf) { this(buf.readBoolean()); }
        private void write(RegistryFriendlyByteBuf buf) { buf.writeBoolean(save); }
        @Override public Type<Action> type() { return TYPE; }
    }
}
