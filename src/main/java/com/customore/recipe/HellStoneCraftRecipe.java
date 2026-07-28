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

/** Shapeless: 9 Hell Shards (hell_ore drops) → 1 Hell Stone. */
public final class HellStoneCraftRecipe implements CustomRecipe, Listener {

    public static final String ID = "hell_stone_craft";
    public static final String BLOCK_ID = "hell_stone";
    public static final String ORE_ID = "hell_ore";

    private final CustomOrePlugin plugin;
    private final NamespacedKey recipeKey;

    public HellStoneCraftRecipe(CustomOrePlugin plugin, com.customore.siege.SiegeService siegeService) {
        this.plugin = plugin;
        this.recipeKey = new NamespacedKey(plugin, "recipe_hell_stone_craft");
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
            plugin.getLogger().warning("Skipped recipe " + ID + ": hell_stone missing from blocks.yml");
            return;
        }
        if (plugin.getOreManager().getDefinition(ORE_ID).isEmpty()) {
            plugin.getLogger().warning("Skipped recipe " + ID + ": hell_ore missing from config.yml");
            return;
        }
        ShapelessRecipe recipe = new ShapelessRecipe(recipeKey, result);
        for (int i = 0; i < 9; i++) {
            recipe.addIngredient(Material.PAPER);
        }
        Bukkit.addRecipe(recipe);
        plugin.getLogger().info("Registered custom recipe: " + ID + " (9 hell shards → 1 hell stone)");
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

    private boolean isValidMatrix(ItemStack[] matrix) {
        if (matrix == null) {
            return false;
        }
        int count = 0;
        for (ItemStack stack : matrix) {
            if (stack == null || stack.getType().isAir()) {
                continue;
            }
            if (plugin.getOreManager().isOreBlockItem(stack)) {
                return false;
            }
            Optional<String> oreId = plugin.getOreManager().readOreId(stack);
            if (oreId.isEmpty() || !ORE_ID.equalsIgnoreCase(oreId.get())) {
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
