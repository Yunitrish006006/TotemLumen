package dev.totem.lumen.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import dev.totem.lumen.item.LightingWrenchItem;
import dev.totem.lumen.network.LightingWrenchPackets;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
abstract class LightingWrenchAttackMixin {
    @Shadow public LocalPlayer player;

    @Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
    private void totemLumen$wrenchAction(CallbackInfoReturnable<Boolean> result) {
        if (player == null || !LightingWrenchItem.isWrench(player.getMainHandItem())) return;
        if (ClientPlayNetworking.canSend(LightingWrenchPackets.Action.TYPE)) {
            // A hotbar key and the attack key can both be processed before the next game-mode tick.
            player.connection.send(new ServerboundSetCarriedItemPacket(player.getInventory().getSelectedSlot()));
            boolean save = InputConstants.isKeyDown(InputConstants.KEY_LSHIFT)
                    || InputConstants.isKeyDown(InputConstants.KEY_RSHIFT);
            ClientPlayNetworking.send(new LightingWrenchPackets.Action(save));
        }
        result.setReturnValue(true);
    }

    // Let vanilla release any previous mining action while the wrench occupies the main hand.
    @ModifyVariable(method = "continueAttack", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private boolean totemLumen$stopMiningWithWrench(boolean held) {
        return held && (player == null || !LightingWrenchItem.isWrench(player.getMainHandItem()));
    }
}
