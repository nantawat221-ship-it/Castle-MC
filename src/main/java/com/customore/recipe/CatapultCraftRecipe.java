package com.customore.recipe;

import com.customore.CustomOrePlugin;
import com.customore.siege.SiegeService;
import com.customore.siege.SiegeToolType;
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
import org.bukkit.inventory.ShapelessRecipe;

/**
 * Shapeless: 4 Cobble + 3 Iron + 1 Stick + Rune Seal → Siege Catapult.
 */
public final class CatapultCraftRecipe implements CustomRecipe, Listener {

    public static final String ID = "catapult_craft";

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final NamespacedKey recipeKey;

    public CatapultCraftRecipe(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
        this.recipeKey = new NamespacedKey(plugin, "recipe_catapult_craft");
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void register() {
        unregister();
        ItemStack result = siegeService.getItems().createToolItem(SiegeToolType.CATAPULT);
        ItemStack gem = siegeService.getItems().createManaGem(1);
        if (result.getType().isAir() || gem.getType().isAir()) {
            plugin.getLogger().warning("Skipped recipe " + ID + ": missing ingredients or result.");
            return;
        }
        // Shapeless: 4 Cobble + 3 Iron + 2 Stick + Rune Seal → Siege Catapult
        ShapelessRecipe recipe = new ShapelessRecipe(recipeKey, result);
        recipe.addIngredient(Material.COBBLESTONE);
        recipe.addIngredient(Material.COBBLESTONE);
        recipe.addIngredient(Material.COBBLESTONE);
        recipe.addIngredient(Material.COBBLESTONE);
        recipe.addIngredient(Material.IRON_INGOT);
        recipe.addIngredient(Material.IRON_INGOT);
        recipe.addIngredient(Material.IRON_INGOT);
        recipe.addIngredient(Material.STICK);
        recipe.addIngredient(siegeService.getItems().runeMaterialChoice());
        Bukkit.addRecipe(recipe);
        plugin.getLogger().info("Registered custom recipe: " + ID
                + " (4 cobble + 3 iron + 1 stick + mana gem → catapult)");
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
        if (ProgressionCraftGuard.denyIfGated(siegeService, ProgressionCraftGuard.crafter(inv), "catapult", inv)) {
            return;
        }
        inv.setResult(siegeService.getItems().createToolItem(SiegeToolType.CATAPULT));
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
                && ProgressionCraftGuard.denyIfGated(siegeService, player, "catapult", inv)) {
            event.setCancelled(true);
            return;
        }
        event.setCurrentItem(siegeService.getItems().createToolItem(SiegeToolType.CATAPULT));
    }

    private boolean isValidMatrix(ItemStack[] matrix) {
        if (matrix == null) {
            return false;
        }
        int cobble = 0;
        int iron = 0;
        int stick = 0;
        boolean gem = false;
        int extras = 0;
        for (ItemStack stack : matrix) {
            if (stack == null || stack.getType().isAir()) {
                continue;
            }
            if (stack.getType() == Material.COBBLESTONE) {
                cobble++;
            } else if (stack.getType() == Material.IRON_INGOT) {
                iron++;
            } else if (stack.getType() == Material.STICK) {
                stick++;
            } else if (siegeService.getItems().isManaGem(stack) && !gem) {
                gem = true;
            } else {
                extras++;
            }
        }
        return cobble == 4 && iron == 3 && stick == 1 && gem && extras == 0;
    }

    private boolean isOurRecipe(Recipe recipe) {
        return recipe instanceof Keyed keyed && recipeKey.equals(keyed.getKey());
    }
}
