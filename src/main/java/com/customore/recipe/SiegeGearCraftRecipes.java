package com.customore.recipe;

import com.customore.CustomOrePlugin;
import com.customore.siege.SiegeService;
import com.customore.siege.SiegeToolType;
import org.bukkit.Bukkit;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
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
import org.bukkit.inventory.ShapelessRecipe;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Progression-banded crafts for siege gear that previously had no player recipes.
 * Early = shard, Mid = seal, Late = glyph, End = elder.
 */
public final class SiegeGearCraftRecipes implements CustomRecipe, Listener {

    public static final String ID = "siege_gear_craft";

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final Map<String, NamespacedKey> keys = new LinkedHashMap<>();

    public SiegeGearCraftRecipes(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void register() {
        unregister();

        // --- Early (Rune Shard) ---
        // Boomstick: 2 gunpowder + paper + flint + shard
        shapeless("boomstick", Material.GUNPOWDER, Material.GUNPOWDER, Material.PAPER, Material.FLINT);
        // Sledge: iron axe + iron + stick + shard
        shapeless("sledge", Material.IRON_AXE, Material.IRON_INGOT, Material.STICK);
        // Acid: honey + spider eye + glass bottle + shard
        shapeless("acid", Material.HONEY_BOTTLE, Material.SPIDER_EYE, Material.GLASS_BOTTLE);
        // Blast charge: TNT + 2 gunpowder + shard
        shapeless("explosive", Material.TNT, Material.GUNPOWDER, Material.GUNPOWDER);
        // Ram: logs + iron + shard center
        shaped("battering_ram", "LIL", "LRL", "LIL", Map.of(
                'L', Material.OAK_LOG, 'I', Material.IRON_INGOT), true);
        // Gate: iron frame + door + shard
        shaped("castle_gate", "III", "IDI", "IRI", Map.of(
                'I', Material.IRON_INGOT, 'D', Material.IRON_DOOR), true);
        // Oil: cauldron + magma cream + coal + shard
        shapeless("boiling_oil", Material.CAULDRON, Material.MAGMA_CREAM, Material.COAL);
        // Repair Wand I
        shapeless("repair_wand", Material.STICK, Material.GOLD_NUGGET, Material.AMETHYST_SHARD);
        // Core Breaker I
        shaped("core_breaker", " I ", "IRI", " S ", Map.of(
                'I', Material.IRON_INGOT, 'S', Material.STICK), true);

        // --- Mid (Rune Seal) ---
        // Gate brace: 4 bars + iron block + seal
        shapeless("gate_brace",
                Material.IRON_BARS, Material.IRON_BARS, Material.IRON_BARS, Material.IRON_BARS,
                Material.IRON_BLOCK);

        // --- Late (Rune Glyph) ---
        // Large ram: logs + iron blocks, glyph center
        shaped("large_battering_ram", "LBL", "BGB", "LBL", Map.of(
                'L', Material.OAK_LOG, 'B', Material.IRON_BLOCK), true);

        // War banner: white banner + dyes + bone → patterned raid banner
        registerRaidWarBanner();

        // --- Raid flags T1–T5 (stick + any banner + rune) ---
        for (int tier = 1; tier <= 4; tier++) {
            raidFlag(tier, false);
        }
        raidFlag(5, true);

        plugin.getLogger().info("Registered custom recipe pack: " + ID + " (" + keys.size() + " recipes)");
    }

    private void shapeless(String id, Material... mats) {
        NamespacedKey key = new NamespacedKey(plugin, "recipe_" + id + "_craft");
        keys.put(id, key);
        ItemStack result = resultFor(id);
        if (result.getType().isAir()) {
            keys.remove(id);
            plugin.getLogger().warning("Skipped recipe " + id + ": missing result.");
            return;
        }
        ShapelessRecipe recipe = new ShapelessRecipe(key, result);
        for (Material mat : mats) {
            recipe.addIngredient(mat);
        }
        recipe.addIngredient(siegeService.getItems().runeMaterialChoice());
        Bukkit.addRecipe(recipe);
    }

    private void shaped(String id, String r1, String r2, String r3,
                        Map<Character, Material> mats, boolean runeSlot) {
        NamespacedKey key = new NamespacedKey(plugin, "recipe_" + id + "_craft");
        keys.put(id, key);
        ItemStack result = resultFor(id);
        if (result.getType().isAir()) {
            keys.remove(id);
            plugin.getLogger().warning("Skipped recipe " + id + ": missing result.");
            return;
        }
        ShapedRecipe recipe = new ShapedRecipe(key, result);
        recipe.shape(r1, r2, r3);
        for (Map.Entry<Character, Material> e : mats.entrySet()) {
            recipe.setIngredient(e.getKey(), e.getValue());
        }
        if (runeSlot) {
            String shape = r1 + r2 + r3;
            if (shape.indexOf('R') >= 0) {
                recipe.setIngredient('R', siegeService.getItems().runeMaterialChoice());
            }
            if (shape.indexOf('G') >= 0) {
                recipe.setIngredient('G', siegeService.getItems().runeMaterialChoice());
            }
        }
        Bukkit.addRecipe(recipe);
    }

    private void registerRaidWarBanner() {
        NamespacedKey key = new NamespacedKey(plugin, "recipe_raid_war_banner_craft");
        keys.put("raid_war_banner", key);
        ItemStack result = siegeService.getItems().createRaidWarBanner();
        if (result.getType().isAir()) {
            keys.remove("raid_war_banner");
            return;
        }
        ShapelessRecipe recipe = new ShapelessRecipe(key, result);
        recipe.addIngredient(Material.WHITE_BANNER);
        recipe.addIngredient(Material.RED_DYE);
        recipe.addIngredient(Material.BLACK_DYE);
        recipe.addIngredient(Material.BONE);
        Bukkit.addRecipe(recipe);
    }

    private void raidFlag(int tier, boolean withStar) {
        String id = "raid_flag_" + tier;
        NamespacedKey key = new NamespacedKey(plugin, "recipe_" + id);
        keys.put(id, key);
        ItemStack result = siegeService.getItems().createRaidFlag(tier);
        if (result.getType().isAir()) {
            keys.remove(id);
            return;
        }
        ShapelessRecipe recipe = new ShapelessRecipe(key, result);
        recipe.addIngredient(Material.STICK);
        recipe.addIngredient(new RecipeChoice.MaterialChoice(Tag.ITEMS_BANNERS));
        recipe.addIngredient(siegeService.getItems().runeMaterialChoice());
        if (withStar) {
            recipe.addIngredient(Material.NETHER_STAR);
        }
        Bukkit.addRecipe(recipe);
    }

    private ItemStack resultFor(String id) {
        return switch (id) {
            case "boomstick" -> tool(SiegeToolType.BOOMSTICK);
            case "sledge" -> tool(SiegeToolType.SLEDGE);
            case "acid" -> tool(SiegeToolType.ACID);
            case "explosive" -> tool(SiegeToolType.EXPLOSIVE);
            case "battering_ram" -> tool(SiegeToolType.BATTERING_RAM);
            case "castle_gate" -> tool(SiegeToolType.CASTLE_GATE);
            case "boiling_oil" -> tool(SiegeToolType.BOILING_OIL);
            case "gate_brace" -> tool(SiegeToolType.GATE_BRACE);
            case "large_battering_ram" -> tool(SiegeToolType.LARGE_BATTERING_RAM);
            case "repair_wand" -> siegeService.getItems().createRepairWand(1);
            case "core_breaker" -> siegeService.getItems().createCoreBreaker(1);
            default -> new ItemStack(Material.AIR);
        };
    }

    private ItemStack tool(SiegeToolType type) {
        return siegeService.getItems().createToolItem(type);
    }

    @Override
    public void unregister() {
        for (NamespacedKey key : keys.values()) {
            Bukkit.removeRecipe(key);
        }
        keys.clear();
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPrepare(PrepareItemCraftEvent event) {
        CraftingInventory inv = event.getInventory();
        Match match = match(inv.getMatrix());
        if (match == null) {
            if (isOurRecipe(event.getRecipe())) {
                inv.setResult(null);
            }
            return;
        }
        if (ProgressionCraftGuard.denyIfGated(siegeService, ProgressionCraftGuard.crafter(inv), match.gateId, inv)) {
            return;
        }
        inv.setResult(match.result.get());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (!(event.getInventory() instanceof CraftingInventory inv)) {
            return;
        }
        Match match = match(inv.getMatrix());
        if (match == null) {
            if (isOurRecipe(event.getRecipe())) {
                event.setCancelled(true);
                inv.setResult(null);
            }
            return;
        }
        if (event.getWhoClicked() instanceof org.bukkit.entity.Player player
                && ProgressionCraftGuard.denyIfGated(siegeService, player, match.gateId, inv)) {
            event.setCancelled(true);
            return;
        }
        consumeMatchedRune(inv, match.runeKind);
        event.setCurrentItem(match.result.get());
    }

    private void consumeMatchedRune(CraftingInventory inv, int runeKind) {
        ItemStack[] matrix = inv.getMatrix();
        for (int i = 0; i < matrix.length; i++) {
            ItemStack stack = matrix[i];
            if (stack == null || stack.getType().isAir()) {
                continue;
            }
            boolean ok = switch (runeKind) {
                case 1 -> siegeService.getItems().isManaCrystal(stack);
                case 2 -> siegeService.getItems().isManaGem(stack);
                case 3 -> siegeService.getItems().isManaStone(stack);
                case 4 -> siegeService.getItems().isManaRune(stack);
                default -> false;
            };
            if (!ok) {
                continue;
            }
            if (stack.getAmount() <= 1) {
                matrix[i] = null;
            } else {
                stack.setAmount(stack.getAmount() - 1);
            }
            inv.setMatrix(matrix);
            return;
        }
    }

    private Match match(ItemStack[] matrix) {
        if (matrix == null || matrix.length < 9) {
            return null;
        }
        Match m;
        if ((m = matchRaidWarBanner(matrix)) != null) return m;
        if ((m = matchRaidFlag(matrix)) != null) return m;
        if ((m = matchBoomstick(matrix)) != null) return m;
        if ((m = matchSledge(matrix)) != null) return m;
        if ((m = matchAcid(matrix)) != null) return m;
        if ((m = matchExplosive(matrix)) != null) return m;
        if ((m = matchBoilingOil(matrix)) != null) return m;
        if ((m = matchGateBrace(matrix)) != null) return m;
        if ((m = matchRepairWand(matrix)) != null) return m;
        if ((m = matchBatteringRam(matrix)) != null) return m;
        if ((m = matchCastleGate(matrix)) != null) return m;
        if ((m = matchLargeRam(matrix)) != null) return m;
        if ((m = matchCoreBreaker(matrix)) != null) return m;
        return null;
    }

    private Match matchBoomstick(ItemStack[] m) {
        Counts c = count(m);
        if (c.gunpowder >= 2 && c.paper >= 1 && c.flint >= 1 && c.shard && c.extras == 0 && c.nonEmpty == 5) {
            return new Match("boomstick", 1, () -> tool(SiegeToolType.BOOMSTICK));
        }
        return null;
    }

    private Match matchSledge(ItemStack[] m) {
        Counts c = count(m);
        if (c.ironAxe >= 1 && c.iron >= 1 && c.stick >= 1 && c.shard && c.extras == 0 && c.nonEmpty == 4) {
            return new Match("sledge", 1, () -> tool(SiegeToolType.SLEDGE));
        }
        return null;
    }

    private Match matchAcid(ItemStack[] m) {
        Counts c = count(m);
        if (c.honey >= 1 && c.spiderEye >= 1 && c.glassBottle >= 1 && c.shard && c.extras == 0 && c.nonEmpty == 4) {
            return new Match("acid", 1, () -> tool(SiegeToolType.ACID));
        }
        return null;
    }

    private Match matchExplosive(ItemStack[] m) {
        Counts c = count(m);
        if (c.tnt >= 1 && c.gunpowder >= 2 && c.shard && c.extras == 0 && c.nonEmpty == 4) {
            return new Match("explosive", 1, () -> tool(SiegeToolType.EXPLOSIVE));
        }
        return null;
    }

    private Match matchBoilingOil(ItemStack[] m) {
        Counts c = count(m);
        if (c.cauldron >= 1 && c.magmaCream >= 1 && c.coal >= 1 && c.shard && c.extras == 0 && c.nonEmpty == 4) {
            return new Match("boiling_oil", 1, () -> tool(SiegeToolType.BOILING_OIL));
        }
        return null;
    }

    private Match matchGateBrace(ItemStack[] m) {
        Counts c = count(m);
        if (c.ironBars >= 4 && c.ironBlock >= 1 && c.seal && c.extras == 0 && c.nonEmpty == 6) {
            return new Match("gate_brace", 2, () -> tool(SiegeToolType.GATE_BRACE));
        }
        return null;
    }

    private Match matchRepairWand(ItemStack[] m) {
        Counts c = count(m);
        if (c.stick >= 1 && c.goldNugget >= 1 && c.vanillaAmethyst >= 1 && c.shard && c.extras == 0 && c.nonEmpty == 4) {
            return new Match("repair_wand_1", 1, () -> siegeService.getItems().createRepairWand(1));
        }
        return null;
    }

    private Match matchRaidWarBanner(ItemStack[] m) {
        Counts c = count(m);
        if (c.whiteBanner >= 1 && c.redDye >= 1 && c.blackDye >= 1 && c.bone >= 1 && c.extras == 0 && c.nonEmpty == 4) {
            return new Match("raid_war_banner", 0, () -> siegeService.getItems().createRaidWarBanner());
        }
        return null;
    }

    private Match matchRaidFlag(ItemStack[] m) {
        Counts c = count(m);
        if (c.stick < 1 || c.banner < 1 || c.extras > 0) {
            return null;
        }
        if (c.elder && c.netherStar >= 1 && c.nonEmpty == 4) {
            return new Match("raid_flag_5", 4, () -> siegeService.getItems().createRaidFlag(5));
        }
        if (c.elder && c.netherStar == 0 && c.nonEmpty == 3) {
            return new Match("raid_flag_4", 4, () -> siegeService.getItems().createRaidFlag(4));
        }
        if (c.glyph && c.nonEmpty == 3) {
            return new Match("raid_flag_3", 3, () -> siegeService.getItems().createRaidFlag(3));
        }
        if (c.seal && c.nonEmpty == 3) {
            return new Match("raid_flag_2", 2, () -> siegeService.getItems().createRaidFlag(2));
        }
        if (c.shard && c.nonEmpty == 3) {
            return new Match("raid_flag_1", 1, () -> siegeService.getItems().createRaidFlag(1));
        }
        return null;
    }

    private Match matchBatteringRam(ItemStack[] m) {
        if (isOakLog(m[0]) && isIron(m[1]) && isOakLog(m[2])
                && isOakLog(m[3]) && siegeService.getItems().isManaCrystal(m[4]) && isOakLog(m[5])
                && isOakLog(m[6]) && isIron(m[7]) && isOakLog(m[8])) {
            return new Match("battering_ram", 1, () -> tool(SiegeToolType.BATTERING_RAM));
        }
        return null;
    }

    private Match matchCastleGate(ItemStack[] m) {
        if (isIron(m[0]) && isIron(m[1]) && isIron(m[2])
                && isIron(m[3]) && isType(m[4], Material.IRON_DOOR) && isIron(m[5])
                && isIron(m[6]) && siegeService.getItems().isManaCrystal(m[7]) && isIron(m[8])) {
            return new Match("castle_gate", 1, () -> tool(SiegeToolType.CASTLE_GATE));
        }
        return null;
    }

    private Match matchLargeRam(ItemStack[] m) {
        // L B L / B G B / L B L
        if (isOakLog(m[0]) && isIronBlock(m[1]) && isOakLog(m[2])
                && isIronBlock(m[3]) && siegeService.getItems().isManaStone(m[4]) && isIronBlock(m[5])
                && isOakLog(m[6]) && isIronBlock(m[7]) && isOakLog(m[8])) {
            return new Match("large_battering_ram", 3, () -> tool(SiegeToolType.LARGE_BATTERING_RAM));
        }
        return null;
    }

    private Match matchCoreBreaker(ItemStack[] m) {
        if (isEmpty(m[0]) && isIron(m[1]) && isEmpty(m[2])
                && isIron(m[3]) && siegeService.getItems().isManaCrystal(m[4]) && isIron(m[5])
                && isEmpty(m[6]) && isStick(m[7]) && isEmpty(m[8])) {
            return new Match("core_breaker_1", 1, () -> siegeService.getItems().createCoreBreaker(1));
        }
        return null;
    }

    private Counts count(ItemStack[] matrix) {
        Counts c = new Counts();
        for (ItemStack stack : matrix) {
            if (stack == null || stack.getType().isAir()) {
                continue;
            }
            c.nonEmpty++;
            Material type = stack.getType();
            int amt = stack.getAmount();
            if (type == Material.GUNPOWDER) {
                c.gunpowder += amt;
            } else if (type == Material.PAPER) {
                c.paper += amt;
            } else if (type == Material.FLINT) {
                c.flint += amt;
            } else if (type == Material.IRON_AXE) {
                c.ironAxe += amt;
            } else if (type == Material.IRON_INGOT) {
                c.iron += amt;
            } else if (type == Material.STICK) {
                c.stick += amt;
            } else if (type == Material.HONEY_BOTTLE) {
                c.honey += amt;
            } else if (type == Material.SPIDER_EYE) {
                c.spiderEye += amt;
            } else if (type == Material.GLASS_BOTTLE) {
                c.glassBottle += amt;
            } else if (type == Material.TNT) {
                c.tnt += amt;
            } else if (type == Material.CAULDRON) {
                c.cauldron += amt;
            } else if (type == Material.MAGMA_CREAM) {
                c.magmaCream += amt;
            } else if (type == Material.COAL || type == Material.CHARCOAL) {
                c.coal += amt;
            } else if (type == Material.IRON_BARS) {
                c.ironBars += amt;
            } else if (type == Material.IRON_BLOCK) {
                c.ironBlock += amt;
            } else if (type == Material.GOLD_NUGGET) {
                c.goldNugget += amt;
            } else if (type == Material.NETHER_STAR) {
                c.netherStar += amt;
            } else if (type == Material.WHITE_BANNER) {
                c.whiteBanner += amt;
                c.banner += amt;
            } else if (type.name().endsWith("_BANNER")) {
                c.banner += amt;
            } else if (type == Material.RED_DYE) {
                c.redDye += amt;
            } else if (type == Material.BLACK_DYE) {
                c.blackDye += amt;
            } else if (type == Material.BONE) {
                c.bone += amt;
            } else if (siegeService.getItems().isManaRune(stack)) {
                c.elder = true;
            } else if (siegeService.getItems().isManaStone(stack)) {
                c.glyph = true;
            } else if (siegeService.getItems().isManaGem(stack)) {
                c.seal = true;
            } else if (siegeService.getItems().isManaCrystal(stack)) {
                c.shard = true;
            } else if (type == Material.AMETHYST_SHARD) {
                c.vanillaAmethyst += amt;
            } else {
                c.extras++;
            }
        }
        return c;
    }

    private static boolean isEmpty(ItemStack s) {
        return s == null || s.getType().isAir();
    }

    private static boolean isType(ItemStack s, Material mat) {
        return s != null && s.getType() == mat;
    }

    private static boolean isIron(ItemStack s) {
        return isType(s, Material.IRON_INGOT);
    }

    private static boolean isIronBlock(ItemStack s) {
        return isType(s, Material.IRON_BLOCK);
    }

    private static boolean isOakLog(ItemStack s) {
        return isType(s, Material.OAK_LOG);
    }

    private static boolean isStick(ItemStack s) {
        return isType(s, Material.STICK);
    }

    private boolean isOurRecipe(Recipe recipe) {
        return recipe instanceof Keyed keyed && keys.containsValue(keyed.getKey());
    }

    private record Match(String gateId, int runeKind, Supplier<ItemStack> result) {
    }

    private static final class Counts {
        int gunpowder, paper, flint, ironAxe, iron, stick, honey, spiderEye, glassBottle, tnt;
        int cauldron, magmaCream, coal, ironBars, ironBlock, goldNugget, vanillaAmethyst, netherStar;
        int whiteBanner, redDye, blackDye, bone;
        int extras, nonEmpty;
        boolean shard, seal, glyph, elder;
        int banner;
    }
}
