package dev.totem.lumen.network;

import dev.totem.lumen.world.RgbAmbient;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.Map;

/** Complete server-selected ambient rules, including any active wrench preview. */
public record RgbAmbientPayload(Map<Identifier, RgbAmbient> rules) implements CustomPacketPayload {
    public static final Type<RgbAmbientPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath("totem-lumen", "rgb_ambient"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RgbAmbientPayload> CODEC =
            CustomPacketPayload.codec(RgbAmbientPayload::write, RgbAmbientPayload::read);

    public RgbAmbientPayload {
        rules = Map.copyOf(rules);
    }

    private static RgbAmbientPayload read(RegistryFriendlyByteBuf buffer) {
        int count = buffer.readVarInt();
        // Each entry requires at least two identifier bytes, two color bytes and one strength byte.
        if (count < 0 || count > buffer.readableBytes() / 5)
            throw new IllegalArgumentException("Invalid ambient rule count");
        var rules = new HashMap<Identifier, RgbAmbient>();
        for (int i = 0; i < count; i++) {
            var id = buffer.readIdentifier();
            var ambient = new RgbAmbient(buffer.readUnsignedShort(), buffer.readUnsignedByte());
            if (rules.put(id, ambient) != null) throw new IllegalArgumentException("Duplicate ambient rule " + id);
        }
        return new RgbAmbientPayload(rules);
    }

    private void write(RegistryFriendlyByteBuf buffer) {
        buffer.writeVarInt(rules.size());
        rules.forEach((id, ambient) -> {
            buffer.writeIdentifier(id);
            buffer.writeShort(ambient.color());
            buffer.writeByte(ambient.percent());
        });
    }

    @Override
    public Type<RgbAmbientPayload> type() {
        return TYPE;
    }
}
