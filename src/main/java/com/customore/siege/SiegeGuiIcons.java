package com.customore.siege;

import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * Shared icons for siege GUIs (custom paper CMD 5101+ and glass-pane chrome).
 */
public final class SiegeGuiIcons {

    public static final int CMD_BLANK = 5114;
    public static final int CMD_SLOT = 5115;

    private SiegeGuiIcons() {
    }

    /** Invisible filler for empty menu slots (resource-pack paper). */
    public static ItemStack blank() {
        return paper(CMD_BLANK, " ", false);
    }

    /** Subtle dark craft-slot filler. */
    public static ItemStack slot() {
        return paper(CMD_SLOT, ChatColor.DARK_GRAY + "Empty", false);
    }

    /** Vanilla glass-pane filler for double-chest chrome. */
    public static ItemStack pane(Material material, String name) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name == null || name.isEmpty() ? " " : name);
            meta.setHideTooltip(name == null || name.isBlank() || name.equals(" "));
            item.setItemMeta(meta);
        }
        return item;
    }

    public static ItemStack filler() {
        return pane(Material.GRAY_STAINED_GLASS_PANE, " ");
    }

    public static ItemStack label(Material material, String name) {
        return pane(material, name);
    }

    public static boolean isFiller(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return true;
        }
        Material type = item.getType();
        if (type == Material.GRAY_STAINED_GLASS_PANE
                || type == Material.LIGHT_GRAY_STAINED_GLASS_PANE
                || type == Material.BLACK_STAINED_GLASS_PANE
                || type == Material.CYAN_STAINED_GLASS_PANE
                || type == Material.LIGHT_BLUE_STAINED_GLASS_PANE
                || type == Material.BLUE_STAINED_GLASS_PANE
                || type == Material.ORANGE_STAINED_GLASS_PANE
                || type == Material.YELLOW_STAINED_GLASS_PANE
                || type == Material.LIME_STAINED_GLASS_PANE
                || type == Material.WHITE_STAINED_GLASS_PANE) {
            return true;
        }
        if (type != Material.PAPER || !item.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null || !meta.hasCustomModelData()) {
            return false;
        }
        int cmd = meta.getCustomModelData();
        return cmd == CMD_BLANK || cmd == CMD_SLOT;
    }

    private static ItemStack paper(int cmd, String name, boolean showTooltip) {
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            meta.setCustomModelData(cmd);
            meta.setHideTooltip(!showTooltip);
            item.setItemMeta(meta);
        }
        return item;
    }
}
