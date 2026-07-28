package com.customore.listener;

import com.customore.CustomOrePlugin;
import com.customore.ore.OreAgainstPlacer;
import com.customore.ore.OreDefinition;
import com.customore.ore.OreInteractDeny;
import com.customore.ore.OreTracker;
import com.customore.siege.CoreMiningService;
import com.customore.siege.SiegeCore;
import com.customore.siege.SiegeService;
import com.customore.siege.SiegeToolType;
import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerBlockPlacement;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerAcknowledgeBlockChanges;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.Optional;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Packet dig + right-click interception for custom ore note blocks and Castle Cores.
 * <p>
 * Must never throw from {@link #onPacketReceive}: PacketEvents disconnects players
 * with "invalid packet" when a listener throws (e.g. NoClassDefFoundError after jar hot-swap).
 */
public final class DigPacketListener implements PacketListener {

    private final CustomOrePlugin plugin;

    public DigPacketListener(CustomOrePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        // Hot-swapping the jar while the server runs closes the PluginClassLoader zip —
        // bail quietly instead of spamming (full restart required after jar replace).
        if (!plugin.isEnabled()) {
            return;
        }
        try {
            handlePacket(event);
        } catch (IllegalStateException ise) {
            String msg = ise.getMessage();
            if (msg != null && (msg.contains("zip file") || msg.contains("classloader"))) {
                return;
            }
            logPacketFailure(ise);
        } catch (NoClassDefFoundError | ExceptionInInitializerError linkage) {
            // Stale classloader after jar overwrite — ignore until restart.
        } catch (Throwable t) {
            // Never let exceptions reach PacketEvents — it kicks as "invalid packet".
            logPacketFailure(t);
        }
    }

    private void logPacketFailure(Throwable t) {
        try {
            plugin.getLogger().log(Level.WARNING, "Dig/interact packet handler failed", t);
        } catch (Throwable ignored) {
            // ignore logging failures
        }
    }

    private void handlePacket(PacketReceiveEvent event) {
        if (event.getPacketType() == PacketType.Play.Client.ANIMATION) {
            Player player = resolvePlayer(event);
            if (player != null && OreInteractDeny.shouldCancelSwing(player.getUniqueId())) {
                event.setCancelled(true);
            }
            if (player != null) {
                tryFireCatapultFromPacket(player);
                // Gate retrieve is sneak+left-click only (Bukkit LEFT_CLICK / hitbox attack).
                // Do not retrieve from ANIMATION — RMB use can swing the arm and pick up the door.
            }
            return;
        }
        if (event.getPacketType() == PacketType.Play.Client.USE_ITEM) {
            Player player = resolvePlayer(event);
            if (player != null) {
                // Do not cancel — offhand shield must raise for hold-zoom
                tryZoomCatapultFromPacket(player);
                tryPulseBraceHoldFromPacket(player);
            }
            return;
        }
        if (event.getPacketType() == PacketType.Play.Client.PLAYER_BLOCK_PLACEMENT) {
            Player player = resolvePlayer(event);
            if (player != null) {
                tryPulseBraceHoldFromPacket(player);
            }
            if (player != null && tryZoomCatapultFromPacket(player)) {
                return;
            }
            handlePlacement(event);
            return;
        }
        if (event.getPacketType() != PacketType.Play.Client.PLAYER_DIGGING) {
            return;
        }

        Player player = resolvePlayer(event);
        if (player == null) {
            return;
        }

        WrapperPlayClientPlayerDigging dig = new WrapperPlayClientPlayerDigging(event);
        DiggingAction action = dig.getAction();

        // F / swap-offhand
        if (action == DiggingAction.SWAP_ITEM_WITH_OFFHAND) {
            handleSiegeSwap(event, player);
            return;
        }

        if (action == DiggingAction.RELEASE_USE_ITEM) {
            tryReleaseCatapultZoom(player);
            return;
        }

        if (action != DiggingAction.START_DIGGING
                && action != DiggingAction.CANCELLED_DIGGING
                && action != DiggingAction.FINISHED_DIGGING) {
            return;
        }

        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) {
            return;
        }

        Vector3i pos = dig.getBlockPosition();
        UUID worldId = player.getWorld().getUID();
        String worldName = player.getWorld().getName();
        SiegeService siege = plugin.getSiegeService();
        // Castle cores always win over ore-tracker hits (stale marks on the same note block).
        boolean castleCore = siege != null
                && siege.isCorePosition(worldName, pos.getX(), pos.getY(), pos.getZ());
        Optional<String> oreId = castleCore
                ? Optional.empty()
                : OreTracker.getCachedOreId(worldId, pos.getX(), pos.getY(), pos.getZ());
        if (oreId.isEmpty() && !castleCore) {
            return;
        }

        // Only block the client "I finished breaking" packet.
        // Keep START/CANCELLED so release is detected reliably.
        if (action == DiggingAction.FINISHED_DIGGING) {
            event.setCancelled(true);
            acknowledge(event.getUser(), dig.getSequence());
        }

        DiggingAction finalAction = action;
        String finalOreId = oreId.orElse(null);
        boolean finalCastle = castleCore;
        int x = pos.getX();
        int y = pos.getY();
        int z = pos.getZ();
        UUID playerId = player.getUniqueId();

        plugin.getServer().getScheduler().runTask(plugin, () -> {
            try {
                Player online = Bukkit.getPlayer(playerId);
                if (online == null || !online.isOnline()) {
                    return;
                }
                if (finalOreId != null) {
                    handleOreDigOnMain(online, finalAction, finalOreId, x, y, z);
                } else if (finalCastle) {
                    handleCoreDigOnMain(online, finalAction, x, y, z);
                }
            } catch (Throwable t) {
                plugin.getLogger().log(Level.WARNING, "Dig handler failed on main thread", t);
            }
        });
    }

    /**
     * Block note-block tune / interact on custom ores.
     * Holding a placeable block or torch places it against the ore face.
     * <p>
     * Netty thread only cancels + acks; all plugin class work runs on the main thread
     * so a missing class cannot disconnect the player via PacketEvents.
     */
    private void handlePlacement(PacketReceiveEvent event) {
        Player player = resolvePlayer(event);
        if (player == null) {
            return;
        }

        WrapperPlayClientPlayerBlockPlacement place = new WrapperPlayClientPlayerBlockPlacement(event);
        Vector3i pos = place.getBlockPosition();
        Optional<String> oreId = OreTracker.getCachedOreId(
                player.getWorld().getUID(), pos.getX(), pos.getY(), pos.getZ());
        if (oreId.isEmpty()) {
            return;
        }

        // Always cancel so the note-block host never consumes the click.
        event.setCancelled(true);
        acknowledge(event.getUser(), place.getSequence());

        // Mark deny on the netty thread BEFORE the follow-up ANIMATION packet is processed.
        // Placeable / siege / custom-ore hands skip this so intentional swings still go through.
        if (!holdsInteractAllowedItem(player)) {
            OreInteractDeny.mark(player.getUniqueId());
        }

        BlockFace face = toBukkitFace(place.getFace());
        int x = pos.getX();
        int y = pos.getY();
        int z = pos.getZ();
        UUID playerId = player.getUniqueId();
        com.github.retrooper.packetevents.util.Vector3f cursor = place.getCursorPosition();
        double cx = cursor == null ? 0.5 : cursor.getX();
        double cy = cursor == null ? 0.5 : cursor.getY();
        double cz = cursor == null ? 0.5 : cursor.getZ();

        plugin.getServer().getScheduler().runTask(plugin, () -> {
            try {
                handlePlacementOnMain(playerId, x, y, z, face, cx, cy, cz);
            } catch (Throwable t) {
                plugin.getLogger().log(Level.WARNING, "Placement handler failed on main thread", t);
            }
        });
    }

    private void handlePlacementOnMain(UUID playerId, int x, int y, int z, BlockFace face,
                                       double cursorX, double cursorY, double cursorZ) {
        Player online = Bukkit.getPlayer(playerId);
        if (online == null || !online.isOnline()) {
            return;
        }
        Block against = online.getWorld().getBlockAt(x, y, z);
        if (!OreTracker.isTrackedCached(online.getWorld().getUID(), x, y, z)) {
            return;
        }

        ItemStack main = online.getInventory().getItemInMainHand();
        ItemStack off = online.getInventory().getItemInOffHand();

        if (passesPassthroughSiegeItem(main) || passesPassthroughSiegeItem(off)) {
            OreInteractDeny.clear(online.getUniqueId());
            refreshCustomBlock(online, against, x, y, z);
            online.stopSound(org.bukkit.SoundCategory.RECORDS);
            return;
        }

        ItemStack siegeItem = null;
        EquipmentSlot siegeHand = EquipmentSlot.HAND;
        if (isSiegeHostInteractItem(main)) {
            siegeItem = main;
            siegeHand = EquipmentSlot.HAND;
        } else if (isSiegeHostInteractItem(off)) {
            siegeItem = off;
            siegeHand = EquipmentSlot.OFF_HAND;
        }
        if (siegeItem != null) {
            OreInteractDeny.clear(online.getUniqueId());
            if (plugin.getSiegeListener() != null) {
                ItemStack live = siegeHand == EquipmentSlot.OFF_HAND
                        ? online.getInventory().getItemInOffHand()
                        : online.getInventory().getItemInMainHand();
                plugin.getSiegeListener().useToolAgainstBlock(online, against, face, live, siegeHand);
            }
            refreshCustomBlock(online, against, x, y, z);
            online.stopSound(org.bukkit.SoundCategory.RECORDS);
            return;
        }

        ItemStack placeItem = null;
        EquipmentSlot hand = EquipmentSlot.HAND;
        boolean customOreItem = false;
        if (plugin.getOreManager().isOreBlockItem(main)) {
            placeItem = main;
            hand = EquipmentSlot.HAND;
            customOreItem = true;
        } else if (plugin.getOreManager().isOreBlockItem(off)) {
            placeItem = off;
            hand = EquipmentSlot.OFF_HAND;
            customOreItem = true;
        } else if (OreAgainstPlacer.isPlaceableItem(main)) {
            placeItem = main;
            hand = EquipmentSlot.HAND;
        } else if (OreAgainstPlacer.isPlaceableItem(off)) {
            placeItem = off;
            hand = EquipmentSlot.OFF_HAND;
        }

        if (placeItem != null) {
            OreInteractDeny.clear(online.getUniqueId());
            ItemStack live = hand == EquipmentSlot.OFF_HAND
                    ? online.getInventory().getItemInOffHand()
                    : online.getInventory().getItemInMainHand();
            if (customOreItem) {
                plugin.getOreManager().placeCustomBlockItem(online, against, face, live, hand);
            } else if (OreAgainstPlacer.isPlaceableItem(live)
                    && !plugin.getOreManager().isOreBlockItem(live)) {
                OreAgainstPlacer.tryPlace(online, against, face, live, hand,
                        new org.bukkit.util.Vector(cursorX, cursorY, cursorZ));
            }
            refreshCustomBlock(online, against, x, y, z);
            online.stopSound(org.bukkit.SoundCategory.RECORDS);
            return;
        }

        // Empty-hand / non-placeable: deny note tune, keep client visuals in sync.
        OreInteractDeny.mark(online.getUniqueId());
        refreshCustomBlock(online, against, x, y, z);
        online.stopSound(org.bukkit.SoundCategory.RECORDS);
        online.stopSound(org.bukkit.SoundCategory.BLOCKS);
        plugin.getMiningService().abort(online);
        CoreMiningService coreMining = plugin.getCoreMiningService();
        if (coreMining != null) {
            coreMining.abort(online);
        }
    }

    /** True if either hand would place against / use a siege tool on a custom host. */
    private boolean holdsInteractAllowedItem(Player player) {
        ItemStack main = player.getInventory().getItemInMainHand();
        ItemStack off = player.getInventory().getItemInOffHand();
        if (passesPassthroughSiegeItem(main) || passesPassthroughSiegeItem(off)) {
            return true;
        }
        if (isSiegeHostInteractItem(main) || isSiegeHostInteractItem(off)) {
            return true;
        }
        if (plugin.getOreManager() != null
                && (plugin.getOreManager().isOreBlockItem(main)
                || plugin.getOreManager().isOreBlockItem(off))) {
            return true;
        }
        return OreAgainstPlacer.isPlaceableItem(main) || OreAgainstPlacer.isPlaceableItem(off);
    }

    private void refreshCustomBlock(Player player, Block block, int x, int y, int z) {
        Optional<OreDefinition> ore = plugin.getOreManager().findOreCached(
                player.getWorld().getUID(), x, y, z);
        if (ore.isEmpty()) {
            ore = plugin.getOreManager().findOreForBlock(block);
        }
        if (ore.isPresent()) {
            player.sendBlockChange(block.getLocation(), ore.get().createBlockData());
        } else {
            player.sendBlockChange(block.getLocation(), block.getBlockData());
        }
    }

    private boolean passesPassthroughSiegeItem(ItemStack item) {
        if (item == null || item.getType().isAir() || plugin.getSiegeItems() == null) {
            return false;
        }
        if (plugin.getSiegeItems().isCatapultExplosive(item)) {
            return true;
        }
        return plugin.getSiegeItems().readToolType(item)
                .filter(t -> t == SiegeToolType.BOOMSTICK
                        || t == SiegeToolType.EXPLOSIVE
                        || t == SiegeToolType.SLEDGE
                        || t == SiegeToolType.ACID)
                .isPresent();
    }

    private boolean isSiegeHostInteractItem(ItemStack item) {
        if (item == null || item.getType().isAir() || plugin.getSiegeItems() == null) {
            return false;
        }
        if (plugin.getSiegeItems().isCoreItem(item)) {
            return true;
        }
        return plugin.getSiegeItems().readToolType(item)
                .filter(t -> t == SiegeToolType.BATTERING_RAM
                        || t == SiegeToolType.LARGE_BATTERING_RAM
                        || t == SiegeToolType.REPAIR_WAND
                        || t == SiegeToolType.FLAME_DRILL
                        || t == SiegeToolType.SAPPER_CHARGE
                        || t == SiegeToolType.CATAPULT
                        || t == SiegeToolType.SIEGE_LADDER
                        || t == SiegeToolType.CASTLE_GATE
                        || t == SiegeToolType.GATE_BRACE)
                .isPresent();
    }

    /** If-else avoids enum-switch synthetic classes (fragile under jar hot-swap). */
    private static BlockFace toBukkitFace(com.github.retrooper.packetevents.protocol.world.BlockFace face) {
        if (face == null) {
            return BlockFace.UP;
        }
        String name = face.name();
        if ("DOWN".equals(name)) {
            return BlockFace.DOWN;
        }
        if ("UP".equals(name)) {
            return BlockFace.UP;
        }
        if ("NORTH".equals(name)) {
            return BlockFace.NORTH;
        }
        if ("SOUTH".equals(name)) {
            return BlockFace.SOUTH;
        }
        if ("WEST".equals(name)) {
            return BlockFace.WEST;
        }
        if ("EAST".equals(name)) {
            return BlockFace.EAST;
        }
        return BlockFace.UP;
    }

    private void handleOreDigOnMain(Player player, DiggingAction action, String oreId, int x, int y, int z) {
        World world = player.getWorld();
        Block block = world.getBlockAt(x, y, z);
        Optional<OreDefinition> oreOpt = plugin.getOreManager().getOre(oreId);
        if (oreOpt.isEmpty()
                || !OreTracker.isTrackedCached(world.getUID(), x, y, z)) {
            return;
        }

        OreDefinition ore = oreOpt.get();

        if (action == DiggingAction.START_DIGGING) {
            if (!player.hasPermission("customore.mine")) {
                player.sendBlockChange(block.getLocation(), block.getBlockData());
                return;
            }
            CoreMiningService coreMining = plugin.getCoreMiningService();
            if (coreMining != null) {
                coreMining.abort(player);
            }
            plugin.getMiningService().beginDig(player, block, ore);
        } else if (action == DiggingAction.CANCELLED_DIGGING) {
            plugin.getMiningService().onDigCancelled(player);
        } else if (action == DiggingAction.FINISHED_DIGGING) {
            plugin.getMiningService().onClientFinishedEarly(player, block, ore);
        }
    }

    private void handleCoreDigOnMain(Player player, DiggingAction action, int x, int y, int z) {
        SiegeService siege = plugin.getSiegeService();
        CoreMiningService coreMining = plugin.getCoreMiningService();
        if (siege == null || coreMining == null) {
            return;
        }
        Block block = player.getWorld().getBlockAt(x, y, z);
        Optional<SiegeCore> coreOpt = siege.findCoreBlock(block);
        if (coreOpt.isEmpty()) {
            return;
        }
        SiegeCore core = coreOpt.get();

        // Avoid enum-switch synthetic classes (fragile under plugin jar swaps / reloads).
        if (action == DiggingAction.START_DIGGING) {
            coreMining.beginDig(player, block, core);
        } else if (action == DiggingAction.CANCELLED_DIGGING) {
            coreMining.onDigCancelled(player);
        } else if (action == DiggingAction.FINISHED_DIGGING) {
            coreMining.onClientFinishedEarly(player, block, core);
        }
    }

    /** Left-click swing while aiming → fire. */
    private boolean tryFireCatapultFromPacket(Player player) {
        try {
            if (plugin.getSiegeListener() == null) {
                return false;
            }
            var catapult = plugin.getSiegeListener().getCatapultService();
            if (catapult == null || !catapult.isAiming(player.getUniqueId())) {
                return false;
            }
            Bukkit.getScheduler().runTask(plugin, () -> catapult.tryFireIfCharging(player));
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Right-click use-item while aiming → refresh hold-zoom (do not cancel packet). */
    private boolean tryZoomCatapultFromPacket(Player player) {
        try {
            if (plugin.getSiegeListener() == null) {
                return false;
            }
            var catapult = plugin.getSiegeListener().getCatapultService();
            if (catapult == null || !catapult.isAiming(player.getUniqueId())) {
                return false;
            }
            Bukkit.getScheduler().runTask(plugin, () -> catapult.tryHoldAimZoom(player));
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void tryReleaseCatapultZoom(Player player) {
        try {
            if (plugin.getSiegeListener() == null) {
                return;
            }
            var catapult = plugin.getSiegeListener().getCatapultService();
            if (catapult == null || !catapult.isAiming(player.getUniqueId())) {
                return;
            }
            Bukkit.getScheduler().runTask(plugin, () -> catapult.releaseAimZoom(player));
        } catch (Throwable ignored) {
            // ignore
        }
    }

    /** Keep Gate Brace install/retrieve hold alive while RMB is held (empty hand OK). */
    private void tryPulseBraceHoldFromPacket(Player player) {
        try {
            if (player == null || !player.isSneaking() || plugin.getSiegeListener() == null) {
                return;
            }
            var gate = plugin.getSiegeListener().getCastleGateService();
            if (gate == null) {
                return;
            }
            Bukkit.getScheduler().runTask(plugin, () -> gate.pulseBraceHold(player));
        } catch (Throwable ignored) {
            // ignore
        }
    }

    private void handleSiegeSwap(PacketReceiveEvent event, Player player) {
        try {
            if (plugin.getSiegeListener() == null) {
                return;
            }
            // Always block the SWAP packet so the client never swaps items.
            event.setCancelled(true);
            var largeRam = plugin.getSiegeListener().getLargeBatteringRamService();
            if (largeRam != null && largeRam.claimsSwapHands(player)) {
                Bukkit.getScheduler().runTask(plugin, () -> largeRam.tryQtePress(player));
                return;
            }
            var catapult = plugin.getSiegeListener().getCatapultService();
            if (catapult != null && catapult.hasActive(player.getUniqueId())) {
                // Match Bukkit handler: only charge/fire in range or while aiming.
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (catapult.isAiming(player.getUniqueId()) || catapult.isInOperateRange(player)) {
                        catapult.tryToggleCharge(player);
                    }
                });
                return;
            }
            var gate = plugin.getSiegeListener().getCastleGateService();
            if (gate != null) {
                Bukkit.getScheduler().runTask(plugin, () -> gate.trySwapToggleFromPacket(player));
            }
        } catch (Throwable ignored) {
            // ignore — never kick via PacketEvents
        }
    }

    private static Player resolvePlayer(PacketReceiveEvent event) {
        Object raw = event.getPlayer();
        if (raw instanceof Player player) {
            return player;
        }
        User user = event.getUser();
        if (user == null || user.getUUID() == null) {
            return null;
        }
        return Bukkit.getPlayer(user.getUUID());
    }

    private static void acknowledge(User user, int sequence) {
        if (user == null || sequence < 0) {
            return;
        }
        try {
            user.sendPacket(new WrapperPlayServerAcknowledgeBlockChanges(sequence));
        } catch (Throwable ignored) {
            // ignore
        }
    }
}
