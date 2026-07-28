package com.customore.listener;


import com.customore.siege.SiegeFeedback;
import com.customore.CustomOrePlugin;
import com.customore.ore.CustomPlaceCooldown;
import com.customore.ore.OreAgainstPlacer;
import com.customore.ore.OreDefinition;
import com.customore.ore.OreInteractDeny;
import com.customore.ore.OreTracker;
import com.customore.siege.SiegeCore;
import io.papermc.paper.event.player.PlayerPickBlockEvent;
import org.bukkit.GameMode;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.NotePlayEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class OreListener implements Listener {

    private final CustomOrePlugin plugin;

    public OreListener(CustomOrePlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Creative (and survival if already in inv) middle-click: give the custom block item
     * instead of a vanilla note block.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPickBlock(PlayerPickBlockEvent event) {
        Block block = event.getBlock();
        Optional<OreDefinition> oreOpt = plugin.getOreManager().findOreForBlock(block);
        if (oreOpt.isEmpty()) {
            return;
        }
        OreDefinition ore = oreOpt.get();
        Player player = event.getPlayer();
        PlayerInventory inv = player.getInventory();
        ItemStack pick = ore.createOreBlockItem(1);

        int source = findMatchingBlockSlot(inv, ore.getId());
        if (source < 0 && player.getGameMode() != GameMode.CREATIVE) {
            // Survival with no matching item — leave vanilla (empty) pick alone.
            return;
        }

        event.setCancelled(true);
        int target = event.getTargetSlot();
        if (source >= 0) {
            ItemStack from = inv.getItem(source);
            ItemStack into = inv.getItem(target);
            inv.setItem(target, from);
            inv.setItem(source, into);
        } else {
            inv.setItem(target, pick);
        }
        inv.setHeldItemSlot(target);
    }

    private static int findMatchingBlockSlot(PlayerInventory inv, String oreId) {
        if (inv == null || oreId == null) {
            return -1;
        }
        for (int i = 0; i < 36; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack == null || !stack.hasItemMeta()) {
                continue;
            }
            var pdc = stack.getItemMeta().getPersistentDataContainer();
            String id = pdc.get(OreDefinition.OreKeys.ORE_ID, org.bukkit.persistence.PersistentDataType.STRING);
            String kind = pdc.get(OreDefinition.OreKeys.ITEM_KIND, org.bukkit.persistence.PersistentDataType.STRING);
            if (oreId.equals(id) && "block".equals(kind)) {
                return i;
            }
        }
        return -1;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getClickedBlock() == null) {
            return;
        }

        Block clicked = event.getClickedBlock();
        if (plugin.getSiegeService() != null
                && (plugin.getSiegeService().findCoreBlock(clicked).isPresent()
                || plugin.getSiegeItems().isCoreBlock(clicked))) {
            return;
        }

        ItemStack item = event.getItem();
        boolean placingOre = item != null && plugin.getOreManager().isOreBlockItem(item);
        Player player = event.getPlayer();

        Optional<OreDefinition> clickedOre = plugin.getOreManager().findOreForBlock(clicked);

        if (clickedOre.isPresent() && event.getAction() == Action.RIGHT_CLICK_BLOCK) {
            // Let Castle Core / portable core / battering ram placement run (SiegeListener).
            if (item != null && plugin.getSiegeItems() != null
                    && (plugin.getSiegeItems().isCoreItem(item)
                    || plugin.getSiegeItems().isCatapultExplosive(item)
                    || plugin.getSiegeItems().readToolType(item).isPresent())) {
                return;
            }
            // Note-blocks eat vanilla placement unless sneaking; Paper also won't place
            // when interact-block is denied — place manually against the custom host.
            if (placingOre) {
                event.setCancelled(true);
                event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
                event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
                EquipmentSlot hand = event.getHand() == null ? EquipmentSlot.HAND : event.getHand();
                plugin.getOreManager().placeCustomBlockItem(player, clicked, event.getBlockFace(), item, hand);
                player.sendBlockChange(clicked.getLocation(), clickedOre.get().createBlockData());
                player.stopSound(org.bukkit.SoundCategory.RECORDS);
                return;
            }
            boolean allowPlace = item != null && OreAgainstPlacer.isPlaceableItem(item);
            if (allowPlace) {
                event.setCancelled(true);
                event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
                event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
                EquipmentSlot hand = event.getHand() == null ? EquipmentSlot.HAND : event.getHand();
                org.bukkit.util.Vector hit = null;
                try {
                    org.bukkit.Location point = event.getInteractionPoint();
                    if (point != null) {
                        hit = new org.bukkit.util.Vector(
                                point.getX() - clicked.getX(),
                                point.getY() - clicked.getY(),
                                point.getZ() - clicked.getZ());
                    }
                } catch (Throwable ignored) {
                    // Older API — face-only half inference still works.
                }
                OreAgainstPlacer.tryPlace(player, clicked, event.getBlockFace(), item, hand, hit);
                player.sendBlockChange(clicked.getLocation(), clickedOre.get().createBlockData());
                player.stopSound(org.bukkit.SoundCategory.RECORDS);
                return;
            }
            event.setCancelled(true);
            event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
            event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            OreInteractDeny.mark(player.getUniqueId());
            player.sendBlockChange(clicked.getLocation(), clickedOre.get().createBlockData());
            player.stopSound(org.bukkit.SoundCategory.RECORDS);
            player.stopSound(org.bukkit.SoundCategory.BLOCKS);
            plugin.getMiningService().abort(player);
            return;
        }

        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }

        if (clickedOre.isPresent()) {
            if (event.getAction() == Action.LEFT_CLICK_BLOCK && !placingOre
                    && player.getGameMode() != GameMode.CREATIVE) {
                event.setCancelled(true);
                plugin.getMiningService().beginDig(player, clicked, clickedOre.get());
                return;
            }
        }

        if (!placingOre || event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        event.setCancelled(true);
        event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
        EquipmentSlot hand = event.getHand() == null ? EquipmentSlot.HAND : event.getHand();
        plugin.getOreManager().placeCustomBlockItem(player, clicked, event.getBlockFace(), item, hand);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onSwing(PlayerAnimationEvent event) {
        if (event.getAnimationType() != PlayerAnimationType.ARM_SWING) {
            return;
        }

        Player player = event.getPlayer();

        if (OreInteractDeny.shouldCancelSwing(player.getUniqueId())) {
            event.setCancelled(true);
            return;
        }

        if (player.getGameMode() == GameMode.CREATIVE) {
            return;
        }

        Block target = player.getTargetBlockExact(5);
        if (target == null) {
            // Punching the tall Interaction above the barrier cell.
            tryBeginDisplayDig(player);
            return;
        }

        // Prefer Castle Core over ore recovery matches on the same note-block host.
        if (plugin.getSiegeService() != null && plugin.getCoreMiningService() != null) {
            Optional<SiegeCore> coreOpt = plugin.getSiegeService().findCoreBlock(target);
            if (coreOpt.isPresent()) {
                plugin.getCoreMiningService().continueDig(player, target, coreOpt.get());
                return;
            }
        }

        Optional<OreDefinition> ore = plugin.getOreManager().findOreForBlock(target);
        if (ore.isPresent()) {
            plugin.getMiningService().continueDig(player, target, ore.get());
            return;
        }
        tryBeginDisplayDig(player);
    }

    /** Left-click / swing on the runestone Interaction hitbox. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHitDisplay(org.bukkit.event.entity.EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player player)) {
            return;
        }
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) {
            return;
        }
        var displays = plugin.getRunestoneDisplayService();
        if (displays == null || !displays.isHitbox(event.getEntity())) {
            return;
        }
        event.setCancelled(true);
        Optional<Block> blockOpt = displays.blockFromEntity(event.getEntity());
        if (blockOpt.isEmpty()) {
            return;
        }
        Block block = blockOpt.get();
        Optional<OreDefinition> ore = plugin.getOreManager().findOreForBlock(block);
        if (ore.isEmpty() || !ore.get().usesDisplayHost()) {
            return;
        }
        if (!player.hasPermission("customore.mine")) {
            return;
        }
        plugin.getMiningService().beginDig(player, block, ore.get());
    }

    private void tryBeginDisplayDig(Player player) {
        var displays = plugin.getRunestoneDisplayService();
        if (displays == null) {
            return;
        }
        var hit = player.rayTraceEntities(5, true);
        if (hit == null || hit.getHitEntity() == null) {
            return;
        }
        if (!displays.isHitbox(hit.getHitEntity()) && !displays.isDisplay(hit.getHitEntity())) {
            return;
        }
        Optional<Block> blockOpt = displays.blockFromEntity(hit.getHitEntity());
        if (blockOpt.isEmpty()) {
            return;
        }
        Optional<OreDefinition> ore = plugin.getOreManager().findOreForBlock(blockOpt.get());
        if (ore.isEmpty() || !ore.get().usesDisplayHost()) {
            return;
        }
        plugin.getMiningService().continueDig(player, blockOpt.get(), ore.get());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.getMiningService().abort(event.getPlayer());
        if (plugin.getCoreMiningService() != null) {
            plugin.getCoreMiningService().abort(event.getPlayer());
        }
        CustomPlaceCooldown.clear(event.getPlayer());
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent event) {
        OreTracker.loadChunk(event.getChunk());
        if (plugin.getRunestoneDisplayService() != null) {
            plugin.getServer().getScheduler().runTask(plugin, () ->
                    plugin.getRunestoneDisplayService().ensureChunkVisuals(event.getChunk()));
        }
    }

    @EventHandler
    public void onChunkUnload(ChunkUnloadEvent event) {
        OreTracker.unloadChunk(event.getChunk());
    }

    @EventHandler
    public void onWorldUnload(WorldUnloadEvent event) {
        OreTracker.clearWorld(event.getWorld());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onNotePlay(NotePlayEvent event) {
        if (plugin.getOreManager().findOreForBlock(event.getBlock()).isPresent()
                || OreTracker.getOreId(event.getBlock()).isPresent()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPhysics(BlockPhysicsEvent event) {
        plugin.getHostBlockSync().handlePhysics(
                event.getBlock(),
                event.getSourceBlock(),
                () -> event.setCancelled(true)
        );
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlaceNear(BlockPlaceEvent event) {
        Block block = event.getBlock();
        if (!plugin.getHostBlockSync().nearTrackedOre(block)) {
            return;
        }
        plugin.getHostBlockSync().syncBlockAndNeighbors(block);
        plugin.getLightService().updateAround(block);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        Block block = event.getBlock();

        Optional<OreDefinition> oreOpt = plugin.getOreManager().findOreForBlock(block);
        if (oreOpt.isEmpty()) {
            Optional<String> tracked = OreTracker.getCachedOreId(
                    block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
            if (tracked.isEmpty()) {
                // Cheap: only schedule sync/light if a neighbor is a custom ore
                if (plugin.getHostBlockSync().nearTrackedOre(block)) {
                    plugin.getServer().getScheduler().runTask(plugin, () -> {
                        plugin.getHostBlockSync().syncBlockAndNeighbors(block);
                        plugin.getLightService().updateAround(block);
                    });
                }
                return;
            }
            oreOpt = plugin.getOreManager().getOre(tracked.get());
        }
        if (oreOpt.isEmpty()) {
            // Orphan tracker / stale mark — never let the note-block host drop vanilla
            if (OreTracker.getOreId(block).isPresent()) {
                event.setDropItems(false);
                event.setExpToDrop(0);
                OreTracker.unmark(block);
            }
            return;
        }

        OreDefinition ore = oreOpt.get();

        if (player.getGameMode() == GameMode.CREATIVE) {
            // Outsiders cannot creative-break claimed custom blocks either.
            if (plugin.getSiegeService() != null) {
                Optional<SiegeCore> claimOpt = plugin.getSiegeService().findClaimAt(block);
                if (claimOpt.isPresent()
                        && claimOpt.get().getState() != com.customore.siege.CoreState.DECAYED
                        && !plugin.getSiegeService().isMember(claimOpt.get(), player.getUniqueId())) {
                    event.setCancelled(true);
                    player.sendBlockChange(block.getLocation(), ore.createBlockData());
                    plugin.getMiningService().abort(player);
                    player.playSound(block.getLocation(), org.bukkit.Sound.BLOCK_ANVIL_LAND,
                            org.bukkit.SoundCategory.BLOCKS, 0.7f, 1.4f);
                    SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.plain("Need a ", SiegeFeedback.DENY), SiegeFeedback.label("siege tool")));
                    return;
                }
            }
            event.setDropItems(false);
            event.setExpToDrop(0);
            if (ore.usesDisplayHost() && plugin.getRunestoneDisplayService() != null) {
                plugin.getRunestoneDisplayService().removeVisual(block);
            }
            OreTracker.unmark(block);
            plugin.getMiningService().abort(player);
            block.setType(org.bukkit.Material.AIR, false);
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                plugin.getHostBlockSync().syncBlockAndNeighbors(block);
                plugin.getLightService().updateAround(block);
            });
            return;
        }

        event.setCancelled(true);
        event.setDropItems(false);
        event.setExpToDrop(0);
        player.sendBlockChange(block.getLocation(), ore.createBlockData());

        if (player.hasPermission("customore.mine")) {
            plugin.getMiningService().onClientFinishedEarly(player, block, ore);
        }
    }

    /**
     * Last resort: if something still breaks a custom host via vanilla
     * ({@code breakNaturally}, explosions, etc.), replace note-block drops.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockDropItems(BlockDropItemEvent event) {
        Block block = event.getBlock();
        Optional<OreDefinition> oreOpt = plugin.getOreManager().findOreForBlock(block);
        if (oreOpt.isEmpty()) {
            oreOpt = OreTracker.getOreId(block).flatMap(plugin.getOreManager()::getOre);
        }
        if (oreOpt.isEmpty()) {
            return;
        }
        OreDefinition ore = oreOpt.get();
        event.getItems().clear();
        OreTracker.unmark(block);
        ItemStack custom = ore.isDecorativeBlock()
                ? ore.createOreBlockItem(ore.getDropAmount())
                : plugin.getOreManager().createDropItem(ore, ore.getDropAmount());
        block.getWorld().dropItemNaturally(block.getLocation().add(0.5, 0.5, 0.5), custom);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        rewriteExplosionBlocks(event.blockList());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        rewriteExplosionBlocks(event.blockList());
    }

    /** Pull custom note-block hosts out of explode lists and break them with proper drops. */
    private void rewriteExplosionBlocks(List<Block> blocks) {
        if (blocks == null || blocks.isEmpty()) {
            return;
        }
        List<Block> custom = new ArrayList<>();
        for (Block block : blocks) {
            if (plugin.getOreManager().findOreForBlock(block).isPresent()
                    || OreTracker.getOreId(block).isPresent()) {
                custom.add(block);
            }
        }
        for (Block block : custom) {
            blocks.remove(block);
            plugin.getMiningService().breakCustomBlock(block, null, null);
        }
    }
}
