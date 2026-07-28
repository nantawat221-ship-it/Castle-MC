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
import org.bukkit.inventory.ShapelessRecipe;

/**
 * Shapeless ritual — awaken a Rune Shard:
 * 1 Amethyst Shard + 1 Lapis + 1 Iron Nugget
 */
public final class RuneShardCraftRecipe implements CustomRecipe, Listener {

    public static final String ID = "rune_shard_craft";

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final NamespacedKey recipeKey;

    public RuneShardCraftRecipe(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
        this.recipeKey = new NamespacedKey(plugin, "recipe_rune_shard_craft");
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void register() {
        unregister();
        ItemStack result = siegeService.getItems().createManaCrystal(1);
        if (result.getType().isAir()) {
            plugin.getLogger().warning("Skipped recipe " + ID + ": rune shard missing.");
            return;
        }
        ShapelessRecipe recipe = new ShapelessRecipe(recipeKey, result);
        recipe.addIngredient(Material.AMETHYST_SHARD);
        recipe.addIngredient(Material.LAPIS_LAZULI);
        recipe.addIngredient(Material.IRON_NUGGET);
        Bukkit.addRecipe(recipe);
        plugin.getLogger().info("Registered custom recipe: " + ID
                + " (1 amethyst + 1 lapis + 1 iron nugget → rune shard)");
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
        inv.setResult(siegeService.getItems().createManaCrystal(1));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (!(event.getInventory() instanceof CraftingInventory)) {
            return;
        }
        if (!isValidMatrix(event.getInventory().getMatrix())) {
            return;
        }
        event.setCurrentItem(siegeService.getItems().createManaCrystal(1));
    }

    private boolean isValidMatrix(ItemStack[] matrix) {
        if (matrix == null) {
            return false;
        }
        int amethyst = 0;
        int lapis = 0;
        int nugget = 0;
        int extras = 0;
        for (ItemStack stack : matrix) {
            if (stack == null || stack.getType().isAir()) {
                continue;
            }
            if (siegeService.getItems().isManaFuel(stack)) {
                return false;
            }
            Material type = stack.getType();
            if (type == Material.AMETHYST_SHARD) {
                amethyst++;
            } else if (type == Material.LAPIS_LAZULI) {
                lapis++;
            } else if (type == Material.IRON_NUGGET) {
                nugget++;
            } else {
                extras++;
            }
        }
        return amethyst == 1 && lapis == 1 && nugget == 1 && extras == 0;
    }

    private boolean isOurRecipe(Recipe recipe) {
        return recipe instanceof Keyed keyed && recipeKey.equals(keyed.getKey());
    }
}
