package com.customore.siege.guard;

import com.customore.CustomOrePlugin;
import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.npc.NPC;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.projectiles.ProjectileSource;

import java.util.Optional;

/**
 * Damage, death, interact GUI, friendly fire, and equipment GUI handling.
 */
public final class GuardListener implements Listener {

    private final CustomOrePlugin plugin;
    private final CastleGuardService guards;

    public GuardListener(CustomOrePlugin plugin, CastleGuardService guards) {
        this.plugin = plugin;
        this.guards = guards;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        Entity victim = event.getEntity();
        Entity damager = event.getDamager();

        CastleGuard victimGuard = findGuard(victim).orElse(null);
        if (victimGuard != null) {
            if (guards.isFriendly(victimGuard, damager)) {
                event.setCancelled(true);
                return;
            }
            double amount = event.getFinalDamage();
            event.setDamage(0.01);
            guards.damageGuard(victimGuard, amount, damager);
            return;
        }

        CastleGuard attackerGuard = findGuard(resolveDamagerEntity(damager)).orElse(null);
        if (attackerGuard != null && guards.isFriendly(attackerGuard, victim)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(EntityDeathEvent event) {
        LivingEntity entity = event.getEntity();
        CastleGuard guard = findGuard(entity).orElse(null);
        if (guard == null) {
            return;
        }
        event.getDrops().clear();
        event.setDroppedExp(0);
        if (!guard.isDead()) {
            guards.damageGuard(guard, guard.getCurrentHp() + 1.0, entity.getKiller());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractGuard(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        CastleGuard guard = findGuard(event.getRightClicked()).orElse(null);
        if (guard == null) {
            return;
        }
        event.setCancelled(true);
        guards.openSettings(event.getPlayer(), guard);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSetLocation(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        if (event.getClickedBlock() == null) {
            return;
        }
        Player player = event.getPlayer();
        Optional<java.util.UUID> homeOpt = guards.takePendingHome(player.getUniqueId());
        if (homeOpt.isPresent()) {
            event.setCancelled(true);
            CastleGuard guard = guards.getGuard(homeOpt.get()).orElse(null);
            if (guard != null) {
                guards.setHome(player, guard, event.getClickedBlock().getLocation());
            }
            return;
        }
        Optional<java.util.UUID> patrolOpt = guards.takePendingPatrol(player.getUniqueId());
        if (patrolOpt.isPresent()) {
            event.setCancelled(true);
            CastleGuard guard = guards.getGuard(patrolOpt.get()).orElse(null);
            if (guard != null) {
                guards.addPatrolPoint(player, guard, event.getClickedBlock().getLocation());
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMenuClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (!(event.getInventory().getHolder() instanceof GuardSettingsMenuHolder holder)) {
            return;
        }
        if (holder.getType() == GuardSettingsMenuHolder.Type.MAIN) {
            event.setCancelled(true);
            if (event.getClickedInventory() == event.getView().getTopInventory()) {
                guards.getMenu().handleClick(player, holder, event.getSlot(), event.isShiftClick());
            }
            return;
        }
        if (holder.getType() == GuardSettingsMenuHolder.Type.EQUIP) {
            Inventory top = event.getView().getTopInventory();
            if (event.getClickedInventory() == top) {
                int slot = event.getSlot();
                if (slot == GuardSettingsMenu.EQUIP_BACK) {
                    event.setCancelled(true);
                    guards.getMenu().handleClick(player, holder, slot, false);
                    return;
                }
                int equipIndex = GuardSettingsMenu.equipIndexOf(slot);
                if (equipIndex < 0) {
                    event.setCancelled(true);
                    return;
                }
                ItemStack cursor = event.getCursor();
                ItemStack current = event.getCurrentItem();
                if (GuardSettingsMenu.isPlaceholder(current)) {
                    event.setCurrentItem(null);
                }
                if (cursor != null && !cursor.getType().isAir() && !guards.isEquippable(cursor)) {
                    event.setCancelled(true);
                    player.sendMessage(ChatColor.RED + "Siege placeables and engines cannot be equipped.");
                }
                return;
            }
            if (event.isShiftClick()) {
                ItemStack current = event.getCurrentItem();
                if (current != null && !current.getType().isAir() && !guards.isEquippable(current)) {
                    event.setCancelled(true);
                    player.sendMessage(ChatColor.RED + "Siege placeables and engines cannot be equipped.");
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMenuDrag(InventoryDragEvent event) {
        if (!(event.getInventory().getHolder() instanceof GuardSettingsMenuHolder holder)) {
            return;
        }
        if (holder.getType() == GuardSettingsMenuHolder.Type.MAIN) {
            event.setCancelled(true);
            return;
        }
        if (holder.getType() == GuardSettingsMenuHolder.Type.EQUIP) {
            ItemStack cursor = event.getOldCursor();
            if (cursor != null && !cursor.getType().isAir() && !guards.isEquippable(cursor)) {
                for (int slot : event.getRawSlots()) {
                    if (slot < event.getView().getTopInventory().getSize()) {
                        event.setCancelled(true);
                        if (event.getWhoClicked() instanceof Player player) {
                            player.sendMessage(ChatColor.RED + "Siege placeables and engines cannot be equipped.");
                        }
                        return;
                    }
                }
            }
        }
    }

    @EventHandler
    public void onMenuClose(InventoryCloseEvent event) {
        if (!(event.getInventory().getHolder() instanceof GuardSettingsMenuHolder holder)) {
            return;
        }
        if (holder.getType() != GuardSettingsMenuHolder.Type.EQUIP) {
            return;
        }
        CastleGuard guard = guards.getGuard(holder.getGuardId()).orElse(null);
        if (guard == null) {
            return;
        }
        guards.getMenu().syncEquipFromInventory(event.getInventory(), guard);
        for (int i = 0; i < 6; i++) {
            ItemStack stack = guard.getEquipSlot(i);
            if (GuardSettingsMenu.isPlaceholder(stack)) {
                guard.setEquipSlot(i, null);
            } else if (stack != null && !guards.isEquippable(stack)) {
                guard.setEquipSlot(i, null);
            }
        }
        guards.applyEquipment(guard);
        guards.markDirty();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        guards.takePendingHome(event.getPlayer().getUniqueId());
        guards.takePendingPatrol(event.getPlayer().getUniqueId());
    }

    private Optional<CastleGuard> findGuard(Entity entity) {
        if (entity == null || Bukkit.getPluginManager().getPlugin("Citizens") == null) {
            return Optional.empty();
        }
        try {
            if (!CitizensAPI.hasImplementation()) {
                return Optional.empty();
            }
            NPC npc = CitizensAPI.getNPCRegistry().getNPC(entity);
            if (npc == null) {
                return Optional.empty();
            }
            return guards.getGuardByNpcId(npc.getId());
        } catch (Throwable ignored) {
            return Optional.empty();
        }
    }

    private static Entity resolveDamagerEntity(Entity damager) {
        if (damager instanceof Projectile projectile) {
            ProjectileSource src = projectile.getShooter();
            if (src instanceof Entity entity) {
                return entity;
            }
        }
        return damager;
    }
}
