package dev.totem.lumen.item;

import dev.totem.lumen.TotemLumen;
import dev.totem.lumen.gameplay.light.GameplayLightSource;
import dev.totem.lumen.gameplay.light.PackedRgbLight;
import dev.totem.lumen.network.LightingWrenchPackets;
import dev.totem.lumen.world.EffectiveLightingRules;
import dev.totem.lumen.world.LightingWorldRule;
import dev.totem.lumen.world.WrenchLightingPacks;
import dev.totem.lumen.world.RgbAmbient;
import dev.totem.lumen.world.LightingWorldRulesReloadListener;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Binds editor replies to the wrench and the block the server actually inspected. */
public final class LightingWrenchActions {
    private record Session(UUID nonce, LightingWrenchItem.Draft draft, ResourceKey<Level> level,
                           BlockPos pos, Identifier block) {}
    private static final Map<UUID, Session> EDITORS = new HashMap<>();

    private LightingWrenchActions() {}

    public static boolean canManage(ServerPlayer player) {
        return player != null && !player.isSpectator()
                && (player.level().getServer().isSingleplayerOwner(player.nameAndId())
                || player.permissions().hasPermission(Permissions.COMMANDS_ADMIN));
    }

    public static void register() {
        CreativeModeTabEvents.modifyOutputEvent(ResourceKey.create(Registries.CREATIVE_MODE_TAB,
                Identifier.withDefaultNamespace("tools_and_utilities"))).register(output ->
                output.accept(LightingWrenchItem.create()));
        PayloadTypeRegistry.clientboundPlay().register(LightingWrenchPackets.Open.TYPE, LightingWrenchPackets.Open.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(LightingWrenchPackets.Reset.TYPE, LightingWrenchPackets.Reset.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(LightingWrenchPackets.ResetValue.TYPE, LightingWrenchPackets.ResetValue.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(LightingWrenchPackets.Reset.TYPE,
                (request, context) -> reset(context.player(), request));
        PayloadTypeRegistry.serverboundPlay().register(LightingWrenchPackets.Edit.TYPE, LightingWrenchPackets.Edit.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(LightingWrenchPackets.Action.TYPE, LightingWrenchPackets.Action.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(LightingWrenchPackets.OpenAmbient.TYPE, LightingWrenchPackets.OpenAmbient.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(LightingWrenchPackets.EditAmbient.TYPE, LightingWrenchPackets.EditAmbient.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(LightingWrenchPackets.ResetAmbient.TYPE, LightingWrenchPackets.ResetAmbient.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(LightingWrenchPackets.ResetAmbientValue.TYPE, LightingWrenchPackets.ResetAmbientValue.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(LightingWrenchPackets.ResetAmbient.TYPE,
                (request, context) -> resetAmbient(context.player(), request));
        ServerPlayNetworking.registerGlobalReceiver(LightingWrenchPackets.EditAmbient.TYPE,
                (edit, context) -> editAmbient(context.player(), edit));
        ServerPlayNetworking.registerGlobalReceiver(LightingWrenchPackets.Edit.TYPE,
                (edit, context) -> edit(context.player(), edit));
        ServerPlayNetworking.registerGlobalReceiver(LightingWrenchPackets.Action.TYPE,
                (action, context) -> act(context.player(), action.save()));

        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (hand != InteractionHand.MAIN_HAND || !LightingWrenchItem.isWrench(player.getMainHandItem())) {
                return InteractionResult.PASS;
            }
            if (player instanceof ServerPlayer serverPlayer) {
                if (!ServerPlayNetworking.canSend(serverPlayer, LightingWrenchPackets.Open.TYPE)) {
                    return InteractionResult.PASS;
                }
                open(serverPlayer, hit.getBlockPos());
            }
            return InteractionResult.SUCCESS;
        });
        UseItemCallback.EVENT.register((player, level, hand) -> {
            if (hand != InteractionHand.MAIN_HAND || !LightingWrenchItem.isWrench(player.getMainHandItem()))
                return InteractionResult.PASS;
            if (player instanceof ServerPlayer serverPlayer) {
                if (!ServerPlayNetworking.canSend(serverPlayer, LightingWrenchPackets.OpenAmbient.TYPE))
                    return InteractionResult.PASS;
                openAmbient(serverPlayer);
            }
            return InteractionResult.SUCCESS;
        });
        ServerPlayConnectionEvents.DISCONNECT.register((listener, server) -> {
            UUID player = listener.getPlayer().getUUID();
            EDITORS.remove(player);
            WrenchLightingPacks.disconnect(server, player);
        });
        ServerTickEvents.END_SERVER_TICK.register(WrenchLightingPacks::discardLostPreviews);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> EDITORS.clear());
    }

    private static void message(ServerPlayer player, String key) {
        player.sendOverlayMessage(Component.translatable("message.totem-lumen.wrench." + key));
    }

    private static LightingWrenchItem.Draft heldDraft(ServerPlayer player) {
        if (!canManage(player)) {
            message(player, "permission");
            return null;
        }
        ItemStack stack = player.getMainHandItem();
        if (!LightingWrenchItem.isWrench(stack)) {
            message(player, "stale");
            return null;
        }
        try {
            return LightingWrenchItem.draft(stack);
        } catch (IllegalArgumentException malformed) {
            message(player, "stale");
            return null;
        }
    }

    private static boolean locked(ServerPlayer player, Identifier block) {
        if (EffectiveLightingRules.current().origins().get(block) != EffectiveLightingRules.Origin.SERVER_CONFIG) {
            return false;
        }
        message(player, "locked");
        return true;
    }

    private static void open(ServerPlayer player, BlockPos pos) {
        var draft = heldDraft(player);
        if (draft == null || !player.isWithinBlockInteractionRange(pos, 0)) return;
        BlockState state = player.level().getBlockState(pos);
        Identifier block = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (locked(player, block)) return;
        BlockState lit = emittingState(state);
        if (lit.getLightEmission() == 0) {
            message(player, "target");
            return;
        }
        LightingWorldRule rule = draft.rules().getOrDefault(block, EffectiveLightingRules.ruleFor(block));
        var session = new Session(UUID.randomUUID(), draft, player.level().dimension(), pos.immutable(), block);
        EDITORS.put(player.getUUID(), session);
        ServerPlayNetworking.send(player, new LightingWrenchPackets.Open(session.nonce(), block,
                editorRgba(lit, rule)));
    }

    private static BlockState emittingState(BlockState state) {
        // For an unlit lamp, edit its emitting state, so toggling redstone afterwards uses the same rule.
        return state.getLightEmission() > 0 ? state : state.getBlock().getStateDefinition()
                .getPossibleStates().stream().max(java.util.Comparator.comparingInt(BlockState::getLightEmission))
                .orElse(state);
    }

    private static int editorRgba(BlockState lit, LightingWorldRule rule) {
        if (rule == null) {
            int light = GameplayLightSource.packedFor(lit, null);
            rule = new LightingWorldRule(PackedRgbLight.hueRed(light), PackedRgbLight.hueGreen(light),
                    PackedRgbLight.hueBlue(light), PackedRgbLight.alpha(light));
        }
        return LightingWrenchItem.pack(rule, lit.getLightEmission());
    }

    private static void openAmbient(ServerPlayer player) {
        var draft = heldDraft(player);
        if (draft == null) return;
        var dimensions = new HashMap<Identifier, RgbAmbient>();
        for (var key : player.level().getServer().levelKeys()) {
            var id = key.identifier();
            dimensions.put(id, draft.ambient().getOrDefault(id, LightingWorldRulesReloadListener.ambient(id)));
        }
        var session = new Session(UUID.randomUUID(), draft, player.level().dimension(), null, null);
        EDITORS.put(player.getUUID(), session);
        ServerPlayNetworking.send(player, new LightingWrenchPackets.OpenAmbient(session.nonce(), dimensions));
    }

    private static LightingWrenchItem.Draft validatedAmbientDraft(ServerPlayer player, Session session, UUID nonce,
                                                                 Identifier dimension) {
        if (session == null || !session.nonce().equals(nonce) || session.block() != null) {
            message(player, "stale");
            return null;
        }
        var draft = heldDraft(player);
        if (draft == null) return null;
        if (!draft.equals(session.draft()) || !player.level().dimension().equals(session.level())
                || !player.level().getServer().levelKeys().contains(ResourceKey.create(Registries.DIMENSION, dimension))) {
            message(player, "stale");
            return null;
        }
        return draft;
    }

    private static void resetAmbient(ServerPlayer player, LightingWrenchPackets.ResetAmbient request) {
        var session = EDITORS.get(player.getUUID());
        if (validatedAmbientDraft(player, session, request.session(), request.dimension()) == null
                || !ServerPlayNetworking.canSend(player, LightingWrenchPackets.ResetAmbientValue.TYPE)) return;
        var baseline = LightingWorldRulesReloadListener.packAmbient(request.dimension());
        ServerPlayNetworking.send(player, new LightingWrenchPackets.ResetAmbientValue(
                session.nonce(), request.requestId(), request.dimension(), baseline));
    }

    private static void editAmbient(ServerPlayer player, LightingWrenchPackets.EditAmbient edit) {
        var session = EDITORS.remove(player.getUUID());
        var draft = validatedAmbientDraft(player, session, edit.session(), edit.dimension());
        if (draft == null) return;
        if (!draft.ambient().containsKey(edit.dimension()) && draft.ambient().size() >= LightingWrenchItem.MAX_RULES) {
            message(player, "full");
            return;
        }
        preview(player, draft.withAmbient(edit.dimension(), edit.ambient()));
    }

    private static LightingWrenchItem.Draft validatedBlockDraft(ServerPlayer player, Session session, UUID nonce) {
        if (session == null || session.block() == null || !session.nonce().equals(nonce)) {
            message(player, "stale");
            return null;
        }
        var draft = heldDraft(player);
        if (draft == null) return null;
        if (!draft.equals(session.draft()) || !player.level().dimension().equals(session.level())
                || !player.isWithinBlockInteractionRange(session.pos(), 0)
                || !BuiltInRegistries.BLOCK.getKey(player.level().getBlockState(session.pos()).getBlock())
                        .equals(session.block())) {
            message(player, "stale");
            return null;
        }
        return locked(player, session.block()) ? null : draft;
    }

    private static void reset(ServerPlayer player, LightingWrenchPackets.Reset request) {
        var session = EDITORS.get(player.getUUID());
        if (validatedBlockDraft(player, session, request.session()) == null
                || !ServerPlayNetworking.canSend(player, LightingWrenchPackets.ResetValue.TYPE)) return;
        BlockState lit = emittingState(player.level().getBlockState(session.pos()));
        int rgba = editorRgba(lit, EffectiveLightingRules.packRuleFor(session.block()));
        ServerPlayNetworking.send(player, new LightingWrenchPackets.ResetValue(session.nonce(), request.requestId(), rgba));
    }

    private static void edit(ServerPlayer player, LightingWrenchPackets.Edit edit) {
        var session = EDITORS.remove(player.getUUID());
        var draft = validatedBlockDraft(player, session, edit.session());
        if (draft == null) return;
        if (!draft.rules().containsKey(session.block()) && draft.rules().size() >= LightingWrenchItem.MAX_RULES) {
            message(player, "full");
            return;
        }
        preview(player, draft.with(session.block(), edit.rgba()));
    }

    private static void preview(ServerPlayer player, LightingWrenchItem.Draft next) {
        try {
            WrenchLightingPacks.preview(player.level().getServer(), player.getUUID(), next.id(), next.rules(), next.ambient());
            next.write(player.getMainHandItem());
            message(player, "enabled");
        } catch (RuntimeException rejected) {
            TotemLumen.LOGGER.warn("Lighting wrench preview rejected", rejected);
            message(player, "stale");
        }
    }

    private static void act(ServerPlayer player, boolean save) {
        var draft = heldDraft(player);
        if (draft == null) return;
        if (draft.rules().isEmpty() && draft.ambient().isEmpty()) {
            message(player, "empty");
            return;
        }
        var server = player.level().getServer();
        try {
            if (save) {
                UUID playerId = player.getUUID();
                WrenchLightingPacks.save(server, draft.id(), draft.rules(), draft.ambient()).whenCompleteAsync((ignored, failure) -> {
                    if (failure != null) TotemLumen.LOGGER.warn("Could not save lighting wrench pack", failure);
                    ServerPlayer recipient = server.getPlayerList().getPlayer(playerId);
                    if (recipient != null) message(recipient, failure == null ? "saved" : "save_failed");
                }, server);
            } else {
                boolean enabled = WrenchLightingPacks.toggle(server, player.getUUID(), draft.id(), draft.rules(), draft.ambient());
                message(player, enabled ? "enabled" : "disabled");
            }
        } catch (RuntimeException rejected) {
            TotemLumen.LOGGER.warn("Lighting wrench action rejected", rejected);
            message(player, save ? "save_failed" : "stale");
        }
    }
}
