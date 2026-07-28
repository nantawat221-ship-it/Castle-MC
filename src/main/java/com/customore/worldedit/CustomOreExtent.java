package com.customore.worldedit;

import com.customore.CustomOrePlugin;
import com.customore.ore.OreDefinition;
import com.customore.ore.OreTracker;
import com.customore.siege.CoreTier;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.extent.AbstractDelegateExtent;
import com.sk89q.worldedit.extent.Extent;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.world.block.BlockStateHolder;
import org.bukkit.Bukkit;
import org.bukkit.Instrument;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.NoteBlock;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * After WorldEdit places a block, rematch custom note-block hosts into OreTracker
 * (and clear tracker entries when they are replaced). Safe for FAWE async edits:
 * Bukkit work is queued onto the main thread and chunk PDC is flushed in batches.
 */
public final class CustomOreExtent extends AbstractDelegateExtent {

    private static final long FLUSH_DELAY_TICKS = 2L;

    private final CustomOrePlugin plugin;
    private final com.sk89q.worldedit.world.World weWorld;
    private final Set<Long> dirtyChunks = ConcurrentHashMap.newKeySet();
    private final Map<Long, int[]> pendingSync = new ConcurrentHashMap<>();
    private volatile boolean flushScheduled;

    CustomOreExtent(Extent extent, CustomOrePlugin plugin, com.sk89q.worldedit.world.World weWorld) {
        super(extent);
        this.plugin = plugin;
        this.weWorld = weWorld;
    }

    @Override
    public <T extends BlockStateHolder<T>> boolean setBlock(BlockVector3 position, T block)
            throws com.sk89q.worldedit.WorldEditException {
        boolean changed = super.setBlock(position, block);
        if (!changed) {
            return false;
        }
        int x = position.x();
        int y = position.y();
        int z = position.z();
        long key = pack(x, y, z);
        pendingSync.put(key, new int[]{x, y, z});
        scheduleFlush();
        return true;
    }

    private void scheduleFlush() {
        if (flushScheduled) {
            return;
        }
        flushScheduled = true;
        Bukkit.getScheduler().runTaskLater(plugin, this::flushPending, FLUSH_DELAY_TICKS);
    }

    private void flushPending() {
        flushScheduled = false;
        Map<Long, int[]> batch = Map.copyOf(pendingSync);
        pendingSync.keySet().removeAll(batch.keySet());
        if (batch.isEmpty()) {
            return;
        }

        World world;
        try {
            world = BukkitAdapter.asBukkitWorld(weWorld).getWorld();
        } catch (Throwable t) {
            return;
        }
        if (world == null) {
            return;
        }

        for (int[] xyz : batch.values()) {
            syncOne(world, xyz[0], xyz[1], xyz[2]);
        }

        for (Long ck : Set.copyOf(dirtyChunks)) {
            int cx = (int) (ck >> 32);
            int cz = (int) (ck & 0xFFFFFFFFL);
            if (world.isChunkLoaded(cx, cz)) {
                OreTracker.flushChunk(world.getChunkAt(cx, cz));
            }
            dirtyChunks.remove(ck);
        }

        // More edits may have arrived while we flushed.
        if (!pendingSync.isEmpty()) {
            scheduleFlush();
        }
    }

    private void syncOne(World world, int x, int y, int z) {
        if (!world.isChunkLoaded(x >> 4, z >> 4)) {
            return;
        }
        Block block = world.getBlockAt(x, y, z);

        // Always drop any previous tracker entry at this cell.
        OreTracker.unmark(block);

        if (plugin.getSiegeService() != null
                && plugin.getSiegeService().isCorePosition(world.getName(), x, y, z)) {
            return;
        }

        if (block.getType() != Material.NOTE_BLOCK) {
            if (plugin.getLightService() != null) {
                plugin.getLightService().updateAround(block);
            }
            return;
        }

        BlockData data = block.getBlockData();
        if (!(data instanceof NoteBlock note) || note.isPowered()) {
            return;
        }
        Instrument instrument = note.getInstrument();
        int noteId = note.getNote().getId();
        if (CoreTier.isCoreNote(noteId)) {
            return;
        }

        Optional<OreDefinition> ore = plugin.getOreManager().findOreByHostData(instrument, noteId, false);
        if (ore.isEmpty()) {
            if (plugin.getLightService() != null) {
                plugin.getLightService().updateAround(block);
            }
            return;
        }

        OreTracker.markDeferred(block, ore.get().getId());
        dirtyChunks.add((((long) (x >> 4)) << 32) | ((z >> 4) & 0xFFFFFFFFL));
        if (plugin.getLightService() != null) {
            plugin.getLightService().updateForOre(block);
        }
    }

    private static long pack(int x, int y, int z) {
        return (((long) x & 0x3FFFFFFL) << 38) | (((long) z & 0x3FFFFFFL) << 12) | (y & 0xFFFL);
    }
}
