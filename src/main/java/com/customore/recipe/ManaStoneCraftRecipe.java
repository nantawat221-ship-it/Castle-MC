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
 * Shaped ritual — carve a Rune Glyph from 1× Rune Seal (not vanilla amethyst):
 *  D
 * OSO
 *  E
 * D=Diamond, O=Obsidian, S=Rune Seal, E=Echo Shard
 */
public final class ManaStoneCraftRecipe implements CustomRecipe, Listener {

    public static final String ID = "mana_stone_craft";

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final NamespacedKey recipeKey;

    public ManaStoneCraftRecipe(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
        this.recipeKey = new NamespacedKey(plugin, "recipe_mana_stone_craft");
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void register() {
        unregister();
        ItemStack result = siegeService.getItems().createManaStone(1);
        if (result.getType().isAir()) {
            plugin.getLogger().warning("Skipped recipe " + ID + ": runic items missing.");
            return;
        }
        ShapedRecipe recipe = new ShapedRecipe(recipeKey, result);
        recipe.shape(" D ", "OSO", " E ");
        recipe.setIngredient('D', Material.DIAMOND);
        recipe.setIngredient('O', Material.OBSIDIAN);
        recipe.setIngredient('S', new RecipeChoice.ExactChoice(siegeService.getItems().createManaGem(1)));
        recipe.setIngredient('E', Material.ECHO_SHARD);
        Bukkit.addRecipe(recipe);
        plugin.getLogger().info("Registered custom recipe: " + ID
                + " (1 diamond + 2 obs + 1 rune seal + 1 echo → rune glyph)");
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
        inv.setResult(siegeService.getItems().createManaStone(1));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (!(event.getInventory() instanceof CraftingInventory)) {
            return;
        }
        if (!isValidMatrix(event.getInventory().getMatrix())) {
            return;
        }
        event.setCurrentItem(siegeService.getItems().createManaStone(1));
    }

    private boolean isValidMatrix(ItemStack[] matrix) {
        if (matrix == null || matrix.length < 9) {
            return false;
        }
        return empty(matrix[0]) && match(matrix[1], Material.DIAMOND) && empty(matrix[2])
                && match(matrix[3], Material.OBSIDIAN)
                && siegeService.getItems().isManaGem(matrix[4])
                && match(matrix[5], Material.OBSIDIAN)
                && empty(matrix[6]) && match(matrix[7], Material.ECHO_SHARD) && empty(matrix[8]);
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
