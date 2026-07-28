package com.customore.recipe;

import com.customore.CustomOrePlugin;
import com.customore.siege.SiegeService;
import com.customore.siege.SiegeToolType;
import org.bukkit.Bukkit;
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
 * Shaped Binding Mark Station:
 *  I
 * I S I
 *  C
 * I=Iron Ingot, S=Rune Shard, C=Crafting Table
 */
public final class BindingTableCraftRecipe implements CustomRecipe, Listener {

    public static final String ID = "binding_table_craft";

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final NamespacedKey recipeKey;

    public BindingTableCraftRecipe(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
        this.recipeKey = new NamespacedKey(plugin, "recipe_binding_table_craft");
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void register() {
        unregister();
        ItemStack result = siegeService.getItems().createToolItem(SiegeToolType.BINDING_TABLE);
        ItemStack shard = siegeService.getItems().createManaCrystal(1);
        if (result.getType().isAir() || shard.getType().isAir()) {
            plugin.getLogger().warning("Skipped recipe " + ID + ": binding table or rune shard missing.");
            return;
        }
        ShapedRecipe recipe = new ShapedRecipe(recipeKey, result);
        recipe.shape(" I ", "ISI", " C ");
        recipe.setIngredient('I', Material.IRON_INGOT);
        recipe.setIngredient('S', siegeService.getItems().runeMaterialChoice());
        recipe.setIngredient('C', Material.CRAFTING_TABLE);
        Bukkit.addRecipe(recipe);
        plugin.getLogger().info("Registered custom recipe: " + ID
                + " (crafting table + iron + rune shard → binding mark station)");
    }

    @Override
    public void unregister() {
        Bukkit.removeRecipe(recipeKey);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPrepare(PrepareItemCraftEvent event) {
        CraftingInventory inv = event.getInventory();
        if (!isOurRecipe(event.getRecipe())) {
            return;
        }
        ItemStack[] matrix = inv.getMatrix();
        if (!matches(matrix)) {
            inv.setResult(null);
            return;
        }
        if (ProgressionCraftGuard.denyIfGated(siegeService, ProgressionCraftGuard.crafter(inv), "binding_table", inv)) {
            return;
        }
        inv.setResult(siegeService.getItems().createToolItem(SiegeToolType.BINDING_TABLE));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (!(event.getInventory() instanceof CraftingInventory inv)) {
            return;
        }
        if (!isOurRecipe(event.getRecipe())) {
            return;
        }
        if (!matches(inv.getMatrix())) {
            event.setCancelled(true);
            inv.setResult(null);
            return;
        }
        if (event.getWhoClicked() instanceof org.bukkit.entity.Player player
                && ProgressionCraftGuard.denyIfGated(siegeService, player, "binding_table", inv)) {
            event.setCancelled(true);
            return;
        }
        event.setCurrentItem(siegeService.getItems().createToolItem(SiegeToolType.BINDING_TABLE));
    }

    private boolean matches(ItemStack[] matrix) {
        if (matrix == null || matrix.length < 9) {
            return false;
        }
        // shape " I " / "ISI" / " C " → indices 1, 3,4,5, 7
        return isIron(matrix[1])
                && isIron(matrix[3])
                && siegeService.getItems().isManaCrystal(matrix[4])
                && isIron(matrix[5])
                && isCraftingTable(matrix[7])
                && isEmpty(matrix[0]) && isEmpty(matrix[2])
                && isEmpty(matrix[6]) && isEmpty(matrix[8]);
    }

    private static boolean isIron(ItemStack stack) {
        return stack != null && stack.getType() == Material.IRON_INGOT && stack.getAmount() >= 1;
    }

    private static boolean isCraftingTable(ItemStack stack) {
        return stack != null && stack.getType() == Material.CRAFTING_TABLE && stack.getAmount() >= 1;
    }

    private static boolean isEmpty(ItemStack stack) {
        return stack == null || stack.getType().isAir();
    }

    private boolean isOurRecipe(Recipe recipe) {
        return recipe instanceof org.bukkit.Keyed keyed && recipeKey.equals(keyed.getKey());
    }
}
