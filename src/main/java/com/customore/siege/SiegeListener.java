package com.customore.siege;

import com.customore.CustomOrePlugin;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.block.Container;
import org.bukkit.event.Event;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public final class SiegeListener implements Listener {

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final SiegeCastleGateService castleGate;
    private final SiegeBatteringRamService batteringRam;
    private final SiegeFlameDrillService flameDrill;
    private final SiegeSapperChargeService sapperCharge;
    private final SiegeLadderService siegeLadder;
    private final SiegeStuckExplosiveFuse stuckExplosiveFuse;
    private final SiegeExplosivePlantService blastChargePlant;
    private final SiegeCatapultExplosiveService catapultExplosives;
    private final SiegeCatapultService catapult;
    private final SiegeLargeBatteringRamService largeBatteringRam;
    private final SiegeBoilingOilService boilingOil;
    private final BindingMarkStationService bindingTable;
    private final SiegePlacementPreviewService placementPreview;
    private final Map<UUID, Location> lastLocations = new HashMap<>();
    private final Map<UUID, Long> batteringRamCooldown = new HashMap<>();
    private final Map<UUID, Long> flameDrillCooldown = new HashMap<>();
    private final Map<UUID, Long> sapperCooldown = new HashMap<>();
    private final Map<UUID, Long> siegeLadderCooldown = new HashMap<>();
    private final Map<UUID, Long> castleGateCooldown = new HashMap<>();
    private final Map<UUID, Long> catapultCooldown = new HashMap<>();
    private final Map<UUID, Long> largeRamCooldown = new HashMap<>();
    private final Map<UUID, Long> repairWandCooldown = new HashMap<>();

    public SiegeListener(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
        this.castleGate = new SiegeCastleGateService(plugin, siegeService);
        this.batteringRam = new SiegeBatteringRamService(plugin, siegeService);
        this.flameDrill = new SiegeFlameDrillService(plugin, siegeService);
        this.sapperCharge = new SiegeSapperChargeService(plugin, siegeService);
        this.siegeLadder = new SiegeLadderService(plugin, siegeService);
        this.stuckExplosiveFuse = new SiegeStuckExplosiveFuse();
        this.blastChargePlant = new SiegeExplosivePlantService(plugin, siegeService, stuckExplosiveFuse);
        this.catapultExplosives = new SiegeCatapultExplosiveService(plugin, siegeService, stuckExplosiveFuse);
        this.catapult = new SiegeCatapultService(plugin, siegeService, catapultExplosives);
        this.largeBatteringRam = new SiegeLargeBatteringRamService(plugin, siegeService);
        this.boilingOil = new SiegeBoilingOilService(plugin, siegeService);
        this.bindingTable = new BindingMarkStationService(plugin, siegeService);
        this.batteringRam.setCastleGateService(castleGate);
        this.largeBatteringRam.setCastleGateService(castleGate);
        this.placementPreview = new SiegePlacementPreviewService(plugin, siegeService, this);
        this.placementPreview.start();
        this.boilingOil.start();
        this.bindingTable.start();
        plugin.getServer().getPluginManager().registerEvents(stuckExplosiveFuse, plugin);
        plugin.getServer().getPluginManager().registerEvents(siegeLadder, plugin);
        plugin.getServer().getPluginManager().registerEvents(castleGate, plugin);
        plugin.getServer().getPluginManager().registerEvents(boilingOil, plugin);
        plugin.getServer().getPluginManager().registerEvents(bindingTable, plugin);
    }

    public SiegeBoilingOilService getBoilingOilService() {
        return boilingOil;
    }

    public BindingMarkStationService getBindingTableService() {
        return bindingTable;
    }

    public SiegeCastleGateService getCastleGateService() {
        return castleGate;
    }

    public SiegeStuckExplosiveFuse getStuckExplosiveFuse() {
        return stuckExplosiveFuse;
    }

    public SiegeBatteringRamService getBatteringRamService() {
        return batteringRam;
    }

    public SiegeFlameDrillService getFlameDrillService() {
        return flameDrill;
    }

    public SiegeSapperChargeService getSapperChargeService() {
        return sapperCharge;
    }

    public SiegeLadderService getSiegeLadderService() {
        return siegeLadder;
    }

    public SiegePlacementPreviewService getPlacementPreviewService() {
        return placementPreview;
    }

    public SiegeCatapultExplosiveService getCatapultExplosiveService() {
        return catapultExplosives;
    }

    public SiegeCatapultService getCatapultService() {
        return catapult;
    }

    public SiegeLargeBatteringRamService getLargeBatteringRamService() {
        return largeBatteringRam;
    }

    public void clearDeployedRams() {
        stuckExplosiveFuse.clearAll();
        batteringRam.clearAll();
        flameDrill.clearAll();
        sapperCharge.clearAll();
        siegeLadder.clearAll();
        catapult.clearAll();
        largeBatteringRam.clearAll();
        castleGate.clearAll();
    }

    /**
     * F never swaps main/off-hand items. Siege tools (gate / ram / catapult) still
     * handle F via their own listeners ({@code ignoreCancelled = false}).
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onBlockHandSwap(PlayerSwapHandItemsEvent event) {
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onGuideBook(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        // Fire once per click (main hand only) to avoid double GUI open.
        if (event.getHand() != null && event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Player player = event.getPlayer();
        ItemStack item = event.getItem();
        if (item == null || !siegeService.getItems().isGuideBook(item)) {
            item = player.getInventory().getItemInMainHand();
        }
        if (!siegeService.getItems().isGuideBook(item)) {
            item = player.getInventory().getItemInOffHand();
            if (!siegeService.getItems().isGuideBook(item)) {
                return;
            }
        }
        event.setCancelled(true);
        event.setUseItemInHand(Event.Result.DENY);
        event.setUseInteractedBlock(Event.Result.DENY);
        siegeService.openGuide(player);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (event.getHand() != null && event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        ItemStack item = player.getInventory().getItemInMainHand();
        if (item.getType().isAir()) {
            item = event.getItem();
        }
        if (item != null && siegeService.getItems().isGuideBook(item)) {
            return;
        }

        // Repair Magic Wand: right-click to restore a 3x3 plane, or sneak to recharge.
        if (item != null) {
            Optional<SiegeToolType> held = siegeService.getItems().readToolType(item);
            if (held.isPresent() && held.get() == SiegeToolType.REPAIR_WAND) {
                Action action = event.getAction();
                if (action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK) {
                    event.setCancelled(true);
                    event.setUseItemInHand(Event.Result.DENY);
                    event.setUseInteractedBlock(Event.Result.DENY);
                    if (player.isSneaking()) {
                        tryRechargeRepairWand(player, item);
                    } else if (action == Action.RIGHT_CLICK_BLOCK && event.getClickedBlock() != null) {
                        tryUseRepairWand(player, item, event.getClickedBlock(), event.getBlockFace());
                    } else {
                        SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                            SiegeFeedback.action("Right-click"),
                            SiegeFeedback.plain(" a damaged wall to repair"),
                            SiegeFeedback.sep(),
                            SiegeFeedback.action("Sneak+right-click"),
                            SiegeFeedback.plain(" to recharge.")));
                    }
                    return;
                }
            }
        }

        // Battering / large ram: right-click air while looking at a closed castle gate.
        if (item != null
                && (event.getAction() == Action.RIGHT_CLICK_AIR
                || (event.getAction() == Action.RIGHT_CLICK_BLOCK && event.getClickedBlock() != null
                && (event.getClickedBlock().getType().isAir()
                || !event.getClickedBlock().getType().isSolid())))) {
            Optional<SiegeToolType> heldAir = siegeService.getItems().readToolType(item);
            if (heldAir.isPresent()
                    && (heldAir.get() == SiegeToolType.BATTERING_RAM
                    || heldAir.get() == SiegeToolType.LARGE_BATTERING_RAM)) {
                Optional<SiegeCastleGateService.DeployedGate> gateOpt =
                        castleGate.findClosedGateLookedAt(player, 6.0);
                if (gateOpt.isPresent()) {
                    event.setCancelled(true);
                    event.setUseItemInHand(Event.Result.DENY);
                    event.setUseInteractedBlock(Event.Result.DENY);
                    tryPlantRamAgainstGate(player, gateOpt.get());
                    return;
                }
            }
        }

        // Battering Ram: right-click to stick a consumable ram to the face.
        if (item != null
                && event.getAction() == Action.RIGHT_CLICK_BLOCK
                && event.getClickedBlock() != null) {
            Optional<SiegeToolType> held = siegeService.getItems().readToolType(item);
            if (held.isPresent() && held.get() == SiegeToolType.BATTERING_RAM) {
                event.setCancelled(true);
                event.setUseItemInHand(Event.Result.DENY);
                event.setUseInteractedBlock(Event.Result.DENY);
                tryUseBatteringRam(player, event.getClickedBlock(), event.getBlockFace());
                return;
            }
            if (held.isPresent() && held.get() == SiegeToolType.FLAME_DRILL) {
                event.setCancelled(true);
                event.setUseItemInHand(Event.Result.DENY);
                event.setUseInteractedBlock(Event.Result.DENY);
                tryUseFlameDrill(player, event.getClickedBlock(), event.getBlockFace(), item,
                        event.getHand() == null ? EquipmentSlot.HAND : event.getHand());
                return;
            }
            if (held.isPresent() && held.get() == SiegeToolType.SAPPER_CHARGE) {
                event.setCancelled(true);
                event.setUseItemInHand(Event.Result.DENY);
                event.setUseInteractedBlock(Event.Result.DENY);
                tryUseSapperCharge(player, event.getClickedBlock(), item,
                        event.getHand() == null ? EquipmentSlot.HAND : event.getHand());
                return;
            }
            if (held.isPresent() && held.get() == SiegeToolType.SIEGE_LADDER) {
                event.setCancelled(true);
                event.setUseItemInHand(Event.Result.DENY);
                event.setUseInteractedBlock(Event.Result.DENY);
                tryUseSiegeLadder(player, event.getClickedBlock(), event.getBlockFace(), item,
                        event.getHand() == null ? EquipmentSlot.HAND : event.getHand());
                return;
            }
            if (held.isPresent() && held.get() == SiegeToolType.CASTLE_GATE) {
                event.setCancelled(true);
                event.setUseItemInHand(Event.Result.DENY);
                event.setUseInteractedBlock(Event.Result.DENY);
                tryPlantCastleGate(player, event.getClickedBlock(), event.getBlockFace(), item,
                        event.getHand() == null ? EquipmentSlot.HAND : event.getHand());
                return;
            }
            if (held.isPresent() && held.get() == SiegeToolType.CATAPULT) {
                event.setCancelled(true);
                event.setUseItemInHand(Event.Result.DENY);
                event.setUseInteractedBlock(Event.Result.DENY);
                tryPlantCatapult(player, event.getClickedBlock(), item,
                        event.getHand() == null ? EquipmentSlot.HAND : event.getHand());
                return;
            }
            if (held.isPresent() && held.get() == SiegeToolType.LARGE_BATTERING_RAM) {
                event.setCancelled(true);
                event.setUseItemInHand(Event.Result.DENY);
                event.setUseInteractedBlock(Event.Result.DENY);
                tryPlantLargeRam(player, event.getClickedBlock(), event.getBlockFace(), item,
                        event.getHand() == null ? EquipmentSlot.HAND : event.getHand());
                return;
            }
            if (held.isPresent() && held.get() == SiegeToolType.EXPLOSIVE) {
                event.setCancelled(true);
                event.setUseItemInHand(Event.Result.DENY);
                event.setUseInteractedBlock(Event.Result.DENY);
                blastChargePlant.tryPlant(
                        player,
                        event.getClickedBlock(),
                        event.getBlockFace(),
                        item,
                        event.getHand() == null ? EquipmentSlot.HAND : event.getHand()
                );
                return;
            }
        }

        // Catapult operate: load / unload / aim / pickup (when player already has one planted)
        if (handleCatapultOperate(player, event, item)) {
            return;
        }
        if (handleLargeRamOperate(player, event, item)) {
            return;
        }

        if (item != null && siegeService.getItems().readToolType(item)
                .filter(t -> t == SiegeToolType.EXPLOSIVE).isPresent()) {
            Action action = event.getAction();
            if (action == Action.RIGHT_CLICK_AIR) {
                event.setCancelled(true);
                event.setUseItemInHand(Event.Result.DENY);
                SiegeFeedback.deny(player, player.getLocation(),
                        "Right-click the top of a floor block to plant");
                return;
            }
        }

        if (item != null && siegeService.getItems().isCatapultExplosive(item)) {
            Action action = event.getAction();
            if (action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK) {
                event.setCancelled(true);
                event.setUseItemInHand(Event.Result.DENY);
                if (action == Action.RIGHT_CLICK_BLOCK) {
                    event.setUseInteractedBlock(Event.Result.DENY);
                }
                SiegeFeedback.deny(player, player.getLocation(),
                        "Catapult Explosives load on a planted Catapult only");
                return;
            }
        }

        if (item != null && siegeService.getItems().isCoreItem(item)
                && event.getAction() == Action.RIGHT_CLICK_BLOCK
                && event.getClickedBlock() != null) {
            Block target = event.getClickedBlock().getRelative(event.getBlockFace());
            if (!target.getType().isAir() && !target.isReplaceable()) {
                SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.plain("Cannot place ", SiegeFeedback.DENY), SiegeFeedback.label("Castle Core"), SiegeFeedback.plain(" here.", SiegeFeedback.DENY)));
                return;
            }
            event.setCancelled(true);
            event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);

            EquipmentSlot placeHand = event.getHand() == null ? EquipmentSlot.HAND : event.getHand();
            if (siegeService.getItems().isPortableCoreItem(item)) {
                Optional<SiegeCore> moved = siegeService.placePortableCore(player, target, item);
                if (moved.isEmpty()) {
                    return;
                }
                consumeFromHand(player, placeHand, stack -> siegeService.getItems().isPortableCoreItem(stack));
                SiegeCore core = moved.get();
                target.getWorld().playSound(target.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_SET_SPAWN,
                        SoundCategory.BLOCKS, 1f, 1f);
                player.sendMessage(ChatColor.GOLD + "Castle Core relocated ("
                        + core.getTier().displayName() + ", "
                        + siegeService.countManaCrystals(core) + " rune shard(s)).");
                return;
            }

            if (!siegeService.getItems().isBlankCoreItem(item)) {
                return;
            }
            if (!siegeService.hasOpenSky(target)) {
                SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY,
                        SiegeFeedback.label("Castle Core"),
                        SiegeFeedback.plain(" needs clear ", SiegeFeedback.DENY),
                        SiegeFeedback.bold("open sky (" + siegeService.getConfig().getCoreOpenSkySize()
                                + "×" + siegeService.getConfig().getCoreOpenSkySize() + ")", SiegeFeedback.DENY),
                        SiegeFeedback.plain(" above it.", SiegeFeedback.DENY)));
                return;
            }
            if (!siegeService.canPlaceCore(player, target)) {
                player.sendMessage(ChatColor.RED + "You are already attuned or this claim overlaps another core.");
                return;
            }
            siegeService.placeCore(player, target);
            consumeFromHand(player, placeHand, stack -> siegeService.getItems().isBlankCoreItem(stack));
            target.getWorld().playSound(target.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_SET_SPAWN,
                    SoundCategory.BLOCKS, 1f, 1f);
            player.sendMessage(ChatColor.GOLD + "Castle Core founded. You are now the leader.");
            return;
        }

        if (event.getClickedBlock() == null) {
            return;
        }
        // Don't fight other plugins if they already cancelled a non-core interact.
        if (event.useInteractedBlock() == org.bukkit.event.Event.Result.DENY && event.isCancelled()) {
            return;
        }
        Block clicked = event.getClickedBlock();
        Action action = event.getAction();
        boolean rightClick = action == Action.RIGHT_CLICK_BLOCK;
        boolean physical = action == Action.PHYSICAL;
        if (!rightClick && !physical) {
            return;
        }

        // Doors / buttons / trapdoors / gates / levers / plates — sealed for outsiders while protected.
        if (SiegeService.isAccessControl(clicked.getType())) {
            Optional<SiegeCore> claimOpt = siegeService.findClaimAt(clicked);
            if (claimOpt.isPresent()) {
                SiegeCore claim = claimOpt.get();
                if (claim.getState() == CoreState.DOWNED
                        && !siegeService.isMember(claim, player.getUniqueId())
                        && !siegeService.canAssaultClaim(player, claim)) {
                    event.setCancelled(true);
                    event.setUseInteractedBlock(Event.Result.DENY);
                    SiegeFeedback.denyMessage(player, "Only the declaring team may loot a DOWNED claim.");
                    return;
                }
                if (!siegeService.isMember(claim, player.getUniqueId())
                        && siegeService.areAccessControlsLocked(claim)) {
                    event.setCancelled(true);
                    event.setUseInteractedBlock(Event.Result.DENY);
                    if (rightClick) {
                        SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.bold("Sealed", SiegeFeedback.DENY), SiegeFeedback.plain(" by the ", SiegeFeedback.DENY), SiegeFeedback.label("Castle Core"), SiegeFeedback.plain(".", SiegeFeedback.DENY)));
                        player.playSound(clicked.getLocation(), Sound.BLOCK_CHEST_LOCKED,
                                SoundCategory.BLOCKS, 0.55f, 1.4f);
                    }
                    return;
                }
            }
        }

        if (!rightClick) {
            return;
        }

        // Containers sealed for outsiders only while a raid is active (peaceful cores stay open).
        if (isLockableContainer(clicked)) {
            Optional<SiegeCore> claimOpt = siegeService.findClaimAt(clicked);
            if (claimOpt.isPresent()) {
                SiegeCore claim = claimOpt.get();
                if (!siegeService.isMember(claim, player.getUniqueId())
                        && siegeService.areChestsLocked(claim)) {
                    event.setCancelled(true);
                    event.setUseInteractedBlock(Event.Result.DENY);
                    SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.bold("Chests are sealed", SiegeFeedback.DENY), SiegeFeedback.plain(" during the raid.", SiegeFeedback.DENY)));
                    player.playSound(clicked.getLocation(), Sound.BLOCK_CHEST_LOCKED,
                            SoundCategory.BLOCKS, 0.7f, 1.2f);
                    return;
                }
            }
        }

        Optional<SiegeCore> coreOpt = siegeService.findCoreBlock(clicked);
        if (coreOpt.isEmpty()) {
            return;
        }
        event.setCancelled(true);
        handleCoreInteract(player, coreOpt.get());
    }

    private void handleCoreInteract(Player player, SiegeCore core) {
        if (core == null || player == null) {
            return;
        }
        if (core.getState() == CoreState.DOWNED) {
            if (siegeService.isMember(core, player.getUniqueId())) {
                long left = Math.max(0L, core.getDownedUntil() - System.currentTimeMillis());
                player.sendMessage(ChatColor.RED + "Castle Core is DOWNED. Chests unlocked for "
                        + SiegeHologramService.formatDuration(left) + ".");
            } else if (siegeService.canAssaultClaim(player, core)) {
                player.sendMessage(ChatColor.GOLD + "Castle Core is DOWNED — open chests to loot (unbreakable, "
                        + SiegeHologramService.formatDuration(
                        Math.max(0L, core.getDownedUntil() - System.currentTimeMillis()))
                        + " left).");
            } else {
                SiegeFeedback.denyMessage(player, "Only the declaring team may loot this DOWNED claim.");
            }
            return;
        }
        if (!siegeService.isMember(core, player.getUniqueId())) {
            if (player.hasPermission("customore.admin")) {
                siegeService.getCoreMenu().openAdminReset(player, core);
                return;
            }
            player.sendMessage(ChatColor.RED + "This Castle Core will not respond to you.");
            return;
        }
        siegeService.openCoreMenu(player, core);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCoreShellHitbox(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        SiegeCore core = siegeService.getBeacons().findCoreByHitbox(event.getRightClicked());
        if (core == null) {
            return;
        }
        event.setCancelled(true);
        handleCoreInteract(event.getPlayer(), core);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        Block placed = event.getBlockPlaced();
        if (siegeService.wouldBlockCoreOpenSky(placed)) {
            event.setCancelled(true);
            SiegeFeedback.denyMessage(event.getPlayer(), SiegeFeedback.line(SiegeFeedback.DENY,
                    SiegeFeedback.plain("Cannot cover the ", SiegeFeedback.DENY),
                    SiegeFeedback.label("Castle Core"),
                    SiegeFeedback.plain(" open-sky shaft (", SiegeFeedback.DENY),
                    SiegeFeedback.bold(siegeService.getConfig().getCoreOpenSkySize()
                            + "×" + siegeService.getConfig().getCoreOpenSkySize(), SiegeFeedback.DENY),
                    SiegeFeedback.plain(").", SiegeFeedback.DENY)));
            return;
        }
        Optional<SiegeCore> coreOpt = siegeService.findClaimAt(event.getBlock());
        if (coreOpt.isEmpty()) {
            return;
        }
        SiegeCore core = coreOpt.get();
        if (core.getState() == CoreState.DECAYED) {
            return;
        }
        // Members cannot stash/move loot containers into the claim mid-raid / DOWNED.
        if (siegeService.isLootContainer(event.getBlock())
                && (core.getState() == CoreState.DOWNED || siegeService.isRaidActive(core))) {
            event.setCancelled(true);
            SiegeFeedback.denyMessage(event.getPlayer(), "Cannot place chests during a raid — loot stays locked in place.");
            return;
        }
        if (siegeService.isMember(core, event.getPlayer().getUniqueId())) {
            return;
        }
        event.setCancelled(true);
        SiegeFeedback.denyMessage(event.getPlayer(), SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.plain("This land is protected by a ", SiegeFeedback.DENY), SiegeFeedback.label("Castle Core"), SiegeFeedback.plain(".", SiegeFeedback.DENY)));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonExtend(org.bukkit.event.block.BlockPistonExtendEvent event) {
        if (blocksRaidLockedChest(event.getBlocks())) {
            event.setCancelled(true);
            return;
        }
        if (blocksCoreOpenSkyPush(event.getBlocks(), event.getDirection(), false)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonRetract(org.bukkit.event.block.BlockPistonRetractEvent event) {
        if (blocksRaidLockedChest(event.getBlocks())) {
            event.setCancelled(true);
            return;
        }
        if (event.isSticky() && blocksCoreOpenSkyPush(event.getBlocks(), event.getDirection(), true)) {
            event.setCancelled(true);
        }
    }

    private boolean blocksCoreOpenSkyPush(java.util.List<Block> blocks, BlockFace direction, boolean retract) {
        if (direction == null || blocks == null || blocks.isEmpty()) {
            return false;
        }
        BlockFace move = retract ? direction.getOppositeFace() : direction;
        for (Block block : blocks) {
            Block dest = block.getRelative(move);
            if (siegeService.wouldBlockCoreOpenSky(dest, block.getType())) {
                return true;
            }
        }
        return false;
    }

    private boolean blocksRaidLockedChest(java.util.List<Block> blocks) {
        for (Block block : blocks) {
            Optional<SiegeCore> claimOpt = siegeService.findClaimAt(block);
            if (claimOpt.isPresent() && siegeService.isRaidLootChest(claimOpt.get(), block)) {
                return true;
            }
        }
        return false;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        Block block = event.getBlock();
        Optional<SiegeCore> coreBlock = siegeService.findCoreBlock(block);
        if (coreBlock.isPresent()) {
            SiegeCore core = coreBlock.get();
            if (core.getState() == CoreState.DECAYED) {
                siegeService.removeCore(core, false);
                player.sendMessage(ChatColor.RED + "The decayed Castle Core collapses.");
                return;
            }
            event.setCancelled(true);
            if (core.getState() == CoreState.DOWNED) {
                SiegeFeedback.warn(player, SiegeFeedback.line(SiegeFeedback.WARN, SiegeFeedback.plain("Core is already ", SiegeFeedback.WARN), SiegeFeedback.bold("DOWNED", SiegeFeedback.WARN), SiegeFeedback.dash(), SiegeFeedback.action("loot the chests")));
                return;
            }
            if (siegeService.isMember(core, player.getUniqueId())) {
                player.sendMessage(ChatColor.RED + "You cannot mine your own Castle Core.");
                return;
            }
            if (!siegeService.canAssaultClaim(player, core)) {
                SiegeFeedback.denyMessage(player, "Place a Raid Flag to declare war.");
                return;
            }
            Optional<Integer> breaker = siegeService.getItems()
                    .readCoreBreakerTier(player.getInventory().getItemInMainHand());
            if (breaker.isEmpty()) {
                SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.plain("Need a ", SiegeFeedback.DENY), SiegeFeedback.label("Core Breaker"), SiegeFeedback.plain(" pickaxe to down this core.", SiegeFeedback.DENY)));
                return;
            }
            // Dig progress is server-driven (CoreMiningService + hardness freeze).
            int mineMs = siegeService.getConfig().getCoreMineMillis(breaker.get(), core.getTier().toNumber());
            SiegeFeedback.info(player, SiegeFeedback.line(SiegeFeedback.INFO,
                    SiegeFeedback.plain("Keep digging with ", SiegeFeedback.HINT),
                    SiegeFeedback.label("Core Breaker T" + breaker.get()),
                    SiegeFeedback.dash(),
                    SiegeFeedback.value(Math.max(1, mineMs / 1000) + "s"),
                    SiegeFeedback.plain(" vs ", SiegeFeedback.HINT),
                    SiegeFeedback.label(core.getTier().displayName())));
            return;
        }

        Optional<SiegeCore> claimOpt = siegeService.findClaimAt(block);
        if (claimOpt.isEmpty()) {
            Optional<SiegeToolType> toolType = siegeService.getItems()
                    .readToolType(player.getInventory().getItemInMainHand());
            if (toolType.isEmpty()) {
                return;
            }
            SiegeToolType tool = toolType.get();
            if (tool != SiegeToolType.SLEDGE && tool != SiegeToolType.ACID && tool != SiegeToolType.EXPLOSIVE) {
                return;
            }
            event.setCancelled(true);
            if (tool == SiegeToolType.EXPLOSIVE) {
                denyPlantedExplosive(player, block.getLocation());
                return;
            }
            SiegeService.SiegeWeaponHitOutcome outcome = siegeService.applySiegeWeaponHit(
                    block,
                    player.getUniqueId(),
                    1,
                    BlockFace.UP,
                    player.getInventory().getItemInMainHand());
            if (outcome == SiegeService.SiegeWeaponHitOutcome.SKIPPED) {
                denyTool(player, block.getLocation());
                return;
            }
            block.getWorld().spawnParticle(Particle.BLOCK, block.getLocation().add(0.5, 0.5, 0.5),
                    18, 0.3, 0.3, 0.3, block.getBlockData());
            block.getWorld().playSound(block.getLocation(), Sound.BLOCK_STONE_HIT,
                    SoundCategory.BLOCKS, 0.7f, 0.8f);
            return;
        }
        SiegeCore core = claimOpt.get();
        if (core.getState() == CoreState.DECAYED) {
            return;
        }
        // During raid / DOWNED: chests are locked in place (members cannot evacuate loot).
        if (siegeService.isRaidLootChest(core, block)) {
            event.setCancelled(true);
            if (core.getState() == CoreState.DOWNED) {
                SiegeFeedback.warn(player, SiegeFeedback.line(SiegeFeedback.WARN,
                        SiegeFeedback.bold("Raid chests are unbreakable", SiegeFeedback.WARN),
                        SiegeFeedback.dash(),
                        SiegeFeedback.action("open them to loot"),
                        SiegeFeedback.plain(" (", SiegeFeedback.HINT),
                        SiegeFeedback.value(SiegeHologramService.formatDuration(
                                Math.max(0L, core.getDownedUntil() - System.currentTimeMillis()))),
                        SiegeFeedback.plain(" left)", SiegeFeedback.HINT)));
            } else {
                SiegeFeedback.denyMessage(player, "Chests are locked in place during a raid — you cannot move or break them.");
            }
            return;
        }
        if (siegeService.isMember(core, player.getUniqueId())) {
            // Members do not get free in-place repair. Breaking removes the damaged
            // block; placing a new one restores full HP (costs building materials).
            if (siegeService.hasBlockDamage(block)) {
                siegeService.clearBlockDamage(block);
                SiegeFeedback.info(player, "Damaged block removed — place a new one for full HP.");
            }
            return;
        }

        // Siege ladders use entities (leaning model) — no special block break path

        event.setCancelled(true);
        Optional<SiegeToolType> toolType = siegeService.getItems().readToolType(player.getInventory().getItemInMainHand());
        Optional<DefenseRule> ruleOpt = siegeService.defenseRule(block);
        if (ruleOpt.isEmpty()) {
            if (siegeService.getConfig().isMemberOnlyUnbreakable(block.getType())) {
                SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.bold("Beds are sealed", SiegeFeedback.DENY), SiegeFeedback.plain(" by the ", SiegeFeedback.DENY), SiegeFeedback.label("Castle Core"), SiegeFeedback.plain(".", SiegeFeedback.DENY)));
                player.playSound(block.getLocation(), Sound.BLOCK_CHEST_LOCKED,
                        SoundCategory.BLOCKS, 0.6f, 1.3f);
            } else {
                denyTool(player, block.getLocation());
            }
            return;
        }
        DefenseRule rule = ruleOpt.get();
        boolean offline = siegeService.usesOfflineDefense(core);

        // Any siege weapon can damage any Protected block — HP comes from category + tier.
        if (toolType.isEmpty()) {
            denyNeedSiegeWeapon(player, block.getLocation());
            return;
        }

        if (toolType.get() == SiegeToolType.EXPLOSIVE) {
            denyPlantedExplosive(player, block.getLocation());
            return;
        }

        if (toolType.get() == SiegeToolType.BOOMSTICK) {
            denyBoomstick(player, block.getLocation());
            return;
        }
        if (toolType.get() == SiegeToolType.CORE_BREAKER) {
            playDenySound(player, block.getLocation());
            SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.label("Core Breakers"), SiegeFeedback.plain(" only dig ", SiegeFeedback.DENY), SiegeFeedback.label("Castle Cores"), SiegeFeedback.plain(".", SiegeFeedback.DENY)));
            return;
        }

        int damageAmount = 1;
        if (toolType.get() == SiegeToolType.BATTERING_RAM) {
            playDenySound(player, block.getLocation());
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT, SiegeFeedback.action("Right-click"), SiegeFeedback.plain(" a wall or floor to place the "), SiegeFeedback.label("Battering Ram")));
            return;
        }
        if (toolType.get() == SiegeToolType.FLAME_DRILL) {
            playDenySound(player, block.getLocation());
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT, SiegeFeedback.action("Right-click"), SiegeFeedback.plain(" a wall to plant the "), SiegeFeedback.label("Flame Drill")));
            return;
        }
        if (toolType.get() == SiegeToolType.SAPPER_CHARGE) {
            playDenySound(player, block.getLocation());
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT, SiegeFeedback.action("Right-click"), SiegeFeedback.plain(" claim floor next to a wall to plant the "), SiegeFeedback.label("Sapper")));
            return;
        }
        if (toolType.get() == SiegeToolType.SIEGE_LADDER) {
            playDenySound(player, block.getLocation());
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT, SiegeFeedback.action("Right-click"), SiegeFeedback.plain(" any wall height or the floor in front to plant.")));
            return;
        }
        if (toolType.get() == SiegeToolType.CATAPULT) {
            playDenySound(player, block.getLocation());
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT, SiegeFeedback.action("Right-click"), SiegeFeedback.plain(" floor to plant the "), SiegeFeedback.label("Catapult"), SiegeFeedback.plain(" (not on walls).")));
            return;
        }
        if (toolType.get() == SiegeToolType.LARGE_BATTERING_RAM) {
            playDenySound(player, block.getLocation());
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                    SiegeFeedback.action("Right-click"),
                    SiegeFeedback.plain(" a wall or ground in front of it to plant the "),
                    SiegeFeedback.label("Large Battering Ram")));
            return;
        }
        if (toolType.get() == SiegeToolType.GATE_BRACE) {
            playDenySound(player, block.getLocation());
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                    SiegeFeedback.action("Sneak + hold right-click"),
                    SiegeFeedback.plain(" 4s on a closed "),
                    SiegeFeedback.label("Castle Gate"),
                    SiegeFeedback.plain(" from the inside.")));
            return;
        }
        if (toolType.get() == SiegeToolType.BOILING_OIL) {
            playDenySound(player, block.getLocation());
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                    SiegeFeedback.action("Right-click"),
                    SiegeFeedback.plain(" floor in your claim to plant"),
                    SiegeFeedback.sep(),
                    SiegeFeedback.action("Hold RMB"),
                    SiegeFeedback.plain(" on the cauldron to pour.")));
            return;
        }
        if (toolType.get() == SiegeToolType.REPAIR_WAND) {
            playDenySound(player, block.getLocation());
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT, SiegeFeedback.action("Right-click"), SiegeFeedback.plain(" to repair"), SiegeFeedback.sep(), SiegeFeedback.action("Sneak+right-click"), SiegeFeedback.plain(" to recharge.")));
            return;
        }

        Optional<SiegeService.ClaimHit> result =
                siegeService.damageClaimBlock(core, block, offline, damageAmount, player.getUniqueId());
        if (result.isEmpty()) {
            denyTool(player, block.getLocation());
            return;
        }

        block.getWorld().spawnParticle(Particle.BLOCK, block.getLocation().add(0.5, 0.5, 0.5), 18, 0.3, 0.3, 0.3,
                block.getBlockData());
        block.getWorld().playSound(block.getLocation(), Sound.BLOCK_STONE_HIT, SoundCategory.BLOCKS, 0.7f, 0.8f);
        long remaining = result.get().remaining();
        long frameBonus = siegeService.displayFrameBonus(core, block, offline);
        if (remaining <= 0 || core.getState() == CoreState.DECAYED) {
            siegeService.destroyClaimBlock(block, player, player.getInventory().getItemInMainHand());
            SiegeFeedback.success(player, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                    SiegeFeedback.bold("Breach!", SiegeFeedback.SUCCESS),
                    SiegeFeedback.plain(" (", SiegeFeedback.HINT),
                    SiegeFeedback.label(rule.displayLabel()),
                    SiegeFeedback.plain(")", SiegeFeedback.HINT)));
        } else if (frameBonus > 0) {
            String half = SiegeService.isSeeThroughDefenseBlock(block.getType()) ? ", ½ HP" : "";
            SiegeFeedback.info(player, SiegeFeedback.line(SiegeFeedback.INFO,
                    SiegeFeedback.label(rule.displayLabel()),
                    SiegeFeedback.plain(" HP: ", SiegeFeedback.HINT),
                    SiegeFeedback.value(formatHp(remaining) + "/" + formatHp(result.get().maxHits())),
                    SiegeFeedback.plain(" (+", SiegeFeedback.HINT),
                    SiegeFeedback.value(formatHp(frameBonus)),
                    SiegeFeedback.plain(" frame" + half + ")", SiegeFeedback.HINT),
                    SiegeFeedback.plain(offline ? " [OFF]" : " [ON]", SiegeFeedback.WARN)));
        } else {
            SiegeFeedback.info(player, SiegeFeedback.line(SiegeFeedback.INFO,
                    SiegeFeedback.label(rule.displayLabel()),
                    SiegeFeedback.plain(" HP: ", SiegeFeedback.HINT),
                    SiegeFeedback.value(formatHp(remaining) + "/" + formatHp(result.get().maxHits())),
                    SiegeFeedback.plain(offline ? " [OFF]" : " [ON]", SiegeFeedback.WARN)));
        }
    }

    /**
     * Used when right-clicking a custom ore/block host (packet path cancels note interact).
     */
    public void useToolAgainstBlock(Player player, Block block, BlockFace hitFace, ItemStack item) {
        useToolAgainstBlock(player, block, hitFace, item, EquipmentSlot.HAND);
    }

    public void useToolAgainstBlock(
            Player player, Block block, BlockFace hitFace, ItemStack item, EquipmentSlot hand
    ) {
        if (player == null || block == null || item == null) {
            return;
        }
        EquipmentSlot slot = hand == null ? EquipmentSlot.HAND : hand;
        Optional<SiegeToolType> held = siegeService.getItems().readToolType(item);
        if (held.isPresent() && held.get() == SiegeToolType.BATTERING_RAM) {
            tryUseBatteringRam(player, block, hitFace, item, slot);
            return;
        }
        if (held.isPresent() && held.get() == SiegeToolType.FLAME_DRILL) {
            tryUseFlameDrill(player, block, hitFace, item, slot);
            return;
        }
        if (held.isPresent() && held.get() == SiegeToolType.SAPPER_CHARGE) {
            tryUseSapperCharge(player, block, item, slot);
            return;
        }
        if (held.isPresent() && held.get() == SiegeToolType.SIEGE_LADDER) {
            tryUseSiegeLadder(player, block, hitFace, item, slot);
            return;
        }
        if (held.isPresent() && held.get() == SiegeToolType.CASTLE_GATE) {
            tryPlantCastleGate(player, block, hitFace, item, slot);
            return;
        }
        if (held.isPresent() && held.get() == SiegeToolType.CATAPULT) {
            tryPlantCatapult(player, block, item, slot);
            return;
        }
        if (held.isPresent() && held.get() == SiegeToolType.LARGE_BATTERING_RAM) {
            tryPlantLargeRam(player, block, hitFace, item, slot);
            return;
        }
        if (held.isPresent() && held.get() == SiegeToolType.REPAIR_WAND) {
            if (player.isSneaking()) {
                tryRechargeRepairWand(player, item);
            } else {
                tryUseRepairWand(player, item, block, hitFace);
            }
            return;
        }
        if (siegeService.getItems().isCoreItem(item)) {
            Block target = block.getRelative(hitFace == null ? BlockFace.UP : hitFace);
            if (!target.getType().isAir() && !target.isReplaceable()) {
                SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.plain("Cannot place ", SiegeFeedback.DENY), SiegeFeedback.label("Castle Core"), SiegeFeedback.plain(" here.", SiegeFeedback.DENY)));
                return;
            }
            if (siegeService.getItems().isPortableCoreItem(item)) {
                Optional<SiegeCore> moved = siegeService.placePortableCore(player, target, item);
                if (moved.isEmpty()) {
                    return;
                }
                consumeFromHand(player, slot, stack -> siegeService.getItems().isPortableCoreItem(stack));
                target.getWorld().playSound(target.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_SET_SPAWN,
                        SoundCategory.BLOCKS, 1f, 1f);
                player.sendMessage(ChatColor.GOLD + "Castle Core relocated ("
                        + moved.get().getTier().displayName() + ", "
                        + siegeService.countManaCrystals(moved.get()) + " rune shard(s)).");
                return;
            }
            if (!siegeService.getItems().isBlankCoreItem(item)) {
                return;
            }
            if (!siegeService.hasOpenSky(target)) {
                SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY,
                        SiegeFeedback.label("Castle Core"),
                        SiegeFeedback.plain(" needs clear ", SiegeFeedback.DENY),
                        SiegeFeedback.bold("open sky (" + siegeService.getConfig().getCoreOpenSkySize()
                                + "×" + siegeService.getConfig().getCoreOpenSkySize() + ")", SiegeFeedback.DENY),
                        SiegeFeedback.plain(" above it.", SiegeFeedback.DENY)));
                return;
            }
            if (!siegeService.canPlaceCore(player, target)) {
                player.sendMessage(ChatColor.RED + "You are already attuned or this claim overlaps another core.");
                return;
            }
            siegeService.placeCore(player, target);
            consumeFromHand(player, slot, stack -> siegeService.getItems().isBlankCoreItem(stack));
            target.getWorld().playSound(target.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_SET_SPAWN,
                    SoundCategory.BLOCKS, 1f, 1f);
            player.sendMessage(ChatColor.GOLD + "Castle Core founded. You are now the leader.");
        }
    }

    private void consumeFromHand(Player player, EquipmentSlot slot, java.util.function.Predicate<ItemStack> match) {
        if (player.getGameMode() == org.bukkit.GameMode.CREATIVE) {
            return;
        }
        ItemStack hand = slot == EquipmentSlot.OFF_HAND
                ? player.getInventory().getItemInOffHand()
                : player.getInventory().getItemInMainHand();
        if (hand != null && match.test(hand)) {
            hand.setAmount(hand.getAmount() - 1);
        }
    }

    /**
     * Right-click place a consumable ram against a wall/floor/ceiling face.
     * Only works inside an active Castle Core claim. The ram sticks, auto-smashes,
     * then breaks.
     */
    private void tryUseBatteringRam(Player player, Block block, BlockFace hitFace) {
        ItemStack hand = player.getInventory().getItemInMainHand();
        tryUseBatteringRam(player, block, hitFace, hand, EquipmentSlot.HAND);
    }

    private void tryUseBatteringRam(
            Player player, Block block, BlockFace hitFace, ItemStack ramItem, EquipmentSlot hand
    ) {
        if (player == null || block == null) {
            return;
        }
        if (siegeService.findCoreBlock(block).isPresent()) {
            playDenySound(player, block.getLocation());
            SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.plain("Use a ", SiegeFeedback.DENY), SiegeFeedback.label("Core Breaker"), SiegeFeedback.plain(" on the ", SiegeFeedback.DENY), SiegeFeedback.label("Castle Core"), SiegeFeedback.plain(".", SiegeFeedback.DENY)));
            return;
        }
        Optional<SiegeCore> claimOpt = siegeService.findClaimAt(block);
        if (claimOpt.isEmpty()) {
            if (!SiegeBlockEligibility.isWildernessBreakable(siegeService.getConfig(), block)) {
                playDenySound(player, block.getLocation());
                SiegeFeedback.denyMessage(player, "Battering Ram needs a breakable block.");
                return;
            }
        } else {
            SiegeCore core = claimOpt.get();
            if (core.getState() == CoreState.DECAYED) {
                playDenySound(player, block.getLocation());
                SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.plain("This claim has ", SiegeFeedback.DENY), SiegeFeedback.bold("decayed", SiegeFeedback.DENY), SiegeFeedback.plain(".", SiegeFeedback.DENY)));
                return;
            }
            if (siegeService.isRaidLootChest(core, block)) {
                playDenySound(player, block.getLocation());
                SiegeFeedback.denyMessage(player, "Chests cannot be rammed.");
                return;
            }
            if (siegeService.getConfig().isMemberOnlyUnbreakable(block.getType())) {
                playDenySound(player, block.getLocation());
                SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.bold("Beds are sealed", SiegeFeedback.DENY), SiegeFeedback.plain(" by the ", SiegeFeedback.DENY), SiegeFeedback.label("Castle Core"), SiegeFeedback.plain(".", SiegeFeedback.DENY)));
                return;
            }
        }

        // One active ram per player — check before the click debounce so the message is correct.
        if (batteringRam.hasActiveRam(player.getUniqueId())) {
            playDenySound(player, block.getLocation());
            SiegeFeedback.denyMessage(player, "Only one Battering Ram at a time — wait until yours finishes smashing.");
            return;
        }

        long now = System.currentTimeMillis();
        Long last = batteringRamCooldown.get(player.getUniqueId());
        if (last != null && now - last < 800L) {
            playDenySound(player, block.getLocation());
            return;
        }

        ItemStack live = ramItem;
        if (live == null || live.getType().isAir()) {
            live = hand == EquipmentSlot.OFF_HAND
                    ? player.getInventory().getItemInOffHand()
                    : player.getInventory().getItemInMainHand();
        }
        int charges = siegeService.getItems().getSiegeCharges(live);
        int ramCost = siegeService.getConfig().getRamChargeCostPerSmash();
        if (charges < ramCost) {
            playDenySound(player, block.getLocation());
            SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.plain("This ", SiegeFeedback.DENY), SiegeFeedback.label("Battering Ram"), SiegeFeedback.plain(" has ", SiegeFeedback.DENY), SiegeFeedback.bold("no charges left", SiegeFeedback.DENY), SiegeFeedback.plain(".", SiegeFeedback.DENY)));
            return;
        }

        BlockFace planeNormal = hitFace == null || hitFace == BlockFace.SELF
                ? resolveRamPlaneNormal(player, block)
                : hitFace;
        if (!siegeService.consumeSupplyForPlant(player, "battering_ram")) {
            playDenySound(player, block.getLocation());
            return;
        }
        if (!batteringRam.deploy(player, block, planeNormal, charges)) {
            siegeService.refundSupply(player, "battering_ram");
            // deploy() already sent the reason — don't overwrite with denyTool text
            playDenySound(player, block.getLocation());
            return;
        }

        batteringRamCooldown.put(player.getUniqueId(), now);
        consumeFromHand(player, hand == null ? EquipmentSlot.HAND : hand,
                stack -> siegeService.getItems().readToolType(stack)
                        .filter(t -> t == SiegeToolType.BATTERING_RAM).isPresent());
    }

    private void tryUseFlameDrill(
            Player player, Block block, BlockFace hitFace, ItemStack drillItem, EquipmentSlot hand
    ) {
        if (player == null || block == null) {
            return;
        }
        if (siegeService.findCoreBlock(block).isPresent()) {
            playDenySound(player, block.getLocation());
            SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.plain("Use a ", SiegeFeedback.DENY), SiegeFeedback.label("Core Breaker"), SiegeFeedback.plain(" on the ", SiegeFeedback.DENY), SiegeFeedback.label("Castle Core"), SiegeFeedback.plain(".", SiegeFeedback.DENY)));
            return;
        }
        Optional<SiegeCore> claimOpt = siegeService.findClaimAt(block);
        if (claimOpt.isPresent()) {
            SiegeCore core = claimOpt.get();
            if (core.getState() == CoreState.DECAYED) {
                playDenySound(player, block.getLocation());
                SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.plain("This claim has ", SiegeFeedback.DENY), SiegeFeedback.bold("decayed", SiegeFeedback.DENY), SiegeFeedback.plain(".", SiegeFeedback.DENY)));
                return;
            }
            if (siegeService.isRaidLootChest(core, block)) {
                playDenySound(player, block.getLocation());
                SiegeFeedback.denyMessage(player, "Chests cannot be drilled.");
                return;
            }
            if (siegeService.getConfig().isMemberOnlyUnbreakable(block.getType())) {
                playDenySound(player, block.getLocation());
                SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.bold("Beds are sealed", SiegeFeedback.DENY), SiegeFeedback.plain(" by the ", SiegeFeedback.DENY), SiegeFeedback.label("Castle Core"), SiegeFeedback.plain(".", SiegeFeedback.DENY)));
                return;
            }
            if (!siegeService.canBatteringRamDamage(core, block)) {
                playDenySound(player, block.getLocation());
                SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.label("Flame Drill"), SiegeFeedback.plain(" needs a ", SiegeFeedback.DENY), SiegeFeedback.bold("Protected", SiegeFeedback.DENY), SiegeFeedback.plain(" claim block.", SiegeFeedback.DENY)));
                return;
            }
        } else if (!SiegeBlockEligibility.isWildernessBreakable(siegeService.getConfig(), block)) {
            playDenySound(player, block.getLocation());
            SiegeFeedback.denyMessage(player, "Flame Drill needs a breakable block.");
            return;
        }

        if (flameDrill.hasActiveDrill(player.getUniqueId())) {
            playDenySound(player, block.getLocation());
            SiegeFeedback.denyMessage(player, "Only one Flame Drill at a time — wait until yours finishes.");
            return;
        }

        long now = System.currentTimeMillis();
        Long last = flameDrillCooldown.get(player.getUniqueId());
        if (last != null && now - last < 600L) {
            playDenySound(player, block.getLocation());
            return;
        }

        ItemStack live = drillItem;
        if (live == null || live.getType().isAir()) {
            live = hand == EquipmentSlot.OFF_HAND
                    ? player.getInventory().getItemInOffHand()
                    : player.getInventory().getItemInMainHand();
        }
        int budget = siegeService.getItems().getSiegeCharges(live);
        if (budget <= 0) {
            playDenySound(player, block.getLocation());
            SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.plain("This ", SiegeFeedback.DENY), SiegeFeedback.label("Flame Drill"), SiegeFeedback.plain(" has ", SiegeFeedback.DENY), SiegeFeedback.bold("no charges left", SiegeFeedback.DENY), SiegeFeedback.plain(".", SiegeFeedback.DENY)));
            return;
        }

        BlockFace planeNormal = hitFace == null || hitFace == BlockFace.SELF
                ? BlockFace.NORTH
                : hitFace;
        if (!siegeService.consumeSupplyForPlant(player, "flame_drill")) {
            playDenySound(player, block.getLocation());
            return;
        }
        if (!flameDrill.deploy(player, block, planeNormal, budget)) {
            siegeService.refundSupply(player, "flame_drill");
            playDenySound(player, block.getLocation());
            return;
        }

        flameDrillCooldown.put(player.getUniqueId(), now);
        if (siegeService.getConfig().isFlameDrillConsumeOnPlace()) {
            consumeFromHand(player, hand == null ? EquipmentSlot.HAND : hand,
                    stack -> siegeService.getItems().readToolType(stack)
                            .filter(t -> t == SiegeToolType.FLAME_DRILL).isPresent());
        }
    }

    private void tryUseSapperCharge(Player player, Block floor, ItemStack sapperItem, EquipmentSlot hand) {
        if (player == null || floor == null) {
            return;
        }
        Optional<String> deny = sapperCharge.denyReason(player, floor);
        if (deny.isPresent()) {
            playDenySound(player, floor.getLocation());
            SiegeFeedback.denyMessage(player, deny.get());
            return;
        }

        long now = System.currentTimeMillis();
        Long last = sapperCooldown.get(player.getUniqueId());
        int cd = siegeService.getConfig().getSapperCooldownMillis();
        if (last != null && now - last < cd) {
            playDenySound(player, floor.getLocation());
            return;
        }

        if (!siegeService.consumeSupplyForPlant(player, "sapper_charge")) {
            playDenySound(player, floor.getLocation());
            return;
        }
        if (!sapperCharge.deploy(player, floor)) {
            siegeService.refundSupply(player, "sapper_charge");
            playDenySound(player, floor.getLocation());
            Optional<String> again = sapperCharge.denyReason(player, floor);
            SiegeFeedback.denyMessage(player, again.orElse("Cannot plant Sapper Charge here."));
            return;
        }

        sapperCooldown.put(player.getUniqueId(), now);
        if (siegeService.getConfig().isSapperConsumeOnPlace()) {
            consumeFromHand(player, hand == null ? EquipmentSlot.HAND : hand,
                    stack -> siegeService.getItems().readToolType(stack)
                            .filter(t -> t == SiegeToolType.SAPPER_CHARGE).isPresent());
        }
    }

    private void tryUseSiegeLadder(
            Player player, Block wall, BlockFace hitFace, ItemStack ladderItem, EquipmentSlot hand
    ) {
        if (player == null || wall == null) {
            return;
        }
        Optional<String> deny = siegeLadder.plantDenyReason(player, wall, hitFace);
        if (deny.isPresent()) {
            playDenySound(player, wall.getLocation());
            SiegeFeedback.denyMessage(player, deny.get());
            return;
        }

        long now = System.currentTimeMillis();
        Long last = siegeLadderCooldown.get(player.getUniqueId());
        int cd = siegeService.getConfig().getSiegeLadderCooldownMillis();
        if (last != null && now - last < cd) {
            playDenySound(player, wall.getLocation());
            return;
        }

        String tierId = siegeService.getItems().readLadderTier(ladderItem)
                .orElseGet(() -> siegeService.getConfig().getSiegeLadderDefaultTier());
        if (!siegeService.consumeSupplyForPlant(player, "siege_ladder")) {
            playDenySound(player, wall.getLocation());
            return;
        }
        if (!siegeLadder.deploy(player, wall, hitFace, tierId)) {
            siegeService.refundSupply(player, "siege_ladder");
            playDenySound(player, wall.getLocation());
            Optional<String> again = siegeLadder.plantDenyReason(player, wall, hitFace);
            SiegeFeedback.denyMessage(player, again.orElse("Cannot plant Siege Ladder here."));
            return;
        }

        siegeLadderCooldown.put(player.getUniqueId(), now);
        if (siegeService.getConfig().isSiegeLadderConsumeOnPlace()) {
            consumeFromHand(player, hand == null ? EquipmentSlot.HAND : hand,
                    stack -> siegeService.getItems().readToolType(stack)
                            .filter(t -> t == SiegeToolType.SIEGE_LADDER).isPresent());
        }
    }

    private void tryPlantCastleGate(
            Player player, Block wall, BlockFace hitFace, ItemStack gateItem, EquipmentSlot hand
    ) {
        if (player == null || wall == null) {
            return;
        }
        Optional<String> deny = castleGate.denyPlantReason(player, wall, hitFace);
        if (deny.isPresent()) {
            playDenySound(player, wall.getLocation());
            SiegeFeedback.denyMessage(player, deny.get());
            return;
        }

        long now = System.currentTimeMillis();
        Long last = castleGateCooldown.get(player.getUniqueId());
        int cd = siegeService.getConfig().getCastleGatePlantCooldownMillis();
        if (last != null && now - last < cd) {
            playDenySound(player, wall.getLocation());
            return;
        }

        if (!siegeService.consumeSupplyForPlant(player, "castle_gate")) {
            playDenySound(player, wall.getLocation());
            return;
        }
        if (!castleGate.deploy(player, wall, hitFace, gateItem)) {
            siegeService.refundSupply(player, "castle_gate");
            playDenySound(player, wall.getLocation());
            SiegeFeedback.denyMessage(player, "Cannot place Castle Gate here.");
            return;
        }

        castleGateCooldown.put(player.getUniqueId(), now);
        if (siegeService.getConfig().isCastleGateConsumeOnPlace()) {
            consumeFromHand(player, hand == null ? EquipmentSlot.HAND : hand,
                    stack -> siegeService.getItems().readToolType(stack)
                            .filter(t -> t == SiegeToolType.CASTLE_GATE).isPresent());
        }
    }

    private void tryPlantCatapult(Player player, Block floor, ItemStack catapultItem, EquipmentSlot hand) {
        if (player == null || floor == null) {
            return;
        }
        Optional<String> deny = catapult.denyPlantReason(player, floor);
        if (deny.isPresent()) {
            playDenySound(player, floor.getLocation());
            SiegeFeedback.denyMessage(player, deny.get());
            return;
        }

        long now = System.currentTimeMillis();
        Long last = catapultCooldown.get(player.getUniqueId());
        int cd = siegeService.getConfig().getCatapultCooldownMillis();
        if (last != null && now - last < cd) {
            playDenySound(player, floor.getLocation());
            return;
        }

        if (!siegeService.consumeSupplyForPlant(player, "catapult")) {
            playDenySound(player, floor.getLocation());
            return;
        }
        if (!catapult.deploy(player, floor)) {
            siegeService.refundSupply(player, "catapult");
            playDenySound(player, floor.getLocation());
            Optional<String> again = catapult.denyPlantReason(player, floor);
            SiegeFeedback.denyMessage(player, again.orElse("Cannot plant Catapult here."));
            return;
        }

        catapultCooldown.put(player.getUniqueId(), now);
        if (siegeService.getConfig().isCatapultConsumeOnPlace()) {
            consumeFromHand(player, hand == null ? EquipmentSlot.HAND : hand,
                    stack -> siegeService.getItems().readToolType(stack)
                            .filter(t -> t == SiegeToolType.CATAPULT).isPresent());
        }
    }

    private void tryPlantLargeRam(
            Player player, Block wall, BlockFace hitFace, ItemStack ramItem, EquipmentSlot hand
    ) {
        if (player == null || wall == null) {
            return;
        }
        Optional<String> deny = largeBatteringRam.denyPlantReason(player, wall, hitFace);
        if (deny.isPresent()) {
            playDenySound(player, wall.getLocation());
            SiegeFeedback.denyMessage(player, deny.get());
            return;
        }

        long now = System.currentTimeMillis();
        Long last = largeRamCooldown.get(player.getUniqueId());
        int cd = siegeService.getConfig().getLargeRamPlantCooldownMillis();
        if (last != null && now - last < cd) {
            playDenySound(player, wall.getLocation());
            return;
        }

        if (!siegeService.consumeSupplyForPlant(player, "large_battering_ram")) {
            playDenySound(player, wall.getLocation());
            return;
        }
        if (!largeBatteringRam.deploy(player, wall, hitFace)) {
            siegeService.refundSupply(player, "large_battering_ram");
            playDenySound(player, wall.getLocation());
            Optional<String> again = largeBatteringRam.denyPlantReason(player, wall, hitFace);
            SiegeFeedback.denyMessage(player, again.orElse("Cannot plant Large Battering Ram here."));
            return;
        }

        largeRamCooldown.put(player.getUniqueId(), now);
        if (siegeService.getConfig().isLargeRamConsumeOnPlace()) {
            consumeFromHand(player, hand == null ? EquipmentSlot.HAND : hand,
                    stack -> siegeService.getItems().readToolType(stack)
                            .filter(t -> t == SiegeToolType.LARGE_BATTERING_RAM).isPresent());
        }
    }

    /**
     * Plant a held battering ram / large ram against a closed castle gate
     * (door plane is air + Interaction, so block clicks often miss).
     * @return true if the held item was a ram tool (plant attempted or denied).
     */
    public boolean tryPlantRamAgainstGate(Player player, SiegeCastleGateService.DeployedGate gate) {
        if (player == null || gate == null) {
            return false;
        }
        ItemStack item = player.getInventory().getItemInMainHand();
        Optional<SiegeToolType> held = siegeService.getItems().readToolType(item);
        if (held.isEmpty()) {
            return false;
        }
        if (held.get() != SiegeToolType.BATTERING_RAM
                && held.get() != SiegeToolType.LARGE_BATTERING_RAM) {
            return false;
        }
        if (gate.open || gate.animating || gate.breached) {
            playDenySound(player, player.getLocation());
            SiegeFeedback.denyMessage(player, "Close the gate first.");
            return true;
        }
        Block wall = gate.ramPlantWall();
        if (wall == null) {
            playDenySound(player, player.getLocation());
            SiegeFeedback.denyMessage(player, "Cannot plant on this castle gate.");
            return true;
        }
        if (held.get() == SiegeToolType.BATTERING_RAM) {
            tryUseBatteringRamOnGate(player, gate, item, EquipmentSlot.HAND);
            return true;
        }
        tryPlantLargeRam(player, wall, gate.outward, item, EquipmentSlot.HAND);
        return true;
    }

    /**
     * Gate-targeted small ram: skip wilderness solid-block checks (door is air).
     */
    private void tryUseBatteringRamOnGate(
            Player player,
            SiegeCastleGateService.DeployedGate gate,
            ItemStack ramItem,
            EquipmentSlot hand
    ) {
        Block wall = gate.ramPlantWall();
        if (wall == null) {
            return;
        }
        Optional<SiegeCore> claimOpt = siegeService.findClaimAt(wall);
        if (claimOpt.isEmpty()) {
            claimOpt = siegeService.findClaimAt(gate.anchorBlock());
        }
        if (claimOpt.isPresent()) {
            SiegeCore core = claimOpt.get();
            if (core.getState() == CoreState.DECAYED) {
                playDenySound(player, wall.getLocation());
                SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY,
                        SiegeFeedback.plain("This claim has ", SiegeFeedback.DENY),
                        SiegeFeedback.bold("decayed", SiegeFeedback.DENY),
                        SiegeFeedback.plain(".", SiegeFeedback.DENY)));
                return;
            }
        }

        if (batteringRam.hasActiveRam(player.getUniqueId())) {
            playDenySound(player, wall.getLocation());
            SiegeFeedback.denyMessage(player,
                    "Only one Battering Ram at a time — wait until yours finishes smashing.");
            return;
        }

        long now = System.currentTimeMillis();
        Long last = batteringRamCooldown.get(player.getUniqueId());
        if (last != null && now - last < 800L) {
            playDenySound(player, wall.getLocation());
            return;
        }

        ItemStack live = ramItem;
        if (live == null || live.getType().isAir()) {
            live = player.getInventory().getItemInMainHand();
        }
        int charges = siegeService.getItems().getSiegeCharges(live);
        int ramCost = siegeService.getConfig().getRamChargeCostPerSmash();
        if (charges < ramCost) {
            playDenySound(player, wall.getLocation());
            SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY,
                    SiegeFeedback.plain("This ", SiegeFeedback.DENY),
                    SiegeFeedback.label("Battering Ram"),
                    SiegeFeedback.plain(" has ", SiegeFeedback.DENY),
                    SiegeFeedback.bold("no charges left", SiegeFeedback.DENY),
                    SiegeFeedback.plain(".", SiegeFeedback.DENY)));
            return;
        }

        if (!siegeService.consumeSupplyForPlant(player, "battering_ram")) {
            playDenySound(player, wall.getLocation());
            return;
        }
        if (!batteringRam.deploy(player, wall, gate.outward, charges)) {
            siegeService.refundSupply(player, "battering_ram");
            playDenySound(player, wall.getLocation());
            return;
        }

        batteringRamCooldown.put(player.getUniqueId(), now);
        consumeFromHand(player, hand == null ? EquipmentSlot.HAND : hand,
                stack -> siegeService.getItems().readToolType(stack)
                        .filter(t -> t == SiegeToolType.BATTERING_RAM).isPresent());
    }

    /**
     * Operate planted large ram: sneak-left retrieve when in range.
     */
    private boolean handleLargeRamOperate(Player player, PlayerInteractEvent event, ItemStack item) {
        if (!largeBatteringRam.hasActive(player.getUniqueId())) {
            return false;
        }
        Action action = event.getAction();
        boolean left = action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK;
        if (!left) {
            return false;
        }
        if (item != null && !item.getType().isAir()) {
            Optional<SiegeToolType> held = siegeService.getItems().readToolType(item);
            if (held.isPresent() && held.get() != SiegeToolType.LARGE_BATTERING_RAM) {
                return false;
            }
        }
        if (!largeBatteringRam.isInOperateRange(player)) {
            return false;
        }
        if (player.isSneaking()) {
            event.setCancelled(true);
            event.setUseItemInHand(Event.Result.DENY);
            event.setUseInteractedBlock(Event.Result.DENY);
            if (largeBatteringRam.tryPickup(player) && !largeBatteringRam.hasActive(player.getUniqueId())) {
                siegeService.refundSupplyForPickup(player, "large_battering_ram");
            }
            return true;
        }
        return false;
    }

    /**
     * Operate planted catapult: load / unload / aim / pickup.
     * Only intercepts when the player is focused on their catapult (in range + looking),
     * so other siege tools keep working while a catapult is deployed.
     */
    private boolean handleCatapultOperate(Player player, PlayerInteractEvent event, ItemStack item) {
        if (!catapult.hasActive(player.getUniqueId())) {
            return false;
        }
        Action action = event.getAction();
        boolean left = action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK;
        boolean right = action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK;
        if (!left && !right) {
            return false;
        }

        // Never steal clicks meant for other siege tools (boomstick, ram, dig tools, etc.)
        if (item != null && !item.getType().isAir()) {
            Optional<SiegeToolType> held = siegeService.getItems().readToolType(item);
            if (held.isPresent()) {
                SiegeToolType t = held.get();
                if (t != SiegeToolType.CATAPULT) {
                    return false;
                }
                // Holding another catapult item + right-click block = plant (handled above)
                if (right && event.getClickedBlock() != null) {
                    return false;
                }
            }
        }

        boolean holdingExplosive = item != null && siegeService.getItems().isCatapultExplosive(item);
        boolean focused = catapult.isOperatingFocus(player);
        boolean aiming = catapult.isAiming(player.getUniqueId());

        // Load: holding explosive + in focus
        if (right && holdingExplosive) {
            if (!focused && !aiming) {
                return false;
            }
            event.setCancelled(true);
            event.setUseItemInHand(Event.Result.DENY);
            event.setUseInteractedBlock(Event.Result.DENY);
            catapult.tryLoad(player, item);
            return true;
        }

        // Aiming: hold RMB zooms — never cancel (shield raise needed)
        if (aiming && right) {
            catapult.tryHoldAimZoom(player);
            return true;
        }

        if (!focused) {
            return false;
        }

        if (left && player.isSneaking()) {
            event.setCancelled(true);
            event.setUseItemInHand(Event.Result.DENY);
            event.setUseInteractedBlock(Event.Result.DENY);
            if (catapult.tryPickup(player) && !catapult.hasActive(player.getUniqueId())) {
                siegeService.refundSupplyForPickup(player, "catapult");
            }
            return true;
        }

        if (right && player.isSneaking()) {
            event.setCancelled(true);
            event.setUseItemInHand(Event.Result.DENY);
            event.setUseInteractedBlock(Event.Result.DENY);
            catapult.tryUnload(player);
            return true;
        }

        return false;
    }

    private void tryUseRepairWand(Player player, ItemStack wand, Block block, BlockFace hitFace) {
        if (player == null || wand == null || block == null) {
            return;
        }
        Optional<SiegeCore> claimOpt = siegeService.findClaimAt(block);
        if (claimOpt.isEmpty()) {
            playDenySound(player, block.getLocation());
            SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.label("Repair Wand"), SiegeFeedback.plain(" only works on your ", SiegeFeedback.DENY), SiegeFeedback.label("Castle Core"), SiegeFeedback.plain(" claim.", SiegeFeedback.DENY)));
            return;
        }
        SiegeCore core = claimOpt.get();
        if (core.getState() == CoreState.DECAYED) {
            playDenySound(player, block.getLocation());
            SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.plain("This claim has ", SiegeFeedback.DENY), SiegeFeedback.bold("decayed", SiegeFeedback.DENY), SiegeFeedback.plain(".", SiegeFeedback.DENY)));
            return;
        }
        if (!siegeService.isMember(core, player.getUniqueId())) {
            playDenySound(player, block.getLocation());
            SiegeFeedback.denyMessage(player, "Only claim members can repair walls.");
            return;
        }
        if (siegeService.isRaidActive(core)) {
            playDenySound(player, block.getLocation());
            SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY,
                    SiegeFeedback.bold("Raid active", SiegeFeedback.DENY),
                    SiegeFeedback.dash(),
                    SiegeFeedback.plain("Repair Wand locked until the raid ends.", SiegeFeedback.DENY)));
            return;
        }
        if (siegeService.findCoreBlock(block).isPresent()) {
            SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.plain("The ", SiegeFeedback.DENY), SiegeFeedback.label("Castle Core"), SiegeFeedback.plain(" cannot be repaired with this wand.", SiegeFeedback.DENY)));
            return;
        }

        long now = System.currentTimeMillis();
        Long last = repairWandCooldown.get(player.getUniqueId());
        int cd = siegeService.getConfig().getRepairWandCooldownMillis();
        if (last != null && now - last < cd) {
            return;
        }

        int charges = siegeService.getItems().getRepairWandCharges(wand);
        if (charges <= 0) {
            playDenySound(player, block.getLocation());
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                    SiegeFeedback.bold("Wand empty", SiegeFeedback.WARN),
                    SiegeFeedback.dash(),
                    SiegeFeedback.action("sneak + right-click"),
                    SiegeFeedback.plain(" with a "),
                    SiegeFeedback.label("Rune Shard"),
                    SiegeFeedback.plain(" to recharge.")));
            return;
        }

        boolean offline = siegeService.usesOfflineDefense(core);
        long budget = charges;
        SiegeCastleGateService.GateRepairResult gateRepair =
                castleGate.repairNear(player, block, budget);
        budget -= gateRepair.chargesSpent();
        SiegeService.RepairResult result = budget > 0L
                ? siegeService.repairClaimSphere(core, block, offline, budget)
                : new SiegeService.RepairResult(0, 0L, 0L);
        repairWandCooldown.put(player.getUniqueId(), now);

        long totalHp = gateRepair.hpRestored() + result.hpRestored();
        long totalSpent = gateRepair.chargesSpent() + result.chargesSpent();
        if (totalHp <= 0L) {
            playDenySound(player, block.getLocation());
            SiegeFeedback.warn(player, "Nothing damaged in this area.");
            return;
        }

        int max = siegeService.getItems().getRepairWandMaxCharges(wand);
        int left = charges - (int) Math.min(Integer.MAX_VALUE, totalSpent);
        siegeService.getItems().setRepairWandCharges(wand, left);
        block.getWorld().playSound(block.getLocation(), Sound.BLOCK_ENCHANTMENT_TABLE_USE,
                SoundCategory.PLAYERS, 0.9f, 1.35f);
        block.getWorld().playSound(block.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME,
                SoundCategory.PLAYERS, 0.7f, 1.2f);
        int blocks = result.blocksRepaired() + (gateRepair.touched() ? 1 : 0);
        // Gate repair already sent its own message when it was the only work.
        if (result.hpRestored() > 0L || !gateRepair.touched()) {
            SiegeFeedback.success(player, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                    SiegeFeedback.bold("Repaired", SiegeFeedback.SUCCESS),
                    SiegeFeedback.plain(" ", SiegeFeedback.SUCCESS),
                    SiegeFeedback.value(String.valueOf(blocks)),
                    SiegeFeedback.plain(" block(s)", SiegeFeedback.SUCCESS),
                    SiegeFeedback.sep(),
                    SiegeFeedback.plain("+", SiegeFeedback.SUCCESS),
                    SiegeFeedback.value(String.valueOf(totalHp)),
                    SiegeFeedback.plain(" HP", SiegeFeedback.SUCCESS),
                    SiegeFeedback.sep(),
                    SiegeFeedback.plain("charges ", SiegeFeedback.HINT),
                    SiegeFeedback.value(left + "/" + max)));
        } else {
            // Still show remaining charges after gate-only repair.
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                    SiegeFeedback.label("Wand"),
                    SiegeFeedback.plain(" "),
                    SiegeFeedback.value(left + "/" + max),
                    SiegeFeedback.plain(" charges")));
        }
        siegeService.save();
    }

    private void tryRechargeRepairWand(Player player, ItemStack wand) {
        if (player == null || wand == null) {
            return;
        }
        int max = siegeService.getItems().getRepairWandMaxCharges(wand);
        int charges = siegeService.getItems().getRepairWandCharges(wand);
        if (charges >= max) {
            SiegeFeedback.warn(player, "Wand is already fully charged.");
            return;
        }

        ItemStack fuel = findManaFuelToConsume(player);
        if (fuel == null) {
            SiegeFeedback.softHint(player, "Hold Rune Shard / Seal / Glyph / Elder Rune (off-hand or inventory) to recharge.");
            return;
        }

        int per = siegeService.getItems().manaFuelWandCharge(fuel);
        int next = Math.min(max, charges + per);
        if (player.getGameMode() != org.bukkit.GameMode.CREATIVE) {
            fuel.setAmount(fuel.getAmount() - 1);
        }
        siegeService.getItems().setRepairWandCharges(wand, next);
        player.getWorld().playSound(player.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE,
                SoundCategory.PLAYERS, 0.8f, 1.4f);
        SiegeFeedback.success(player, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                SiegeFeedback.label("Wand"),
                SiegeFeedback.plain(" recharged ", SiegeFeedback.SUCCESS),
                SiegeFeedback.value("+" + (next - charges)),
                SiegeFeedback.sep(),
                SiegeFeedback.value(next + "/" + max),
                SiegeFeedback.plain(" charges", SiegeFeedback.HINT)));
    }

    /** Prefer rune, then stone, gem, crystal (off-hand first within each tier). */
    private ItemStack findManaFuelToConsume(Player player) {
        ItemStack off = player.getInventory().getItemInOffHand();
        if (siegeService.getItems().isManaRune(off)) {
            return off;
        }
        ItemStack rune = findInInventory(player, true, false, false, false);
        if (rune != null) {
            return rune;
        }
        if (siegeService.getItems().isManaStone(off)) {
            return off;
        }
        ItemStack stone = findInInventory(player, false, true, false, false);
        if (stone != null) {
            return stone;
        }
        if (siegeService.getItems().isManaGem(off)) {
            return off;
        }
        ItemStack gem = findInInventory(player, false, false, true, false);
        if (gem != null) {
            return gem;
        }
        if (siegeService.getItems().isManaCrystal(off)) {
            return off;
        }
        return findInInventory(player, false, false, false, true);
    }

    private ItemStack findInInventory(Player player, boolean rune, boolean stone, boolean gem, boolean crystal) {
        for (ItemStack stack : player.getInventory().getContents()) {
            if (stack == null) {
                continue;
            }
            if (rune && siegeService.getItems().isManaRune(stack)) {
                return stack;
            }
            if (stone && siegeService.getItems().isManaStone(stack)) {
                return stack;
            }
            if (gem && siegeService.getItems().isManaGem(stack)) {
                return stack;
            }
            if (crystal && siegeService.getItems().isManaCrystal(stack)) {
                return stack;
            }
        }
        return null;
    }

    /** Plane normal for the 3x3x1 ram face: hit face if available, else look direction. */
    private static BlockFace resolveRamPlaneNormal(Player player, Block block) {
        org.bukkit.util.RayTraceResult ray = player.rayTraceBlocks(6);
        if (ray != null && ray.getHitBlockFace() != null
                && ray.getHitBlock() != null
                && ray.getHitBlock().equals(block)) {
            return ray.getHitBlockFace();
        }
        float pitch = player.getLocation().getPitch();
        if (pitch >= 45f) {
            return BlockFace.UP;
        }
        if (pitch <= -45f) {
            return BlockFace.DOWN;
        }
        return player.getFacing();
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSiegeEnginePickup(org.bukkit.event.entity.EntityPickupItemEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        ItemStack stack = event.getItem().getItemStack();
        if (!siegeService.getItems().isSiegeEngine(stack)) {
            return;
        }
        if (!siegeService.getItems().absorbSiegeEnginePickup(player, stack)) {
            return;
        }
        event.setCancelled(true);
        event.getItem().remove();
        player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, SoundCategory.PLAYERS, 0.7f, 1.1f);
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        if (plugin.getCoreMiningService() != null) {
            plugin.getCoreMiningService().abort(event.getPlayer());
        }
        siegeService.getAttunedCore(event.getPlayer().getUniqueId()).ifPresent(core -> {
            siegeService.onMemberQuit(core, event.getPlayer().getUniqueId());
            siegeService.save();
        });
        lastLocations.remove(event.getPlayer().getUniqueId());
        batteringRamCooldown.remove(event.getPlayer().getUniqueId());
        flameDrillCooldown.remove(event.getPlayer().getUniqueId());
        sapperCooldown.remove(event.getPlayer().getUniqueId());
        siegeLadderCooldown.remove(event.getPlayer().getUniqueId());
        catapultCooldown.remove(event.getPlayer().getUniqueId());
        largeRamCooldown.remove(event.getPlayer().getUniqueId());
        repairWandCooldown.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        siegeService.getAttunedCore(event.getPlayer().getUniqueId()).ifPresent(core -> {
            core.setOfflineBufferStartedAt(0L);
            siegeService.refreshCoreState(core);
            siegeService.showPerimeter(core);
            siegeService.save();
        });
    }

    @EventHandler
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        siegeService.onPlayerChangedWorld(event.getPlayer());
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        siegeService.onWorldLoaded(event.getWorld());
    }

    @EventHandler
    public void onWorldUnload(WorldUnloadEvent event) {
        siegeService.onWorldUnloaded(event.getWorld());
    }

    private static boolean isLockableContainer(Block block) {
        if (block == null) {
            return false;
        }
        if (block.getState() instanceof Container || block.getState() instanceof InventoryHolder) {
            Material type = block.getType();
            return type != Material.NOTE_BLOCK
                    && type != Material.LECTERN
                    && type != Material.JUKEBOX
                    && type != Material.ENDER_CHEST;
        }
        return false;
    }

    @EventHandler(ignoreCancelled = true)
    public void onLootChestOpen(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player)) {
            return;
        }
        InventoryHolder holder = event.getInventory().getHolder();
        if (!(holder instanceof org.bukkit.block.BlockState state)) {
            // Double chest may use DoubleChest
            if (holder instanceof org.bukkit.block.DoubleChest doubleChest) {
                if (doubleChest.getLeftSide() instanceof org.bukkit.block.BlockState left) {
                    siegeService.getHighlights().clearChest(left.getBlock());
                }
                if (doubleChest.getRightSide() instanceof org.bukkit.block.BlockState right) {
                    siegeService.getHighlights().clearChest(right.getBlock());
                }
            }
            return;
        }
        siegeService.getHighlights().clearChest(state.getBlock());
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (siegeService.getGuideMenu().isGuideInventory(event.getInventory())) {
            event.setCancelled(true);
            if (event.getClickedInventory() == event.getView().getTopInventory()
                    && event.getWhoClicked() instanceof Player player) {
                siegeService.getGuideMenu().handleClick(player, event.getInventory(), event.getSlot());
            }
            return;
        }
        if (siegeService.getCoreMenu().isMenuInventory(event.getInventory())) {
            event.setCancelled(true);
            if (event.getClickedInventory() == event.getView().getTopInventory()
                    && event.getWhoClicked() instanceof Player player) {
                siegeService.getCoreMenu().handleClick(player, event.getInventory(), event.getSlot());
            }
            return;
        }
        if (!siegeService.isCrystalStorage(event.getInventory())) {
            return;
        }
        ItemStack cursor = event.getCursor();
        ItemStack current = event.getCurrentItem();
        if (event.getClickedInventory() == event.getView().getTopInventory()) {
            if (cursor != null && !cursor.getType().isAir() && !siegeService.isValidCrystal(cursor)) {
                event.setCancelled(true);
            }
            return;
        }
        if (current != null && !current.getType().isAir() && !siegeService.isValidCrystal(current)
                && event.isShiftClick()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (siegeService.getGuideMenu().isGuideInventory(event.getInventory())
                || siegeService.getCoreMenu().isMenuInventory(event.getInventory())) {
            event.setCancelled(true);
            return;
        }
        if (!siegeService.isCrystalStorage(event.getInventory())) {
            return;
        }
        for (ItemStack item : event.getNewItems().values()) {
            if (item != null && !item.getType().isAir() && !siegeService.isValidCrystal(item)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (siegeService.isCrystalStorage(event.getInventory())) {
            siegeService.saveCrystalStorage(event.getPlayer().getUniqueId(), event.getInventory());
        }
        if (event.getPlayer() instanceof Player player) {
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (!player.isOnline()) {
                    return;
                }
                boolean enginesCombined = siegeService.getItems().consolidateSiegeEngines(player);
                if (enginesCombined) {
                    SiegeFeedback.success(player, SiegeFeedback.line(SiegeFeedback.SUCCESS, SiegeFeedback.label("Siege tools"), SiegeFeedback.plain(" combined", SiegeFeedback.SUCCESS)));
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerMove(PlayerMoveEvent event) {
        if (event.getTo() == null || event.getFrom().distanceSquared(event.getTo()) <= 16) {
            return;
        }
        lastLocations.put(event.getPlayer().getUniqueId(), event.getTo());
    }

    /**
     * Block ender pearl / chorus fruit into foreign Castle Core claims
     * (stops wall-skipping into protected land).
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onClaimTeleport(PlayerTeleportEvent event) {
        PlayerTeleportEvent.TeleportCause cause = event.getCause();
        if (cause != PlayerTeleportEvent.TeleportCause.ENDER_PEARL
                && cause != PlayerTeleportEvent.TeleportCause.CHORUS_FRUIT) {
            return;
        }
        Location to = event.getTo();
        if (to == null) {
            return;
        }
        Player player = event.getPlayer();
        if (player.hasPermission("customore.admin")) {
            return;
        }
        Optional<SiegeCore> claimOpt = siegeService.findClaimAt(to);
        if (claimOpt.isEmpty()) {
            return;
        }
        SiegeCore claim = claimOpt.get();
        if (siegeService.isMember(claim, player.getUniqueId())) {
            return;
        }
        event.setCancelled(true);
        SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY,
                SiegeFeedback.bold("Teleport sealed", SiegeFeedback.DENY),
                SiegeFeedback.plain(" by the ", SiegeFeedback.DENY),
                SiegeFeedback.label("Castle Core"),
                SiegeFeedback.plain(".", SiegeFeedback.DENY)));
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityDamage(EntityDamageEvent event) {
        if (siegeService.getHolograms().isHologram(event.getEntity())
                || siegeService.getHighlights().isHighlight(event.getEntity())) {
            event.setCancelled(true);
            return;
        }
        if (event.getEntity() instanceof Player player) {
            lastLocations.remove(player.getUniqueId());
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHologramInteract(PlayerInteractAtEntityEvent event) {
        if (siegeService.getHolograms().isHologram(event.getRightClicked())) {
            event.setCancelled(true);
            return;
        }
        if (siegeService.getHighlights().handleHighlightInteract(event.getPlayer(), event.getRightClicked())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHighlightEntityInteract(PlayerInteractEntityEvent event) {
        if (siegeService.getHighlights().handleHighlightInteract(event.getPlayer(), event.getRightClicked())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHologramHit(EntityDamageByEntityEvent event) {
        if (siegeService.getHolograms().isHologram(event.getEntity())
                || siegeService.getHighlights().isHighlight(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    /** Sneak + left-click stuck siege explosives to retrieve them. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onStuckExplosivePickup(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof ItemDisplay display)) {
            return;
        }
        if (SiegeStuckExplosiveFuse.readKind(display).isEmpty()) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getDamager() instanceof Player player) || !player.isSneaking()) {
            return;
        }
        Optional<String> kind = SiegeStuckExplosiveFuse.readKind(display);
        stuckExplosiveFuse.tryPickup(player, display, siegeService.getItems());
        if (!display.isValid()) {
            kind.ifPresent(value -> siegeService.refundSupplyForPickup(player, switch (value) {
                case SiegeStuckExplosiveFuse.KIND_BOOMSTICK -> "boomstick";
                case SiegeStuckExplosiveFuse.KIND_EXPLOSIVE -> "explosive";
                default -> "catapult_explosive_"
                        + siegeService.getItems().readCatapultExplosiveTier(display.getItemStack()).orElse(1);
            }));
        }
    }

    private static final String NEED_SIEGE_WEAPON = "Need a siege tool";

    private static void denyTool(Player player, Location location) {
        SiegeFeedback.denyNeedSiegeWeapon(player, location);
    }

    private static void playDenySound(Player player, Location location) {
        SiegeFeedback.playDenySound(player, location);
    }

    private static String formatHp(long value) {
        if (value < 1_000L) {
            return Long.toString(value);
        }
        if (value < 1_000_000L) {
            return String.format("%.1fK", value / 1_000.0);
        }
        if (value < 1_000_000_000L) {
            return String.format("%.1fM", value / 1_000_000.0);
        }
        if (value < 1_000_000_000_000L) {
            return String.format("%.1fB", value / 1_000_000_000.0);
        }
        return String.format("%.1fT", value / 1_000_000_000_000.0);
    }

    private static void denyNeedSiegeWeapon(Player player, Location location) {
        denyTool(player, location);
    }

    private static void denySoft(Player player, Location location) {
        denyTool(player, location);
    }

    private static void denyBoomstick(Player player, Location location) {
        SiegeFeedback.playDenySound(player, location);
        SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT, SiegeFeedback.plain("Throw the "), SiegeFeedback.label("Boomstick"), SiegeFeedback.dash(), SiegeFeedback.plain("it fuses on impact.")));
    }

    private static void denyPlantedExplosive(Player player, Location location) {
        SiegeFeedback.playDenySound(player, location);
        SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                SiegeFeedback.plain("Plant the "),
                SiegeFeedback.label("blast charge"),
                SiegeFeedback.plain(" on floor top, then "),
                SiegeFeedback.action("Flint and Steel"),
                SiegeFeedback.plain(" to fuse.")));
    }

    private static void denyReinforced(Player player, Location location) {
        denyTool(player, location);
    }
}
