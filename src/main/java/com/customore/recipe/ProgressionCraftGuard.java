package com.customore.recipe;

import com.customore.siege.SiegeProgression;
import com.customore.siege.SiegeService;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.CraftingInventory;

import java.util.Locale;

/**
 * Applies optional progression gates to plugin-owned crafting recipes.
 */
final class ProgressionCraftGuard {

    private ProgressionCraftGuard() {
    }

    static Player crafter(CraftingInventory inventory) {
        for (HumanEntity viewer : inventory.getViewers()) {
            if (viewer instanceof Player player) {
                return player;
            }
        }
        return null;
    }

    static boolean denyIfGated(SiegeService siege, Player player, String gateId, CraftingInventory inventory) {
        if (siege == null || player == null || !siege.getConfig().isProgressionEnabled()) {
            return false;
        }
        SiegeProgression.Gate gate = siege.getConfig().progressionGate(gateId).orElse(null);
        if (gate == null || SiegeProgression.meetsGate(siege, player, gate)) {
            return false;
        }
        inventory.setResult(null);
        player.sendMessage("Requires " + runeName(gate.minRune()) + " + Core T" + gate.minCoreTier() + "+");
        return true;
    }

    private static String runeName(String runeId) {
        return switch (runeId.toLowerCase(Locale.ROOT)) {
            case "rune_shard", "mana_crystal", "crystal", "shard" -> "Rune Shard";
            case "rune_seal", "mana_gem", "gem", "seal" -> "Rune Seal";
            case "rune_glyph", "mana_stone", "stone", "glyph" -> "Rune Glyph";
            case "elder_rune", "mana_rune", "rune", "elder" -> "Elder Rune";
            default -> runeId;
        };
    }
}
