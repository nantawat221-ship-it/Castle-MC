package com.customore.siege;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class SiegeCoreMenu {

    private static final int MENU_SIZE = 54;

    // Custom model data for PAPER menu icons (resource pack)
    private static final int CMD_STATUS = 5101;
    private static final int CMD_MANA = 5102;
    private static final int CMD_PERIMETER = 5103;
    private static final int CMD_UPGRADE = 5104;
    private static final int CMD_MOVE = 5105;
    private static final int CMD_TRANSFER = 5106;
    private static final int CMD_LEAVE = 5107;
    private static final int CMD_DECONSTRUCT = 5108;
    private static final int CMD_CONFIRM = 5109;
    private static final int CMD_CANCEL = 5110;
    private static final int CMD_BACK = 5111;
    private static final int CMD_MAX_TIER = 5112;

    // Spaced double-chest layout
    private static final int SLOT_INFO = 11;
    private static final int SLOT_CORE = 13;
    private static final int SLOT_FUEL = 15;
    private static final int SLOT_PERIMETER = 29;
    private static final int SLOT_UPGRADE = 33;
    private static final int SLOT_MOVE = 38;
    private static final int SLOT_TRANSFER = 40;
    private static final int SLOT_LEAVE = 42;
    private static final int SLOT_DECONSTRUCT = 42;
    private static final int SLOT_ADMIN = 49;
    private static final int CONFIRM_YES = 29;
    private static final int CONFIRM_NO = 33;
    private static final int TRANSFER_BACK = 49;
    private static final int ADMIN_RESET = 29;
    private static final int ADMIN_BACK = 33;

    private final SiegeService siegeService;

    public SiegeCoreMenu(SiegeService siegeService) {
        this.siegeService = siegeService;
    }

    private Inventory createMenu(SiegeCore core, SiegeCoreMenuType type, String title, NamedTextColor color) {
        SiegeCoreMenuHolder holder = new SiegeCoreMenuHolder(core.getId(), type);
        Inventory inventory = Bukkit.createInventory(holder, MENU_SIZE, Component.text(title, color));
        holder.attach(inventory);
        return inventory;
    }

    private Inventory createMenu(SiegeCore core, SiegeCoreMenuType type, String title) {
        return createMenu(core, type, title, NamedTextColor.GOLD);
    }

    public void openMain(Player player, SiegeCore core) {
        Inventory inventory = createMenu(core, SiegeCoreMenuType.MAIN, "Castle Core");
        fillEmpty(inventory);
        inventory.setItem(SLOT_INFO, infoItem(player, core));
        inventory.setItem(SLOT_CORE, coreIcon(core));
        inventory.setItem(SLOT_FUEL, icon(CMD_MANA,
                ChatColor.AQUA + "Rune Shard Storage",
                List.of(
                        ChatColor.GRAY + "Members can add or remove shards",
                        ChatColor.GRAY + "1 shard = " + ChatColor.WHITE
                                + siegeService.getConfig().getMinutesPerCrystal() + " minutes",
                        ChatColor.GRAY + "Stock: " + ChatColor.WHITE + siegeService.formatCrystalStock(core),
                        ChatColor.GRAY + "Time left: " + ChatColor.AQUA
                                + SiegeHologramService.formatDuration(siegeService.totalUpkeepMillisRemaining(core)),
                        "",
                        ChatColor.YELLOW + "Click to open"
                )
        ));
        inventory.setItem(SLOT_PERIMETER, icon(CMD_PERIMETER,
                ChatColor.GREEN + "Show Perimeter",
                List.of(
                        ChatColor.GRAY + "Square claim: " + ChatColor.WHITE + siegeService.radius(core) + " blocks",
                        ChatColor.GRAY + "Green outline lasts 10 seconds",
                        "",
                        ChatColor.YELLOW + "Click to display"
                )
        ));

        boolean leader = core.getLeader().equals(player.getUniqueId());
        long lockLeft = siegeService.moveLockRemainingMillis(core);
        String lockLabel = lockLeft > 0
                ? ChatColor.RED + "Locked " + SiegeHologramService.formatDuration(lockLeft)
                : ChatColor.GREEN + "Ready";
        if (leader) {
            inventory.setItem(SLOT_UPGRADE, upgradeButton(player, core));
            boolean canMove = siegeService.canDeconstruct(core) && core.getState() != CoreState.DECAYED;
            inventory.setItem(SLOT_MOVE, icon(CMD_MOVE,
                    ChatColor.AQUA + "Move Core",
                    List.of(
                            ChatColor.GRAY + "Pick up this castle as an item",
                            ChatColor.GRAY + "Keeps tier, members, and runes",
                            ChatColor.GRAY + "Unlocks " + ChatColor.WHITE
                                    + (siegeService.getConfig().getRaidIdleMillis() / 1000L)
                                    + "s after last raid damage",
                            canMove ? ChatColor.GREEN + "Ready to move" : lockLabel,
                            "",
                            canMove
                                    ? ChatColor.YELLOW + "Click to pick up"
                                    : ChatColor.DARK_GRAY + "Unavailable"
                    )
            ));
            inventory.setItem(SLOT_TRANSFER, icon(CMD_TRANSFER,
                    ChatColor.GOLD + "Transfer Leadership",
                    List.of(
                            ChatColor.GRAY + "Give leadership to a member",
                            core.getMembers().isEmpty()
                                    ? ChatColor.DARK_GRAY + "No members to promote"
                                    : ChatColor.YELLOW + "Click to choose a member"
                    )
            ));
            boolean canDeconstruct = siegeService.canDeconstruct(core);
            inventory.setItem(SLOT_DECONSTRUCT, icon(CMD_DECONSTRUCT,
                    ChatColor.RED + "Deconstruct Core",
                    List.of(
                            ChatColor.GRAY + "Remove this Castle Core safely",
                            ChatColor.GRAY + "Same lockout as move / raid idle",
                            canDeconstruct
                                    ? ChatColor.GREEN + "No recent raid damage"
                                    : lockLabel,
                            "",
                            canDeconstruct
                                    ? ChatColor.YELLOW + "Click to confirm"
                                    : ChatColor.DARK_GRAY + "Unavailable"
                    )
            ));
        } else {
            inventory.setItem(SLOT_LEAVE, icon(CMD_LEAVE,
                    ChatColor.YELLOW + "Leave Core",
                    List.of(
                            ChatColor.GRAY + "End your attunement",
                            "",
                            ChatColor.YELLOW + "Click to leave"
                    )
            ));
        }

        if (player.hasPermission("customore.admin")) {
            inventory.setItem(SLOT_ADMIN, adminResetIcon(core));
        }

        player.openInventory(inventory);
    }

    public void openAdminReset(Player player, SiegeCore core) {
        Inventory inventory = createMenu(core, SiegeCoreMenuType.ADMIN_RESET, "Admin: Reset Raid", NamedTextColor.RED);
        fillEmpty(inventory);
        inventory.setItem(SLOT_INFO, adminStatusItem(core));
        inventory.setItem(ADMIN_RESET, icon(CMD_CONFIRM,
                ChatColor.GREEN + "Reset Raid / DOWNED",
                List.of(
                        ChatColor.GRAY + "Clears DOWNED loot window",
                        ChatColor.GRAY + "Clears active RAID flag",
                        ChatColor.GRAY + "Clears move/deconstruct lockout",
                        ChatColor.GRAY + "Removes core & chest glow",
                        "",
                        ChatColor.YELLOW + "Click to reset"
                )
        ));
        inventory.setItem(ADMIN_BACK, icon(CMD_CANCEL,
                ChatColor.RED + "Cancel",
                List.of(
                        siegeService.isMember(core, player.getUniqueId())
                                ? ChatColor.GRAY + "Return to core menu"
                                : ChatColor.GRAY + "Close"
                )
        ));
        player.openInventory(inventory);
    }

    public void openTransferMenu(Player player, SiegeCore core) {
        Inventory inventory = createMenu(core, SiegeCoreMenuType.TRANSFER_LEADER, "Transfer Leadership");
        fillEmpty(inventory);
        inventory.setItem(TRANSFER_BACK, icon(CMD_BACK,
                ChatColor.YELLOW + "Back",
                List.of(ChatColor.GRAY + "Return to core menu")
        ));
        int[] memberSlots = {20, 22, 24, 29, 31, 33};
        int index = 0;
        for (UUID memberId : core.getMembers()) {
            if (index >= memberSlots.length) {
                break;
            }
            inventory.setItem(memberSlots[index++], memberHead(memberId));
        }
        if (core.getMembers().isEmpty()) {
            inventory.setItem(22, icon(CMD_CANCEL,
                    ChatColor.RED + "No members",
                    List.of(ChatColor.GRAY + "Invite someone first")
            ));
        }
        player.openInventory(inventory);
    }

    public void openDeconstructConfirm(Player player, SiegeCore core) {
        Inventory inventory = createMenu(core, SiegeCoreMenuType.DECONSTRUCT_CONFIRM, "Confirm Deconstruct", NamedTextColor.RED);
        fillEmpty(inventory);
        inventory.setItem(CONFIRM_YES, icon(CMD_CONFIRM,
                ChatColor.GREEN + "Yes, deconstruct",
                List.of(ChatColor.GRAY + "This cannot be undone")
        ));
        inventory.setItem(CONFIRM_NO, icon(CMD_CANCEL,
                ChatColor.RED + "Cancel",
                List.of(ChatColor.GRAY + "Return to core menu")
        ));
        player.openInventory(inventory);
    }

    public boolean isMenuInventory(Inventory inventory) {
        return inventory.getHolder() instanceof SiegeCoreMenuHolder;
    }

    public void handleClick(Player player, Inventory inventory, int slot) {
        if (!(inventory.getHolder() instanceof SiegeCoreMenuHolder holder)) {
            return;
        }
        SiegeCore core = siegeService.getCore(holder.getCoreId()).orElse(null);
        if (core == null) {
            player.closeInventory();
            player.sendMessage(ChatColor.RED + "This Castle Core no longer exists.");
            return;
        }

        boolean member = siegeService.isMember(core, player.getUniqueId());
        boolean admin = player.hasPermission("customore.admin");
        if (!member && !admin) {
            player.closeInventory();
            player.sendMessage(ChatColor.RED + "You are not attuned to this core.");
            return;
        }

        if (holder.getType() == SiegeCoreMenuType.ADMIN_RESET) {
            if (!admin) {
                player.closeInventory();
                return;
            }
            handleAdminClick(player, core, slot);
            return;
        }
        if (!member) {
            if (admin && slot == SLOT_ADMIN) {
                openAdminReset(player, core);
            }
            return;
        }

        if (holder.getType() == SiegeCoreMenuType.DECONSTRUCT_CONFIRM) {
            handleConfirmClick(player, core, slot);
            return;
        }
        if (holder.getType() == SiegeCoreMenuType.TRANSFER_LEADER) {
            handleTransferClick(player, core, slot, inventory);
            return;
        }
        handleMainClick(player, core, slot);
    }

    private void handleMainClick(Player player, SiegeCore core, int slot) {
        if (slot == SLOT_ADMIN && player.hasPermission("customore.admin")) {
            openAdminReset(player, core);
            return;
        }
        switch (slot) {
            case SLOT_FUEL -> {
                player.closeInventory();
                siegeService.openCrystalStorage(player, core);
            }
            case SLOT_PERIMETER -> {
                siegeService.showPerimeter(core, player);
                player.sendMessage(ChatColor.GREEN + "Claim perimeter shown for 10 seconds.");
            }
            case SLOT_UPGRADE -> {
                if (!core.getLeader().equals(player.getUniqueId())) {
                    return;
                }
                handleUpgrade(player, core);
            }
            case SLOT_MOVE -> {
                if (!core.getLeader().equals(player.getUniqueId())) {
                    return;
                }
                handleMove(player, core);
            }
            case SLOT_TRANSFER -> {
                if (!core.getLeader().equals(player.getUniqueId())) {
                    return;
                }
                if (core.getMembers().isEmpty()) {
                    player.sendMessage(ChatColor.RED + "Invite a member before transferring leadership.");
                    return;
                }
                openTransferMenu(player, core);
            }
            case SLOT_DECONSTRUCT -> {
                if (core.getLeader().equals(player.getUniqueId())) {
                    if (!siegeService.canDeconstruct(core)) {
                        long left = siegeService.moveLockRemainingMillis(core);
                        player.sendMessage(ChatColor.RED + "Move/deconstruct locked for "
                                + SiegeHologramService.formatDuration(left)
                                + " after raid damage.");
                        return;
                    }
                    openDeconstructConfirm(player, core);
                } else {
                    player.closeInventory();
                    if (siegeService.leave(player)) {
                        player.sendMessage(ChatColor.YELLOW + "You left the Castle Core.");
                    }
                }
            }
            default -> {
            }
        }
    }

    private void handleAdminClick(Player player, SiegeCore core, int slot) {
        if (slot == ADMIN_BACK) {
            if (siegeService.isMember(core, player.getUniqueId())) {
                openMain(player, core);
            } else {
                player.closeInventory();
            }
            return;
        }
        if (slot != ADMIN_RESET) {
            return;
        }
        if (!siegeService.adminResetRaid(core)) {
            player.sendMessage(ChatColor.YELLOW + "Nothing to reset (no raid / DOWNED / lockout).");
            openAdminReset(player, core);
            return;
        }
        player.sendMessage(ChatColor.GREEN + "Admin reset: raid/DOWNED/lockout cleared → "
                + core.getState().name() + ".");
        if (siegeService.isMember(core, player.getUniqueId())) {
            openMain(player, core);
        } else {
            openAdminReset(player, core);
        }
    }

    private void handleConfirmClick(Player player, SiegeCore core, int slot) {
        if (slot == CONFIRM_NO) {
            openMain(player, core);
            return;
        }
        if (slot != CONFIRM_YES) {
            return;
        }
        if (!core.getLeader().equals(player.getUniqueId()) || !siegeService.canDeconstruct(core)) {
            player.closeInventory();
            player.sendMessage(ChatColor.RED + "Deconstruct is no longer available.");
            return;
        }
        player.closeInventory();
        siegeService.removeCore(core, true);
        player.sendMessage(ChatColor.YELLOW + "Castle Core deconstructed.");
    }

    private void handleTransferClick(Player player, SiegeCore core, int slot, Inventory inventory) {
        if (slot == TRANSFER_BACK) {
            openMain(player, core);
            return;
        }
        if (!core.getLeader().equals(player.getUniqueId())) {
            player.closeInventory();
            player.sendMessage(ChatColor.RED + "Only the leader can transfer leadership.");
            return;
        }
        ItemStack clicked = inventory.getItem(slot);
        if (clicked == null || clicked.getType() != Material.PLAYER_HEAD || !clicked.hasItemMeta()) {
            return;
        }
        String rawId = clicked.getItemMeta().getPersistentDataContainer().get(
                new org.bukkit.NamespacedKey(siegeService.getPlugin(), "transfer_target"),
                org.bukkit.persistence.PersistentDataType.STRING
        );
        if (rawId == null) {
            return;
        }
        UUID targetId;
        try {
            targetId = UUID.fromString(rawId);
        } catch (IllegalArgumentException ex) {
            return;
        }
        if (!core.getMembers().contains(targetId)) {
            player.sendMessage(ChatColor.RED + "That member is no longer in this castle.");
            openMain(player, core);
            return;
        }
        String newLeaderName = name(targetId);
        if (!siegeService.transferLeadership(player, targetId)) {
            player.sendMessage(ChatColor.RED + "Failed to transfer leadership.");
            return;
        }
        player.closeInventory();
        player.sendMessage(ChatColor.GOLD + "Leadership transferred to " + ChatColor.WHITE + newLeaderName + ChatColor.GOLD + ".");
        Player newLeader = Bukkit.getPlayer(targetId);
        if (newLeader != null && newLeader.isOnline()) {
            newLeader.sendMessage(ChatColor.GOLD + "You are now the leader of the Castle Core.");
        }
    }

    private void handleMove(Player player, SiegeCore core) {
        SiegeService.MovePickupResult result = siegeService.pickupCoreForMove(player, core);
        if (result == SiegeService.MovePickupResult.SUCCESS) {
            player.closeInventory();
            player.sendMessage(ChatColor.AQUA + "Castle Core packed into a portable item.");
            player.sendMessage(ChatColor.GRAY + "Place it elsewhere to relocate your claim.");
        } else if (result == SiegeService.MovePickupResult.NOT_LEADER) {
            player.sendMessage(ChatColor.RED + "Only the leader can move the core.");
        } else if (result == SiegeService.MovePickupResult.DECAYED) {
            player.sendMessage(ChatColor.RED + "Restore rune shards before moving.");
        } else if (result == SiegeService.MovePickupResult.DAMAGED_RECENTLY) {
            player.sendMessage(ChatColor.RED + "Move locked for "
                    + SiegeHologramService.formatDuration(siegeService.moveLockRemainingMillis(core))
                    + " after raid damage.");
        } else if (result == SiegeService.MovePickupResult.INVENTORY_FULL) {
            player.sendMessage(ChatColor.RED + "Clear inventory space for the Portable Castle Core.");
        }
    }

    private void handleUpgrade(Player player, SiegeCore core) {
        CoreTier next = core.getTier().next();
        SiegeService.UpgradeResult result = siegeService.upgradeCore(player, core);
        if (result == SiegeService.UpgradeResult.SUCCESS) {
            player.sendMessage(ChatColor.GOLD + "Castle Core upgraded to "
                    + ChatColor.WHITE + core.getTier().displayName()
                    + ChatColor.GOLD + " (Tier " + core.getTier().toNumber() + ").");
            player.sendMessage(ChatColor.GRAY + "Claim radius is now "
                    + ChatColor.WHITE + siegeService.radius(core) + " blocks.");
            openMain(player, core);
        } else if (result == SiegeService.UpgradeResult.MAX_TIER) {
            player.sendMessage(ChatColor.YELLOW + "This Castle Core is already at maximum tier.");
        } else if (result == SiegeService.UpgradeResult.DECAYED) {
            player.sendMessage(ChatColor.RED + "Restore rune shards before upgrading.");
        } else if (result == SiegeService.UpgradeResult.NOT_ENOUGH_CRYSTALS) {
            CoreUpgradeCost cost = next == null
                    ? new CoreUpgradeCost(CoreUpgradeCost.RUNE_SHARD, 0)
                    : siegeService.getConfig().upgradeCostTo(next);
            player.sendMessage(ChatColor.RED + "Need " + cost.amount() + " "
                    + "full " + cost.displayName() + "(s) in your inventory to upgrade.");
        } else if (result == SiegeService.UpgradeResult.OVERLAP) {
            player.sendMessage(ChatColor.RED + "Upgrade blocked: expanded claim would overlap another core.");
        } else if (result == SiegeService.UpgradeResult.NOT_LEADER) {
            player.sendMessage(ChatColor.RED + "Only the leader can upgrade the core.");
        }
    }

    private ItemStack upgradeButton(Player player, SiegeCore core) {
        CoreTier next = core.getTier().next();
        if (next == null) {
            return icon(CMD_MAX_TIER, ChatColor.LIGHT_PURPLE + "Maximum Tier", List.of(
                    ChatColor.GRAY + "Current: " + ChatColor.WHITE + core.getTier().displayName()
                            + " (Tier " + core.getTier().toNumber() + ")",
                    ChatColor.DARK_GRAY + "No further upgrades"
            ));
        }
        CoreUpgradeCost cost = siegeService.getConfig().upgradeCostTo(next);
        int stock = siegeService.countFullUpgradeRunes(player, cost);
        int newRadius = siegeService.getConfig().radiusFor(next, core.getAttunedCount());
        boolean enough = stock >= cost.amount();
        boolean space = siegeService.canExpandClaim(core, next);
        List<String> lore = new ArrayList<>();
        lore.add(ChatColor.GRAY + "Current: " + ChatColor.WHITE + core.getTier().displayName()
                + " (Tier " + core.getTier().toNumber() + ")");
        lore.add(ChatColor.GRAY + "Next: " + ChatColor.WHITE + next.displayName()
                + " (Tier " + next.toNumber() + ")");
        lore.add(ChatColor.GRAY + "Claim: " + ChatColor.WHITE + siegeService.radius(core)
                + " -> " + newRadius + " blocks");
        lore.add(ChatColor.GRAY + "Cost: " + ChatColor.LIGHT_PURPLE + cost.amount() + " full "
                + cost.displayName() + "(s) in your inventory");
        lore.add(ChatColor.GRAY + "Available: " + (enough ? ChatColor.GREEN : ChatColor.RED) + stock);
        if (!space) {
            lore.add(ChatColor.RED + "Blocked: would overlap another claim");
        }
        lore.add("");
        lore.add(enough && space && core.getState() != CoreState.DECAYED
                ? ChatColor.YELLOW + "Click to upgrade"
                : ChatColor.DARK_GRAY + "Unavailable");
        return icon(CMD_UPGRADE, ChatColor.AQUA + "Upgrade Core", lore);
    }

    private ItemStack infoItem(Player viewer, SiegeCore core) {
        List<String> lore = new ArrayList<>();
        lore.add(ChatColor.GRAY + "Tier: " + ChatColor.WHITE + core.getTier().displayName()
                + " (" + core.getTier().toNumber() + "/5)");
        lore.add(ChatColor.GRAY + "State: " + ChatColor.WHITE + core.getState().name());
        if (core.getState() == CoreState.ONLINE || core.getState() == CoreState.OFFLINE) {
            boolean offlineDef = siegeService.usesOfflineDefense(core);
            lore.add(ChatColor.GRAY + "Defense: " + (offlineDef
                    ? ChatColor.GOLD + "OFFLINE (2x HP)"
                    : ChatColor.GREEN + "ONLINE (1x HP)"));
            lore.add(ChatColor.GRAY + "Online members: " + ChatColor.WHITE
                    + siegeService.onlineMembers(core));
        }
        if (siegeService.isRaidActive(core)) {
            lore.add(ChatColor.RED + "Raid: ACTIVE");
        }
        long lock = siegeService.moveLockRemainingMillis(core);
        if (lock > 0) {
            lore.add(ChatColor.GOLD + "Move lock: " + ChatColor.WHITE
                    + SiegeHologramService.formatDuration(lock));
        }
        lore.add(ChatColor.GRAY + "Claim: " + ChatColor.WHITE + siegeService.radius(core) + " block square");
        lore.add(ChatColor.GRAY + "Crystals: " + ChatColor.WHITE + siegeService.formatCrystalStock(core));
        lore.add(ChatColor.GRAY + "Members: " + ChatColor.WHITE
                + core.getAttunedCount() + "/" + siegeService.getConfig().getMaxMembers());
        lore.add("");
        lore.add(ChatColor.GOLD + "Leader: " + ChatColor.WHITE + name(core.getLeader()));
        for (UUID memberId : core.getMembers()) {
            lore.add(ChatColor.YELLOW + "Member: " + ChatColor.WHITE + name(memberId));
        }
        if (core.getLeader().equals(viewer.getUniqueId())) {
            lore.add("");
            lore.add(ChatColor.DARK_GRAY + "Use /csi siege invite <player>");
        }
        return icon(CMD_STATUS, ChatColor.AQUA + "Core Status", lore);
    }

    private ItemStack coreIcon(SiegeCore core) {
        ItemStack item = new ItemStack(Material.HEART_OF_THE_SEA);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.GOLD + "Castle Core");
            meta.setLore(List.of(
                    ChatColor.GRAY + core.getTier().displayName() + " (Tier " + core.getTier().toNumber() + ")",
                    ChatColor.DARK_GRAY + core.getWorldName() + " @ "
                            + core.getX() + ", " + core.getY() + ", " + core.getZ()
            ));
            meta.setCustomModelData(5000 + core.getTier().toNumber());
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack memberHead(UUID playerId) {
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        ItemMeta meta = head.getItemMeta();
        if (meta instanceof org.bukkit.inventory.meta.SkullMeta skull) {
            OfflinePlayer offline = Bukkit.getOfflinePlayer(playerId);
            skull.setOwningPlayer(offline);
            skull.setDisplayName(ChatColor.GOLD + name(playerId));
            skull.setLore(List.of(
                    ChatColor.GRAY + "Click to make this player the leader",
                    ChatColor.DARK_GRAY + "You will become a member"
            ));
            skull.getPersistentDataContainer().set(
                    new org.bukkit.NamespacedKey(siegeService.getPlugin(), "transfer_target"),
                    org.bukkit.persistence.PersistentDataType.STRING,
                    playerId.toString()
            );
            head.setItemMeta(skull);
        }
        return head;
    }

    private ItemStack adminResetIcon(SiegeCore core) {
        List<String> lore = new ArrayList<>();
        lore.add(ChatColor.DARK_RED + "Admin only");
        lore.add(ChatColor.GRAY + "State: " + ChatColor.WHITE + core.getState().name());
        lore.add(ChatColor.GRAY + "Raid: " + ChatColor.WHITE
                + (siegeService.isRaidActive(core) ? "ACTIVE" : "idle"));
        long lock = siegeService.moveLockRemainingMillis(core);
        lore.add(ChatColor.GRAY + "Move lock: " + ChatColor.WHITE
                + (lock > 0 ? SiegeHologramService.formatDuration(lock) : "none"));
        lore.add("");
        lore.add(ChatColor.YELLOW + "Click to open reset menu");
        return icon(CMD_CONFIRM, ChatColor.RED + "Admin: Reset Raid", lore);
    }

    private ItemStack adminStatusItem(SiegeCore core) {
        List<String> lore = new ArrayList<>();
        lore.add(ChatColor.GRAY + "Tier: " + ChatColor.WHITE + core.getTier().displayName());
        lore.add(ChatColor.GRAY + "State: " + ChatColor.WHITE + core.getState().name());
        if (core.getState() == CoreState.DOWNED) {
            lore.add(ChatColor.GOLD + "DOWNED left: " + ChatColor.WHITE
                    + SiegeHologramService.formatDuration(
                    Math.max(0L, core.getDownedUntil() - System.currentTimeMillis())));
        }
        lore.add(ChatColor.GRAY + "Raid flag: " + ChatColor.WHITE
                + (core.getRaidStartedAt() > 0 ? "set" : "clear"));
        lore.add(ChatColor.GRAY + "Raid active: " + ChatColor.WHITE
                + (siegeService.isRaidActive(core) ? "yes" : "no"));
        long lock = siegeService.moveLockRemainingMillis(core);
        lore.add(ChatColor.GRAY + "Move/deconstruct lock: " + ChatColor.WHITE
                + (lock > 0 ? SiegeHologramService.formatDuration(lock) : "none"));
        lore.add(ChatColor.DARK_GRAY + "Idle window: "
                + (siegeService.getConfig().getRaidIdleMillis() / 1000L) + "s");
        return icon(CMD_STATUS, ChatColor.AQUA + "Raid Status", lore);
    }

    private static ItemStack icon(int customModelData, String name, List<String> lore) {
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            meta.setLore(lore);
            meta.setCustomModelData(customModelData);
            item.setItemMeta(meta);
        }
        return item;
    }

    private static void fillEmpty(Inventory inventory) {
        ItemStack pane = SiegeGuiIcons.blank();
        for (int i = 0; i < inventory.getSize(); i++) {
            inventory.setItem(i, pane.clone());
        }
    }

    private static String name(UUID playerId) {
        OfflinePlayer offline = Bukkit.getOfflinePlayer(playerId);
        return offline.getName() == null ? playerId.toString().substring(0, 8) : offline.getName();
    }
}
