package com.customore.recipe;

import com.customore.CustomOrePlugin;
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

/**
 * Shaped ritual — ascend an Elder Rune from 1× Rune Glyph (not vanilla amethyst):
 *  E
 * NGN
 *  D
 * E=Echo Shard, N=Netherite Scrap, G=Rune Glyph, D=Diamond
 */
public final class ManaRuneCraftRecipe implements CustomRecipe, Listener {

    public static final String ID = "mana_rune_craft";

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final NamespacedKey recipeKey;

    public ManaRuneCraftRecipe(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
        this.recipeKey = new NamespacedKey(plugin, "recipe_mana_rune_craft");
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void register() {
        unregister();
        ItemStack result = siegeService.getItems().createManaRune(1);
        if (result.getType().isAir()) {
            plugin.getLogger().warning("Skipped recipe " + ID + ": runic items missing.");
            return;
        }
        ShapedRecipe recipe = new ShapedRecipe(recipeKey, result);
        recipe.shape(" E ", "NGN", " D ");
        recipe.setIngredient('E', Material.ECHO_SHARD);
        recipe.setIngredient('N', Material.NETHERITE_SCRAP);
        recipe.setIngredient('G', new RecipeChoice.ExactChoice(siegeService.getItems().createManaStone(1)));
        recipe.setIngredient('D', Material.DIAMOND);
        Bukkit.addRecipe(recipe);
        plugin.getLogger().info("Registered custom recipe: " + ID
                + " (1 echo + 2 scrap + 1 rune glyph + 1 diamond → elder rune)");
    }

    @Override
    public void unregister() {
        Bukkit.removeRecipe(recipeKey);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPrepare(PrepareItemCraftEvent event) {
        CraftingInventory inv = event.getInventory();
        if (!isValidMatrix(inv.getMatrix())) {
            if (isOurRecipe(event.getRecipe())) {
                inv.setResult(null);
            }
            return;
        }
        inv.setResult(siegeService.getItems().createManaRune(1));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (!(event.getInventory() instanceof CraftingInventory)) {
            return;
        }
        if (!isValidMatrix(event.getInventory().getMatrix())) {
            return;
        }
        event.setCurrentItem(siegeService.getItems().createManaRune(1));
    }

    private boolean isValidMatrix(ItemStack[] matrix) {
        if (matrix == null || matrix.length < 9) {
            return false;
        }
        return empty(matrix[0]) && match(matrix[1], Material.ECHO_SHARD) && empty(matrix[2])
                && match(matrix[3], Material.NETHERITE_SCRAP)
                && siegeService.getItems().isManaStone(matrix[4])
                && match(matrix[5], Material.NETHERITE_SCRAP)
                && empty(matrix[6]) && match(matrix[7], Material.DIAMOND) && empty(matrix[8]);
    }

    private static boolean empty(ItemStack stack) {
        return stack == null || stack.getType().isAir();
    }

    private static boolean match(ItemStack stack, Material material) {
        return stack != null && !stack.getType().isAir() && stack.getType() == material;
    }

    private boolean isOurRecipe(Recipe recipe) {
        return recipe instanceof Keyed keyed && recipeKey.equals(keyed.getKey());
    }
}
