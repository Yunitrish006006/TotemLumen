package dev.totem.lumen.config;

import dev.totem.lumen.TotemLumen;
import dev.totem.lumen.gameplay.light.ServerGameplayLightingManager;
import dev.totem.lumen.gameplay.light.ServerHeldLightManager;
import dev.totem.lumen.gameplay.light.ServerLightingViewService;
import dev.totem.lumen.item.LightingWrenchActions;
import dev.totem.lumen.item.LightingWrenchItem;
import dev.totem.lumen.world.EffectiveLightingRules;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Prediction;

/** World lighting authoring commands and administrative configuration reload. */
public final class ServerLightingCommands {
    private ServerLightingCommands() {
    }

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                dispatcher.register(Commands.literal("totemlumen")
                        .then(Commands.literal("wrench")
                                // Only permission sets can be serialized in 26.4; the world-owner
                                // and spectator checks still have to run on the server at execution.
                                .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_ALL))
                                .executes(context -> {
                                    var player = context.getSource().getPlayerOrException();
                                    if (!LightingWrenchActions.canManage(player)) {
                                        context.getSource().sendFailure(Component.translatable(
                                                "message.totem-lumen.wrench.permission"));
                                        return 0;
                                    }
                                    player.getInventory().placeItemBackInInventory(
                                            LightingWrenchItem.create(), Prediction.SERVER_ONLY);
                                    return 1;
                                }))
                        .then(Commands.literal("config")
                                .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_ADMINS))
                                .then(Commands.literal("reload").executes(context -> {
                                    var source = context.getSource();
                                    try {
                                        ServerLightingConfig beforeConfig = ServerLightingConfigStore.current();
                                        var beforeRules = EffectiveLightingRules.current().rules().rules();
                                        boolean changed = ServerLightingConfigStore.reload();
                                        if (changed) {
                                            boolean rulesChanged = !beforeRules.equals(
                                                    EffectiveLightingRules.current().rules().rules());
                                            // 只改每 tick 的預算也會更新預覽，但光源規則真的改變時才需要重建光場並通知用戶端。
                                            if (rulesChanged) {
                                                ServerGameplayLightingManager.refreshWorldRules(source.getServer());
                                                TotemLumen.broadcastLightingRules(source.getServer());
                                            }
                                            if (rulesChanged || beforeConfig.heldLightEnabled()
                                                    != ServerLightingConfigStore.current().heldLightEnabled()) {
                                                ServerHeldLightManager.forceResync();
                                            }
                                            ServerLightingViewService.broadcast(source.getServer());
                                        }
                                        source.sendSuccess(() -> Component.translatable(
                                                changed ? "message.totem-lumen.config.reloaded"
                                                        : "message.totem-lumen.config.unchanged"), true);
                                        return 1;
                                    } catch (Exception failure) {
                                        TotemLumen.LOGGER.warn("Server lighting config reload rejected", failure);
                                        source.sendFailure(Component.translatable(
                                                "message.totem-lumen.config.invalid", failure.getMessage()));
                                        return 0;
                                    }
                                })))));
    }
}
