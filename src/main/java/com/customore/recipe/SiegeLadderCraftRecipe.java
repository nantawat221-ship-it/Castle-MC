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
import org.bukkit.inventory.ShapedRecipe;

/**
 * Shaped Siege Ladder (early / shard):
 * S I S
 * T R T
 * S I S
 * S=Stick, I=Iron Ingot, T=String, R=Rune Shard
 */
public final class SiegeLadderCraftRecipe implements CustomRecipe, Listener {

    public static final String ID = "siege_ladder_craft";

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final NamespacedKey recipeKey;

    public SiegeLadderCraftRecipe(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
        this.recipeKey = new NamespacedKey(plugin, "recipe_siege_ladder_craft");
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void register() {
        unregister();
        ItemStack result = siegeService.getItems().createToolItem(SiegeToolType.SIEGE_LADDER);
        if (result.getType().isAir()) {
            plugin.getLogger().warning("Skipped recipe " + ID + ": missing result.");
            return;
        }
        ShapedRecipe recipe = new ShapedRecipe(recipeKey, result);
        recipe.shape("SIS", "TRT", "SIS");
        recipe.setIngredient('S', Material.STICK);
        recipe.setIngredient('I', Material.IRON_INGOT);
        recipe.setIngredient('T', Material.STRING);
        recipe.setIngredient('R', siegeService.getItems().runeMaterialChoice());
        Bukkit.addRecipe(recipe);
        plugin.getLogger().info("Registered custom recipe: " + ID
                + " (sticks + iron + string + rune shard → siege ladder)");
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
        if (ProgressionCraftGuard.denyIfGated(siegeService, ProgressionCraftGuard.crafter(inv), "siege_ladder", inv)) {
            return;
        }
        inv.setResult(siegeService.getItems().createToolItem(SiegeToolType.SIEGE_LADDER));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (!isOurRecipe(event.getRecipe()) && !isValidMatrix(event.getInventory().getMatrix())) {
            return;
        }
        if (!isValidMatrix(event.getInventory().getMatrix())) {
            event.setCancelled(true);
            event.getInventory().setResult(null);
            return;
        }
        if (event.getWhoClicked() instanceof org.bukkit.entity.Player player
                && ProgressionCraftGuard.denyIfGated(siegeService, player, "siege_ladder", event.getInventory())) {
            event.setCancelled(true);
            return;
        }
        event.getInventory().setResult(siegeService.getItems().createToolItem(SiegeToolType.SIEGE_LADDER));
    }

    private boolean isValidMatrix(ItemStack[] matrix) {
        if (matrix == null || matrix.length < 9) {
            return false;
        }
        // SIS / TRT / SIS
        return match(matrix[0], Material.STICK)
                && match(matrix[1], Material.IRON_INGOT)
                && match(matrix[2], Material.STICK)
                && match(matrix[3], Material.STRING)
                && siegeService.getItems().isManaCrystal(matrix[4])
                && match(matrix[5], Material.STRING)
                && match(matrix[6], Material.STICK)
                && match(matrix[7], Material.IRON_INGOT)
                && match(matrix[8], Material.STICK);
    }

    private static boolean match(ItemStack stack, Material type) {
        return stack != null && !stack.getType().isAir() && stack.getType() == type;
    }

    private boolean isOurRecipe(Recipe recipe) {
        return recipe instanceof Keyed keyed && recipeKey.equals(keyed.getKey());
    }
}
