package com.customore.siege.guard;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Guard management GUI: mode, equip, home, patrol, dismiss.
 */
public final class GuardSettingsMenu {

    private static final int SIZE = 27;

    static final int SLOT_MODE = 10;
    static final int SLOT_EQUIP = 12;
    static final int SLOT_HOME = 14;
    static final int SLOT_PATROL = 16;
    static final int SLOT_DISMISS = 22;
    static final int SLOT_INFO = 4;

    // Equipment layout (6 slots)
    static final int EQUIP_HELMET = 10;
    static final int EQUIP_CHEST = 12;
    static final int EQUIP_LEGS = 14;
    static final int EQUIP_BOOTS = 16;
    static final int EQUIP_MAIN = 20;
    static final int EQUIP_OFF = 24;
    static final int EQUIP_BACK = 22;

    static final int[] EQUIP_SLOTS = {
            EQUIP_HELMET, EQUIP_CHEST, EQUIP_LEGS, EQUIP_BOOTS, EQUIP_MAIN, EQUIP_OFF
    };

    private final CastleGuardService service;

    public GuardSettingsMenu(CastleGuardService service) {
        this.service = service;
    }

    public void openMain(Player player, CastleGuard guard) {
        GuardSettingsMenuHolder holder = new GuardSettingsMenuHolder(guard.getId(), GuardSettingsMenuHolder.Type.MAIN);
        Inventory inv = Bukkit.createInventory(holder, SIZE, Component.text("Castle Guard", NamedTextColor.GOLD));
        holder.attach(inv);
        fillEmpty(inv);

        inv.setItem(SLOT_INFO, icon(Material.NAME_TAG, ChatColor.GOLD + guard.getName(), List.of(
                ChatColor.GRAY + "Mode: " + ChatColor.WHITE + guard.getMode().displayName(),
                ChatColor.GRAY + "HP: " + ChatColor.WHITE
                        + (int) Math.ceil(guard.getCurrentHp()) + "/" + (int) Math.ceil(guard.getMaxHp()),
                ChatColor.GRAY + "Patrol points: " + ChatColor.WHITE + guard.getPatrolPoints().size(),
                "",
                ChatColor.DARK_GRAY + "Right-click the guard to reopen"
        )));
        inv.setItem(SLOT_MODE, icon(Material.IRON_SWORD, ChatColor.YELLOW + "Combat Mode", List.of(
                ChatColor.GRAY + "Current: " + ChatColor.WHITE + guard.getMode().displayName(),
                ChatColor.GRAY + "Click to cycle:",
                ChatColor.WHITE + "Melee → Ranged → Hold → Patrol"
        )));
        inv.setItem(SLOT_EQUIP, icon(Material.CHEST, ChatColor.AQUA + "Equipment", List.of(
                ChatColor.GRAY + "Armor + main / off hand",
                ChatColor.GRAY + "Custom siege weapons OK",
                ChatColor.DARK_GRAY + "Placeables / engines blocked",
                "",
                ChatColor.YELLOW + "Click to open"
        )));
        inv.setItem(SLOT_HOME, icon(Material.RED_BED, ChatColor.GREEN + "Set Home", List.of(
                ChatColor.GRAY + "Home = respawn & hold point",
                ChatColor.GRAY + "Must stay inside your claim",
                "",
                ChatColor.YELLOW + "Click, then right-click a block"
        )));
        inv.setItem(SLOT_PATROL, icon(Material.COMPASS, ChatColor.LIGHT_PURPLE + "Patrol Points", List.of(
                ChatColor.GRAY + "Points: " + ChatColor.WHITE + guard.getPatrolPoints().size(),
                ChatColor.YELLOW + "Click: " + ChatColor.WHITE + "add point (next block click)",
                ChatColor.YELLOW + "Shift-click: " + ChatColor.WHITE + "clear all points"
        )));
        boolean raid = service.isRaidActiveFor(guard);
        inv.setItem(SLOT_DISMISS, icon(Material.BARRIER, ChatColor.RED + "Dismiss Guard", List.of(
                ChatColor.GRAY + "Returns 1× Hire Token",
                raid ? ChatColor.RED + "Blocked during raid" : ChatColor.YELLOW + "Click to dismiss"
        )));

        player.openInventory(inv);
    }

    public void openEquip(Player player, CastleGuard guard) {
        GuardSettingsMenuHolder holder = new GuardSettingsMenuHolder(guard.getId(), GuardSettingsMenuHolder.Type.EQUIP);
        Inventory inv = Bukkit.createInventory(holder, SIZE, Component.text("Guard Equipment", NamedTextColor.AQUA));
        holder.attach(inv);
        fillEmpty(inv);

        String[] labels = {"Helmet", "Chestplate", "Leggings", "Boots", "Main Hand", "Off Hand"};
        Material[] placeholders = {
                Material.LEATHER_HELMET, Material.LEATHER_CHESTPLATE, Material.LEATHER_LEGGINGS,
                Material.LEATHER_BOOTS, Material.IRON_SWORD, Material.SHIELD
        };
        for (int i = 0; i < EQUIP_SLOTS.length; i++) {
            ItemStack equipped = guard.getEquipSlot(i);
            if (equipped != null && !equipped.getType().isAir()) {
                inv.setItem(EQUIP_SLOTS[i], equipped.clone());
            } else {
                inv.setItem(EQUIP_SLOTS[i], icon(placeholders[i], ChatColor.GRAY + labels[i], List.of(
                        ChatColor.DARK_GRAY + "Empty — place an item here",
                        ChatColor.DARK_GRAY + "Siege placeables are blocked"
                )));
            }
        }
        inv.setItem(EQUIP_BACK, icon(Material.ARROW, ChatColor.YELLOW + "Back", List.of(
                ChatColor.GRAY + "Return to guard settings"
        )));
        player.openInventory(inv);
    }

    public void handleClick(Player player, GuardSettingsMenuHolder holder, int slot, boolean shift) {
        CastleGuard guard = service.getGuard(holder.getGuardId()).orElse(null);
        if (guard == null) {
            player.closeInventory();
            return;
        }
        if (holder.getType() == GuardSettingsMenuHolder.Type.EQUIP) {
            handleEquipClick(player, holder, guard, slot);
            return;
        }
        if (holder.getType() != GuardSettingsMenuHolder.Type.MAIN) {
            return;
        }
        if (slot == SLOT_MODE) {
            GuardMode next = switch (guard.getMode()) {
                case MELEE -> GuardMode.RANGED;
                case RANGED -> GuardMode.HOLD;
                case HOLD -> GuardMode.PATROL;
                case PATROL -> GuardMode.MELEE;
            };
            guard.setMode(next);
            service.applyMode(guard);
            service.markDirty();
            player.sendMessage(ChatColor.GREEN + "Guard mode: " + ChatColor.WHITE + next.displayName());
            openMain(player, guard);
        } else if (slot == SLOT_EQUIP) {
            openEquip(player, guard);
        } else if (slot == SLOT_HOME) {
            service.beginSetHome(player.getUniqueId(), guard.getId());
            player.closeInventory();
            player.sendMessage(ChatColor.YELLOW + "Right-click a block in your claim to set the guard's home.");
        } else if (slot == SLOT_PATROL) {
            if (shift) {
                guard.getPatrolPoints().clear();
                service.markDirty();
                player.sendMessage(ChatColor.GREEN + "Patrol points cleared.");
                openMain(player, guard);
            } else {
                service.beginAddPatrol(player.getUniqueId(), guard.getId());
                player.closeInventory();
                player.sendMessage(ChatColor.YELLOW + "Right-click a block in your claim to add a patrol point.");
            }
        } else if (slot == SLOT_DISMISS) {
            if (service.isRaidActiveFor(guard)) {
                player.sendMessage(ChatColor.RED + "Cannot dismiss guards during a raid.");
                return;
            }
            player.closeInventory();
            if (service.dismissGuard(player, guard)) {
                player.sendMessage(ChatColor.GREEN + "Guard dismissed. Hire Token returned.");
            } else {
                player.sendMessage(ChatColor.RED + "Could not dismiss guard.");
            }
        }
    }

    private void handleEquipClick(Player player, GuardSettingsMenuHolder holder, CastleGuard guard, int slot) {
        if (slot == EQUIP_BACK) {
            // Persist equipment from open inventory before leaving
            syncEquipFromInventory(holder.getInventory(), guard);
            service.applyEquipment(guard);
            service.markDirty();
            openMain(player, guard);
            return;
        }
        int equipIndex = equipIndexOf(slot);
        if (equipIndex < 0) {
            return;
        }
        // Cursor swap handled by GuardListener (allowing inventory clicks on equip slots)
    }

    public void syncEquipFromInventory(Inventory inv, CastleGuard guard) {
        if (inv == null || guard == null) {
            return;
        }
        for (int i = 0; i < EQUIP_SLOTS.length; i++) {
            ItemStack stack = inv.getItem(EQUIP_SLOTS[i]);
            if (stack == null || stack.getType().isAir() || isPlaceholder(stack)) {
                guard.setEquipSlot(i, null);
            } else if (service.isEquippable(stack)) {
                guard.setEquipSlot(i, stack.clone());
            }
        }
    }

    public static int equipIndexOf(int slot) {
        for (int i = 0; i < EQUIP_SLOTS.length; i++) {
            if (EQUIP_SLOTS[i] == slot) {
                return i;
            }
        }
        return -1;
    }

    public static boolean isPlaceholder(ItemStack stack) {
        if (stack == null || !stack.hasItemMeta() || !stack.getItemMeta().hasLore()) {
            return false;
        }
        List<String> lore = stack.getItemMeta().getLore();
        if (lore == null) {
            return false;
        }
        for (String line : lore) {
            if (line != null && line.contains("Empty — place an item here")) {
                return true;
            }
        }
        return false;
    }

    private static void fillEmpty(Inventory inv) {
        ItemStack pane = icon(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < inv.getSize(); i++) {
            if (inv.getItem(i) == null) {
                inv.setItem(i, pane);
            }
        }
    }

    private static ItemStack icon(Material material, String name, List<String> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            meta.setLore(new ArrayList<>(lore));
            item.setItemMeta(meta);
        }
        return item;
    }

    public CastleGuardService getService() {
        return service;
    }

    public UUID guardIdOf(GuardSettingsMenuHolder holder) {
        return holder.getGuardId();
    }
}
