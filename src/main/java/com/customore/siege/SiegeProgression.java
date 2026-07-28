package com.customore.siege;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.Locale;

/**
 * Stateless progression checks shared by future crafting, supply, and raid systems.
 */
public final class SiegeProgression {

    public record Gate(String minRune, int minCoreTier) {
        public Gate {
            minRune = minRune == null ? CoreUpgradeCost.RUNE_SHARD : minRune.trim().toLowerCase(Locale.ROOT);
            minCoreTier = Math.max(1, Math.min(5, minCoreTier));
        }
    }

    private SiegeProgression() {
    }

    public static int runeRank(String runeId) {
        if (runeId == null) {
            return 0;
        }
        return switch (runeId.trim().toLowerCase(Locale.ROOT)) {
            case CoreUpgradeCost.RUNE_SHARD, "mana_crystal", "crystal", "shard" -> 1;
            case CoreUpgradeCost.RUNE_SEAL, "mana_gem", "gem", "mana_orb", "orb", "seal" -> 2;
            case CoreUpgradeCost.RUNE_GLYPH, "mana_stone", "stone", "glyph" -> 3;
            case CoreUpgradeCost.ELDER_RUNE, "mana_rune", "rune", "elder" -> 4;
            default -> 0;
        };
    }

    public static int bestRuneRank(Player player) {
        if (player == null) {
            return 0;
        }
        int best = 0;
        for (ItemStack item : player.getInventory().getContents()) {
            best = Math.max(best, runeRank(item));
        }
        return Math.max(best, runeRank(player.getInventory().getItemInOffHand()));
    }

    public static int bestMemberCoreTier(SiegeService siege, Player player) {
        if (siege == null || player == null) {
            return 0;
        }
        int best = 0;
        for (SiegeCore core : siege.getCores().values()) {
            if (core.getState() == CoreState.DECAYED) {
                continue;
            }
            if (core.isAttuned(player.getUniqueId())) {
                best = Math.max(best, core.getTier().toNumber());
            }
        }
        return best;
    }

    public static boolean meetsGate(SiegeService siege, Player player, Gate gate) {
        if (siege == null || player == null || gate == null) {
            return false;
        }
        return bestRuneRank(siege.getConfig(), player) >= runeRank(gate.minRune())
                && bestMemberCoreTier(siege, player) >= gate.minCoreTier();
    }

    public static String playerBand(SiegeService siege, Player player) {
        if (siege == null || player == null) {
            return "early";
        }
        SiegeConfig config = siege.getConfig();
        for (String band : new String[]{"end", "late", "mid", "early"}) {
            Gate gate = config.progressionGate("band." + band).orElse(null);
            if (gate != null && meetsGate(siege, player, gate)) {
                return band;
            }
        }
        return "early";
    }

    private static int bestRuneRank(SiegeConfig config, Player player) {
        int best = 0;
        for (ItemStack item : player.getInventory().getContents()) {
            best = Math.max(best, runeRank(item, config));
        }
        return Math.max(best, runeRank(player.getInventory().getItemInOffHand(), config));
    }

    private static int runeRank(ItemStack item, SiegeConfig config) {
        if (item == null || item.getType().isAir() || config == null) {
            return 0;
        }
        if (config.isManaRune(item)) {
            return 4;
        }
        if (config.isManaStone(item)) {
            return 3;
        }
        if (config.isManaGem(item)) {
            return 2;
        }
        return config.isManaCrystal(item) ? 1 : 0;
    }

    private static int runeRank(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return 0;
        }
        String id = item.getItemMeta().getPersistentDataContainer().get(
                SiegeItems.Keys.SIEGE_ITEM_ID, PersistentDataType.STRING);
        return runeRank(id);
    }
}
