package com.customore.ore;

import com.customore.CustomOrePlugin;
import com.customore.siege.SiegeCore;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;

import java.util.Optional;
import java.util.UUID;

/**
 * Keeps note-block instrument/note stable if anything still tries to rewrite them.
 * Primary fix is Paper {@code disable-noteblock-updates: true}.
 */
public final class HostBlockSync {

    private static final BlockFace[] ADJACENT = {
            BlockFace.UP, BlockFace.DOWN,
            BlockFace.NORTH, BlockFace.SOUTH,
            BlockFace.EAST, BlockFace.WEST
    };

    private final CustomOrePlugin plugin;

    public HostBlockSync(CustomOrePlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
    }

    public void stop() {
    }

    /** Cache-only — hot path for physics. */
    public boolean isCustomOreCached(Block block) {
        if (block == null) {
            return false;
        }
        return OreTracker.isTrackedCached(
                block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
    }

    public Optional<OreDefinition> definitionCached(Block block) {
        if (block == null) {
            return Optional.empty();
        }
        return OreTracker.getCachedOreId(
                        block.getWorld().getUID(), block.getX(), block.getY(), block.getZ())
                .flatMap(plugin.getOreManager()::getOre);
    }

    public void sync(Block block) {
        if (syncCastleCore(block)) {
            return;
        }
        definitionCached(block).ifPresent(def -> def.applyBlockData(block));
    }

    public void sync(Block block, OreDefinition definition) {
        definition.applyBlockData(block);
    }

    public void syncBlockAndNeighbors(Block block) {
        sync(block);
        for (BlockFace face : ADJACENT) {
            sync(block.getRelative(face));
        }
    }

    /**
     * Fast physics handler. With Paper disable-noteblock-updates, this rarely fires for our ores;
     * still early-outs unless the block is NOTE_BLOCK and tracked.
     */
    public void handlePhysics(Block block, Block source, Runnable cancelEvent) {
        boolean blockNote = block.getType() == Material.NOTE_BLOCK;
        boolean sourceNote = source.getType() == Material.NOTE_BLOCK;
        if (!blockNote && !sourceNote) {
            return;
        }

        UUID worldId = block.getWorld().getUID();
        boolean customBlock = blockNote && OreTracker.isTrackedCached(worldId, block.getX(), block.getY(), block.getZ());
        boolean customSource = sourceNote && OreTracker.isTrackedCached(
                worldId, source.getX(), source.getY(), source.getZ());
        boolean coreBlock = blockNote && isCastleCoreCached(block);
        boolean coreSource = sourceNote && isCastleCoreCached(source);

        if (!customBlock && !customSource && !coreBlock && !coreSource) {
            return;
        }

        cancelEvent.run();
        if (customBlock) {
            sync(block);
        }
        if (coreBlock) {
            syncCastleCore(block);
        }
        if (customSource && !source.equals(block)) {
            sync(source);
        }
        if (coreSource && !source.equals(block)) {
            syncCastleCore(source);
        }
    }

    /** True if this block or any neighbor is a tracked custom ore (cache-only). */
    public boolean nearTrackedOre(Block block) {
        UUID worldId = block.getWorld().getUID();
        if (OreTracker.isTrackedCached(worldId, block.getX(), block.getY(), block.getZ())) {
            return true;
        }
        for (BlockFace face : ADJACENT) {
            Block n = block.getRelative(face);
            if (OreTracker.isTrackedCached(worldId, n.getX(), n.getY(), n.getZ())) {
                return true;
            }
        }
        return false;
    }

    private boolean isCastleCoreCached(Block block) {
        if (plugin.getSiegeItems() == null || !plugin.getSiegeItems().isCoreBlock(block)) {
            return false;
        }
        if (plugin.getSiegeService() == null) {
            return true;
        }
        return plugin.getSiegeService().findCoreBlock(block).isPresent();
    }

    private boolean syncCastleCore(Block block) {
        if (plugin.getSiegeService() == null || plugin.getSiegeItems() == null) {
            return false;
        }
        if (!plugin.getSiegeItems().isCoreBlock(block)) {
            return false;
        }
        Optional<SiegeCore> core = plugin.getSiegeService().findCoreBlock(block);
        if (core.isEmpty()) {
            return false;
        }
        plugin.getSiegeService().syncCoreBlock(core.get());
        return true;
    }
}
