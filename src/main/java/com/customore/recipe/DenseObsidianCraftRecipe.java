package com.customore.recipe;

import com.customore.CustomOrePlugin;
import com.customore.ore.OreDefinition;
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

import java.util.Optional;

/** Shapeless: 9 Obsidian → 1 Dense Obsidian. */
public final class DenseObsidianCraftRecipe implements CustomRecipe, Listener {

    public static final String ID = "dense_obsidian_craft";
    public static final String BLOCK_ID = "dense_obsidian";

    private final CustomOrePlugin plugin;
    private final NamespacedKey recipeKey;

    public DenseObsidianCraftRecipe(CustomOrePlugin plugin, com.customore.siege.SiegeService siegeService) {
        this.plugin = plugin;
        this.recipeKey = new NamespacedKey(plugin, "recipe_dense_obsidian_craft");
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void register() {
        unregister();
        ItemStack result = resultItem();
        if (result.getType().isAir()) {
            plugin.getLogger().warning("Skipped recipe " + ID + ": dense_obsidian missing from blocks.yml");
            return;
        }
        ShapelessRecipe recipe = new ShapelessRecipe(recipeKey, result);
        for (int i = 0; i < 9; i++) {
            recipe.addIngredient(Material.OBSIDIAN);
        }
        Bukkit.addRecipe(recipe);
        plugin.getLogger().info("Registered custom recipe: " + ID + " (9 obsidian → 1 dense obsidian)");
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
        inv.setResult(resultItem());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (!(event.getInventory() instanceof CraftingInventory)) {
            return;
        }
        if (!isValidMatrix(event.getInventory().getMatrix())) {
            return;
        }
        event.setCurrentItem(resultItem());
    }

    private ItemStack resultItem() {
        Optional<OreDefinition> def = plugin.getOreManager().getDefinition(BLOCK_ID);
        if (def.isEmpty()) {
            return new ItemStack(Material.AIR);
        }
        return def.get().createOreBlockItem(1);
    }

    private static boolean isValidMatrix(ItemStack[] matrix) {
        if (matrix == null) {
            return false;
        }
        int count = 0;
        for (ItemStack stack : matrix) {
            if (stack == null || stack.getType().isAir()) {
                continue;
            }
            if (stack.getType() != Material.OBSIDIAN) {
                return false;
            }
            count++;
        }
        return count == 9;
    }

    private boolean isOurRecipe(Recipe recipe) {
        return recipe instanceof Keyed keyed && recipeKey.equals(keyed.getKey());
    }
}
