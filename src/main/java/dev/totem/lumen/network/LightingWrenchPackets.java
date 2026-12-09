package dev.totem.lumen.network;

import dev.totem.lumen.TotemLumen;
import dev.totem.lumen.world.RgbAmbient;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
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
            this(buf.readUUID(), readDimensions(buf));
        }

        private static Map<Identifier, RgbAmbient> readDimensions(RegistryFriendlyByteBuf buf) {
            int count = buf.readVarInt();
            if (count < 0 || count > 8192) throw new IllegalArgumentException("Invalid wrench dimension count");
            var values = new HashMap<Identifier, RgbAmbient>();
            for (int i = 0; i < count; i++) {
                if (values.put(buf.readIdentifier(), readAmbient(buf)) != null)
                    throw new IllegalArgumentException("Duplicate wrench dimension");
            }
            return values;
        }

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeUUID(session);
            buf.writeVarInt(dimensions.size());
            dimensions.forEach((dimension, value) -> {
                buf.writeIdentifier(dimension);
                writeAmbient(buf, value);
            });
        }

        @Override public Type<OpenAmbient> type() { return TYPE; }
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
