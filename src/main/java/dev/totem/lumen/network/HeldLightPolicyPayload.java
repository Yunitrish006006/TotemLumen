package dev.totem.lumen.network;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Allows clients to light tracked equipment while respecting the server setting. */
// 將伺服器的啟用政策獨立傳送，讓用戶端能分辨「目前手上沒有光源」與「伺服器關閉手持光」。
public record HeldLightPolicyPayload(boolean enabled) implements CustomPacketPayload {
    public static final Type<HeldLightPolicyPayload> TYPE = new Type<>(
            Identifier.fromNamespaceAndPath("totem-lumen", "held_light_policy"));
    public static final StreamCodec<RegistryFriendlyByteBuf, HeldLightPolicyPayload> CODEC =
            CustomPacketPayload.codec((value, buf) -> buf.writeBoolean(value.enabled()),
                    buf -> new HeldLightPolicyPayload(buf.readBoolean()));

    @Override
    public Type<HeldLightPolicyPayload> type() {
        return TYPE;
    }
}
