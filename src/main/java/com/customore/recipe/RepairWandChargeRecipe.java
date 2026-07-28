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
 * Shapeless craft: Repair Magic Wand + Rune Shard/Seal/Glyph/Elder Rune → +charge (capped at max).
 */
public final class RepairWandChargeRecipe implements CustomRecipe, Listener {

    public static final String ID = "repair_wand_charge";

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final NamespacedKey recipeKey;

    public RepairWandChargeRecipe(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
        this.recipeKey = new NamespacedKey(plugin, "recipe_repair_wand_charge");
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void register() {
        unregister();
        ItemStack result = siegeService.getItems().createToolItem(SiegeToolType.REPAIR_WAND);
        if (result.getType().isAir()) {
            plugin.getLogger().warning("Skipped recipe " + ID + ": repair wand item missing.");
            return;
        }
        Material wandMat = siegeService.getConfig().tool(SiegeToolType.REPAIR_WAND) == null
                ? Material.PAPER
                : siegeService.getConfig().tool(SiegeToolType.REPAIR_WAND).material();
        Material fuelMat = siegeService.getConfig().getCrystalMaterial();

        ShapelessRecipe recipe = new ShapelessRecipe(recipeKey, result);
        recipe.addIngredient(new RecipeChoice.MaterialChoice(wandMat));
        recipe.addIngredient(new RecipeChoice.MaterialChoice(fuelMat));
        Bukkit.addRecipe(recipe);
        plugin.getLogger().info("Registered custom recipe: " + ID
                + " (wand + rune shard/seal/glyph/elder → charge)");
    }

    @Override
    public void unregister() {
        Bukkit.removeRecipe(recipeKey);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPrepare(PrepareItemCraftEvent event) {
        CraftingInventory inv = event.getInventory();
        ItemStack[] found = findWandAndFuel(inv.getMatrix());
        if (found == null) {
            if (isOurRecipe(event.getRecipe())) {
                inv.setResult(null);
            }
            return;
        }
        ItemStack out = chargedResult(found[0], found[1]);
        if (out == null) {
            inv.setResult(null);
            return;
        }
        inv.setResult(out);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (!(event.getInventory() instanceof CraftingInventory inv)) {
            return;
        }
        ItemStack[] found = findWandAndFuel(inv.getMatrix());
        if (found == null) {
            return;
        }
        ItemStack out = chargedResult(found[0], found[1]);
        if (out == null) {
            event.setCancelled(true);
            return;
        }
        event.setCurrentItem(out);
    }

    private ItemStack chargedResult(ItemStack wand, ItemStack fuel) {
        int max = siegeService.getItems().getRepairWandMaxCharges(wand);
        int per = siegeService.getItems().manaFuelWandCharge(fuel);
        if (per <= 0) {
            return null;
        }
        int charges = siegeService.getItems().getRepairWandCharges(wand);
        if (charges >= max) {
            return null;
        }
        ItemStack out = wand.clone();
        out.setAmount(1);
        siegeService.getItems().setRepairWandCharges(out, Math.min(max, charges + per));
        return out;
    }

    /** @return [wand, fuel] or null */
    private ItemStack[] findWandAndFuel(ItemStack[] matrix) {
        if (matrix == null) {
            return null;
        }
        ItemStack wand = null;
        ItemStack fuel = null;
        int nonEmpty = 0;
        for (ItemStack stack : matrix) {
            if (stack == null || stack.getType().isAir()) {
                continue;
            }
            nonEmpty++;
            if (siegeService.getItems().readToolType(stack)
                    .filter(t -> t == SiegeToolType.REPAIR_WAND).isPresent()) {
                if (wand != null) {
                    return null;
                }
                wand = stack;
            } else if (siegeService.getItems().isManaFuel(stack)) {
                if (fuel != null) {
                    return null;
                }
                fuel = stack;
            } else {
                return null;
            }
        }
        if (wand == null || fuel == null || nonEmpty != 2) {
            return null;
        }
        return new ItemStack[]{wand, fuel};
    }

    private boolean isOurRecipe(Recipe recipe) {
        return recipe instanceof Keyed keyed && recipeKey.equals(keyed.getKey());
    }
}
