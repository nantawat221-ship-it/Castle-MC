package com.customore.recipe;

import com.customore.ore.OreDefinition;
import com.customore.siege.ProtectionTier;
import com.customore.siege.SiegeItems;
import com.customore.siege.SiegeService;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.Locale;
import java.util.Optional;

/**
 * Binding Mark Station recipes: mark slot + BBB/BSB/BBB
 * (8× base ring, 1× heart at center).
 */
public final class ReinforceBindMatcher {

    private ReinforceBindMatcher() {
    }

    /**
     * @param grid3x3 craft cells 0..8 row-major; index 4 is heart
     */
    public static ItemStack match(SiegeService siege, ProtectionTier tier,
                                  ItemStack mark, ItemStack[] grid3x3) {
        if (siege == null || tier == null || grid3x3 == null || grid3x3.length < 9) {
            return null;
        }
        if (!manaMatches(tier.craftMana(), manaIdOf(mark))) {
            return null;
        }
        String heartKey = tier.craftSecondary();
        if (heartKey == null || heartKey.isBlank()) {
            return null;
        }
        for (int i = 0; i < 9; i++) {
            String want = (i == 4) ? heartKey : tier.craftBase();
            if (!baseMatches(siege, want, grid3x3[i])) {
                return null;
            }
        }
        Optional<OreDefinition> ore = siege.getPlugin().getOreManager().getDefinition(tier.blockId());
        return ore.map(o -> o.createOreBlockItem(1)).orElse(null);
    }

    /** Auto-match any enabled reinforce tier from mark + 3×3 (highest tier wins ties). */
    public static ItemStack matchAny(SiegeService siege, ItemStack mark, ItemStack[] grid3x3) {
        ProtectionTier tier = matchAnyTier(siege, mark, grid3x3);
        if (tier == null) {
            return null;
        }
        return match(siege, tier, mark, grid3x3);
    }

    public static ProtectionTier matchAnyTier(SiegeService siege, ItemStack mark, ItemStack[] grid3x3) {
        if (siege == null) {
            return null;
        }
        ProtectionTier best = null;
        for (ProtectionTier tier : siege.getConfig().protectionTiers().values()) {
            if (match(siege, tier, mark, grid3x3) != null
                    && (best == null || tier.tier() > best.tier())) {
                best = tier;
            }
        }
        return best;
    }

    /**
     * Consume mark craft-use + 1 from every filled grid cell (8 base + 1 heart).
     */
    public static void consumeInputs(SiegeService siege, ProtectionTier tier,
                                     ItemStack markSlot, ItemStack[] grid3x3) {
        if (siege != null) {
            siege.getItems().consumeCraftUse(markSlot);
        } else {
            consumeOne(markSlot);
        }
        if (grid3x3 == null) {
            return;
        }
        for (ItemStack cell : grid3x3) {
            consumeOne(cell);
        }
    }

    private static void consumeOne(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) {
            return;
        }
        int amt = stack.getAmount() - 1;
        stack.setAmount(Math.max(0, amt));
    }

    private static String manaIdOf(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return null;
        }
        String kind = item.getItemMeta().getPersistentDataContainer().get(
                SiegeItems.Keys.SIEGE_ITEM_KIND, PersistentDataType.STRING);
        String id = item.getItemMeta().getPersistentDataContainer().get(
                SiegeItems.Keys.SIEGE_ITEM_ID, PersistentDataType.STRING);
        if ("crystal".equals(kind) && id != null) {
            return id.toLowerCase(Locale.ROOT);
        }
        return null;
    }

    private static boolean manaMatches(String craftMana, String manaId) {
        if (manaId == null) {
            return false;
        }
        String want = craftMana == null ? "" : craftMana.toLowerCase(Locale.ROOT);
        if (want.equals(manaId)) {
            return true;
        }
        return switch (want) {
            case "rune_seal", "mana_gem", "gem", "mana_orb", "orb", "seal" ->
                    manaId.equals("rune_seal") || manaId.equals("mana_gem") || manaId.equals("mana_orb");
            case "rune_glyph", "mana_stone", "stone", "manastone", "glyph" ->
                    manaId.equals("rune_glyph") || manaId.equals("mana_stone");
            case "elder_rune", "mana_rune", "rune", "manarune", "elder" ->
                    manaId.equals("elder_rune") || manaId.equals("mana_rune");
            default -> manaId.equals("rune_shard") || manaId.equals("mana_crystal");
        };
    }

    private static boolean baseMatches(SiegeService siege, String craftBase, ItemStack stack) {
        if (craftBase == null || stack == null || stack.getType().isAir() || stack.getAmount() < 1) {
            return false;
        }
        String key = craftBase.toLowerCase(Locale.ROOT);
        Optional<String> oreId = siege.getPlugin().getOreManager().readOreId(stack);
        if (oreId.isPresent()) {
            String id = oreId.get().toLowerCase(Locale.ROOT);
            if (id.equals(key)) {
                return true;
            }
            if (key.endsWith("_ingot")) {
                String stem = key.substring(0, key.length() - "_ingot".length());
                if (id.equals(stem) || id.equals(stem + "_ore")) {
                    return true;
                }
            }
            if (key.endsWith("_shard")) {
                String stem = key.substring(0, key.length() - "_shard".length());
                return id.equals(stem) || id.equals(stem + "_ore");
            }
            return false;
        }
        Material mat = Material.matchMaterial(craftBase);
        return mat != null && stack.getType() == mat;
    }
}
