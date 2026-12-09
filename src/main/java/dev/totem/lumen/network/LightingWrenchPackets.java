package dev.totem.lumen.network;

import dev.totem.lumen.TotemLumen;
import dev.totem.lumen.world.RgbAmbient;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.Map;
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

    public record Reset(UUID session, int requestId) implements CustomPacketPayload {
        public static final Type<Reset> TYPE = LightingWrenchPackets.type("wrench_reset");
        public static final StreamCodec<RegistryFriendlyByteBuf, Reset> CODEC =
                CustomPacketPayload.codec(Reset::write, buf -> new Reset(buf.readUUID(), buf.readVarInt()));

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeUUID(session);
            buf.writeVarInt(requestId);
        }

        @Override public Type<Reset> type() { return TYPE; }
    }

    public record ResetValue(UUID session, int requestId, int rgba) implements CustomPacketPayload {
        public static final Type<ResetValue> TYPE = LightingWrenchPackets.type("wrench_reset_value");
        public static final StreamCodec<RegistryFriendlyByteBuf, ResetValue> CODEC =
                CustomPacketPayload.codec(ResetValue::write,
                        buf -> new ResetValue(buf.readUUID(), buf.readVarInt(), buf.readUnsignedShort()));

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeUUID(session);
            buf.writeVarInt(requestId);
            buf.writeShort(rgba);
        }

        @Override public Type<ResetValue> type() { return TYPE; }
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

    private static RgbAmbient readAmbient(RegistryFriendlyByteBuf buf) {
        return new RgbAmbient(buf.readUnsignedShort(), buf.readUnsignedByte());
    }

    private static void writeAmbient(RegistryFriendlyByteBuf buf, RgbAmbient value) {
        buf.writeShort(value.color());
        buf.writeByte(value.percent());
    }

    public record OpenAmbient(UUID session, Map<Identifier, RgbAmbient> dimensions) implements CustomPacketPayload {
        public static final Type<OpenAmbient> TYPE = LightingWrenchPackets.type("wrench_open_ambient");
        public static final StreamCodec<RegistryFriendlyByteBuf, OpenAmbient> CODEC =
                CustomPacketPayload.codec(OpenAmbient::write, OpenAmbient::new);

        public OpenAmbient { dimensions = Map.copyOf(dimensions); }

        private OpenAmbient(RegistryFriendlyByteBuf buf) {
            this(buf.readUUID(), RgbAmbientPayload.CODEC.decode(buf).rules());
        }

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeUUID(session);
            RgbAmbientPayload.CODEC.encode(buf, new RgbAmbientPayload(dimensions));
        }

        @Override public Type<OpenAmbient> type() { return TYPE; }
    }

    public record ResetAmbient(UUID session, int requestId, Identifier dimension) implements CustomPacketPayload {
        public static final Type<ResetAmbient> TYPE = LightingWrenchPackets.type("wrench_reset_ambient");
        public static final StreamCodec<RegistryFriendlyByteBuf, ResetAmbient> CODEC =
                CustomPacketPayload.codec(ResetAmbient::write, ResetAmbient::new);

        private ResetAmbient(RegistryFriendlyByteBuf buf) {
            this(buf.readUUID(), buf.readVarInt(), buf.readIdentifier());
        }

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeUUID(session);
            buf.writeVarInt(requestId);
            buf.writeIdentifier(dimension);
        }

        @Override public Type<ResetAmbient> type() { return TYPE; }
    }

    public record ResetAmbientValue(UUID session, int requestId, Identifier dimension, RgbAmbient ambient)
            implements CustomPacketPayload {
        public static final Type<ResetAmbientValue> TYPE = LightingWrenchPackets.type("wrench_reset_ambient_value");
        public static final StreamCodec<RegistryFriendlyByteBuf, ResetAmbientValue> CODEC =
                CustomPacketPayload.codec(ResetAmbientValue::write, ResetAmbientValue::new);

        private ResetAmbientValue(RegistryFriendlyByteBuf buf) {
            this(buf.readUUID(), buf.readVarInt(), buf.readIdentifier(), readAmbient(buf));
        }

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeUUID(session);
            buf.writeVarInt(requestId);
            buf.writeIdentifier(dimension);
            writeAmbient(buf, ambient);
        }

        @Override public Type<ResetAmbientValue> type() { return TYPE; }
    }

    public record EditAmbient(UUID session, Identifier dimension, RgbAmbient ambient) implements CustomPacketPayload {
        public static final Type<EditAmbient> TYPE = LightingWrenchPackets.type("wrench_edit_ambient");
        public static final StreamCodec<RegistryFriendlyByteBuf, EditAmbient> CODEC =
                CustomPacketPayload.codec(EditAmbient::write, EditAmbient::new);

        private EditAmbient(RegistryFriendlyByteBuf buf) {
            this(buf.readUUID(), buf.readIdentifier(), readAmbient(buf));
        }

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeUUID(session);
            buf.writeIdentifier(dimension);
            writeAmbient(buf, ambient);
        }

        @Override public Type<EditAmbient> type() { return TYPE; }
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
