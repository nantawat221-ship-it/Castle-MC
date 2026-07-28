package com.customore.siege;

import com.customore.CustomOrePlugin;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Glowing markers for Castle Cores (raid / DOWNED) and unlocked loot chests while DOWNED.
 * Uses {@link BlockDisplay} so players can still right-click the real block underneath
 * (Shulker / ArmorStand markers intercept interactions).
 */
public final class SiegeHighlightService {

    private static final Color GLOW_CORE = Color.fromRGB(255, 200, 40);
    private static final Color GLOW_CORE_DOWN = Color.fromRGB(255, 60, 60);
    private static final Color GLOW_CHEST = Color.fromRGB(80, 255, 120);

    private final org.bukkit.NamespacedKey markerKind;
    private final org.bukkit.NamespacedKey markerCoreId;
    private final org.bukkit.NamespacedKey markerBlock;
    private final SiegeService siegeService;

    private final Map<UUID, UUID> coreMarkers = new ConcurrentHashMap<>();
    private final Map<UUID, Set<SiegeService.BlockDamageKey>> chestsByCore = new ConcurrentHashMap<>();
    private final Map<SiegeService.BlockDamageKey, UUID> chestMarkers = new ConcurrentHashMap<>();

    public SiegeHighlightService(CustomOrePlugin plugin, SiegeService siegeService) {
        this.siegeService = siegeService;
        this.markerKind = new org.bukkit.NamespacedKey(plugin, "siege_highlight");
        this.markerCoreId = new org.bukkit.NamespacedKey(plugin, "siege_highlight_core");
        this.markerBlock = new org.bukkit.NamespacedKey(plugin, "siege_highlight_block");
    }

    public void refreshCore(SiegeCore core) {
        if (core == null || core.getState() == CoreState.DECAYED) {
            clearCore(core == null ? null : core.getId());
            return;
        }
        boolean showGlow = core.getState() == CoreState.DOWNED || siegeService.isRaidActive(core);
        if (!showGlow) {
            UUID existing = coreMarkers.remove(core.getId());
            removeEntity(existing);
            return;
        }
        World world = Bukkit.getWorld(core.getWorldName());
        if (world == null) {
            return;
        }
        Location loc = new Location(world, core.getX(), core.getY(), core.getZ());
        BlockData data = world.getBlockAt(core.getX(), core.getY(), core.getZ()).getBlockData();
        if (data.getMaterial().isAir()) {
            data = Material.NOTE_BLOCK.createBlockData();
        }
        Color glow = core.getState() == CoreState.DOWNED ? GLOW_CORE_DOWN : GLOW_CORE;
        BlockDisplay marker = findOrSpawn(coreMarkers.get(core.getId()), loc, "core", data, glow);
        marker.getPersistentDataContainer().set(markerCoreId, PersistentDataType.STRING, core.getId().toString());
        coreMarkers.put(core.getId(), marker.getUniqueId());
    }

    public void clearCore(UUID coreId) {
        if (coreId == null) {
            return;
        }
        removeEntity(coreMarkers.remove(coreId));
        clearChests(coreId);
    }

    public void highlightChests(SiegeCore core) {
        clearChests(core.getId());
        World world = Bukkit.getWorld(core.getWorldName());
        if (world == null) {
            return;
        }
        int radius = siegeService.radius(core);
        int minX = core.getX() - radius;
        int maxX = core.getX() + radius;
        int minZ = core.getZ() - radius;
        int maxZ = core.getZ() + radius;
        int minChunkX = minX >> 4;
        int maxChunkX = maxX >> 4;
        int minChunkZ = minZ >> 4;
        int maxChunkZ = maxZ >> 4;

        Set<SiegeService.BlockDamageKey> keys = ConcurrentHashMap.newKeySet();
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                if (!world.isChunkLoaded(cx, cz)) {
                    continue;
                }
                Chunk chunk = world.getChunkAt(cx, cz);
                for (var state : chunk.getTileEntities()) {
                    Block block = state.getBlock();
                    if (!siegeService.isWithinClaim(core, block.getX(), block.getZ())) {
                        continue;
                    }
                    if (!isLootContainer(block)) {
                        continue;
                    }
                    highlightChest(core.getId(), block, keys);
                }
            }
        }
        chestsByCore.put(core.getId(), keys);
    }

    public void clearChests(UUID coreId) {
        if (coreId == null) {
            return;
        }
        Set<SiegeService.BlockDamageKey> keys = chestsByCore.remove(coreId);
        if (keys != null) {
            for (SiegeService.BlockDamageKey key : keys) {
                removeEntity(chestMarkers.remove(key));
            }
        }
        // Also remove any orphaned markers (map lost the UUID but the BlockDisplay remains).
        String coreKey = coreId.toString();
        for (World world : Bukkit.getWorlds()) {
            for (Entity entity : world.getEntities()) {
                if (!(entity instanceof BlockDisplay)) {
                    continue;
                }
                String kind = entity.getPersistentDataContainer().get(markerKind, PersistentDataType.STRING);
                if (!"chest".equals(kind)) {
                    continue;
                }
                String tagged = entity.getPersistentDataContainer().get(markerCoreId, PersistentDataType.STRING);
                if (coreKey.equals(tagged)) {
                    SiegeService.BlockDamageKey key = new SiegeService.BlockDamageKey(
                            world.getUID(),
                            entity.getLocation().getBlockX(),
                            entity.getLocation().getBlockY(),
                            entity.getLocation().getBlockZ());
                    chestMarkers.remove(key);
                    entity.remove();
                }
            }
        }
    }

    /** Unhighlight a single chest after it is opened. */
    public void clearChest(Block block) {
        if (block == null || block.getWorld() == null) {
            return;
        }
        SiegeService.BlockDamageKey key = new SiegeService.BlockDamageKey(
                block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        removeEntity(chestMarkers.remove(key));
        for (Set<SiegeService.BlockDamageKey> set : chestsByCore.values()) {
            set.remove(key);
        }
    }

    public void refreshAll() {
        for (SiegeCore core : siegeService.getCores().values()) {
            refreshCore(core);
            if (core.getState() == CoreState.DOWNED) {
                highlightChests(core);
            } else {
                clearChests(core.getId());
            }
        }
    }

    public void removeAll() {
        for (UUID id : new HashSet<>(coreMarkers.values())) {
            removeEntity(id);
        }
        coreMarkers.clear();
        for (UUID id : new HashSet<>(chestMarkers.values())) {
            removeEntity(id);
        }
        chestMarkers.clear();
        chestsByCore.clear();
        for (World world : Bukkit.getWorlds()) {
            for (Entity entity : world.getEntities()) {
                if (entity.getPersistentDataContainer().has(markerKind, PersistentDataType.STRING)) {
                    entity.remove();
                }
            }
        }
    }

    public boolean isHighlight(Entity entity) {
        return entity != null
                && entity.getPersistentDataContainer().has(markerKind, PersistentDataType.STRING);
    }

    /**
     * If the player clicked a legacy living glow marker (Shulker), open the chest underneath.
     * {@link BlockDisplay} markers do not intercept clicks; this is a fallback.
     * @return true if the interact was handled as a highlight
     */
    public boolean handleHighlightInteract(Player player, Entity entity) {
        if (!isHighlight(entity)) {
            return false;
        }
        String kind = entity.getPersistentDataContainer().get(markerKind, PersistentDataType.STRING);
        if (!"chest".equals(kind)) {
            return true;
        }
        Block block = resolveMarkedBlock(entity);
        if (block == null || !(block.getState() instanceof InventoryHolder holder)) {
            return true;
        }
        Optional<SiegeCore> claimOpt = siegeService.findClaimAt(block);
        if (claimOpt.isPresent()) {
            SiegeCore claim = claimOpt.get();
            if (!siegeService.isMember(claim, player.getUniqueId()) && siegeService.areChestsLocked(claim)) {
                SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.bold("Chests are sealed", SiegeFeedback.DENY), SiegeFeedback.plain(" during the raid.", SiegeFeedback.DENY)));
                return true;
            }
        }
        player.openInventory(holder.getInventory());
        return true;
    }

    private Block resolveMarkedBlock(Entity entity) {
        String raw = entity.getPersistentDataContainer().get(markerBlock, PersistentDataType.STRING);
        if (raw == null || entity.getWorld() == null) {
            return null;
        }
        String[] parts = raw.split(",");
        if (parts.length != 3) {
            return null;
        }
        try {
            int x = Integer.parseInt(parts[0]);
            int y = Integer.parseInt(parts[1]);
            int z = Integer.parseInt(parts[2]);
            return entity.getWorld().getBlockAt(x, y, z);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private void highlightChest(UUID coreId, Block block, Set<SiegeService.BlockDamageKey> keys) {
        SiegeService.BlockDamageKey key = new SiegeService.BlockDamageKey(
                block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        Location loc = block.getLocation();
        BlockDisplay marker = findOrSpawn(chestMarkers.get(key), loc, "chest", block.getBlockData(), GLOW_CHEST);
        marker.getPersistentDataContainer().set(markerCoreId, PersistentDataType.STRING, coreId.toString());
        marker.getPersistentDataContainer().set(markerBlock, PersistentDataType.STRING,
                block.getX() + "," + block.getY() + "," + block.getZ());
        chestMarkers.put(key, marker.getUniqueId());
        keys.add(key);
    }

    private BlockDisplay findOrSpawn(
            UUID existingId, Location loc, String kind, BlockData data, Color glow
    ) {
        if (existingId != null) {
            Entity entity = Bukkit.getEntity(existingId);
            if (entity instanceof BlockDisplay display && display.isValid()) {
                if (display.getLocation().getBlockX() != loc.getBlockX()
                        || display.getLocation().getBlockY() != loc.getBlockY()
                        || display.getLocation().getBlockZ() != loc.getBlockZ()) {
                    display.teleport(loc);
                }
                configureMarker(display, data, glow);
                return display;
            }
            // Legacy Shulker / ArmorStand markers — remove and replace with BlockDisplay.
            if (entity != null) {
                entity.remove();
            }
        }
        return loc.getWorld().spawn(loc, BlockDisplay.class, display -> {
            configureMarker(display, data, glow);
            display.getPersistentDataContainer().set(markerKind, PersistentDataType.STRING, kind);
        });
    }

    private void configureMarker(BlockDisplay display, BlockData data, Color glow) {
        display.setBlock(data);
        display.setGlowing(true);
        display.setGlowColorOverride(glow);
        display.setPersistent(false);
        display.setShadowRadius(0f);
        display.setShadowStrength(0f);
        display.setBrightness(new Display.Brightness(15, 15));
        // Hairline oversized so the outline reads around the real block without blocking clicks.
        display.setTransformation(new Transformation(
                new Vector3f(-0.01f, -0.01f, -0.01f),
                new AxisAngle4f(),
                new Vector3f(1.02f, 1.02f, 1.02f),
                new AxisAngle4f()
        ));
    }

    private void removeEntity(UUID entityId) {
        if (entityId == null) {
            return;
        }
        Entity entity = Bukkit.getEntity(entityId);
        if (entity != null) {
            entity.remove();
        }
    }

    private static boolean isLootContainer(Block block) {
        if (!(block.getState() instanceof Container) && !(block.getState() instanceof InventoryHolder)) {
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
}
