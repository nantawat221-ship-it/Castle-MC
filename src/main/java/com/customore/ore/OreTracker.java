package com.customore.ore;

import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/**
 * Persists custom-ore positions in chunk PDC and keeps a memory cache for hot paths.
 * Generation can {@link #markDeferred} then {@link #flushChunk} once per chunk.
 */
public final class OreTracker {

    private static org.bukkit.NamespacedKey POSITIONS_KEY;

    /** worldId -> (blockKey -> oreId) */
    private static final ConcurrentHashMap<UUID, ConcurrentHashMap<Long, String>> CACHE = new ConcurrentHashMap<>();

    /** chunkKey (worldMSB^LSB + chunkXZ) -> pending marks for deferred flush */
    private static final ConcurrentHashMap<Long, Map<Long, String>> DEFERRED = new ConcurrentHashMap<>();

    private OreTracker() {
    }

    public static void init(JavaPlugin plugin) {
        POSITIONS_KEY = new org.bukkit.NamespacedKey(plugin, "positions");
        DEFERRED.clear();
    }

    /** Immediate mark (player place / single updates). */
    public static void mark(Block block, String oreId) {
        String id = oreId.toLowerCase(Locale.ROOT);
        cachePut(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ(), id);
        writeChunkEntry(block.getChunk(), localCoordKey(block), id);
    }

    /**
     * Cache-only mark for bulk generation. Call {@link #flushChunk(Chunk)} after the chunk is done.
     */
    public static void markDeferred(Block block, String oreId) {
        String id = oreId.toLowerCase(Locale.ROOT);
        UUID worldId = block.getWorld().getUID();
        int x = block.getX();
        int y = block.getY();
        int z = block.getZ();
        cachePut(worldId, x, y, z, id);
        long ck = chunkKey(worldId, x >> 4, z >> 4);
        DEFERRED.computeIfAbsent(ck, k -> new ConcurrentHashMap<>())
                .put(blockKey(x, y, z), id);
    }

    /** Flush all deferred marks for a chunk into PDC (one write). */
    public static void flushChunk(Chunk chunk) {
        UUID worldId = chunk.getWorld().getUID();
        long ck = chunkKey(worldId, chunk.getX(), chunk.getZ());
        Map<Long, String> pending = DEFERRED.remove(ck);
        if (pending == null || pending.isEmpty()) {
            return;
        }

        PersistentDataContainer container = chunk.getPersistentDataContainer();
        Map<String, String> entries = readEntryMap(container);
        int baseX = chunk.getX() << 4;
        int baseZ = chunk.getZ() << 4;

        for (Map.Entry<Long, String> e : pending.entrySet()) {
            int[] xyz = unpackBlockKey(e.getKey());
            int lx = xyz[0] - baseX;
            int y = xyz[1];
            int lz = xyz[2] - baseZ;
            if (lx < 0 || lx > 15 || lz < 0 || lz > 15) {
                continue;
            }
            entries.put(lx + "," + y + "," + lz, e.getValue());
        }
        writeEntryMap(container, entries);
    }

    public static void unmark(Block block) {
        cacheRemove(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        Chunk chunk = block.getChunk();
        PersistentDataContainer container = chunk.getPersistentDataContainer();
        Map<String, String> entries = readEntryMap(container);
        if (entries.remove(localCoordKey(block)) != null) {
            writeEntryMap(container, entries);
        }
        long ck = chunkKey(block.getWorld().getUID(), chunk.getX(), chunk.getZ());
        Map<Long, String> pending = DEFERRED.get(ck);
        if (pending != null) {
            pending.remove(blockKey(block.getX(), block.getY(), block.getZ()));
        }
    }

    /** Cache-first; loads from PDC only on miss (and fills cache). */
    public static Optional<String> getOreId(Block block) {
        Optional<String> cached = getCachedOreId(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        if (cached.isPresent()) {
            return cached;
        }
        // Chunk not loaded into cache yet — load whole chunk once
        Chunk chunk = block.getChunk();
        loadChunk(chunk);
        return getCachedOreId(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
    }

    /** Thread-safe lookup for packet listeners / hot paths (no PDC). */
    public static Optional<String> getCachedOreId(UUID worldId, int x, int y, int z) {
        ConcurrentHashMap<Long, String> world = CACHE.get(worldId);
        if (world == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(world.get(blockKey(x, y, z)));
    }

    public static boolean isTrackedCached(UUID worldId, int x, int y, int z) {
        ConcurrentHashMap<Long, String> world = CACHE.get(worldId);
        return world != null && world.containsKey(blockKey(x, y, z));
    }

    public static void loadChunk(Chunk chunk) {
        UUID worldId = chunk.getWorld().getUID();
        int baseX = chunk.getX() << 4;
        int baseZ = chunk.getZ() << 4;
        ConcurrentHashMap<Long, String> world = CACHE.computeIfAbsent(worldId, id -> new ConcurrentHashMap<>());
        for (Map.Entry<String, String> e : readEntryMap(chunk.getPersistentDataContainer()).entrySet()) {
            String[] xyz = e.getKey().split(",");
            if (xyz.length != 3) {
                continue;
            }
            try {
                int lx = Integer.parseInt(xyz[0]);
                int y = Integer.parseInt(xyz[1]);
                int lz = Integer.parseInt(xyz[2]);
                world.put(blockKey(baseX + lx, y, baseZ + lz), e.getValue());
            } catch (NumberFormatException ignored) {
                // skip
            }
        }
    }

    public static void unloadChunk(Chunk chunk) {
        UUID worldId = chunk.getWorld().getUID();
        ConcurrentHashMap<Long, String> world = CACHE.get(worldId);
        long ck = chunkKey(worldId, chunk.getX(), chunk.getZ());
        DEFERRED.remove(ck);
        if (world == null) {
            return;
        }
        int baseX = chunk.getX() << 4;
        int baseZ = chunk.getZ() << 4;
        // Prefer PDC keys (small) over scanning the whole world cache
        Map<String, String> entries = readEntryMap(chunk.getPersistentDataContainer());
        if (!entries.isEmpty()) {
            for (String local : entries.keySet()) {
                String[] xyz = local.split(",");
                if (xyz.length != 3) {
                    continue;
                }
                try {
                    int lx = Integer.parseInt(xyz[0]);
                    int y = Integer.parseInt(xyz[1]);
                    int lz = Integer.parseInt(xyz[2]);
                    world.remove(blockKey(baseX + lx, y, baseZ + lz));
                } catch (NumberFormatException ignored) {
                    // skip
                }
            }
        } else {
            List<Long> remove = new ArrayList<>();
            for (Long key : world.keySet()) {
                int[] xyz = unpackBlockKey(key);
                if ((xyz[0] >> 4) == chunk.getX() && (xyz[2] >> 4) == chunk.getZ()) {
                    remove.add(key);
                }
            }
            for (Long key : remove) {
                world.remove(key);
            }
        }
        if (world.isEmpty()) {
            CACHE.remove(worldId, world);
        }
    }

    public static void clearWorld(World world) {
        UUID worldId = world.getUID();
        CACHE.remove(worldId);
        long mix = worldMix(worldId) & 0xFFFFFFFFL;
        DEFERRED.keySet().removeIf(ck -> ((ck >>> 32) & 0xFFFFFFFFL) == mix);
    }

    /** Iterate cached ores whose XZ fall inside the given chunk. */
    public static void forEachCachedInChunk(Chunk chunk, BiConsumer<int[], String> consumer) {
        if (chunk == null) {
            return;
        }
        ConcurrentHashMap<Long, String> map = CACHE.get(chunk.getWorld().getUID());
        if (map == null || map.isEmpty()) {
            return;
        }
        int cx = chunk.getX();
        int cz = chunk.getZ();
        for (Map.Entry<Long, String> e : map.entrySet()) {
            int[] xyz = unpackBlockKey(e.getKey());
            if ((xyz[0] >> 4) == cx && (xyz[2] >> 4) == cz) {
                consumer.accept(xyz, e.getValue());
            }
        }
    }

    /**
     * Iterate cached ores near a location (no voxel scan).
     * Consumer receives (absolute Location coords as Block-like x,y,z via int[3], oreId).
     */
    public static void forEachCachedInRadius(Location center, int blockRadius, BiConsumer<int[], String> consumer) {
        World world = center.getWorld();
        if (world == null) {
            return;
        }
        ConcurrentHashMap<Long, String> map = CACHE.get(world.getUID());
        if (map == null || map.isEmpty()) {
            return;
        }
        int cx = center.getBlockX();
        int cy = center.getBlockY();
        int cz = center.getBlockZ();
        int r2 = blockRadius * blockRadius;
        for (Map.Entry<Long, String> e : map.entrySet()) {
            int[] xyz = unpackBlockKey(e.getKey());
            int dx = xyz[0] - cx;
            int dy = xyz[1] - cy;
            int dz = xyz[2] - cz;
            if (dx * dx + dy * dy + dz * dz <= r2) {
                consumer.accept(xyz, e.getValue());
            }
        }
    }

    public static Map<String, Integer> countCachedInRadius(Location center, int blockRadius) {
        Map<String, Integer> counts = new HashMap<>();
        forEachCachedInRadius(center, blockRadius, (xyz, id) -> counts.merge(id, 1, Integer::sum));
        return counts;
    }

    private static void writeChunkEntry(Chunk chunk, String localKey, String oreId) {
        PersistentDataContainer container = chunk.getPersistentDataContainer();
        Map<String, String> entries = readEntryMap(container);
        entries.put(localKey, oreId);
        writeEntryMap(container, entries);
    }

    private static Map<String, String> readEntryMap(PersistentDataContainer container) {
        Map<String, String> entries = new HashMap<>();
        String raw = container.get(POSITIONS_KEY, PersistentDataType.STRING);
        if (raw == null || raw.isBlank()) {
            return entries;
        }
        for (String part : raw.split(";")) {
            if (part.isBlank()) {
                continue;
            }
            int sep = part.indexOf('|');
            if (sep <= 0) {
                continue;
            }
            entries.put(part.substring(0, sep), part.substring(sep + 1));
        }
        return entries;
    }

    private static void writeEntryMap(PersistentDataContainer container, Map<String, String> entries) {
        if (entries.isEmpty()) {
            container.remove(POSITIONS_KEY);
            return;
        }
        StringBuilder sb = new StringBuilder(entries.size() * 16);
        boolean first = true;
        for (Map.Entry<String, String> e : entries.entrySet()) {
            if (!first) {
                sb.append(';');
            }
            first = false;
            sb.append(e.getKey()).append('|').append(e.getValue());
        }
        container.set(POSITIONS_KEY, PersistentDataType.STRING, sb.toString());
    }

    private static void cachePut(UUID worldId, int x, int y, int z, String oreId) {
        CACHE.computeIfAbsent(worldId, id -> new ConcurrentHashMap<>())
                .put(blockKey(x, y, z), oreId);
    }

    private static void cacheRemove(UUID worldId, int x, int y, int z) {
        ConcurrentHashMap<Long, String> world = CACHE.get(worldId);
        if (world != null) {
            world.remove(blockKey(x, y, z));
        }
    }

    /** Packs x/z 26-bit, y as unsigned offset covering -2048..2047. */
    static long blockKey(int x, int y, int z) {
        return (((long) x & 0x3FFFFFFL) << 38)
                | (((long) z & 0x3FFFFFFL) << 12)
                | ((long) (y + 2048) & 0xFFFL);
    }

    static int[] unpackBlockKey(long key) {
        int x = (int) (key >> 38);
        // sign-extend 26-bit
        if ((x & 0x2000000) != 0) {
            x |= ~0x3FFFFFF;
        }
        int z = (int) ((key >> 12) & 0x3FFFFFF);
        if ((z & 0x2000000) != 0) {
            z |= ~0x3FFFFFF;
        }
        int y = (int) (key & 0xFFFL) - 2048;
        return new int[]{x, y, z};
    }

    private static String localCoordKey(Block block) {
        return (block.getX() & 15) + "," + block.getY() + "," + (block.getZ() & 15);
    }

    private static long worldMix(UUID worldId) {
        return worldId.getMostSignificantBits() ^ worldId.getLeastSignificantBits();
    }

    private static long chunkKey(UUID worldId, int chunkX, int chunkZ) {
        long mix = worldMix(worldId);
        return (mix & 0xFFFFFFFFL) << 32
                | (((long) chunkX & 0xFFFFL) << 16)
                | ((long) chunkZ & 0xFFFFL);
    }
}
