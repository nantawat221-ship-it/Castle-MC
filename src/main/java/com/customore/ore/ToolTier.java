package com.customore.ore;

import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;

import java.util.Locale;

/**
 * Vanilla-like dig times for custom ores (diamond ore reference, hardness 3):
 * hand 15s, wood 7.5s, stone 3.75s, iron 0.75s, diamond 0.6s, netherite 0.5s, gold 1.25s
 * Drops only if pickaxe tier &gt;= min-tier.
 */
public enum ToolTier {
    NONE(0, 1.0f),
    WOOD(1, 2.0f),
    STONE(2, 4.0f),
    IRON(3, 6.0f),
    DIAMOND(4, 8.0f),
    NETHERITE(5, 9.0f),
    GOLD(2, 12.0f);

    private final int level;
    private final float speed;

    ToolTier(int level, float speed) {
        this.level = level;
        this.speed = speed;
    }

    public int getLevel() {
        return level;
    }

    public float getSpeed() {
        return speed;
    }

    public static ToolTier fromConfig(String name) {
        try {
            return ToolTier.valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (Exception ex) {
            return IRON;
        }
    }

    public static ToolTier of(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return NONE;
        }
        Material type = item.getType();
        if (!isPickaxe(item)) {
            return NONE;
        }
        String name = type.name();
        if (name.startsWith("WOODEN_") || name.startsWith("WOOD_")) {
            return WOOD;
        }
        if (name.startsWith("STONE_")) {
            return STONE;
        }
        if (name.startsWith("IRON_")) {
            return IRON;
        }
        if (name.startsWith("DIAMOND_")) {
            return DIAMOND;
        }
        if (name.startsWith("NETHERITE_")) {
            return NETHERITE;
        }
        if (name.startsWith("GOLDEN_") || name.startsWith("GOLD_")) {
            return GOLD;
        }
        return NONE;
    }

    public static boolean isPickaxe(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return false;
        }
        Material type = item.getType();
        if (Tag.ITEMS_PICKAXES.isTagged(type)) {
            return true;
        }
        // Fallback if tag is missing on some forks
        String name = type.name();
        return name.endsWith("_PICKAXE");
    }

    /**
     * Dig time in seconds (vanilla ore formula).
     * No pickaxe / wrong tool type: hardness * 5 (very slow).
     * Any pickaxe: hardness * 1.5 / pickaxeSpeed (tier only affects drops).
     */
    public static float digSeconds(ItemStack tool, double hardness) {
        float h = (float) Math.max(0.1, hardness);

        if (!isPickaxe(tool)) {
            // Fist, sword, shovel, etc.
            return h * 5.0f;
        }

        ToolTier tier = of(tool);
        float speed = tier.getSpeed();
        int efficiency = tool.getEnchantmentLevel(Enchantment.EFFICIENCY);
        if (efficiency > 0) {
            speed += (efficiency * efficiency) + 1;
        }
        // Haste would multiply speed further; skip for now
        return h * 1.5f / Math.max(0.1f, speed);
    }

    public static boolean canHarvest(ItemStack tool, ToolTier required) {
        if (!isPickaxe(tool)) {
            return false;
        }
        return of(tool).getLevel() >= required.getLevel();
    }
}
