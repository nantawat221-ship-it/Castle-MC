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
 * Shaped Hire Token:
 * I I I
 * E S E
 *   P
 * I=Iron Ingot, E=Emerald, S=Rune Seal (ExactChoice), P=Paper
 */
public final class HireTokenCraftRecipe implements CustomRecipe, Listener {

    public static final String ID = "hire_token_craft";

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final NamespacedKey recipeKey;

    public HireTokenCraftRecipe(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
        this.recipeKey = new NamespacedKey(plugin, "recipe_hire_token_craft");
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void register() {
        unregister();
        ItemStack result = siegeService.getItems().createHireToken(1);
        ItemStack seal = siegeService.getItems().createManaGem(1);
        if (result.getType().isAir() || seal.getType().isAir()) {
            plugin.getLogger().warning("Skipped recipe " + ID + ": hire token or rune seal missing.");
            return;
        }
        ShapedRecipe recipe = new ShapedRecipe(recipeKey, result);
        recipe.shape("III", "ESE", " P ");
        recipe.setIngredient('I', Material.IRON_INGOT);
        recipe.setIngredient('E', Material.EMERALD);
        recipe.setIngredient('S', new RecipeChoice.ExactChoice(seal));
        recipe.setIngredient('P', Material.PAPER);
        Bukkit.addRecipe(recipe);
        plugin.getLogger().info("Registered custom recipe: " + ID
                + " (3 iron + 2 emerald + 1× rune seal + paper → hire token)");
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
        if (ProgressionCraftGuard.denyIfGated(siegeService, ProgressionCraftGuard.crafter(inv), "hire_token", inv)) {
            return;
        }
        inv.setResult(siegeService.getItems().createHireToken(1));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (!(event.getInventory() instanceof CraftingInventory inv)) {
            return;
        }
        if (!isValidMatrix(inv.getMatrix())) {
            if (isOurRecipe(event.getRecipe())) {
                event.setCancelled(true);
                inv.setResult(null);
            }
            return;
        }
        if (event.getWhoClicked() instanceof org.bukkit.entity.Player player
                && ProgressionCraftGuard.denyIfGated(siegeService, player, "hire_token", inv)) {
            event.setCancelled(true);
            return;
        }
        event.setCurrentItem(siegeService.getItems().createHireToken(1));
    }

    private boolean isValidMatrix(ItemStack[] matrix) {
        if (matrix == null || matrix.length < 9) {
            return false;
        }
        // I I I / E S E /   P
        return match(matrix[0], Material.IRON_INGOT)
                && match(matrix[1], Material.IRON_INGOT)
                && match(matrix[2], Material.IRON_INGOT)
                && match(matrix[3], Material.EMERALD)
                && siegeService.getItems().isManaGem(matrix[4])
                && match(matrix[5], Material.EMERALD)
                && empty(matrix[6])
                && match(matrix[7], Material.PAPER)
                && empty(matrix[8]);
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
