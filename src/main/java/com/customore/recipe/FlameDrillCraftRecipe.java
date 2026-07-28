package com.customore.recipe;

import com.customore.CustomOrePlugin;
import com.customore.ore.OreDefinition;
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
import org.bukkit.persistence.PersistentDataType;

import java.util.Locale;

/**
 * Shaped Flame Drill:
 * F P F
 * F M F
 * F B F
 * F=Firestone Shard, P=Iron Pickaxe, M=Rune Seal, B=Blaze Rod
 */
public final class FlameDrillCraftRecipe implements CustomRecipe, Listener {

    public static final String ID = "flame_drill_craft";

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final NamespacedKey recipeKey;

    public FlameDrillCraftRecipe(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
        this.recipeKey = new NamespacedKey(plugin, "recipe_flame_drill_craft");
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void register() {
        unregister();
        ItemStack result = siegeService.getItems().createToolItem(SiegeToolType.FLAME_DRILL);
        ItemStack shard = firestoneShardTemplate();
        ItemStack gem = siegeService.getItems().createManaGem(1);
        if (result.getType().isAir() || shard == null || shard.getType().isAir() || gem.getType().isAir()) {
            plugin.getLogger().warning("Skipped recipe " + ID + ": missing ingredients or result.");
            return;
        }
        ShapedRecipe recipe = new ShapedRecipe(recipeKey, result);
        recipe.shape("FPF", "FMF", "FBF");
        recipe.setIngredient('F', new RecipeChoice.ExactChoice(shard));
        recipe.setIngredient('P', Material.IRON_PICKAXE);
        recipe.setIngredient('M', siegeService.getItems().runeMaterialChoice());
        recipe.setIngredient('B', Material.BLAZE_ROD);
        Bukkit.addRecipe(recipe);
        plugin.getLogger().info("Registered custom recipe: " + ID
                + " (firestone + iron pickaxe + mana gem + blaze → flame drill)");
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
        if (ProgressionCraftGuard.denyIfGated(siegeService, ProgressionCraftGuard.crafter(inv), "flame_drill", inv)) {
            return;
        }
        inv.setResult(siegeService.getItems().createToolItem(SiegeToolType.FLAME_DRILL));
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
                && ProgressionCraftGuard.denyIfGated(siegeService, player, "flame_drill", inv)) {
            event.setCancelled(true);
            return;
        }
        event.setCurrentItem(siegeService.getItems().createToolItem(SiegeToolType.FLAME_DRILL));
    }

    private boolean isValidMatrix(ItemStack[] matrix) {
        if (matrix == null || matrix.length < 9) {
            return false;
        }
        // F P F / F M F / F B F
        return isFirestoneShard(matrix[0])
                && isIronPickaxe(matrix[1])
                && isFirestoneShard(matrix[2])
                && isFirestoneShard(matrix[3])
                && siegeService.getItems().isManaGem(matrix[4])
                && isFirestoneShard(matrix[5])
                && isFirestoneShard(matrix[6])
                && isBlazeRod(matrix[7])
                && isFirestoneShard(matrix[8]);
    }

    private ItemStack firestoneShardTemplate() {
        return plugin.getOreManager().getOre("firestone")
                .map(o -> o.createDrop(1))
                .orElse(null);
    }

    private boolean isFirestoneShard(ItemStack stack) {
        if (stack == null || stack.getType().isAir() || !stack.hasItemMeta()) {
            return false;
        }
        String id = stack.getItemMeta().getPersistentDataContainer()
                .get(OreDefinition.OreKeys.ORE_ID, PersistentDataType.STRING);
        if (id == null) {
            return false;
        }
        String key = id.toLowerCase(Locale.ROOT);
        if (!key.equals("firestone")) {
            return false;
        }
        String kind = stack.getItemMeta().getPersistentDataContainer()
                .get(OreDefinition.OreKeys.ITEM_KIND, PersistentDataType.STRING);
        return kind == null || kind.equals("drop");
    }

    private static boolean isIronPickaxe(ItemStack stack) {
        return stack != null && stack.getType() == Material.IRON_PICKAXE;
    }

    private static boolean isBlazeRod(ItemStack stack) {
        return stack != null && stack.getType() == Material.BLAZE_ROD;
    }

    private boolean isOurRecipe(Recipe recipe) {
        return recipe instanceof org.bukkit.Keyed keyed && recipeKey.equals(keyed.getKey());
    }
}
