package com.customore.recipe;

import com.customore.CustomOrePlugin;
import com.customore.ore.OreDefinition;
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
import org.bukkit.persistence.PersistentDataType;

import java.util.Locale;

/**
 * Shapeless: TNT + Iron Ingot + Hell Shard + Rune Seal → Sapper Charge.
 */
public final class SapperChargeCraftRecipe implements CustomRecipe, Listener {

    public static final String ID = "sapper_charge_craft";

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final NamespacedKey recipeKey;

    public SapperChargeCraftRecipe(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
        this.recipeKey = new NamespacedKey(plugin, "recipe_sapper_charge_craft");
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void register() {
        unregister();
        ItemStack result = siegeService.getItems().createToolItem(SiegeToolType.SAPPER_CHARGE);
        ItemStack shard = hellShardTemplate();
        ItemStack gem = siegeService.getItems().createManaGem(1);
        if (result.getType().isAir() || shard == null || shard.getType().isAir() || gem.getType().isAir()) {
            plugin.getLogger().warning("Skipped recipe " + ID + ": missing ingredients or result.");
            return;
        }
        ShapelessRecipe recipe = new ShapelessRecipe(recipeKey, result);
        recipe.addIngredient(Material.TNT);
        recipe.addIngredient(Material.IRON_INGOT);
        recipe.addIngredient(new RecipeChoice.ExactChoice(shard));
        recipe.addIngredient(siegeService.getItems().runeMaterialChoice());
        Bukkit.addRecipe(recipe);
        plugin.getLogger().info("Registered custom recipe: " + ID
                + " (TNT + iron + hell shard + mana gem → sapper charge)");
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
        if (ProgressionCraftGuard.denyIfGated(siegeService, ProgressionCraftGuard.crafter(inv), "sapper_charge", inv)) {
            return;
        }
        inv.setResult(siegeService.getItems().createToolItem(SiegeToolType.SAPPER_CHARGE));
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
                && ProgressionCraftGuard.denyIfGated(siegeService, player, "sapper_charge", inv)) {
            event.setCancelled(true);
            return;
        }
        event.setCurrentItem(siegeService.getItems().createToolItem(SiegeToolType.SAPPER_CHARGE));
    }

    private boolean isValidMatrix(ItemStack[] matrix) {
        if (matrix == null) {
            return false;
        }
        boolean tnt = false;
        boolean iron = false;
        boolean shard = false;
        boolean gem = false;
        int extras = 0;
        for (ItemStack stack : matrix) {
            if (stack == null || stack.getType().isAir()) {
                continue;
            }
            if (stack.getType() == Material.TNT && !tnt) {
                tnt = true;
            } else if (stack.getType() == Material.IRON_INGOT && !iron) {
                iron = true;
            } else if (isHellShard(stack) && !shard) {
                shard = true;
            } else if (siegeService.getItems().isManaGem(stack) && !gem) {
                gem = true;
            } else {
                extras++;
            }
        }
        return tnt && iron && shard && gem && extras == 0;
    }

    private ItemStack hellShardTemplate() {
        return plugin.getOreManager().getDefinition("hell_ore")
                .map(o -> o.createDrop(1))
                .orElse(null);
    }

    private boolean isHellShard(ItemStack stack) {
        if (stack == null || stack.getType().isAir() || !stack.hasItemMeta()) {
            return false;
        }
        String id = stack.getItemMeta().getPersistentDataContainer()
                .get(OreDefinition.OreKeys.ORE_ID, PersistentDataType.STRING);
        if (id == null) {
            return false;
        }
        String key = id.toLowerCase(Locale.ROOT);
        if (!key.equals("hell_ore") && !key.equals("hell")) {
            return false;
        }
        String kind = stack.getItemMeta().getPersistentDataContainer()
                .get(OreDefinition.OreKeys.ITEM_KIND, PersistentDataType.STRING);
        return kind == null || kind.equals("drop");
    }

    private boolean isOurRecipe(Recipe recipe) {
        return recipe instanceof Keyed keyed && recipeKey.equals(keyed.getKey());
    }
}
