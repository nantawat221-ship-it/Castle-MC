package com.customore.siege.guard;

import com.customore.CustomOrePlugin;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/**
 * Place Hire Token in own claim → spawn a Castle Guard at that location.
 * Always registered; no-ops with a clear message when Citizens / guards are unavailable.
 */
public final class HireTokenListener implements Listener {

    private final CustomOrePlugin plugin;

    public HireTokenListener(CustomOrePlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlaceToken(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Player player = event.getPlayer();
        ItemStack item = player.getInventory().getItemInMainHand();
        if (!plugin.getSiegeItems().isHireToken(item)) {
            return;
        }
        event.setCancelled(true);

        CastleGuardService guards = plugin.getCastleGuardService();
        if (guards == null || Bukkit.getPluginManager().getPlugin("Citizens") == null
                || !guards.isCitizensReady()) {
            player.sendMessage(ChatColor.RED + "Citizens is required to hire Castle Guards.");
            return;
        }

        Block clicked = event.getClickedBlock();
        if (clicked == null) {
            return;
        }
        Location place = clicked.getRelative(event.getBlockFace()).getLocation();
        String error = guards.tryHire(player, place);
        if (error != null) {
            player.sendMessage(error);
            return;
        }
        consumeOne(player, item);
        player.sendMessage(ChatColor.GREEN + "Castle Guard hired. Right-click to manage.");
    }

    private static void consumeOne(Player player, ItemStack item) {
        int amount = item.getAmount();
        if (amount <= 1) {
            player.getInventory().setItemInMainHand(null);
        } else {
            item.setAmount(amount - 1);
        }
    }
}
