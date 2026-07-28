package com.customore.siege;

import com.customore.CustomOrePlugin;
import com.customore.ore.OreDefinition;
import com.customore.ore.OreTracker;
import com.customore.siege.guard.CastleGuardService;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.type.NoteBlock;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class SiegeService {

    public record ClaimHit(BlockDamageKey key, UUID coreId, long remaining, long maxHits, long expiresAt) {
        public float progress() {
            if (maxHits <= 0L) {
                return 1f;
            }
            return (float) Math.min(1.0, Math.max(0.0, (maxHits - remaining) / (double) maxHits));
        }
    }

    /** HP pool for siege-damaged blocks outside any claim. */
    public record BlockHpPool(long remaining, long maxHits) {
        public float progress() {
            if (maxHits <= 0L) {
                return 1f;
            }
            return (float) Math.min(1.0, Math.max(0.0, (maxHits - remaining) / (double) maxHits));
        }
    }

    public record BlockDamageKey(UUID worldId, int x, int y, int z) {
    }

    public static final class CrystalStorageHolder implements InventoryHolder {
        private final UUID coreId;
        private Inventory inventory;

        public CrystalStorageHolder(UUID coreId) {
            this.coreId = coreId;
        }

        public void attach(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }

        public UUID getCoreId() {
            return coreId;
        }
    }

    private final CustomOrePlugin plugin;
    private final SiegeConfig config;
    private final SiegeStorage storage;
    private final SiegeItems items;
    private final SiegeCoreMenu coreMenu;
    private final SiegeGuideMenu guideMenu;
    private final SiegeHologramService holograms;
    private final SiegeHighlightService highlights;
    private final SiegeCoreBeaconService beacons;
    private final SiegeBossBarService bossBars;
    private SiegeRaidFlagService raidFlagService;
    private CastleGuardService castleGuardService;
    private final Map<UUID, SiegeCore> cores = new ConcurrentHashMap<>();
    /** worldName:x:y:z → core id — packet-safe castle core lookups */
    private final Map<String, UUID> coreBlockIndex = new ConcurrentHashMap<>();
    /** worldName → cores in that world (claim lookups) */
    private final Map<String, List<SiegeCore>> coresByWorld = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> attunements = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> pendingInvites = new ConcurrentHashMap<>();
    private final Map<BlockDamageKey, ClaimHit> claimHits = new ConcurrentHashMap<>();
    private final Map<BlockDamageKey, BlockHpPool> wildernessHits = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> openCrystalViews = new ConcurrentHashMap<>();
    private final Map<UUID, BukkitTask> perimeterTasks = new ConcurrentHashMap<>();
    private BukkitTask ticker;
    private volatile boolean dirty;
    private long lastSaveAt;
    private int crackRefreshCounter;
    private static final long SAVE_INTERVAL_MS = 5_000L;
    private static final int CRACK_REFRESH_INTERVAL_TICKS = 5;

    public SiegeService(CustomOrePlugin plugin, SiegeConfig config, SiegeStorage storage, SiegeItems items) {
        this.plugin = plugin;
        this.config = config;
        this.storage = storage;
        this.items = items;
        this.coreMenu = new SiegeCoreMenu(this);
        this.guideMenu = new SiegeGuideMenu(this);
        this.holograms = new SiegeHologramService(plugin, this);
        this.highlights = new SiegeHighlightService(plugin, this);
        this.beacons = new SiegeCoreBeaconService(plugin, this);
        this.bossBars = new SiegeBossBarService(plugin, this);
        load();
    }

    /**
     * Charges the configured supply cost before a siege tool is deployed.
     */
    public boolean consumeSupplyForPlant(Player player, String costId) {
        return plugin.getSiegeSupplyService().trySpend(player, config.supplyCost(costId));
    }

    public void setRaidFlagService(SiegeRaidFlagService raidFlagService) {
        this.raidFlagService = raidFlagService;
    }

    public void setCastleGuardService(CastleGuardService castleGuardService) {
        this.castleGuardService = castleGuardService;
    }

    /**
     * Whether this player may assault the claim with siege weapons.
     * Claim members may always hit their own claim (practice — no raid started).
     * Outsiders need an ACTIVE Raid Flag session when progression is enabled.
     */
    public boolean canAssaultClaim(Player player, SiegeCore core) {
        return player != null && canAssaultClaim(player.getUniqueId(), core);
    }

    public boolean canAssaultClaim(UUID playerId, SiegeCore core) {
        if (core == null || playerId == null) {
            return false;
        }
        // Own-claim practice: members smash walls with siege gear without declaring war.
        // refreshRaidTimer / startRaidIfNeeded already no-op for members.
        if (isMember(core, playerId)) {
            return true;
        }
        return !config.isProgressionEnabled()
                || (raidFlagService != null && raidFlagService.isAssaultAllowed(playerId, core));
    }

    public void refundSupply(Player player, String costId) {
        plugin.getSiegeSupplyService().refund(player, config.supplyCost(costId));
    }

    public void refundSupplyForPickup(Player player, String costId) {
        int cost = config.supplyCost(costId);
        int refund = (int) Math.floor(cost * (config.getSupplyPickupRefundPercent() / 100.0));
        plugin.getSiegeSupplyService().refund(player, refund);
    }

    public void load() {
        claimHits.clear();
        wildernessHits.clear();
        cores.clear();
        coreBlockIndex.clear();
        coresByWorld.clear();
        attunements.clear();
        highlights.removeAll();
        boolean migrated = false;
        boolean dropped = false;
        for (SiegeCore core : storage.loadCores()) {
            World world = Bukkit.getWorld(core.getWorldName());
            if (world != null) {
                if (core.getWorldUid() == null) {
                    // Legacy save — bind to the currently loaded world once
                    core.setWorldUid(world.getUID());
                    migrated = true;
                } else if (!core.getWorldUid().equals(world.getUID())) {
                    plugin.getLogger().warning("Dropping Castle Core " + core.getId()
                            + " in '" + core.getWorldName()
                            + "' — world was recreated (claim reset for new world).");
                    dropped = true;
                    continue;
                }
            }
            cores.put(core.getId(), core);
            indexCoreBlock(core);
            rebuildAttunements(core);
        }
        for (ClaimHit hit : storage.loadBlockDamage()) {
            if (!cores.containsKey(hit.coreId())) {
                continue;
            }
            World world = Bukkit.getWorld(hit.key().worldId());
            if (world == null) {
                continue;
            }
            Block block = world.getBlockAt(hit.key().x(), hit.key().y(), hit.key().z());
            if (block.getType().isAir() || defenseRule(block).isEmpty()) {
                continue;
            }
            claimHits.put(hit.key(), hit);
        }
        for (SiegeCore core : cores.values()) {
            syncCoreBlock(core);
            holograms.spawnOrUpdate(core);
            highlights.refreshCore(core);
            beacons.refresh(core);
            if (core.getState() == CoreState.DOWNED) {
                highlights.highlightChests(core);
            }
        }
        refreshCracks();
        if (migrated || dropped) {
            dirty = true;
            save();
        }
    }

    /**
     * When a world (re)loads: bind legacy cores or drop claims if the world folder was replaced.
     */
    public void onWorldLoaded(World world) {
        if (world == null) {
            return;
        }
        List<SiegeCore> listed = coresByWorld.get(world.getName());
        if (listed == null || listed.isEmpty()) {
            return;
        }
        boolean changed = false;
        for (SiegeCore core : List.copyOf(listed)) {
            if (core.getWorldUid() == null) {
                core.setWorldUid(world.getUID());
                changed = true;
                continue;
            }
            if (!core.getWorldUid().equals(world.getUID())) {
                plugin.getLogger().warning("Dropping Castle Core " + core.getId()
                        + " — world '" + world.getName() + "' was recreated.");
                removeCore(core, false);
                changed = true;
            }
        }
        if (changed) {
            dirty = true;
            save();
        }
    }

    /** Clear runtime siege HP / cracks for an unloaded world (cores stay on disk). */
    public void onWorldUnloaded(World world) {
        if (world == null) {
            return;
        }
        UUID worldId = world.getUID();
        claimHits.entrySet().removeIf(e -> e.getKey().worldId().equals(worldId));
        wildernessHits.entrySet().removeIf(e -> e.getKey().worldId().equals(worldId));
        for (SiegeCore core : cores.values()) {
            if (world.getName().equals(core.getWorldName())) {
                holograms.remove(core.getId());
                highlights.clearCore(core.getId());
                bossBars.hide(core);
            }
        }
    }

    /** Player left a world — stop perimeter particles and local UI for that world. */
    public void onPlayerChangedWorld(Player player) {
        if (player == null) {
            return;
        }
        UUID playerId = player.getUniqueId();
        BukkitTask perimeter = perimeterTasks.remove(playerId);
        if (perimeter != null) {
            perimeter.cancel();
        }
        getAttunedCore(playerId).ifPresent(core -> {
            if (player.getWorld().getName().equals(core.getWorldName())) {
                showPerimeter(core, player);
            }
        });
    }

    /** Packet-thread safe: true if a Castle Core is registered at these coords. */
    public boolean isCorePosition(String worldName, int x, int y, int z) {
        return coreBlockIndex.containsKey(coreBlockKey(worldName, x, y, z));
    }

    public Optional<UUID> getCoreIdAt(String worldName, int x, int y, int z) {
        return Optional.ofNullable(coreBlockIndex.get(coreBlockKey(worldName, x, y, z)));
    }

    private void indexCoreBlock(SiegeCore core) {
        coreBlockIndex.put(coreBlockKey(core.getWorldName(), core.getX(), core.getY(), core.getZ()), core.getId());
        coresByWorld.computeIfAbsent(core.getWorldName(), w -> new java.util.concurrent.CopyOnWriteArrayList<>())
                .removeIf(c -> c.getId().equals(core.getId()));
        coresByWorld.get(core.getWorldName()).add(core);
    }

    private void unindexCoreBlock(SiegeCore core) {
        coreBlockIndex.remove(coreBlockKey(core.getWorldName(), core.getX(), core.getY(), core.getZ()), core.getId());
        List<SiegeCore> list = coresByWorld.get(core.getWorldName());
        if (list != null) {
            list.removeIf(c -> c.getId().equals(core.getId()));
            if (list.isEmpty()) {
                coresByWorld.remove(core.getWorldName(), list);
            }
        }
    }

    private static String coreBlockKey(String worldName, int x, int y, int z) {
        return worldName + ":" + x + ":" + y + ":" + z;
    }

    public void start() {
        stop();
        ticker = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
        holograms.updateAll();
        highlights.refreshAll();
        beacons.start();
    }

    public void stop() {
        if (ticker != null) {
            ticker.cancel();
            ticker = null;
        }
        for (BukkitTask task : perimeterTasks.values()) {
            task.cancel();
        }
        perimeterTasks.clear();
        holograms.removeAll();
        highlights.removeAll();
        beacons.stop();
        bossBars.removeAll();
        save();
    }

    public void reloadConfig() {
        load();
    }

    public void save() {
        storage.saveCores(cores, claimHits.values());
        dirty = false;
        lastSaveAt = System.currentTimeMillis();
    }

    public void markDirty() {
        dirty = true;
    }

    public Optional<SiegeCore> getCore(UUID id) {
        return Optional.ofNullable(cores.get(id));
    }

    public Optional<SiegeCore> getAttunedCore(UUID playerId) {
        UUID coreId = attunements.get(playerId);
        return coreId == null ? Optional.empty() : getCore(coreId);
    }

    public boolean isAttuned(UUID playerId) {
        return attunements.containsKey(playerId);
    }

    public Optional<SiegeCore> findCoreBlock(Block block) {
        if (block == null || block.getWorld() == null) {
            return Optional.empty();
        }
        Optional<UUID> indexed = getCoreIdAt(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
        if (indexed.isPresent()) {
            return getCore(indexed.get());
        }
        // Recovery for slightly-desynced core hosts only.
        if (items.isCoreBlock(block)) {
            List<SiegeCore> worldCores = coresByWorld.get(block.getWorld().getName());
            if (worldCores == null || worldCores.isEmpty()) {
                return Optional.empty();
            }
            for (SiegeCore core : worldCores) {
                if (Math.abs(core.getX() - block.getX()) <= 1
                        && Math.abs(core.getZ() - block.getZ()) <= 1
                        && Math.abs(core.getY() - block.getY()) <= 1) {
                    return Optional.of(core);
                }
            }
        }
        return Optional.empty();
    }

    public Optional<SiegeCore> findClaimAt(Location location) {
        World world = location.getWorld();
        if (world == null) {
            return Optional.empty();
        }
        List<SiegeCore> worldCores = coresByWorld.get(world.getName());
        if (worldCores == null || worldCores.isEmpty()) {
            return Optional.empty();
        }
        int bx = location.getBlockX();
        int bz = location.getBlockZ();
        SiegeCore best = null;
        int bestDist = Integer.MAX_VALUE;
        for (SiegeCore core : worldCores) {
            if (core.getState() == CoreState.DECAYED) {
                continue;
            }
            if (!withinSquare(core, bx, bz)) {
                continue;
            }
            int dist = chebyshevDistance(core, bx, bz);
            if (dist < bestDist) {
                bestDist = dist;
                best = core;
            }
        }
        return Optional.ofNullable(best);
    }

    public Optional<SiegeCore> findClaimAt(Block block) {
        return findClaimAt(block.getLocation());
    }

    public boolean canPlaceCore(Player player, Block target) {
        if (isAttuned(player.getUniqueId())) {
            return false;
        }
        if (!hasOpenSky(target)) {
            return false;
        }
        return canClaimAt(target, CoreTier.TIER1, 1, null);
    }

    public boolean canPlacePortableCore(SiegeItems.PortableCoreData data, Block target) {
        if (data == null || target == null || target.getWorld() == null) {
            return false;
        }
        if (!hasOpenSky(target)) {
            return false;
        }
        // Same core already loaded (failed remove / reload ghost) — allow relocate over its own claim.
        UUID ignoreId = cores.containsKey(data.coreId()) ? data.coreId() : null;
        if (attunedToOtherCore(data.leader(), data.coreId())) {
            return false;
        }
        for (UUID memberId : data.members()) {
            if (attunedToOtherCore(memberId, data.coreId())) {
                return false;
            }
        }
        int members = 1 + data.members().size();
        return canClaimAt(target, data.tier(), members, ignoreId);
    }

    /**
     * True when the Castle Core position has a clear vertical shaft to world top
     * for the configured open-sky footprint (default 3×3).
     */
    public boolean hasOpenSky(Block coreBlock) {
        if (coreBlock == null || coreBlock.getWorld() == null) {
            return false;
        }
        if (!config.isCoreOpenSkyRequired()) {
            return true;
        }
        return hasOpenSkyColumns(
                coreBlock.getWorld(),
                coreBlock.getX(),
                coreBlock.getY(),
                coreBlock.getZ(),
                config.getCoreOpenSkyRadius());
    }

    public static boolean hasOpenSkyColumns(World world, int cx, int cy, int cz, int radius) {
        if (world == null) {
            return false;
        }
        int r = Math.max(0, radius);
        int maxY = world.getMaxHeight();
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int y = cy + 1; y < maxY; y++) {
                    if (blocksOpenSky(world.getBlockAt(cx + dx, y, cz + dz).getType())) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /**
     * True if placing/keeping this block would cover a Castle Core's required open-sky shaft.
     */
    public boolean wouldBlockCoreOpenSky(Block block) {
        if (block == null) {
            return false;
        }
        return wouldBlockCoreOpenSky(block, block.getType());
    }

    public boolean wouldBlockCoreOpenSky(Block block, Material type) {
        if (!config.isCoreOpenSkyRequired() || block == null || block.getWorld() == null) {
            return false;
        }
        if (!blocksOpenSky(type)) {
            return false;
        }
        int r = config.getCoreOpenSkyRadius();
        String worldName = block.getWorld().getName();
        int bx = block.getX();
        int by = block.getY();
        int bz = block.getZ();
        for (SiegeCore core : cores.values()) {
            if (core.getState() == CoreState.DECAYED) {
                continue;
            }
            if (!core.getWorldName().equals(worldName)) {
                continue;
            }
            if (by <= core.getY()) {
                continue;
            }
            if (Math.abs(bx - core.getX()) > r || Math.abs(bz - core.getZ()) > r) {
                continue;
            }
            return true;
        }
        return false;
    }

    /** Solids, glass, leaves, fluids — anything that closes the sky shaft. */
    public static boolean blocksOpenSky(Material type) {
        if (type == null || type.isAir()) {
            return false;
        }
        if (type == Material.LIGHT) {
            return false;
        }
        if (type == Material.WATER
                || type == Material.LAVA
                || type == Material.BUBBLE_COLUMN
                || type == Material.POWDER_SNOW) {
            return true;
        }
        return type.isSolid();
    }

    public String openSkyDenyText() {
        int size = config.getCoreOpenSkySize();
        return "Castle Core needs clear open sky (" + size + "×" + size + ") above it.";
    }

    /** True if this player is attuned to a different castle than {@code allowedCoreId}. */
    private boolean attunedToOtherCore(UUID playerId, UUID allowedCoreId) {
        UUID attuned = attunements.get(playerId);
        return attuned != null && (allowedCoreId == null || !attuned.equals(allowedCoreId));
    }

    private boolean canClaimAt(Block target, CoreTier tier, int members, UUID ignoreCoreId) {
        int newRadius = config.radiusFor(tier, members);
        for (SiegeCore core : cores.values()) {
            if (ignoreCoreId != null && core.getId().equals(ignoreCoreId)) {
                continue;
            }
            if (core.getState() == CoreState.DECAYED) {
                continue;
            }
            if (!core.getWorldName().equals(target.getWorld().getName())) {
                continue;
            }
            if (squaresOverlap(core, target.getX(), target.getZ(), newRadius)) {
                return false;
            }
        }
        return true;
    }

    public enum MovePickupResult {
        SUCCESS,
        NOT_LEADER,
        DECAYED,
        DAMAGED_RECENTLY,
        INVENTORY_FULL
    }

    public MovePickupResult pickupCoreForMove(Player player, SiegeCore core) {
        if (!core.getLeader().equals(player.getUniqueId())) {
            return MovePickupResult.NOT_LEADER;
        }
        if (core.getState() == CoreState.DECAYED) {
            return MovePickupResult.DECAYED;
        }
        if (!canDeconstruct(core)) {
            return MovePickupResult.DAMAGED_RECENTLY;
        }
        int crystals = countManaCrystals(core);
        ItemStack portable = items.createPortableCoreItem(core, crystals);
        // Remove first so a same-id ghost cannot block re-placement if inventory ops fail mid-way.
        removeCore(core, true);
        Map<Integer, ItemStack> leftover = player.getInventory().addItem(portable);
        if (!leftover.isEmpty()) {
            for (ItemStack stack : leftover.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), stack);
            }
        }
        World world = player.getWorld();
        Location location = player.getLocation();
        world.playSound(location, Sound.ENTITY_ITEM_PICKUP, SoundCategory.PLAYERS, 1f, 0.8f);
        world.playSound(location, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, SoundCategory.BLOCKS, 0.8f, 1.2f);
        return MovePickupResult.SUCCESS;
    }

    public Optional<SiegeCore> placePortableCore(Player player, Block target, ItemStack item) {
        Optional<SiegeItems.PortableCoreData> dataOpt = items.readPortableCore(item);
        if (dataOpt.isEmpty()) {
            player.sendMessage(ChatColor.RED + "This Portable Castle Core is damaged or invalid.");
            return Optional.empty();
        }
        SiegeItems.PortableCoreData data = dataOpt.get();
        if (!data.leader().equals(player.getUniqueId())) {
            player.sendMessage(ChatColor.RED + "Only the castle leader can place this Portable Castle Core.");
            return Optional.empty();
        }
        if (!canPlacePortableCore(data, target)) {
            if (!hasOpenSky(target)) {
                player.sendMessage(ChatColor.RED + openSkyDenyText());
            } else if (attunedToOtherCore(data.leader(), data.coreId())
                    || data.members().stream().anyMatch(id -> attunedToOtherCore(id, data.coreId()))) {
                player.sendMessage(ChatColor.RED + "Cannot place: a member is already attuned to another Castle Core.");
            } else {
                player.sendMessage(ChatColor.RED + "Cannot place here: claim would overlap another Castle Core.");
            }
            return Optional.empty();
        }
        // Recover / relocate if this core id is still registered (pickup race, reload, etc.).
        SiegeCore existing = cores.get(data.coreId());
        if (existing != null) {
            removeCore(existing, true);
        }
        // Relocating ends any prior raid / DOWNED lockout.
        CoreState state = data.state() == CoreState.DECAYED ? CoreState.DECAYED : CoreState.ONLINE;
        SiegeCore core = new SiegeCore(
                data.coreId(),
                target.getWorld().getName(),
                target.getWorld().getUID(),
                target.getX(),
                target.getY(),
                target.getZ(),
                data.leader(),
                new HashSet<>(data.members()),
                data.tier(),
                state,
                0L,
                data.lastFuelConsumeAt() > 0L ? data.lastFuelConsumeAt() : System.currentTimeMillis(),
                0L,
                0L,
                0L,
                data.fuelContents()
        );
        cores.put(core.getId(), core);
        indexCoreBlock(core);
        rebuildAttunements(core);
        refreshCoreState(core);
        syncCoreBlock(core);
        holograms.spawnOrUpdate(core);
        highlights.refreshCore(core);
        save();
        showPerimeter(core);
        return Optional.of(core);
    }

    public SiegeCore placeCore(Player player, Block target) {
        long now = System.currentTimeMillis();
        SiegeCore core = new SiegeCore(
                UUID.randomUUID(),
                target.getWorld().getName(),
                target.getWorld().getUID(),
                target.getX(),
                target.getY(),
                target.getZ(),
                player.getUniqueId(),
                new HashSet<>(),
                CoreTier.TIER1,
                CoreState.ONLINE,
                0L,
                now,
                0L,
                0L,
                0L,
                emptyFuel()
        );
        cores.put(core.getId(), core);
        indexCoreBlock(core);
        rebuildAttunements(core);
        syncCoreBlock(core);
        holograms.spawnOrUpdate(core);
        highlights.refreshCore(core);
        save();
        showPerimeter(core);
        return core;
    }

    public boolean removeCore(SiegeCore core, boolean breakBlock) {
        World world = Bukkit.getWorld(core.getWorldName());
        Location location = world == null
                ? null
                : new Location(world, core.getX() + 0.5, core.getY() + 0.5, core.getZ() + 0.5);
        holograms.remove(core.getId());
        highlights.clearCore(core.getId());
        beacons.clear(core);
        unindexCoreBlock(core);
        cores.remove(core.getId());
        for (UUID attuned : core.getAllAttuned()) {
            attunements.remove(attuned);
        }
        pendingInvites.values().removeIf(id -> id.equals(core.getId()));
        claimHits.entrySet().removeIf(e -> e.getValue().coreId().equals(core.getId()));
            if (breakBlock && world != null) {
            Block block = world.getBlockAt(core.getX(), core.getY(), core.getZ());
            plugin.getLightService().updateAround(block);
            if (items.isCoreBlock(block) || block.getType() == Material.BEACON) {
                block.setType(Material.AIR, false);
            }
            plugin.getLightService().updateAround(block);
        }
        if (location != null) {
            playDestructionSound(location);
        }
        if (castleGuardService != null) {
            castleGuardService.onCoreRemoved(core);
        }
        save();
        return true;
    }

    private void playDestructionSound(Location location) {
        World world = location.getWorld();
        if (world == null) {
            return;
        }
        world.playSound(location, Sound.ENTITY_WITHER_BREAK_BLOCK, SoundCategory.BLOCKS, 0.9f, 0.7f);
        world.playSound(location, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, SoundCategory.BLOCKS, 1f, 0.6f);
        world.playSound(location, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.BLOCKS, 0.45f, 1.15f);
        world.spawnParticle(Particle.LARGE_SMOKE, location, 20, 0.35, 0.4, 0.35, 0.02);
        world.spawnParticle(Particle.END_ROD, location, 14, 0.3, 0.35, 0.3, 0.01);
    }

    public boolean transferLeadership(Player currentLeader, UUID newLeaderId) {
        Optional<SiegeCore> coreOpt = getAttunedCore(currentLeader.getUniqueId());
        if (coreOpt.isEmpty()) {
            return false;
        }
        SiegeCore core = coreOpt.get();
        if (!core.getLeader().equals(currentLeader.getUniqueId())) {
            return false;
        }
        if (!core.getMembers().contains(newLeaderId) || newLeaderId.equals(core.getLeader())) {
            return false;
        }
        UUID oldLeader = core.getLeader();
        core.getMembers().remove(newLeaderId);
        core.getMembers().add(oldLeader);
        core.setLeader(newLeaderId);
        rebuildAttunements(core);
        save();
        holograms.spawnOrUpdate(core);
        return true;
    }

    public boolean invite(Player leader, Player target) {
        Optional<SiegeCore> coreOpt = getAttunedCore(leader.getUniqueId());
        if (coreOpt.isEmpty()) {
            return false;
        }
        SiegeCore core = coreOpt.get();
        if (!core.getLeader().equals(leader.getUniqueId())) {
            return false;
        }
        if (isAttuned(target.getUniqueId()) || core.getAttunedCount() >= config.getMaxMembers()) {
            return false;
        }
        pendingInvites.put(target.getUniqueId(), core.getId());
        return true;
    }

    public Optional<SiegeCore> acceptInvite(Player player) {
        UUID coreId = pendingInvites.remove(player.getUniqueId());
        if (coreId == null || isAttuned(player.getUniqueId())) {
            return Optional.empty();
        }
        SiegeCore core = cores.get(coreId);
        if (core == null || core.getAttunedCount() >= config.getMaxMembers()) {
            return Optional.empty();
        }
        core.getMembers().add(player.getUniqueId());
        attunements.put(player.getUniqueId(), coreId);
        save();
        showPerimeter(core);
        return Optional.of(core);
    }

    public boolean leave(Player player) {
        Optional<SiegeCore> coreOpt = getAttunedCore(player.getUniqueId());
        if (coreOpt.isEmpty()) {
            return false;
        }
        SiegeCore core = coreOpt.get();
        if (core.getLeader().equals(player.getUniqueId())) {
            return false;
        }
        if (core.getMembers().remove(player.getUniqueId())) {
            attunements.remove(player.getUniqueId());
            save();
            showPerimeter(core);
            return true;
        }
        return false;
    }

    public boolean setTier(SiegeCore core, CoreTier tier) {
        if (!canExpandClaim(core, tier)) {
            return false;
        }
        core.setTier(tier);
        syncCoreBlock(core);
        beacons.refresh(core);
        save();
        showPerimeter(core);
        return true;
    }

    public enum UpgradeResult {
        SUCCESS,
        NOT_LEADER,
        MAX_TIER,
        DECAYED,
        NOT_ENOUGH_CRYSTALS,
        OVERLAP
    }

    public UpgradeResult upgradeCore(Player player, SiegeCore core) {
        if (!core.getLeader().equals(player.getUniqueId())) {
            return UpgradeResult.NOT_LEADER;
        }
        if (core.getState() == CoreState.DECAYED) {
            return UpgradeResult.DECAYED;
        }
        CoreTier next = core.getTier().next();
        if (next == null) {
            return UpgradeResult.MAX_TIER;
        }
        CoreUpgradeCost cost = config.upgradeCostTo(next);
        if (countFullUpgradeRunes(player, cost) < cost.amount()) {
            return UpgradeResult.NOT_ENOUGH_CRYSTALS;
        }
        if (!canExpandClaim(core, next)) {
            return UpgradeResult.OVERLAP;
        }
        if (!consumeFullUpgradeRunes(player, cost)) {
            return UpgradeResult.NOT_ENOUGH_CRYSTALS;
        }
        core.setTier(next);
        refreshCoreState(core);
        beacons.refresh(core);
        markDirty();
        showPerimeter(core);
        World world = Bukkit.getWorld(core.getWorldName());
        if (world != null) {
            Location location = new Location(world, core.getX() + 0.5, core.getY() + 0.5, core.getZ() + 0.5);
            world.playSound(location, Sound.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.BLOCKS, 0.8f, 1.2f);
            world.playSound(location, Sound.BLOCK_BEACON_POWER_SELECT, SoundCategory.BLOCKS, 1f, 1.1f);
        }
        return UpgradeResult.SUCCESS;
    }

    public boolean canExpandClaim(SiegeCore core, CoreTier targetTier) {
        int newRadius = config.radiusFor(targetTier, core.getAttunedCount());
        for (SiegeCore other : cores.values()) {
            if (other.getId().equals(core.getId()) || other.getState() == CoreState.DECAYED) {
                continue;
            }
            if (!other.getWorldName().equals(core.getWorldName())) {
                continue;
            }
            if (squaresOverlap(other, core.getX(), core.getZ(), newRadius)) {
                return false;
            }
        }
        return true;
    }

    public boolean consumeManaCrystals(SiegeCore core, int amount) {
        return consumeUpgradeFuel(core, new CoreUpgradeCost(CoreUpgradeCost.MANA_CRYSTAL, amount));
    }

    public int countUpgradeFuel(SiegeCore core, CoreUpgradeCost cost) {
        if (core == null || cost == null) {
            return 0;
        }
        int total = 0;
        for (ItemStack item : core.getFuelContents()) {
            if (item != null && items.matchesUpgradeFuel(item, cost)) {
                total += item.getAmount();
            }
        }
        return total;
    }

    /** Counts only upgrade runes in a player's inventory with all craft uses intact. */
    public int countFullUpgradeRunes(Player player, CoreUpgradeCost cost) {
        if (player == null || cost == null) {
            return 0;
        }
        int total = 0;
        for (ItemStack item : player.getInventory().getContents()) {
            if (items.matchesUpgradeFuel(item, cost) && items.isFullCraftUses(item)) {
                total += item.getAmount();
            }
        }
        return total;
    }

    /** Removes whole, full-use upgrade runes from a player's inventory. */
    public boolean consumeFullUpgradeRunes(Player player, CoreUpgradeCost cost) {
        if (cost == null || cost.amount() <= 0) {
            return true;
        }
        if (player == null || countFullUpgradeRunes(player, cost) < cost.amount()) {
            return false;
        }
        int remaining = cost.amount();
        ItemStack[] contents = player.getInventory().getContents();
        for (int i = 0; i < contents.length && remaining > 0; i++) {
            ItemStack item = contents[i];
            if (!items.matchesUpgradeFuel(item, cost) || !items.isFullCraftUses(item)) {
                continue;
            }
            int take = Math.min(remaining, item.getAmount());
            item = item.clone();
            item.setAmount(item.getAmount() - take);
            contents[i] = item.getAmount() <= 0 ? null : item;
            remaining -= take;
        }
        player.getInventory().setContents(contents);
        return remaining == 0;
    }

    public boolean consumeUpgradeFuel(SiegeCore core, CoreUpgradeCost cost) {
        if (cost == null || cost.amount() <= 0) {
            return true;
        }
        flushOpenCrystalViews(core);
        if (countUpgradeFuel(core, cost) < cost.amount()) {
            return false;
        }
        int remaining = cost.amount();
        List<ItemStack> contents = core.getFuelContents();
        for (int i = 0; i < contents.size() && remaining > 0; i++) {
            ItemStack item = contents.get(i);
            if (item == null || item.getType().isAir() || !items.matchesUpgradeFuel(item, cost)) {
                continue;
            }
            int take = Math.min(remaining, item.getAmount());
            item = item.clone();
            item.setAmount(item.getAmount() - take);
            contents.set(i, item.getAmount() <= 0 ? null : item);
            remaining -= take;
        }
        core.setFuelContents(contents);
        refreshOpenCrystalViews(core);
        return remaining == 0;
    }

    public int radius(SiegeCore core) {
        return config.radiusFor(core.getTier(), core.getAttunedCount());
    }

    public boolean isMember(SiegeCore core, UUID playerId) {
        return core.isAttuned(playerId);
    }

    public void openCoreMenu(Player player, SiegeCore core) {
        coreMenu.openMain(player, core);
    }

    public void openGuide(Player player) {
        guideMenu.openHome(player);
    }

    public void openCrystalStorage(Player player, SiegeCore core) {
        CrystalStorageHolder holder = new CrystalStorageHolder(core.getId());
        Inventory inventory = Bukkit.createInventory(holder, config.getStorageInventorySize(),
                Component.text("Rune Storage"));
        holder.attach(inventory);
        List<ItemStack> contents = core.getFuelContents();
        for (int i = 0; i < Math.min(contents.size(), inventory.getSize()); i++) {
            ItemStack item = contents.get(i);
            inventory.setItem(i, item == null ? null : item.clone());
        }
        openCrystalViews.put(player.getUniqueId(), core.getId());
        player.openInventory(inventory);
    }

    public void saveCrystalStorage(UUID playerId, Inventory inventory) {
        UUID coreId = openCrystalViews.remove(playerId);
        if (coreId == null) {
            return;
        }
        SiegeCore core = cores.get(coreId);
        if (core == null) {
            return;
        }
        Player player = Bukkit.getPlayer(playerId);
        applyCrystalInventoryToCore(core, inventory, player);
        refreshCoreState(core);
        holograms.spawnOrUpdate(core);
        markDirty();
        refreshOpenCrystalViews(core);
    }

    /**
     * Pull open mana-storage GUIs into the core before consume/upgrade so clones
     * cannot restore spent fuel or hide pending deposits.
     */
    private void flushOpenCrystalViews(SiegeCore core) {
        if (core == null) {
            return;
        }
        for (Map.Entry<UUID, UUID> entry : openCrystalViews.entrySet()) {
            if (!core.getId().equals(entry.getValue())) {
                continue;
            }
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null || !player.isOnline()) {
                continue;
            }
            Inventory top = player.getOpenInventory().getTopInventory();
            if (!isCrystalStorage(top)) {
                continue;
            }
            applyCrystalInventoryToCore(core, top, player);
        }
    }

    private void applyCrystalInventoryToCore(SiegeCore core, Inventory inventory, Player player) {
        List<ItemStack> contents = new ArrayList<>();
        for (ItemStack item : inventory.getContents()) {
            if (item == null || item.getType().isAir()) {
                contents.add(null);
                continue;
            }
            if (!items.isManaFuel(item)) {
                if (player != null && player.isOnline()) {
                    player.getInventory().addItem(item.clone()).values()
                            .forEach(left -> player.getWorld().dropItemNaturally(player.getLocation(), left));
                }
                contents.add(null);
                continue;
            }
            contents.add(item.clone());
        }
        while (contents.size() < config.getStorageInventorySize()) {
            contents.add(null);
        }
        core.setFuelContents(contents);
    }

    /** Push live fuel contents into any open mana-storage GUIs for this core. */
    public void refreshOpenCrystalViews(SiegeCore core) {
        if (core == null) {
            return;
        }
        for (Map.Entry<UUID, UUID> entry : openCrystalViews.entrySet()) {
            if (!core.getId().equals(entry.getValue())) {
                continue;
            }
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null || !player.isOnline()) {
                continue;
            }
            Inventory top = player.getOpenInventory().getTopInventory();
            if (!isCrystalStorage(top)) {
                continue;
            }
            List<ItemStack> contents = core.getFuelContents();
            for (int i = 0; i < top.getSize(); i++) {
                ItemStack item = i < contents.size() ? contents.get(i) : null;
                top.setItem(i, item == null || item.getType().isAir() ? null : item.clone());
            }
        }
    }

    public boolean isCrystalStorage(Inventory inventory) {
        return inventory.getHolder() instanceof CrystalStorageHolder;
    }

    public boolean isValidCrystal(ItemStack item) {
        return items.isManaFuel(item);
    }

    public int countManaCrystals(SiegeCore core) {
        int total = 0;
        for (ItemStack item : core.getFuelContents()) {
            if (item != null && items.isManaCrystal(item)) {
                total += item.getAmount();
            }
        }
        return total;
    }

    public String formatCrystalStock(SiegeCore core) {
        int crystals = countManaCrystals(core);
        if (crystals <= 0) {
            return "0 crystals";
        }
        long remaining = totalUpkeepMillisRemaining(core);
        return crystals + " shard(s) (" + SiegeHologramService.formatDuration(remaining) + " left)";
    }

    /** Milliseconds until the next crystal is consumed. */
    public long millisUntilNextConsume(SiegeCore core) {
        if (countManaCrystals(core) <= 0) {
            return 0L;
        }
        long elapsed = System.currentTimeMillis() - core.getLastFuelConsumeAt();
        return Math.max(0L, config.getCrystalConsumeMillis() - elapsed);
    }

    /** Total remaining upkeep time from current crystal stock. */
    public long totalUpkeepMillisRemaining(SiegeCore core) {
        int crystals = countManaCrystals(core);
        if (crystals <= 0) {
            return 0L;
        }
        return millisUntilNextConsume(core) + (long) (crystals - 1) * config.getCrystalConsumeMillis();
    }

    public boolean consumeManaCrystal(SiegeCore core) {
        flushOpenCrystalViews(core);
        List<ItemStack> contents = core.getFuelContents();
        for (int i = 0; i < contents.size(); i++) {
            ItemStack item = contents.get(i);
            if (item == null || item.getType().isAir() || !items.isManaCrystal(item)) {
                continue;
            }
            item = item.clone();
            item.setAmount(item.getAmount() - 1);
            contents.set(i, item.getAmount() <= 0 ? null : item);
            core.setFuelContents(contents);
            refreshOpenCrystalViews(core);
            return true;
        }
        return false;
    }

    public void refreshCoreState(SiegeCore core) {
        refreshCoreState(core, null);
    }

    /**
     * @param excludeOnlineId player to ignore in the online count (quitting player during QuitEvent)
     */
    public void refreshCoreState(SiegeCore core, UUID excludeOnlineId) {
        CoreState previous = core.getState();
        CoreState next;

        // Temporary siege down: keep DOWNED until timer ends (does not decay).
        if (previous == CoreState.DOWNED || core.getDownedUntil() > System.currentTimeMillis()) {
            if (System.currentTimeMillis() < core.getDownedUntil()) {
                if (previous != CoreState.DOWNED) {
                    core.setState(CoreState.DOWNED);
                    playCoreTransitionSound(core, previous, CoreState.DOWNED);
                } else {
                    core.setState(CoreState.DOWNED);
                }
                syncCoreBlock(core);
                holograms.spawnOrUpdate(core);
                highlights.refreshCore(core);
                return;
            }
            core.setDownedUntil(0L);
            // Loot window over — raid and chest glow end together.
            clearRaid(core);
            highlights.clearChests(core.getId());
        }

        if (countManaCrystals(core) <= 0) {
            next = CoreState.DECAYED;
        } else if (onlineMembersExcluding(core, excludeOnlineId) <= 0) {
            if (core.getOfflineBufferStartedAt() <= 0) {
                core.setOfflineBufferStartedAt(System.currentTimeMillis());
            }
            if (System.currentTimeMillis() - core.getOfflineBufferStartedAt() >= config.getOfflineBufferMillis()) {
                next = CoreState.OFFLINE;
            } else {
                // Grace period after last member logs off — still ONLINE state, but
                // usesOfflineDefense() already applies offline HP while empty.
                next = CoreState.ONLINE;
            }
        } else {
            core.setOfflineBufferStartedAt(0L);
            next = CoreState.ONLINE;
        }
        core.setState(next);
        if (previous != next) {
            playCoreTransitionSound(core, previous, next);
        }
        syncCoreBlock(core);
        holograms.spawnOrUpdate(core);
        if (next == CoreState.DECAYED) {
            highlights.clearCore(core.getId());
            clearRaid(core);
        } else {
            highlights.refreshCore(core);
            highlights.clearChests(core.getId());
            // Idle past raid window — clear RAID flag while core stays online/offline.
            if (core.getRaidStartedAt() > 0 && !isRaidActive(core)) {
                for (UUID id : core.getAllAttuned()) {
                    Player member = Bukkit.getPlayer(id);
                    if (member != null && member.isOnline()) {
                        member.sendMessage(ChatColor.GRAY + "Raid ended — no damage for "
                                + (config.getRaidIdleMillis() / 1000L) + "s.");
                    }
                }
                clearRaid(core);
            }
        }
    }

    /**
     * Raid starts on the first Protected-block hit by a non-member raider.
     * @return true if this call newly started the raid
     */
    public boolean startRaidIfNeeded(SiegeCore core, UUID raiderId) {
        if (core == null || raiderId == null) {
            return false;
        }
        if (core.getState() == CoreState.DECAYED || isMember(core, raiderId)) {
            return false;
        }
        if (config.isProgressionEnabled()
                && (raidFlagService == null || !raidFlagService.isAssaultAllowed(raiderId, core))) {
            return false;
        }
        if (isRaidActive(core)) {
            return false;
        }
        core.setRaidStartedAt(System.currentTimeMillis());
        // lastDamage already set by refreshRaidTimer / caller when needed
        if (core.getLastDamageAt() <= 0) {
            recordDamage(core);
        }
        core.setRaidDigDamage(0f);
        holograms.spawnOrUpdate(core);
        highlights.refreshCore(core);
        bossBars.show(core);

        World world = Bukkit.getWorld(core.getWorldName());
        if (world != null) {
            Location at = new Location(world, core.getX() + 0.5, core.getY() + 1.2, core.getZ() + 0.5);
            world.playSound(at, Sound.EVENT_RAID_HORN, SoundCategory.HOSTILE, 1.2f, 0.85f);
            world.spawnParticle(Particle.ANGRY_VILLAGER, at, 12, 0.4, 0.3, 0.4, 0);
        }

        Player raider = Bukkit.getPlayer(raiderId);
        String raiderName = raider != null ? raider.getName() : "A raider";
        for (UUID id : core.getAllAttuned()) {
            Player member = Bukkit.getPlayer(id);
            if (member != null && member.isOnline()) {
                member.sendMessage(ChatColor.DARK_RED + "⚔ Raid started! "
                        + ChatColor.RED + raiderName + " struck your Protected blocks.");
                member.sendTitle(ChatColor.DARK_RED + "RAID", ChatColor.GRAY + "Your castle is under attack", 10, 60, 20);
            }
        }
        if (raider != null && raider.isOnline()) {
            raider.sendMessage(ChatColor.GOLD + "Raid started against "
                    + ChatColor.WHITE + core.getTier().displayName() + ChatColor.GOLD + ".");
            SiegeFeedback.warn(raider, SiegeFeedback.line(SiegeFeedback.WARN, SiegeFeedback.bold("Raid started", SiegeFeedback.WARN), SiegeFeedback.dash(), SiegeFeedback.plain("breach the walls, then down the core.", SiegeFeedback.WARN)));
        }
        if (castleGuardService != null) {
            castleGuardService.onRaidStarted(core);
        }
        save();
        return true;
    }

    public boolean isRaidActive(SiegeCore core) {
        if (core == null || core.getRaidStartedAt() <= 0) {
            return false;
        }
        if (core.getState() == CoreState.DECAYED) {
            return false;
        }
        // Stay active through the full DOWNED loot window.
        if (core.getState() == CoreState.DOWNED) {
            return true;
        }
        long last = core.getLastDamageAt();
        if (last <= 0) {
            last = core.getRaidStartedAt();
        }
        return System.currentTimeMillis() - last < config.getRaidIdleMillis();
    }

    public void clearRaid(SiegeCore core) {
        if (core.getRaidStartedAt() <= 0) {
            return;
        }
        core.setRaidStartedAt(0L);
        core.setRaidDigDamage(0f);
        holograms.spawnOrUpdate(core);
        highlights.refreshCore(core);
        bossBars.hide(core);
        // Raid over — chest glow always goes away (DOWNED loot window already ended, or idle timeout).
        highlights.clearChests(core.getId());
        if (raidFlagService != null) {
            raidFlagService.onRaidEnded(core);
        }
        if (castleGuardService != null) {
            castleGuardService.onRaidCleared(core);
        }
        save();
    }

    /**
     * Siege win: core stays in place but is DOWNED — chests unlock temporarily, no decay.
     */
    public void downCore(SiegeCore core, Player attacker) {
        if (core.getState() == CoreState.DECAYED || core.getState() == CoreState.DOWNED) {
            return;
        }
        CoreState previous = core.getState();
        long until = System.currentTimeMillis() + (config.isProgressionEnabled()
                ? config.getRaidDownedMillis(core.getTier().toNumber())
                : config.getCoreDownedMillis());
        core.setDownedUntil(until);
        core.setState(CoreState.DOWNED);
        core.setRaidDigDamage(1f);
        recordDamage(core);
        playCoreTransitionSound(core, previous, CoreState.DOWNED);
        syncCoreBlock(core);
        holograms.spawnOrUpdate(core);
        highlights.refreshCore(core);
        highlights.highlightChests(core);
        bossBars.hide(core);
        save();

        World world = Bukkit.getWorld(core.getWorldName());
        if (world != null) {
            Location at = new Location(world, core.getX() + 0.5, core.getY() + 0.5, core.getZ() + 0.5);
            world.playSound(at, Sound.BLOCK_ANVIL_LAND, SoundCategory.BLOCKS, 1f, 0.55f);
            world.playSound(at, Sound.BLOCK_BEACON_DEACTIVATE, SoundCategory.BLOCKS, 0.9f, 0.8f);
            world.spawnParticle(Particle.SMOKE, at, 40, 0.4, 0.4, 0.4, 0.02);
            world.spawnParticle(Particle.FLASH, at, 1, 0, 0, 0, 0, Color.fromRGB(255, 180, 70));
        }

        String duration = SiegeHologramService.formatDuration(config.getCoreDownedMillis());
        for (UUID id : core.getAllAttuned()) {
            Player member = Bukkit.getPlayer(id);
            if (member != null && member.isOnline()) {
                member.sendMessage(ChatColor.RED + "Your Castle Core has been DOWNED! Raiders can loot chests for "
                        + duration + " (chests cannot be broken).");
            }
        }
        if (attacker != null && attacker.isOnline()) {
            attacker.sendMessage(ChatColor.GOLD + "Castle Core downed — you have "
                    + duration + " to loot chests (unbreakable, open to take items).");
            SiegeFeedback.success(attacker, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                    SiegeFeedback.bold("Raid success", SiegeFeedback.SUCCESS),
                    SiegeFeedback.dash(),
                    SiegeFeedback.action("loot chests"),
                    SiegeFeedback.plain(" (", SiegeFeedback.HINT),
                    SiegeFeedback.value(duration),
                    SiegeFeedback.plain(")", SiegeFeedback.HINT)));
        }
        if (attacker != null && attacker.isOnline() && config.isProgressionEnabled()) {
            config.downedLoot(core.getTier().toNumber()).ifPresent(loot -> {
                for (ItemStack reward : items.createUpgradeFuelSamples(loot, loot.amount())) {
                    Map<Integer, ItemStack> overflow = attacker.getInventory().addItem(reward);
                    if (!overflow.isEmpty() && world != null) {
                        Location at = new Location(world, core.getX() + 0.5, core.getY() + 0.5, core.getZ() + 0.5);
                        for (ItemStack item : overflow.values()) {
                            world.dropItemNaturally(at, item);
                        }
                    }
                }
                attacker.sendMessage(ChatColor.LIGHT_PURPLE + "Raid reward: " + loot.amount() + " "
                        + loot.displayName() + (loot.amount() == 1 ? "" : "s") + ".");
            });
        }
    }

    /**
     * Debug/admin: clear DOWNED loot window and restore normal ONLINE/OFFLINE/DECAYED state.
     * @return true if the core was downed (or had a pending downed timer) and was reset
     */
    public boolean resetDowned(SiegeCore core) {
        if (core == null) {
            return false;
        }
        boolean wasDowned = core.getState() == CoreState.DOWNED || core.getDownedUntil() > 0L;
        if (!wasDowned) {
            return false;
        }
        core.setDownedUntil(0L);
        clearRaid(core);
        highlights.clearChests(core.getId());
        refreshCoreState(core);
        save();
        return true;
    }

    /**
     * Containers are sealed for outsiders only during an active raid (core still up).
     * Peaceful ONLINE/OFFLINE claims allow free chest use; DOWNED/DECAYED stay open.
     */
    public boolean areChestsLocked(SiegeCore core) {
        if (core == null
                || core.getState() == CoreState.DOWNED
                || core.getState() == CoreState.DECAYED) {
            return false;
        }
        return isRaidActive(core);
    }

    /**
     * Doors / trapdoors / gates / buttons / levers / plates are sealed for outsiders
     * while the claim is protected (ONLINE / OFFLINE / raid). Open during DOWNED / DECAYED.
     */
    public boolean areAccessControlsLocked(SiegeCore core) {
        if (core == null
                || core.getState() == CoreState.DOWNED
                || core.getState() == CoreState.DECAYED) {
            return false;
        }
        return true;
    }

    public static boolean isAccessControl(Material material) {
        if (material == null) {
            return false;
        }
        return Tag.DOORS.isTagged(material)
                || Tag.TRAPDOORS.isTagged(material)
                || Tag.FENCE_GATES.isTagged(material)
                || Tag.BUTTONS.isTagged(material)
                || Tag.PRESSURE_PLATES.isTagged(material)
                || material == Material.LEVER
                || material == Material.TRIPWIRE_HOOK;
    }

    /**
     * Loot chests cannot be broken or moved during an active raid or the DOWNED loot window.
     * Applies to members and raiders alike (open-only while DOWNED).
     */
    public boolean isRaidLootChest(SiegeCore core, Block block) {
        return core != null
                && isLootContainer(block)
                && (core.getState() == CoreState.DOWNED || isRaidActive(core));
    }

    public boolean isLootContainer(Block block) {
        if (block == null) {
            return false;
        }
        if (!(block.getState() instanceof org.bukkit.block.Container)
                && !(block.getState() instanceof InventoryHolder)) {
            return false;
        }
        Material type = block.getType();
        return type != Material.NOTE_BLOCK
                && type != Material.LECTERN
                && type != Material.JUKEBOX
                && type != Material.ENDER_CHEST
                && type != Material.FURNACE
                && type != Material.BLAST_FURNACE
                && type != Material.SMOKER
                && type != Material.BREWING_STAND
                && type != Material.HOPPER
                && type != Material.DROPPER
                && type != Material.DISPENSER;
    }

    private void playCoreTransitionSound(SiegeCore core, CoreState from, CoreState to) {
        World world = Bukkit.getWorld(core.getWorldName());
        if (world == null) {
            return;
        }
        Location location = new Location(world, core.getX() + 0.5, core.getY() + 0.5, core.getZ() + 0.5);
        if (to == CoreState.DECAYED || to == CoreState.DOWNED) {
            world.playSound(location, Sound.BLOCK_AMETHYST_BLOCK_BREAK, SoundCategory.BLOCKS, 1f, 0.75f);
            world.playSound(location, Sound.BLOCK_STONE_BREAK, SoundCategory.BLOCKS, 0.7f, 0.6f);
            return;
        }
        if (from == CoreState.DECAYED || from == CoreState.DOWNED) {
            world.playSound(location, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, SoundCategory.BLOCKS, 1f, 1.1f);
            world.playSound(location, Sound.BLOCK_BEACON_ACTIVATE, SoundCategory.BLOCKS, 0.6f, 1.25f);
        }
    }

    public void syncCoreBlock(SiegeCore core) {
        World world = Bukkit.getWorld(core.getWorldName());
        if (world == null) {
            return;
        }
        Block block = world.getBlockAt(core.getX(), core.getY(), core.getZ());
        // Clear any stale custom-ore tracker mark so dig packets route to CoreMiningService.
        OreTracker.unmark(block);
        beacons.refresh(core);
        // refresh() ensures note host; re-sync appearance for nearby clients.
        if (block.getType() == Material.NOTE_BLOCK && block.getBlockData() instanceof NoteBlock) {
            NoteBlock data = items.createCoreBlockData(core.getState(), core.getTier());
            if (!(block.getBlockData() instanceof NoteBlock existing)
                    || existing.getInstrument() != data.getInstrument()
                    || existing.getNote().getId() != data.getNote().getId()
                    || existing.isPowered()) {
                block.setBlockData(data, false);
            }
            Location location = block.getLocation();
            for (Player player : world.getPlayers()) {
                if (player.getLocation().distanceSquared(location) <= 64 * 64) {
                    player.sendBlockChange(location, data);
                }
            }
        }
        plugin.getLightService().updateForCore(block);
    }

    public int onlineMembers(SiegeCore core) {
        return onlineMembersExcluding(core, null);
    }

    /**
     * Count attuned players currently online, optionally ignoring one UUID
     * (needed during {@code PlayerQuitEvent}, when the quitting player is still online).
     */
    public int onlineMembersExcluding(SiegeCore core, UUID excludeId) {
        if (core == null) {
            return 0;
        }
        int online = 0;
        for (UUID playerId : core.getAllAttuned()) {
            if (excludeId != null && excludeId.equals(playerId)) {
                continue;
            }
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && player.isOnline()) {
                online++;
            }
        }
        return online;
    }

    /**
     * Live check: walls use offline HP only while no attuned member is online.
     * (Do not rely solely on persisted {@link CoreState#OFFLINE}, which can lag behind.)
     */
    public boolean usesOfflineDefense(SiegeCore core) {
        return core != null && onlineMembers(core) <= 0;
    }

    /** Apply ONLINE/OFFLINE after a member disconnects (exclude them from the live count). */
    public void onMemberQuit(SiegeCore core, UUID quittingId) {
        if (core == null) {
            return;
        }
        refreshCoreState(core, quittingId);
    }

    public void recordDamage(SiegeCore core) {
        core.setLastDamageAt(System.currentTimeMillis());
        markDirty();
    }

    public boolean canDeconstruct(SiegeCore core) {
        if (core == null || core.getState() == CoreState.DOWNED) {
            return false;
        }
        long lastDamageAt = core.getLastDamageAt();
        return lastDamageAt <= 0
                || System.currentTimeMillis() - lastDamageAt >= config.getRaidIdleMillis();
    }

    /** Remaining lockout for move/deconstruct (same window as raid idle). */
    public long moveLockRemainingMillis(SiegeCore core) {
        if (core == null) {
            return 0L;
        }
        if (core.getState() == CoreState.DOWNED) {
            return Math.max(0L, core.getDownedUntil() - System.currentTimeMillis());
        }
        long last = core.getLastDamageAt();
        if (last <= 0L) {
            return 0L;
        }
        return Math.max(0L, config.getRaidIdleMillis() - (System.currentTimeMillis() - last));
    }

    /**
     * Admin/debug: clear DOWNED, raid flag, damage lockout, and glow.
     * @return true if anything was reset
     */
    public boolean adminResetRaid(SiegeCore core) {
        if (core == null) {
            return false;
        }
        boolean changed = core.getState() == CoreState.DOWNED
                || core.getDownedUntil() > 0L
                || core.getRaidStartedAt() > 0L
                || core.getLastDamageAt() > 0L;
        if (!changed) {
            return false;
        }
        core.setDownedUntil(0L);
        core.setRaidStartedAt(0L);
        core.setLastDamageAt(0L);
        core.setRaidDigDamage(0f);
        highlights.clearChests(core.getId());
        refreshCoreState(core);
        highlights.refreshCore(core);
        holograms.spawnOrUpdate(core);
        bossBars.hide(core);
        save();
        return true;
    }

    public Optional<ClaimHit> damageClaimBlock(SiegeCore core, Block block, boolean offline) {
        return damageClaimBlock(core, block, offline, 1, null);
    }

    public Optional<ClaimHit> damageClaimBlock(SiegeCore core, Block block, boolean offline, int damageAmount) {
        return damageClaimBlock(core, block, offline, damageAmount, null);
    }

    public Optional<ClaimHit> damageClaimBlock(
            SiegeCore core, Block block, boolean offline, int damageAmount, UUID raiderId
    ) {
        if (block != null && config.isWorldIndestructible(block.getType())) {
            return Optional.empty();
        }
        Optional<DefenseRule> ruleOpt = defenseRule(block);
        if (ruleOpt.isEmpty() || damageAmount <= 0) {
            return Optional.empty();
        }
        DefenseRule rule = ruleOpt.get();
        BlockDamageKey key = new BlockDamageKey(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        // No auto-heal — damage persists until a member repairs the block.
        long expiresAt = Long.MAX_VALUE;
        // Openings (door / gate / trapdoor) gain HP from surrounding claim blocks.
        long pool = effectiveDefenseHits(core, block, rule, offline);
        ClaimHit current = claimHits.get(key);
        long remainingBefore;
        if (current != null && current.coreId().equals(core.getId()) && current.maxHits() > 0) {
            if (current.maxHits() != pool) {
                // Online/offline pool changed — keep damage ratio, don't instantly destroy.
                double ratio = Math.max(0.0, Math.min(1.0,
                        (double) current.remaining() / (double) current.maxHits()));
                remainingBefore = Math.round(pool * ratio);
            } else {
                remainingBefore = current.remaining();
            }
        } else {
            remainingBefore = pool;
        }
        long maxHits = pool;
        long remaining = Math.max(0L, remainingBefore - damageAmount);
        ClaimHit next = new ClaimHit(key, core.getId(), remaining, maxHits, expiresAt);
        if (remaining <= 0) {
            claimHits.remove(key);
            clearCrack(block);
        } else {
            claimHits.put(key, next);
            syncCrack(block, next.progress());
        }
        markDirty();
        // Only non-member damage refreshes raid idle countdown / move lockout.
        if (raiderId != null && !isMember(core, raiderId)) {
            refreshRaidTimer(core, raiderId);
        }
        return Optional.of(next);
    }

    /**
     * Base defense HP, plus frame bonus for openings and see-through blocks.
     * Soft category uses hardness-based HP (min 5, max 100; offline 2x).
     * Protection / openings / transparent keep configured tier HP.
     * See-through (glass / panes / etc.) use the same frame rules at half HP.
     */
    public long effectiveDefenseHits(SiegeCore core, Block block, DefenseRule rule, boolean offline) {
        long base;
        if (rule != null && "soft".equalsIgnoreCase(rule.category()) && block != null) {
            long online = resolveSoftBlockHp(block);
            base = offline ? online * 2L : online;
        } else {
            base = rule == null ? 0L : rule.hitsFor(offline);
        }
        if (core == null || block == null || !isFramedDefenseBlock(block.getType())) {
            return base;
        }
        long total = base + surroundingOpeningBonus(core, block, offline);
        if (isSeeThroughDefenseBlock(block.getType())) {
            return Math.max(1L, total / 2L);
        }
        return total;
    }

    /**
     * Soft / wilderness HP from hardness: custom ore/block definition if tracked,
     * otherwise vanilla {@link Material#getHardness()}.
     */
    public long resolveSoftBlockHp(Block block) {
        if (block == null || block.getType().isAir() || !block.getType().isBlock()) {
            return 0L;
        }
        Optional<OreDefinition> ore = plugin.getOreManager().findOreForBlock(block);
        double hardness;
        if (ore.isPresent()) {
            hardness = ore.get().getHardness();
        } else {
            try {
                hardness = block.getType().getHardness();
            } catch (Exception ignored) {
                hardness = 0.0;
            }
        }
        return config.hpFromHardnessValue(hardness);
    }

    /**
     * Extra HP from frame blocks on the same plane as the opening / window:
     * doors / gates / panes = vertical wall plane; trapdoors = horizontal plane;
     * full glass = vertical neighbors on all sides.
     * Bonus = 25% of each unique adjacent solid Protected block's HP (same claim).
     */
    public long surroundingOpeningBonus(SiegeCore core, Block block, boolean offline) {
        if (core == null || block == null || !isFramedDefenseBlock(block.getType())) {
            return 0L;
        }
        Set<Block> openingParts = new HashSet<>();
        collectOpeningParts(block, openingParts);
        BlockFace[] planeFaces = framePlaneFaces(block);

        Set<BlockDamageKey> counted = new HashSet<>();
        long bonus = 0L;
        for (Block part : openingParts) {
            for (BlockFace face : planeFaces) {
                Block neighbor = part.getRelative(face);
                if (openingParts.contains(neighbor) || isFramedDefenseBlock(neighbor.getType())) {
                    continue;
                }
                if (neighbor.getType().isAir() || !isWithinClaim(core, neighbor.getX(), neighbor.getZ())) {
                    continue;
                }
                if (findCoreBlock(neighbor).isPresent()) {
                    continue;
                }
                Optional<DefenseRule> neighborRule = defenseRule(neighbor);
                if (neighborRule.isEmpty()) {
                    continue;
                }
                BlockDamageKey nKey = new BlockDamageKey(
                        neighbor.getWorld().getUID(), neighbor.getX(), neighbor.getY(), neighbor.getZ());
                if (!counted.add(nKey)) {
                    continue;
                }
                long contrib = Math.max(0L, neighborRule.get().hitsFor(offline) / 4L);
                bonus += contrib;
            }
        }
        return bonus;
    }

    /** Frame bonus shown on the action bar (already halved for see-through). */
    public long displayFrameBonus(SiegeCore core, Block block, boolean offline) {
        long bonus = surroundingOpeningBonus(core, block, offline);
        if (isSeeThroughDefenseBlock(block.getType())) {
            return bonus / 2L;
        }
        return bonus;
    }

    public static boolean isOpeningBlock(Material material) {
        if (material == null) {
            return false;
        }
        return Tag.DOORS.isTagged(material)
                || Tag.TRAPDOORS.isTagged(material)
                || Tag.FENCE_GATES.isTagged(material);
    }

    /** Glass, panes, bars, leaves, ice — framed like openings but at half HP. */
    public static boolean isSeeThroughDefenseBlock(Material material) {
        if (material == null || isOpeningBlock(material)) {
            return false;
        }
        String name = material.name();
        if (name.contains("GLASS")) {
            return true;
        }
        if (material == Material.IRON_BARS) {
            return true;
        }
        return Tag.LEAVES.isTagged(material) || Tag.ICE.isTagged(material);
    }

    public static boolean isFramedDefenseBlock(Material material) {
        return isOpeningBlock(material) || isSeeThroughDefenseBlock(material);
    }

    /**
     * Door / gate / pane: vertical wall plane.
     * Trapdoor: horizontal plane.
     * Full glass / leaves / ice: all vertical-adjacent faces.
     */
    private static BlockFace[] framePlaneFaces(Block block) {
        Material type = block.getType();
        if (Tag.TRAPDOORS.isTagged(type)) {
            return HORIZONTAL_PLANE;
        }
        if (isPaneLike(type)) {
            return paneVerticalPlane(block);
        }
        if (isSeeThroughDefenseBlock(type)) {
            return VERTICAL_PLANE_BOTH;
        }
        BlockFace facing = BlockFace.NORTH;
        if (block.getBlockData() instanceof Directional directional) {
            facing = directional.getFacing();
        }
        if (facing == BlockFace.EAST || facing == BlockFace.WEST) {
            return VERTICAL_PLANE_NS;
        }
        return VERTICAL_PLANE_EW;
    }

    private static boolean isPaneLike(Material material) {
        if (material == Material.IRON_BARS) {
            return true;
        }
        String name = material.name();
        return name.contains("GLASS_PANE");
    }

    private static BlockFace[] paneVerticalPlane(Block block) {
        if (block.getBlockData() instanceof org.bukkit.block.data.MultipleFacing multi) {
            var faces = multi.getFaces();
            boolean ns = faces.contains(BlockFace.NORTH) || faces.contains(BlockFace.SOUTH);
            boolean ew = faces.contains(BlockFace.EAST) || faces.contains(BlockFace.WEST);
            if (ns && !ew) {
                return VERTICAL_PLANE_NS;
            }
            if (ew && !ns) {
                return VERTICAL_PLANE_EW;
            }
        }
        return VERTICAL_PLANE_BOTH;
    }

    private static final BlockFace[] HORIZONTAL_PLANE = {
            BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST
    };
    private static final BlockFace[] VERTICAL_PLANE_EW = {
            BlockFace.EAST, BlockFace.WEST, BlockFace.UP, BlockFace.DOWN
    };
    private static final BlockFace[] VERTICAL_PLANE_NS = {
            BlockFace.NORTH, BlockFace.SOUTH, BlockFace.UP, BlockFace.DOWN
    };
    private static final BlockFace[] VERTICAL_PLANE_BOTH = {
            BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST, BlockFace.UP, BlockFace.DOWN
    };

    private static void collectOpeningParts(Block block, Set<Block> out) {
        out.add(block);
        // Only full doors span two blocks (trapdoor Bisected half is attachment, not height).
        if (!Tag.DOORS.isTagged(block.getType())) {
            return;
        }
        if (!(block.getBlockData() instanceof Bisected bisected)) {
            return;
        }
        if (bisected.getHalf() == Bisected.Half.BOTTOM) {
            out.add(block.getRelative(BlockFace.UP));
        } else {
            out.add(block.getRelative(BlockFace.DOWN));
        }
    }

    /**
     * Non-member hit: reset raid idle countdown (and start raid if needed).
     */
    public void refreshRaidTimer(SiegeCore core, UUID raiderId) {
        if (core == null || raiderId == null || isMember(core, raiderId)) {
            return;
        }
        if (core.getState() == CoreState.DECAYED) {
            return;
        }
        if (config.isProgressionEnabled() && !canAssaultClaim(raiderId, core)) {
            return;
        }
        recordDamage(core);
        if (!isRaidActive(core) || core.getRaidStartedAt() <= 0) {
            startRaidIfNeeded(core, raiderId);
        } else {
            holograms.spawnOrUpdate(core);
            highlights.refreshCore(core);
        }
    }

    /** Milliseconds left before raid ends from idle (0 if not in an idle raid). */
    public long raidIdleRemainingMillis(SiegeCore core) {
        if (core == null || !isRaidActive(core) || core.getState() == CoreState.DOWNED) {
            return 0L;
        }
        long last = core.getLastDamageAt();
        if (last <= 0L) {
            last = core.getRaidStartedAt();
        }
        return Math.max(0L, config.getRaidIdleMillis() - (System.currentTimeMillis() - last));
    }

    public enum SiegeWeaponHitOutcome {
        SKIPPED,
        WILDERNESS_DAMAGED,
        WILDERNESS_BROKEN,
        CLAIM_DAMAGED,
        CLAIM_DESTROYED
    }

    /**
     * Apply one siege weapon hit: claim blocks use category HP;
     * wilderness soft blocks use hardness-based HP ({@link #resolveSoftBlockHp}).
     */
    public SiegeWeaponHitOutcome applySiegeWeaponHit(
            Block block,
            UUID raiderId,
            int damage,
            BlockFace hpFace,
            ItemStack tool
    ) {
        return applySiegeWeaponHit(block, raiderId, damage, hpFace, tool, false);
    }

    private SiegeWeaponHitOutcome applySiegeWeaponHit(
            Block block,
            UUID raiderId,
            int damage,
            BlockFace hpFace,
            ItemStack tool,
            boolean lockHpFace
    ) {
        if (block == null || block.getWorld() == null) {
            return SiegeWeaponHitOutcome.SKIPPED;
        }
        // Air / cave air are never soft or Protected — no HP holograms in empty space
        if (block.getType().isAir() || !block.getType().isBlock()) {
            return SiegeWeaponHitOutcome.SKIPPED;
        }
        if (raidFlagService != null && raidFlagService.damageFlagWithSiegeWeapon(block, raiderId, damage)) {
            return SiegeWeaponHitOutcome.SKIPPED;
        }
        if (findCoreBlock(block).isPresent()) {
            return SiegeWeaponHitOutcome.SKIPPED;
        }
        if (SiegeBlockEligibility.isLiquidOrFluid(block)) {
            return SiegeWeaponHitOutcome.SKIPPED;
        }

        Optional<SiegeCore> claimOpt = findClaimAt(block);
        if (claimOpt.isPresent() && claimOpt.get().getState() != CoreState.DECAYED) {
            SiegeCore core = claimOpt.get();
            if (!canAssaultClaim(raiderId, core)) {
                Player player = raiderId == null ? null : Bukkit.getPlayer(raiderId);
                if (player != null && player.isOnline()) {
                    SiegeFeedback.denyMessage(player, "Place a Raid Flag to declare war.");
                }
                return SiegeWeaponHitOutcome.SKIPPED;
            }
            if (isRaidLootChest(core, block)) {
                return SiegeWeaponHitOutcome.SKIPPED;
            }
            if (defenseRule(block).isEmpty()) {
                return SiegeWeaponHitOutcome.SKIPPED;
            }
            if (config.isMemberOnlyUnbreakable(block.getType())) {
                return SiegeWeaponHitOutcome.SKIPPED;
            }
            if (config.isWorldIndestructible(block.getType())) {
                return SiegeWeaponHitOutcome.SKIPPED;
            }
            boolean offline = usesOfflineDefense(core);
            Optional<ClaimHit> hit = damageClaimBlock(core, block, offline, damage, raiderId);
            if (hit.isEmpty()) {
                return SiegeWeaponHitOutcome.SKIPPED;
            }
            BlockFace face = lockHpFace ? hpFace : resolveHpStickFace(block, raiderId, hpFace);
            if (hit.get().remaining() <= 0) {
                Player breaker = raiderId == null ? null : Bukkit.getPlayer(raiderId);
                destroyClaimBlock(block, breaker, tool);
                return SiegeWeaponHitOutcome.CLAIM_DESTROYED;
            }
            holograms.showBlockHp(block, face, hit.get().remaining(), hit.get().maxHits());
            return SiegeWeaponHitOutcome.CLAIM_DAMAGED;
        }

        if (!SiegeBlockEligibility.isWildernessBreakable(config, block)) {
            return SiegeWeaponHitOutcome.SKIPPED;
        }
        Optional<BlockHpPool> hit = damageWildernessBlock(block, damage);
        if (hit.isEmpty()) {
            return SiegeWeaponHitOutcome.SKIPPED;
        }
        BlockFace face = lockHpFace ? hpFace : resolveHpStickFace(block, raiderId, hpFace);
        if (hit.get().remaining() <= 0) {
            Player breaker = raiderId == null ? null : Bukkit.getPlayer(raiderId);
            ItemStack breakTool = tool != null ? tool
                    : (breaker != null ? breaker.getInventory().getItemInMainHand() : null);
            // Same as claim destroy — custom note-block hosts drop configured items, not note blocks
            destroyClaimBlock(block, breaker, breakTool);
            return SiegeWeaponHitOutcome.WILDERNESS_BROKEN;
        }
        holograms.showBlockHp(block, face, hit.get().remaining(), hit.get().maxHits());
        return SiegeWeaponHitOutcome.WILDERNESS_DAMAGED;
    }

    /** Prefer HP label on the face toward the raider so AoE/ram labels don't float above blocks. */
    private BlockFace resolveHpStickFace(Block block, UUID raiderId, BlockFace preferred) {
        Player viewer = raiderId == null ? null : Bukkit.getPlayer(raiderId);
        Location eye = viewer != null && viewer.isOnline() ? viewer.getEyeLocation() : null;
        return SiegeDisplayMath.resolveBlockHpFace(block, eye, preferred);
    }

    public long getWildernessBlockHp() {
        return config.getSoftHpMin();
    }

    public Optional<BlockHpPool> damageWildernessBlock(Block block, int damageAmount) {
        if (block == null || block.getWorld() == null || damageAmount <= 0) {
            return Optional.empty();
        }
        if (!SiegeBlockEligibility.isWildernessBreakable(config, block)) {
            return Optional.empty();
        }
        BlockDamageKey key = new BlockDamageKey(
                block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        long pool = resolveSoftBlockHp(block);
        if (pool <= 0L) {
            return Optional.empty();
        }
        BlockHpPool current = wildernessHits.get(key);
        long remainingBefore;
        if (current != null && current.maxHits() > 0) {
            if (current.maxHits() != pool) {
                double ratio = Math.max(0.0, Math.min(1.0,
                        (double) current.remaining() / (double) current.maxHits()));
                remainingBefore = Math.round(pool * ratio);
            } else {
                remainingBefore = current.remaining();
            }
        } else {
            remainingBefore = pool;
        }
        long remaining = Math.max(0L, remainingBefore - damageAmount);
        BlockHpPool next = new BlockHpPool(remaining, pool);
        if (remaining <= 0) {
            wildernessHits.remove(key);
            clearCrack(block);
        } else {
            wildernessHits.put(key, next);
            syncCrack(block, next.progress());
        }
        return Optional.of(next);
    }

    /**
     * Sphere blast shared by boomstick, catapult explosives, sapper, and hand explosives.
     */
    public BlastResult blastSiegeSphere(
            Location center,
            int radius,
            int damage,
            UUID raiderId,
            BlockFace hpFace,
            ItemStack tool
    ) {
        if (center == null || center.getWorld() == null || radius < 0) {
            return new BlastResult(0, 0);
        }
        World world = center.getWorld();
        Block centerBlock = center.getBlock();
        double radiusSq = (double) radius * (double) radius;
        double cx = center.getX();
        double cy = center.getY();
        double cz = center.getZ();
        int damaged = 0;
        int destroyed = 0;
        Player breaker = raiderId == null ? null : Bukkit.getPlayer(raiderId);
        ItemStack breakTool = tool != null ? tool
                : (breaker != null ? breaker.getInventory().getItemInMainHand() : null);
        BlockFace face = hpFace == null || hpFace == BlockFace.SELF ? BlockFace.UP : hpFace;

        for (int x = centerBlock.getX() - radius; x <= centerBlock.getX() + radius; x++) {
            for (int y = centerBlock.getY() - radius; y <= centerBlock.getY() + radius; y++) {
                for (int z = centerBlock.getZ() - radius; z <= centerBlock.getZ() + radius; z++) {
                    double dx = (x + 0.5) - cx;
                    double dy = (y + 0.5) - cy;
                    double dz = (z + 0.5) - cz;
                    if (dx * dx + dy * dy + dz * dz > radiusSq) {
                        continue;
                    }
                    Block block = world.getBlockAt(x, y, z);
                    SiegeWeaponHitOutcome outcome = applySiegeWeaponHit(
                            block, raiderId, damage, face, breakTool);
                    if (outcome == SiegeWeaponHitOutcome.SKIPPED) {
                        continue;
                    }
                    damaged++;
                    world.spawnParticle(Particle.BLOCK, block.getLocation().add(0.5, 0.5, 0.5),
                            12, 0.25, 0.25, 0.25, block.getBlockData());
                    if (outcome == SiegeWeaponHitOutcome.CLAIM_DESTROYED
                            || outcome == SiegeWeaponHitOutcome.WILDERNESS_BROKEN) {
                        destroyed++;
                    }
                }
            }
        }
        return new BlastResult(damaged, destroyed);
    }

    /**
     * Battering ram smash at a face: damages Protected claim blocks (HP) or breaks wilderness blocks.
     */
    public RamStrikeResult strikeBatteringRamAt(Block center, BlockFace planeNormal, UUID raiderId) {
        if (center == null || center.getWorld() == null) {
            return new RamStrikeResult(0, 0);
        }
        int damage = config.getBatteringRamDamage();
        int size = config.getBatteringRamPlaneSize();
        int depth = config.getBatteringRamPlaneDepth();
        int half = size / 2;
        BlockFace normal = planeNormal == null || planeNormal == BlockFace.SELF
                ? BlockFace.NORTH
                : planeNormal;
        BlockFace[] axes = planeAxes(normal);

        int damaged = 0;
        int destroyed = 0;
        World world = center.getWorld();
        Set<BlockDamageKey> seen = new HashSet<>();
        Player breaker = raiderId == null ? null : Bukkit.getPlayer(raiderId);
        ItemStack tool = breaker == null ? null : breaker.getInventory().getItemInMainHand();

        for (int d = 0; d < depth; d++) {
            Block layerOrigin = center.getRelative(normal.getOppositeFace(), d);
            for (int a = -half; a <= half; a++) {
                for (int b = -half; b <= half; b++) {
                    Block target = layerOrigin.getRelative(axes[0], a).getRelative(axes[1], b);
                    BlockDamageKey key = new BlockDamageKey(
                            world.getUID(), target.getX(), target.getY(), target.getZ());
                    if (!seen.add(key)) {
                        continue;
                    }
                    SiegeWeaponHitOutcome outcome = applySiegeWeaponHit(
                            target, raiderId, damage, normal, tool);
                    if (outcome == SiegeWeaponHitOutcome.SKIPPED) {
                        continue;
                    }
                    damaged++;
                    world.spawnParticle(Particle.BLOCK, target.getLocation().add(0.5, 0.5, 0.5),
                            22, 0.28, 0.28, 0.28, target.getBlockData());
                    if (outcome == SiegeWeaponHitOutcome.CLAIM_DESTROYED
                            || outcome == SiegeWeaponHitOutcome.WILDERNESS_BROKEN) {
                        destroyed++;
                    }
                }
            }
        }
        return new RamStrikeResult(damaged, destroyed);
    }

    /**
     * Large Battering Ram: a forward-facing hemisphere extending into the struck wall.
     * The center receives full damage; damage falls linearly with Euclidean distance,
     * retaining 25% of base damage at the outer edge for the default radius of 3.
     * Blocks below the impact height are skipped so the floor under the wall is safe.
     */
    public RamStrikeResult strikeLargeBatteringRamAt(Block center, BlockFace planeNormal, UUID raiderId) {
        if (center == null || center.getWorld() == null) {
            return new RamStrikeResult(0, 0);
        }
        int baseDamage = config.getLargeRamDamage();
        int radius = Math.max(1, config.getLargeRamImpactRadius());
        BlockFace normal = planeNormal == null || planeNormal == BlockFace.SELF
                ? BlockFace.NORTH
                : planeNormal;
        BlockFace[] axes = planeAxes(normal);

        int damaged = 0;
        int destroyed = 0;
        World world = center.getWorld();
        Set<BlockDamageKey> seen = new HashSet<>();
        Player breaker = raiderId == null ? null : Bukkit.getPlayer(raiderId);
        ItemStack tool = breaker == null ? null : breaker.getInventory().getItemInMainHand();

        // d >= 0 restricts the sphere to the half in front of the ram (into the wall).
        double radiusSquared = radius * (double) radius;
        for (int d = 0; d <= radius; d++) {
            Block layerOrigin = center.getRelative(normal, d);
            for (int a = -radius; a <= radius; a++) {
                for (int b = -radius; b <= radius; b++) {
                    double distanceSquared = a * (double) a + b * (double) b + d * (double) d;
                    if (distanceSquared > radiusSquared) {
                        continue;
                    }
                    Block target = layerOrigin.getRelative(axes[0], a).getRelative(axes[1], b);
                    // Never chew the floor beneath the impact — only at/above strike height.
                    if (target.getY() < center.getY()) {
                        continue;
                    }
                    BlockDamageKey key = new BlockDamageKey(
                            world.getUID(), target.getX(), target.getY(), target.getZ());
                    if (!seen.add(key)) {
                        continue;
                    }
                    double distance = Math.sqrt(distanceSquared);
                    int damage = Math.max(1, (int) Math.ceil(
                            baseDamage * (radius + 1.0 - distance) / (radius + 1.0)));
                    BlockData debris = target.getBlockData();
                    // Lock every hemisphere HP label to the wall side facing the ram;
                    // do not let the operator's lateral position rotate it sideways.
                    BlockFace ramFacingSide = normal.getOppositeFace();
                    SiegeWeaponHitOutcome outcome = applySiegeWeaponHit(
                            target, raiderId, damage, ramFacingSide, tool, true);
                    if (outcome == SiegeWeaponHitOutcome.SKIPPED) {
                        continue;
                    }
                    damaged++;
                    world.spawnParticle(Particle.BLOCK, target.getLocation().add(0.5, 0.5, 0.5),
                            12, 0.26, 0.26, 0.26, debris);
                    if (outcome == SiegeWeaponHitOutcome.CLAIM_DESTROYED
                            || outcome == SiegeWeaponHitOutcome.WILDERNESS_BROKEN) {
                        destroyed++;
                    }
                }
            }
        }
        return new RamStrikeResult(damaged, destroyed);
    }

    /**
     * Battering ram: damage every Protected block in a front-facing plane
     * ({@code plane-size}×{@code plane-size}×{@code plane-depth}, default 3×3×1).
     */
    public RamStrikeResult strikeBatteringRam(
            SiegeCore core, Block center, BlockFace planeNormal, boolean offline, UUID raiderId
    ) {
        return strikeBatteringRamAt(center, planeNormal, raiderId);
    }

    public record RepairResult(int blocksRepaired, long hpRestored, long chargesSpent) {
    }

    /** @deprecated use {@link RepairResult} */
    @Deprecated
    public record RepairPlaneResult(int blocksRepaired, long hpRestored, long chargesSpent) {
        public RepairResult toResult() {
            return new RepairResult(blocksRepaired, hpRestored, chargesSpent);
        }
    }

    /**
     * Repair Magic Wand: restore Protected block HP in a sphere around the clicked block.
     * Spends {@code budget} charges = HP restored.
     */
    public RepairResult repairClaimSphere(
            SiegeCore core, Block center, boolean offline, long budget
    ) {
        if (core == null || center == null || center.getWorld() == null || budget <= 0L) {
            return new RepairResult(0, 0L, 0L);
        }
        int radius = config.getRepairWandRadius();
        int radiusSq = radius * radius;
        long remainingBudget = budget;
        int blocksRepaired = 0;
        long hpRestored = 0L;
        World world = center.getWorld();
        Set<BlockDamageKey> seen = new HashSet<>();
        int cx = center.getX();
        int cy = center.getY();
        int cz = center.getZ();

        for (int dx = -radius; dx <= radius && remainingBudget > 0L; dx++) {
            for (int dy = -radius; dy <= radius && remainingBudget > 0L; dy++) {
                for (int dz = -radius; dz <= radius && remainingBudget > 0L; dz++) {
                    if (dx * dx + dy * dy + dz * dz > radiusSq) {
                        continue;
                    }
                    Block target = world.getBlockAt(cx + dx, cy + dy, cz + dz);
                    BlockDamageKey key = new BlockDamageKey(
                            world.getUID(), target.getX(), target.getY(), target.getZ());
                    if (!seen.add(key)) {
                        continue;
                    }
                    long missing = missingBlockHp(core, target, offline);
                    if (missing <= 0L) {
                        continue;
                    }
                    long spend = Math.min(missing, remainingBudget);
                    long restored = restoreBlockHp(core, target, offline, spend);
                    if (restored <= 0L) {
                        continue;
                    }
                    remainingBudget -= restored;
                    hpRestored += restored;
                    blocksRepaired++;
                    world.spawnParticle(Particle.HAPPY_VILLAGER,
                            target.getLocation().add(0.5, 0.6, 0.5), 6, 0.2, 0.2, 0.2, 0);
                    ClaimHit after = claimHits.get(key);
                    if (after != null) {
                        holograms.showBlockHp(
                                target, BlockFace.UP, after.remaining(), after.maxHits());
                    } else {
                        holograms.clearBlockHp(target);
                    }
                }
            }
        }
        return new RepairResult(blocksRepaired, hpRestored, budget - remainingBudget);
    }

    /**
     * @deprecated use {@link #repairClaimSphere(SiegeCore, Block, boolean, long)}
     */
    @Deprecated
    public RepairPlaneResult repairClaimPlane(
            SiegeCore core, Block center, BlockFace planeNormal, boolean offline, long budget
    ) {
        RepairResult r = repairClaimSphere(core, center, offline, budget);
        return new RepairPlaneResult(r.blocksRepaired(), r.hpRestored(), r.chargesSpent());
    }

    public long missingBlockHp(SiegeCore core, Block block, boolean offline) {
        if (core == null || block == null) {
            return 0L;
        }
        Optional<DefenseRule> ruleOpt = defenseRule(block);
        if (ruleOpt.isEmpty()) {
            return 0L;
        }
        if (!block.getWorld().getName().equals(core.getWorldName())
                || !withinSquare(core, block.getX(), block.getZ())) {
            return 0L;
        }
        BlockDamageKey key = new BlockDamageKey(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        ClaimHit current = claimHits.get(key);
        if (current == null || !current.coreId().equals(core.getId())) {
            return 0L;
        }
        return Math.max(0L, current.maxHits() - current.remaining());
    }

    /**
     * Restore up to {@code amount} HP on a damaged claim block.
     * @return HP actually restored
     */
    public long restoreBlockHp(SiegeCore core, Block block, boolean offline, long amount) {
        if (core == null || block == null || amount <= 0L) {
            return 0L;
        }
        Optional<DefenseRule> ruleOpt = defenseRule(block);
        if (ruleOpt.isEmpty()) {
            return 0L;
        }
        BlockDamageKey key = new BlockDamageKey(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        ClaimHit current = claimHits.get(key);
        if (current == null || !current.coreId().equals(core.getId())) {
            return 0L;
        }
        long missing = Math.max(0L, current.maxHits() - current.remaining());
        long restore = Math.min(missing, amount);
        if (restore <= 0L) {
            return 0L;
        }
        long nextRemaining = current.remaining() + restore;
        if (nextRemaining >= current.maxHits()) {
            claimHits.remove(key);
            clearCrack(block);
            holograms.clearBlockHp(block);
        } else {
            ClaimHit next = new ClaimHit(
                    key, core.getId(), nextRemaining, current.maxHits(), Long.MAX_VALUE);
            claimHits.put(key, next);
            syncCrack(block, next.progress());
        }
        markDirty();
        return restore;
    }

    private static final BlockFace[] PLANE_AXES_NS = {BlockFace.EAST, BlockFace.UP};
    private static final BlockFace[] PLANE_AXES_EW = {BlockFace.SOUTH, BlockFace.UP};
    private static final BlockFace[] PLANE_AXES_UD = {BlockFace.EAST, BlockFace.SOUTH};

    private static BlockFace[] planeAxes(BlockFace normal) {
        if (normal == BlockFace.NORTH || normal == BlockFace.SOUTH) {
            return PLANE_AXES_NS;
        }
        if (normal == BlockFace.EAST || normal == BlockFace.WEST) {
            return PLANE_AXES_EW;
        }
        if (normal == BlockFace.UP || normal == BlockFace.DOWN) {
            return PLANE_AXES_UD;
        }
        return PLANE_AXES_NS;
    }

    public boolean canBatteringRamDamage(SiegeCore core, Block block) {
        if (block == null || block.getType().isAir() || !block.getType().isBlock()) {
            return false;
        }
        if (config.isWorldIndestructible(block.getType())) {
            return false;
        }
        if (!block.getWorld().getName().equals(core.getWorldName()) || !withinSquare(core, block.getX(), block.getZ())) {
            return false;
        }
        if (findCoreBlock(block).isPresent()) {
            return false;
        }
        if (isRaidLootChest(core, block)) {
            return false;
        }
        if (config.isMemberOnlyUnbreakable(block.getType())) {
            return false;
        }
        return defenseRule(block).isPresent();
    }

    /**
     * Progressive blast: applies hit damage to soft Protected blocks in radius and shows cracks.
     * Reinforced / wood / stone / soft Protected blocks and the core are untouched.
     */
    public BlastResult detonateExplosive(SiegeCore core, Block center, boolean offline) {
        return detonateExplosive(core, center, offline, null);
    }

    public BlastResult detonateExplosive(SiegeCore core, Block center, boolean offline, UUID raiderId) {
        World world = center.getWorld();
        if (world == null) {
            return new BlastResult(0, 0);
        }
        Location at = center.getLocation().add(0.5, 0.5, 0.5);
        BlastResult result = blastSiegeSphere(
                at,
                config.getExplosiveRadius(),
                config.getExplosiveDamagePerBlast(),
                raiderId,
                BlockFace.UP,
                null);
        if (result.damaged() > 0) {
            world.spawnParticle(Particle.EXPLOSION, at, 1);
            world.spawnParticle(Particle.SMOKE, at, 18, 0.35, 0.35, 0.35, 0.02);
            world.playSound(at, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.BLOCKS, 0.7f, 1.25f);
        }
        return result;
    }

    /** @deprecated use {@link #canExplosiveDamage(SiegeCore, Block)} */
    @Deprecated
    public boolean canExplosiveDestroy(SiegeCore core, Block block) {
        return canExplosiveDamage(core, block);
    }

    public boolean canExplosiveDamage(SiegeCore core, Block block) {
        if (block == null || block.getType().isAir() || !block.getType().isBlock()) {
            return false;
        }
        if (!block.getWorld().getName().equals(core.getWorldName()) || !withinSquare(core, block.getX(), block.getZ())) {
            return false;
        }
        if (findCoreBlock(block).isPresent()) {
            return false;
        }
        if (isRaidLootChest(core, block)) {
            return false;
        }
        Optional<DefenseRule> rule = defenseRule(block);
        if (rule.isEmpty()) {
            return false;
        }
        Material type = block.getType();
        if (config.isMemberOnlyUnbreakable(type) || config.isWorldIndestructible(type)) {
            return false;
        }
        return type.getHardness() >= 0;
    }

    public void clearBlockDamage(Block block) {
        BlockDamageKey key = new BlockDamageKey(
                block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        claimHits.remove(key);
        wildernessHits.remove(key);
        clearCrack(block);
        holograms.clearBlockHp(block);
        markDirty();
    }

    public boolean hasBlockDamage(Block block) {
        if (block == null || block.getWorld() == null) {
            return false;
        }
        BlockDamageKey key = new BlockDamageKey(
                block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        return claimHits.containsKey(key) || wildernessHits.containsKey(key);
    }

    /**
     * Destroys a claim (or world) block after siege HP reaches 0.
     * Custom ores / decorative note-block hosts drop their configured items instead of note blocks.
     */
    public void destroyClaimBlock(Block block, Player player, ItemStack tool) {
        if (block == null || block.getType().isAir()) {
            return;
        }
        if (config.isWorldIndestructible(block.getType())) {
            return;
        }
        if (findCoreBlock(block).isPresent()) {
            return;
        }
        clearBlockDamage(block);
        holograms.clearBlockHp(block);
        if (plugin.getMiningService().breakCustomBlock(block, player, tool)) {
            return;
        }
        if (tool != null && !tool.getType().isAir()) {
            block.breakNaturally(tool, true);
        } else {
            block.breakNaturally(true);
        }
    }

    public void destroyClaimBlock(Block block) {
        destroyClaimBlock(block, null, null);
    }

    public void syncCrack(Block block, float progress) {
        if (block.getWorld() == null) {
            return;
        }
        float damage = crackDamage(progress);
        int entityId = crackEntityId(block);
        Location loc = block.getLocation();
        for (Player nearby : block.getWorld().getPlayers()) {
            if (nearby.getLocation().distanceSquared(loc) <= 48 * 48) {
                nearby.sendBlockDamage(loc, damage, entityId);
            }
        }
    }

    public void clearCrack(Block block) {
        if (block.getWorld() == null) {
            return;
        }
        int entityId = crackEntityId(block);
        Location loc = block.getLocation();
        for (Player nearby : block.getWorld().getPlayers()) {
            if (nearby.getLocation().distanceSquared(loc) <= 48 * 48) {
                nearby.sendBlockDamage(loc, 0f, entityId);
            }
        }
    }

    private void refreshCracks() {
        for (Map.Entry<BlockDamageKey, ClaimHit> entry : claimHits.entrySet()) {
            BlockDamageKey key = entry.getKey();
            World world = Bukkit.getWorld(key.worldId());
            if (world == null) {
                continue;
            }
            Block block = world.getBlockAt(key.x(), key.y(), key.z());
            if (block.getType().isAir()) {
                continue;
            }
            syncCrack(block, entry.getValue().progress());
        }
        wildernessHits.entrySet().removeIf(entry -> {
            BlockDamageKey key = entry.getKey();
            World world = Bukkit.getWorld(key.worldId());
            if (world == null) {
                return true;
            }
            Block block = world.getBlockAt(key.x(), key.y(), key.z());
            if (block.getType().isAir()) {
                return true;
            }
            syncCrack(block, entry.getValue().progress());
            return false;
        });
    }

    private static float crackDamage(float progress) {
        if (progress <= 0f) {
            return 0f;
        }
        int stage = Math.min(9, Math.max(1, (int) Math.ceil(progress * 9f)));
        return stage / 10f;
    }

    private static int crackEntityId(Block block) {
        return 0x50000000
                ^ block.getWorld().getUID().hashCode()
                ^ (block.getX() * 73856093)
                ^ (block.getY() * 19349663)
                ^ (block.getZ() * 83492791);
    }

    public void showPerimeter(SiegeCore core) {
        for (UUID playerId : core.getAllAttuned()) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && player.isOnline()) {
                showPerimeter(core, player);
            }
        }
    }

    /** Green square outline visible to one player for {@link SiegeConfig#getPerimeterDisplayTicks()}. */
    public void showPerimeter(SiegeCore core, Player player) {
        World world = Bukkit.getWorld(core.getWorldName());
        if (world == null || !player.getWorld().equals(world)) {
            return;
        }
        BukkitTask existing = perimeterTasks.remove(player.getUniqueId());
        if (existing != null) {
            existing.cancel();
        }

        long durationTicks = config.getPerimeterDisplayTicks();
        long totalRuns = Math.max(1L, durationTicks / 4L);
        UUID coreId = core.getId();
        UUID playerId = player.getUniqueId();
        final long[] runs = {0L};
        BukkitTask task = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            if (!player.isOnline() || runs[0] >= totalRuns) {
                BukkitTask current = perimeterTasks.remove(playerId);
                if (current != null) {
                    current.cancel();
                }
                return;
            }
            getCore(coreId).ifPresent(active -> spawnSquarePerimeter(active, player));
            runs[0]++;
        }, 0L, 4L);
        perimeterTasks.put(playerId, task);
    }

    private void spawnSquarePerimeter(SiegeCore core, Player player) {
        World world = player.getWorld();
        if (!world.getName().equals(core.getWorldName())) {
            return;
        }
        int radius = radius(core);
        int minX = core.getX() - radius;
        int maxX = core.getX() + radius;
        int minZ = core.getZ() - radius;
        int maxZ = core.getZ() + radius;
        double y = player.getLocation().getY() + 0.15;
        Particle.DustOptions green = new Particle.DustOptions(Color.fromRGB(30, 255, 60), 1.4f);

        for (int x = minX; x <= maxX; x++) {
            spawnDust(world, x + 0.5, y, minZ + 0.5, green, player);
            spawnDust(world, x + 0.5, y, maxZ + 0.5, green, player);
        }
        for (int z = minZ + 1; z < maxZ; z++) {
            spawnDust(world, minX + 0.5, y, z + 0.5, green, player);
            spawnDust(world, maxX + 0.5, y, z + 0.5, green, player);
        }
    }

    private static void spawnDust(World world, double x, double y, double z, Particle.DustOptions color, Player viewer) {
        viewer.spawnParticle(Particle.DUST, x, y, z, 4, 0.08, 0.05, 0.08, 0.0, color);
    }

    public Optional<DefenseRule> defenseRule(Block block) {
        if (block == null) {
            return Optional.empty();
        }
        Optional<String> oreId = OreTracker.getOreId(block);
        if (oreId.isPresent()) {
            Optional<DefenseRule> protection = config.protectionRule(oreId.get());
            if (protection.isPresent()) {
                return protection;
            }
        }
        return config.defenseRule(block.getType());
    }

    public enum ReinforceUpgradeResult {
        /** Not a sneak-upgrade case — caller may place adjacent normally. */
        NOT_APPLICABLE,
        /** Valid attempt but rejected (lower tier / not a member) — do not place, do not consume. */
        DENIED,
        /** Wall upgraded — caller should consume the held reinforce item. */
        SUCCESS
    }

    /**
     * Sneak-upgrade: replace an existing reinforce wall with a higher-tier reinforce.
     * Refunds craft mats scaled by remaining HP%.
     */
    public ReinforceUpgradeResult tryUpgradeReinforce(Player player, Block target, String newBlockId) {
        if (player == null || target == null || newBlockId == null) {
            return ReinforceUpgradeResult.NOT_APPLICABLE;
        }
        if (!player.isSneaking()) {
            return ReinforceUpgradeResult.NOT_APPLICABLE;
        }
        Optional<ProtectionTier> newTierOpt = config.protectionTierByBlockId(newBlockId);
        if (newTierOpt.isEmpty()) {
            return ReinforceUpgradeResult.NOT_APPLICABLE;
        }
        // Deco slabs/stairs place as shapes — don't sneak-upgrade a full wall into a slab.
        String shapeId = newBlockId.toLowerCase(Locale.ROOT);
        if (shapeId.contains("_slab") || shapeId.contains("_stairs")) {
            return ReinforceUpgradeResult.NOT_APPLICABLE;
        }
        Optional<String> oldId = OreTracker.getOreId(target);
        if (oldId.isEmpty() || !config.isProtectionBlockId(oldId.get())) {
            return ReinforceUpgradeResult.NOT_APPLICABLE;
        }
        Optional<ProtectionTier> oldTierOpt = config.protectionTierByBlockId(oldId.get());
        if (oldTierOpt.isEmpty()) {
            return ReinforceUpgradeResult.NOT_APPLICABLE;
        }
        ProtectionTier oldTier = oldTierOpt.get();
        ProtectionTier newTier = newTierOpt.get();
        if (newTier.tier() <= oldTier.tier()) {
            SiegeFeedback.denyMessage(player, "Need a higher-tier reinforce to upgrade (sneak + place).");
            return ReinforceUpgradeResult.DENIED;
        }
        Optional<SiegeCore> coreOpt = findClaimAt(target);
        if (coreOpt.isEmpty() || !isMember(coreOpt.get(), player.getUniqueId())) {
            SiegeFeedback.denyMessage(player, "Only members can upgrade reinforce walls here.");
            return ReinforceUpgradeResult.DENIED;
        }
        SiegeCore core = coreOpt.get();

        // HP ratio from remaining damage (ClaimHit stores current pool)
        BlockDamageKey key = new BlockDamageKey(
                target.getWorld().getUID(), target.getX(), target.getY(), target.getZ());
        ClaimHit hit = claimHits.get(key);
        double ratio = 1.0;
        if (hit != null && hit.coreId().equals(core.getId()) && hit.maxHits() > 0) {
            ratio = Math.max(0.0, Math.min(1.0, (double) hit.remaining() / (double) hit.maxHits()));
        }

        Optional<com.customore.ore.OreDefinition> newOre =
                plugin.getOreManager().getDefinition(newBlockId);
        if (newOre.isEmpty()) {
            return ReinforceUpgradeResult.NOT_APPLICABLE;
        }
        newOre.get().place(target);
        plugin.getHostBlockSync().sync(target, newOre.get());
        plugin.getLightService().updateForOre(target);

        // Clear old damage — new wall starts at full HP
        claimHits.remove(key);
        clearCrack(target);
        holograms.clearBlockHp(target);
        markDirty();

        refundReinforceCraft(player, oldTier, ratio);
        player.getWorld().playSound(target.getLocation().add(0.5, 0.5, 0.5),
                Sound.BLOCK_ANVIL_USE, SoundCategory.BLOCKS, 0.6f, 1.3f);
        SiegeFeedback.success(player, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                SiegeFeedback.plain("Upgraded to ", SiegeFeedback.SUCCESS),
                SiegeFeedback.label(ChatColor.stripColor(newTier.displayName())),
                SiegeFeedback.plain(" (", SiegeFeedback.HINT),
                SiegeFeedback.bold("full HP", SiegeFeedback.SUCCESS),
                SiegeFeedback.plain(").", SiegeFeedback.HINT)));
        return ReinforceUpgradeResult.SUCCESS;
    }

    private void refundReinforceCraft(Player player, ProtectionTier oldTier, double ratio) {
        // Bind recipe: 8 base + 1 heart + mark craft-use
        int baseAmt = (int) Math.floor(8.0 * ratio);
        int secondaryAmt = oldTier.hasCraftSecondary() ? (ratio >= 1.0 ? 1 : (Math.random() < ratio ? 1 : 0)) : 0;
        if (baseAmt > 0) {
            ItemStack base = craftBaseItem(oldTier.craftBase(), baseAmt);
            if (base != null && !base.getType().isAir()) {
                player.getInventory().addItem(base).values()
                        .forEach(left -> player.getWorld().dropItemNaturally(player.getLocation(), left));
            }
        }
        if (secondaryAmt > 0) {
            ItemStack secondary = craftBaseItem(oldTier.craftSecondary(), secondaryAmt);
            if (secondary != null && !secondary.getType().isAir()) {
                player.getInventory().addItem(secondary).values()
                        .forEach(left -> player.getWorld().dropItemNaturally(player.getLocation(), left));
            }
        }
        if (ratio > 0 && Math.random() < ratio) {
            ItemStack mana = craftManaItem(oldTier.craftMana(), 1);
            if (mana != null && !mana.getType().isAir()) {
                player.getInventory().addItem(mana).values()
                        .forEach(left -> player.getWorld().dropItemNaturally(player.getLocation(), left));
            }
        }
    }

    public ItemStack craftBaseItem(String craftBase, int amount) {
        if (craftBase == null) {
            return new ItemStack(Material.AIR);
        }
        String key = craftBase.toLowerCase(Locale.ROOT);
        Optional<com.customore.ore.OreDefinition> custom = plugin.getOreManager().getDefinition(key);
        if (custom.isEmpty() && key.endsWith("_ingot")) {
            String stem = key.substring(0, key.length() - "_ingot".length());
            custom = plugin.getOreManager().getDefinition(stem);
            if (custom.isEmpty()) {
                custom = plugin.getOreManager().getDefinition(stem + "_ore");
            }
        }
        if (custom.isEmpty() && key.endsWith("_shard")) {
            String stem = key.substring(0, key.length() - "_shard".length());
            custom = plugin.getOreManager().getDefinition(stem);
            if (custom.isEmpty()) {
                custom = plugin.getOreManager().getDefinition(stem + "_ore");
            }
        }
        if (custom.isPresent()) {
            com.customore.ore.OreDefinition def = custom.get();
            if (def.getKind() == com.customore.ore.OreDefinition.Kind.BLOCK) {
                return def.createOreBlockItem(amount);
            }
            return def.createDrop(amount);
        }
        Material mat = Material.matchMaterial(craftBase);
        if (mat == null) {
            return new ItemStack(Material.AIR);
        }
        return new ItemStack(mat, Math.max(1, amount));
    }

    public ItemStack craftManaItem(String craftMana, int amount) {
        if (craftMana == null) {
            return new ItemStack(Material.AIR);
        }
        return switch (craftMana.toLowerCase(Locale.ROOT)) {
            case "rune_seal", "mana_gem", "gem", "mana_orb", "orb", "seal" -> items.createManaGem(amount);
            case "rune_glyph", "mana_stone", "stone", "manastone", "glyph" -> items.createManaStone(amount);
            case "elder_rune", "mana_rune", "rune", "manarune", "elder" -> items.createManaRune(amount);
            default -> items.createManaCrystal(amount);
        };
    }

    public SiegeCoreMenu getCoreMenu() {
        return coreMenu;
    }

    public SiegeGuideMenu getGuideMenu() {
        return guideMenu;
    }

    public SiegeHologramService getHolograms() {
        return holograms;
    }

    public SiegeHighlightService getHighlights() {
        return highlights;
    }

    public SiegeCoreBeaconService getBeacons() {
        return beacons;
    }

    public SiegeBossBarService getBossBars() {
        return bossBars;
    }

    public SiegeItems getItems() {
        return items;
    }

    public SiegeConfig getConfig() {
        return config;
    }

    public CustomOrePlugin getPlugin() {
        return plugin;
    }

    public Map<UUID, SiegeCore> getCores() {
        return cores;
    }

    private void tick() {
        long now = System.currentTimeMillis();
        if (++crackRefreshCounter >= CRACK_REFRESH_INTERVAL_TICKS) {
            crackRefreshCounter = 0;
            refreshCracks();
        }
        for (SiegeCore core : cores.values()) {
            if (countManaCrystals(core) > 0 && now - core.getLastFuelConsumeAt() >= config.getCrystalConsumeMillis()) {
                consumeManaCrystal(core);
                core.setLastFuelConsumeAt(now);
                markDirty();
            }
            refreshCoreState(core);
        }
        holograms.updateAll();
        bossBars.tick();
        if (dirty && now - lastSaveAt >= SAVE_INTERVAL_MS) {
            save();
        }
    }

    private boolean withinSquare(SiegeCore core, int x, int z) {
        int radius = radius(core);
        return Math.abs(x - core.getX()) <= radius && Math.abs(z - core.getZ()) <= radius;
    }

    public boolean isWithinClaim(SiegeCore core, int x, int z) {
        return withinSquare(core, x, z);
    }

    private boolean squaresOverlap(SiegeCore existing, int newX, int newZ, int newRadius) {
        int existingRadius = radius(existing);
        return Math.abs(existing.getX() - newX) <= existingRadius + newRadius
                && Math.abs(existing.getZ() - newZ) <= existingRadius + newRadius;
    }

    private int chebyshevDistance(SiegeCore core, int x, int z) {
        return Math.max(Math.abs(x - core.getX()), Math.abs(z - core.getZ()));
    }

    private void rebuildAttunements(SiegeCore core) {
        for (UUID playerId : core.getAllAttuned()) {
            attunements.put(playerId, core.getId());
        }
    }

    private List<ItemStack> emptyFuel() {
        List<ItemStack> contents = new ArrayList<>();
        for (int i = 0; i < config.getStorageInventorySize(); i++) {
            contents.add(null);
        }
        return contents;
    }
}
