package com.customore.recipe;

import com.customore.CustomOrePlugin;
import com.customore.ore.OreDefinition;
import com.customore.siege.ProtectionTier;
import com.customore.siege.SiegeService;
import org.bukkit.Bukkit;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Shaped recipes: 8 base around rune, or checkerboard base+secondary around rune.
 */
public final class ReinforceCraftRecipe implements CustomRecipe, Listener {

    public static final String ID = "reinforce_craft";

    /** Checkerboard secondary slots: edges (not corners). Center is mana. */
    private static final int[] SECONDARY_SLOTS = {1, 3, 5, 7};
    private static final int[] BASE_SLOTS_WITH_SECONDARY = {0, 2, 6, 8};

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final List<NamespacedKey> recipeKeys = new ArrayList<>();

    public ReinforceCraftRecipe(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void register() {
        unregister();
        for (ProtectionTier tier : siegeService.getConfig().protectionTiers().values()) {
            Optional<OreDefinition> resultOre = plugin.getOreManager().getDefinition(tier.blockId());
            if (resultOre.isEmpty()) {
                plugin.getLogger().warning("Skipped reinforce recipe T" + tier.tier()
                        + ": missing block " + tier.blockId());
                continue;
            }
            ItemStack result = resultOre.get().createOreBlockItem(1);
            ItemStack mana = siegeService.craftManaItem(tier.craftMana(), 1);
            ItemStack base = siegeService.craftBaseItem(tier.craftBase(), 1);
            if (result.getType().isAir() || mana.getType().isAir() || base.getType().isAir()) {
                plugin.getLogger().warning("Skipped reinforce recipe T" + tier.tier() + ": missing craft mats");
                continue;
            }
            NamespacedKey key = new NamespacedKey(plugin, "recipe_reinforce_t" + tier.tier());
            ShapedRecipe recipe = new ShapedRecipe(key, result);
            if (tier.hasCraftSecondary()) {
                ItemStack secondary = siegeService.craftBaseItem(tier.craftSecondary(), 1);
                if (secondary.getType().isAir()) {
                    plugin.getLogger().warning("Skipped reinforce recipe T" + tier.tier()
                            + ": missing craft-secondary " + tier.craftSecondary());
                    continue;
                }
                // I C I / C M C / I C I
                recipe.shape("ICI", "CMC", "ICI");
                recipe.setIngredient('I', new RecipeChoice.ExactChoice(base));
                recipe.setIngredient('C', new RecipeChoice.ExactChoice(secondary));
                recipe.setIngredient('M', siegeService.getItems().runeMaterialChoice());
            } else {
                recipe.shape("BBB", "BMB", "BBB");
                recipe.setIngredient('B', new RecipeChoice.ExactChoice(base));
                recipe.setIngredient('M', siegeService.getItems().runeMaterialChoice());
            }
            Bukkit.addRecipe(recipe);
            recipeKeys.add(key);
        }
        plugin.getLogger().info("Registered custom recipe: " + ID + " (" + recipeKeys.size() + " reinforce tiers)");
    }

    @Override
    public void unregister() {
        for (NamespacedKey key : recipeKeys) {
            Bukkit.removeRecipe(key);
        }
        recipeKeys.clear();
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPrepare(PrepareItemCraftEvent event) {
        CraftingInventory inv = event.getInventory();
        ItemStack result = matchResult(inv.getMatrix());
        if (result == null) {
            if (isOurRecipe(event.getRecipe())) {
                inv.setResult(null);
            }
            return;
        }
        inv.setResult(result);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (!(event.getInventory() instanceof CraftingInventory inv)) {
            return;
        }
        ItemStack result = matchResult(inv.getMatrix());
        if (result == null) {
            return;
        }
        event.setCurrentItem(result);
    }

    private ItemStack matchResult(ItemStack[] matrix) {
        if (matrix == null || matrix.length < 9) {
            return null;
        }
        ItemStack center = matrix[4];
        if (center == null || center.getType().isAir()) {
            return null;
        }
        String manaId = manaIdOf(center);
        if (manaId == null) {
            return null;
        }
        for (ProtectionTier tier : siegeService.getConfig().protectionTiers().values()) {
            if (!manaMatches(tier.craftMana(), manaId)) {
                continue;
            }
            if (tier.hasCraftSecondary()) {
                if (!matchesCheckerboard(matrix, tier)) {
                    continue;
                }
            } else if (!matchesAllBase(matrix, tier)) {
                continue;
            }
            return plugin.getOreManager().getDefinition(tier.blockId())
                    .map(o -> o.createOreBlockItem(1))
                    .orElse(null);
        }
        return null;
    }

    private boolean matchesAllBase(ItemStack[] matrix, ProtectionTier tier) {
        for (int i = 0; i < 9; i++) {
            if (i == 4) {
                continue;
            }
            ItemStack stack = matrix[i];
            if (stack == null || stack.getType().isAir() || !baseMatches(tier.craftBase(), stack)) {
                return false;
            }
        }
        return true;
    }

    private boolean matchesCheckerboard(ItemStack[] matrix, ProtectionTier tier) {
        for (int slot : BASE_SLOTS_WITH_SECONDARY) {
            ItemStack stack = matrix[slot];
            if (stack == null || stack.getType().isAir() || !baseMatches(tier.craftBase(), stack)) {
                return false;
            }
        }
        for (int slot : SECONDARY_SLOTS) {
            ItemStack stack = matrix[slot];
            if (stack == null || stack.getType().isAir() || !baseMatches(tier.craftSecondary(), stack)) {
                return false;
            }
        }
        return true;
    }

    private static String manaIdOf(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return null;
        }
        String kind = item.getItemMeta().getPersistentDataContainer().get(
                com.customore.siege.SiegeItems.Keys.SIEGE_ITEM_KIND,
                org.bukkit.persistence.PersistentDataType.STRING);
        String id = item.getItemMeta().getPersistentDataContainer().get(
                com.customore.siege.SiegeItems.Keys.SIEGE_ITEM_ID,
                org.bukkit.persistence.PersistentDataType.STRING);
        if ("crystal".equals(kind) && id != null) {
            return id.toLowerCase(Locale.ROOT);
        }
        return null;
    }

    private static boolean manaMatches(String craftMana, String manaId) {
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

    private boolean baseMatches(String craftBase, ItemStack stack) {
        if (craftBase == null || stack == null) {
            return false;
        }
        String key = craftBase.toLowerCase(Locale.ROOT);
        Optional<String> oreId = plugin.getOreManager().readOreId(stack);
        if (oreId.isPresent()) {
            String id = oreId.get().toLowerCase(Locale.ROOT);
            if (id.equals(key)) {
                return true;
            }
            // mythril_ingot / hell_shard / firestone_shard craft keys match ore drop items
            if (key.endsWith("_ingot")) {
                String stem = key.substring(0, key.length() - "_ingot".length());
                if (id.equals(stem) || id.equals(stem + "_ore")) {
                    return true;
                }
            }
            if (key.endsWith("_shard")) {
                String stem = key.substring(0, key.length() - "_shard".length());
                if (id.equals(stem) || id.equals(stem + "_ore")) {
                    return true;
                }
            }
            return false;
        }
        Material mat = Material.matchMaterial(craftBase);
        return mat != null && stack.getType() == mat;
    }

    private boolean isOurRecipe(Recipe recipe) {
        return recipe instanceof Keyed keyed && recipeKeys.contains(keyed.getKey());
    }
}
