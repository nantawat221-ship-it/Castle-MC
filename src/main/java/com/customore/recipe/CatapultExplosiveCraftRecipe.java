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
import org.bukkit.inventory.ShapelessRecipe;

import java.util.HashMap;
import java.util.Map;

/**
 * Registers shapeless Catapult Explosive T1–T5 recipes.
 */
public final class CatapultExplosiveCraftRecipe implements CustomRecipe, Listener {

    public static final String ID = "catapult_explosive_craft";

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final Map<Integer, NamespacedKey> keys = new HashMap<>();

    public CatapultExplosiveCraftRecipe(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
        for (int t = 1; t <= 5; t++) {
            keys.put(t, new NamespacedKey(plugin, "recipe_catapult_explosive_" + t));
        }
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void register() {
        unregister();
        for (int tier = 1; tier <= 5; tier++) {
            ItemStack result = siegeService.getItems().createCatapultExplosive(tier);
            if (result.getType().isAir()) {
                plugin.getLogger().warning("Skipped catapult explosive T" + tier + ": missing result.");
                continue;
            }
            ShapelessRecipe recipe = new ShapelessRecipe(keys.get(tier), result);
            // Bukkit shapeless max = 9 ingredient slots. addIngredient(n, MAT) uses n slots,
            // so bulk mats are registered as one slot each; matchTier() enforces full amounts.
            switch (tier) {
                case 1 -> {
                    recipe.addIngredient(Material.GUNPOWDER);
                    recipe.addIngredient(Material.COBBLESTONE);
                    recipe.addIngredient(manaIngredient(tier));
                }
                case 2 -> {
                    recipe.addIngredient(Material.GUNPOWDER);
                    recipe.addIngredient(Material.IRON_INGOT);
                    recipe.addIngredient(manaIngredient(tier));
                }
                case 3 -> {
                    recipe.addIngredient(Material.TNT);
                    recipe.addIngredient(Material.GUNPOWDER);
                    recipe.addIngredient(Material.IRON_INGOT);
                    recipe.addIngredient(manaIngredient(tier));
                }
                case 4 -> {
                    recipe.addIngredient(Material.TNT);
                    recipe.addIngredient(Material.GOLD_INGOT);
                    recipe.addIngredient(manaIngredient(tier));
                }
                case 5 -> {
                    recipe.addIngredient(Material.TNT);
                    recipe.addIngredient(Material.DIAMOND);
                    recipe.addIngredient(manaIngredient(tier));
                }
                default -> {
                }
            }
            Bukkit.addRecipe(recipe);
        }
        plugin.getLogger().info("Registered custom recipe: " + ID + " (catapult explosives T1–T5)");
    }

    private RecipeChoice manaIngredient(int tier) {
        ItemStack rune = switch (tier) {
            case 1, 2 -> siegeService.getItems().createManaCrystal(1);
            case 3 -> siegeService.getItems().createManaGem(1);
            case 4 -> siegeService.getItems().createManaStone(1);
            case 5 -> siegeService.getItems().createManaRune(1);
            default -> new ItemStack(Material.AIR);
        };
        return new RecipeChoice.ExactChoice(rune);
    }

    @Override
    public void unregister() {
        for (NamespacedKey key : keys.values()) {
            Bukkit.removeRecipe(key);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPrepare(PrepareItemCraftEvent event) {
        CraftingInventory inv = event.getInventory();
        int tier = matchTier(inv.getMatrix());
        if (tier < 1) {
            if (isOurRecipe(event.getRecipe())) {
                inv.setResult(null);
            }
            return;
        }
        if (ProgressionCraftGuard.denyIfGated(siegeService, ProgressionCraftGuard.crafter(inv),
                "catapult_explosive_" + tier, inv)) {
            return;
        }
        inv.setResult(siegeService.getItems().createCatapultExplosive(tier));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (!(event.getInventory() instanceof CraftingInventory inv)) {
            return;
        }
        int tier = matchTier(inv.getMatrix());
        if (tier < 1) {
            if (isOurRecipe(event.getRecipe())) {
                event.setCancelled(true);
                inv.setResult(null);
            }
            return;
        }
        if (event.getWhoClicked() instanceof org.bukkit.entity.Player player
                && ProgressionCraftGuard.denyIfGated(siegeService, player, "catapult_explosive_" + tier, inv)) {
            event.setCancelled(true);
            return;
        }

        // Registered recipe only lists 1 of each mat (9-slot limit). Consume full costs ourselves.
        event.setCancelled(true);
        int crafts = 1;
        if (event.isShiftClick() && event.getWhoClicked() instanceof org.bukkit.entity.Player player) {
            crafts = maxShiftCrafts(inv.getMatrix(), tier, player);
        }
        if (crafts < 1) {
            return;
        }
        int made = 0;
        for (int i = 0; i < crafts; i++) {
            if (matchTier(inv.getMatrix()) != tier) {
                break;
            }
            consumeCosts(inv, tier);
            made++;
        }
        if (made < 1) {
            return;
        }
        ItemStack result = siegeService.getItems().createCatapultExplosive(tier);
        result.setAmount(made);
        if (event.isShiftClick() && event.getWhoClicked() instanceof org.bukkit.entity.Player player) {
            java.util.Map<Integer, ItemStack> leftover = player.getInventory().addItem(result);
            for (ItemStack left : leftover.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), left);
            }
        } else {
            event.getWhoClicked().setItemOnCursor(result);
        }
        inv.setResult(null);
    }

    private int maxShiftCrafts(ItemStack[] matrix, int tier, org.bukkit.entity.Player player) {
        int byMats = switch (tier) {
            case 1 -> Math.min(count(matrix, Material.GUNPOWDER) / 4, count(matrix, Material.COBBLESTONE) / 2);
            case 2 -> Math.min(count(matrix, Material.GUNPOWDER) / 8, count(matrix, Material.IRON_INGOT) / 2);
            case 3 -> Math.min(Math.min(count(matrix, Material.TNT), count(matrix, Material.GUNPOWDER) / 4),
                    count(matrix, Material.IRON_INGOT) / 4);
            case 4 -> Math.min(count(matrix, Material.TNT) / 2, count(matrix, Material.GOLD_INGOT) / 4);
            case 5 -> Math.min(count(matrix, Material.TNT) / 4, count(matrix, Material.DIAMOND) / 2);
            default -> 0;
        };
        int empty = 0;
        for (ItemStack s : player.getInventory().getStorageContents()) {
            if (s == null || s.getType().isAir()) {
                empty++;
            }
        }
        return Math.max(0, Math.min(byMats, Math.max(1, empty)));
    }

    private static int count(ItemStack[] matrix, Material mat) {
        int n = 0;
        for (ItemStack stack : matrix) {
            if (stack != null && stack.getType() == mat) {
                n += stack.getAmount();
            }
        }
        return n;
    }

    private void consumeCosts(CraftingInventory inv, int tier) {
        ItemStack[] matrix = inv.getMatrix();
        switch (tier) {
            case 1 -> {
                take(matrix, Material.GUNPOWDER, 4);
                take(matrix, Material.COBBLESTONE, 2);
                takeMana(matrix, 1);
            }
            case 2 -> {
                take(matrix, Material.GUNPOWDER, 8);
                take(matrix, Material.IRON_INGOT, 2);
                takeMana(matrix, 1);
            }
            case 3 -> {
                take(matrix, Material.TNT, 1);
                take(matrix, Material.GUNPOWDER, 4);
                take(matrix, Material.IRON_INGOT, 4);
                takeMana(matrix, 2);
            }
            case 4 -> {
                take(matrix, Material.TNT, 2);
                take(matrix, Material.GOLD_INGOT, 4);
                takeMana(matrix, 2);
            }
            case 5 -> {
                take(matrix, Material.TNT, 4);
                take(matrix, Material.DIAMOND, 2);
                takeMana(matrix, 3);
            }
            default -> {
            }
        }
        inv.setMatrix(matrix);
    }

    /** manaKind: 1=shard, 2=seal, 3=glyph, 4=elder rune */
    private void takeMana(ItemStack[] matrix, int manaKind) {
        for (int i = 0; i < matrix.length; i++) {
            ItemStack stack = matrix[i];
            if (stack == null || stack.getType().isAir()) {
                continue;
            }
            boolean match = switch (manaKind) {
                case 1 -> siegeService.getItems().isManaCrystal(stack);
                case 2 -> siegeService.getItems().isManaGem(stack);
                case 3 -> siegeService.getItems().isManaStone(stack);
                case 4 -> siegeService.getItems().isManaRune(stack);
                default -> false;
            };
            if (!match) {
                continue;
            }
            if (stack.getAmount() <= 1) {
                matrix[i] = null;
            } else {
                stack.setAmount(stack.getAmount() - 1);
            }
            return;
        }
    }

    private static void take(ItemStack[] matrix, Material mat, int amount) {
        int left = amount;
        for (int i = 0; i < matrix.length && left > 0; i++) {
            ItemStack stack = matrix[i];
            if (stack == null || stack.getType() != mat) {
                continue;
            }
            int have = stack.getAmount();
            if (have <= left) {
                left -= have;
                matrix[i] = null;
            } else {
                stack.setAmount(have - left);
                left = 0;
            }
        }
    }

    private int matchTier(ItemStack[] matrix) {
        if (matrix == null) {
            return 0;
        }
        int gunpowder = 0;
        int cobble = 0;
        int iron = 0;
        int gold = 0;
        int diamond = 0;
        int tnt = 0;
        int crystal = 0;
        int gem = 0;
        int stone = 0;
        int rune = 0;
        int extras = 0;
        for (ItemStack stack : matrix) {
            if (stack == null || stack.getType().isAir()) {
                continue;
            }
            if (stack.getType() == Material.GUNPOWDER) {
                gunpowder += stack.getAmount();
            } else if (stack.getType() == Material.COBBLESTONE) {
                cobble += stack.getAmount();
            } else if (stack.getType() == Material.IRON_INGOT) {
                iron += stack.getAmount();
            } else if (stack.getType() == Material.GOLD_INGOT) {
                gold += stack.getAmount();
            } else if (stack.getType() == Material.DIAMOND) {
                diamond += stack.getAmount();
            } else if (stack.getType() == Material.TNT) {
                tnt += stack.getAmount();
            } else if (siegeService.getItems().isManaCrystal(stack)) {
                crystal += stack.getAmount();
            } else if (siegeService.getItems().isManaGem(stack)) {
                gem += stack.getAmount();
            } else if (siegeService.getItems().isManaStone(stack)) {
                stone += stack.getAmount();
            } else if (siegeService.getItems().isManaRune(stack)) {
                rune += stack.getAmount();
            } else {
                extras++;
            }
        }
        if (extras > 0) {
            return 0;
        }
        // T5 first (most specific) → T1
        if (tnt >= 4 && diamond >= 2 && rune >= 3 && gunpowder == 0 && cobble == 0 && iron == 0 && gold == 0
                && crystal == 0 && gem == 0 && stone == 0) {
            return 5;
        }
        if (tnt >= 2 && gold >= 4 && stone >= 2 && diamond == 0 && gunpowder == 0 && cobble == 0 && iron == 0
                && crystal == 0 && gem == 0 && rune == 0) {
            return 4;
        }
        if (tnt >= 1 && gunpowder >= 4 && iron >= 4 && gem >= 2 && diamond == 0 && gold == 0 && cobble == 0
                && crystal == 0 && stone == 0 && rune == 0) {
            return 3;
        }
        if (gunpowder >= 8 && iron >= 2 && crystal >= 1 && tnt == 0 && cobble == 0 && gold == 0 && diamond == 0
                && gem == 0 && stone == 0 && rune == 0) {
            return 2;
        }
        if (gunpowder >= 4 && cobble >= 2 && crystal >= 1 && tnt == 0 && iron == 0 && gold == 0 && diamond == 0
                && gem == 0 && stone == 0 && rune == 0) {
            return 1;
        }
        return 0;
    }

    private boolean isOurRecipe(Recipe recipe) {
        if (!(recipe instanceof Keyed keyed)) {
            return false;
        }
        return keys.containsValue(keyed.getKey());
    }
}
