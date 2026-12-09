package dev.totem.lumen.item;

import dev.totem.lumen.TotemLumen;
import dev.totem.lumen.world.LightingWorldRule;
import dev.totem.lumen.world.RgbAmbient;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;

import java.util.HashMap;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/** Vanilla components let a wrench travel through worlds, containers and vanilla network connections. */
public final class LightingWrenchItem {
    public static final Identifier MODEL = Identifier.fromNamespaceAndPath(TotemLumen.MOD_ID, "lighting_wrench");
    static final int MAX_RULES = 128;
    private static final String PACK = "totem_lumen_wrench";
    private static final String ID = "id";
    private static final String RULES = "rules";
    private static final String AMBIENT = "ambient";

    private LightingWrenchItem() {}

    public static ItemStack create() {
        var stack = new ItemStack(Items.STICK);
        stack.set(DataComponents.MAX_STACK_SIZE, 1);
        stack.set(DataComponents.ITEM_MODEL, MODEL);
        stack.set(DataComponents.ITEM_NAME, Component.translatable("item.totem-lumen.lighting_wrench"));
        stack.set(DataComponents.LORE, lore(null));
        return stack;
    }

    private static ItemLore lore(UUID pack) {
        var lines = new ArrayList<Component>();
        if (pack != null) {
            lines.add(Component.translatable("tooltip.totem-lumen.wrench.pack", pack.toString().substring(0, 8)));
        }
        lines.add(Component.translatable("tooltip.totem-lumen.wrench.edit"));
        lines.add(Component.translatable("tooltip.totem-lumen.wrench.ambient"));
        lines.add(Component.translatable("tooltip.totem-lumen.wrench.toggle"));
        lines.add(Component.translatable("tooltip.totem-lumen.wrench.save"));
        return new ItemLore(lines);
    }

    public static boolean isWrench(ItemStack stack) {
        return stack.is(Items.STICK) && MODEL.equals(stack.get(DataComponents.ITEM_MODEL))
                && stack.getCount() == 1 && stack.getMaxStackSize() == 1;
    }

    /** Reads an existing identity without assigning one to an uninitialized or copied creative template. */
    public static java.util.Optional<UUID> existingPackId(ItemStack stack) {
        if (!isWrench(stack)) return java.util.Optional.empty();
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag()
                .getCompoundOrEmpty(PACK).read(ID, UUIDUtil.CODEC);
    }

    /** Prepare the partial NBT match once; inventory checks do not copy or parse the wrench rule maps. */
    public static Predicate<ItemStack> packMatcher(UUID pack) {
        var identity = new CompoundTag();
        identity.store(ID, UUIDUtil.CODEC, pack);
        var pattern = new CompoundTag();
        pattern.put(PACK, identity);
        return stack -> isWrench(stack) && stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY)
                .matchedBy(pattern);
    }

    /** Generate the identity on first server interaction, never on the shared creative tab template. */
    static Draft draft(ItemStack stack) {
        var tag = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag()
                .getCompoundOrEmpty(PACK);
        if (tag.isEmpty()) {
            Draft fresh = new Draft(UUID.randomUUID(), Map.of(), Map.of());
            fresh.write(stack);
            return fresh;
        }
        UUID id = tag.read(ID, UUIDUtil.CODEC).orElseThrow(IllegalArgumentException::new);
        CompoundTag values = tag.getCompound(RULES).orElseThrow(IllegalArgumentException::new);
        if (values.size() > MAX_RULES) throw new IllegalArgumentException("Too many wrench rules");
        Map<Identifier, LightingWorldRule> rules = new HashMap<>();
        for (String key : values.keySet()) {
            int rgba = values.getInt(key).orElseThrow(IllegalArgumentException::new);
            var block = Identifier.tryParse(key);
            if (block == null || !key.equals(block.toString()) || rgba < 0 || rgba > 0xFFFF) {
                throw new IllegalArgumentException("Invalid wrench rule");
            }
            rules.put(block, unpack(rgba));
        }
        CompoundTag ambientValues = tag.contains(AMBIENT)
                ? tag.getCompound(AMBIENT).orElseThrow(IllegalArgumentException::new) : new CompoundTag();
        if (ambientValues.size() > MAX_RULES) throw new IllegalArgumentException("Too many wrench ambient rules");
        Map<Identifier, RgbAmbient> ambient = new HashMap<>();
        for (String key : ambientValues.keySet()) {
            var dimension = Identifier.tryParse(key);
            if (dimension == null || !key.equals(dimension.toString())) throw new IllegalArgumentException("Invalid dimension ID");
            int value = ambientValues.getInt(key).orElseThrow(IllegalArgumentException::new);
            ambient.put(dimension, new RgbAmbient(value >>> 8, value & 255));
        }
        return new Draft(id, rules, ambient);
    }

    static int pack(LightingWorldRule rule, int stateEmission) {
        return rule.emissionR() << 12 | rule.emissionG() << 8 | rule.emissionB() << 4
                | rule.gameplayStrengthOr(stateEmission);
    }

    static LightingWorldRule unpack(int rgba) {
        return new LightingWorldRule(rgba >>> 12 & 15, rgba >>> 8 & 15, rgba >>> 4 & 15, rgba & 15);
    }

    record Draft(UUID id, Map<Identifier, LightingWorldRule> rules, Map<Identifier, RgbAmbient> ambient) {
        Draft {
            rules = Map.copyOf(rules);
            ambient = Map.copyOf(ambient);
        }

        Draft with(Identifier block, int rgba) {
            var next = new HashMap<>(rules);
            next.put(block, unpack(rgba));
            return new Draft(id, next, ambient);
        }

        Draft withAmbient(Identifier dimension, RgbAmbient value) {
            var next = new HashMap<>(ambient);
            next.put(dimension, value);
            return new Draft(id, rules, next);
        }

        void write(ItemStack stack) {
            var pack = new CompoundTag();
            pack.store(ID, UUIDUtil.CODEC, id);
            var values = new CompoundTag();
            rules.forEach((block, rule) -> values.putInt(block.toString(), pack(rule, 0)));
            pack.put(RULES, values);
            var ambientValues = new CompoundTag();
            ambient.forEach((dimension, value) -> ambientValues.putInt(dimension.toString(),
                    (value.color() << 8) | value.percent()));
            pack.put(AMBIENT, ambientValues);
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.put(PACK, pack));
            stack.set(DataComponents.LORE, lore(id));
        }
    }
}
