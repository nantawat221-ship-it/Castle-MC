package com.customore.world;

import com.customore.CustomOrePlugin;
import com.customore.ore.OreDefinition;
import com.customore.ore.OreTracker;
import org.bukkit.Chunk;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

public final class OreGenerator implements Listener {

    private final CustomOrePlugin plugin;
    private List<OreDefinition> oreListCache = List.of();

    public OreGenerator(CustomOrePlugin plugin) {
        this.plugin = plugin;
        refreshOreList();
    }

    public void refreshOreList() {
        oreListCache = plugin.getOreManager().getOres().values().stream()
                .filter(ore -> ore.getKind() == OreDefinition.Kind.ORE)
                .sorted(Comparator.comparing(OreDefinition::getId))
                .toList();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChunkLoad(ChunkLoadEvent event) {
        if (!event.isNewChunk()) {
            return;
        }
        generateInChunk(event.getChunk(), false, null);
    }

    public int generateInChunk(Chunk chunk, boolean force, OreDefinition onlyOre) {
        World world = chunk.getWorld();
        String worldName = world.getName();
        int placed = 0;
        boolean anyDeferred = false;

        for (OreDefinition ore : oreListCache) {
            if (onlyOre != null && !ore.getId().equals(onlyOre.getId())) {
                continue;
            }
            if (!ore.isGenerationEnabled()) {
                continue;
            }
            if (!force && !ore.matchesWorld(worldName)) {
                continue;
            }

            long seedBase = force
                    ? ThreadLocalRandom.current().nextLong()
                    : chunkSeed(world.getSeed(), chunk.getX(), chunk.getZ())
                    ^ ((long) ore.getId().hashCode() * 31L);
            Random oreRandom = new Random(seedBase);

            int veins = ore.getVeinsPerChunk();
            if (force && veins > 0) {
                veins = Math.max(veins, 4);
            }
            for (int vein = 0; vein < veins; vein++) {
                if (!force && oreRandom.nextDouble() > ore.getChance()) {
                    continue;
                }

                int minY = Math.max(ore.getMinY(), world.getMinHeight());
                int maxY = Math.min(ore.getMaxY(), world.getMaxHeight() - 1);
                if (minY > maxY) {
                    continue;
                }

                int startX = (chunk.getX() << 4) + oreRandom.nextInt(16);
                int startY = minY + oreRandom.nextInt(maxY - minY + 1);
                int startZ = (chunk.getZ() << 4) + oreRandom.nextInt(16);

                int x = startX;
                int y = startY;
                int z = startZ;

                for (int i = 0; i < ore.getVeinSize(); i++) {
                    if ((x >> 4) == chunk.getX() && (z >> 4) == chunk.getZ()
                            && y >= world.getMinHeight() && y < world.getMaxHeight()) {
                        Block block = world.getBlockAt(x, y, z);
                        boolean biomeOk = force || ore.matchesBiome(block.getBiome());
                        if (biomeOk && ore.canReplace(block.getType())) {
                            placed += placeOre(plugin, ore, block, true);
                            anyDeferred = true;
                        }
                    }
                    x += oreRandom.nextInt(3) - 1;
                    y += oreRandom.nextInt(3) - 1;
                    z += oreRandom.nextInt(3) - 1;
                }
            }

            int scatter = generateCaveFloorScatter(plugin, world, chunk, ore, oreRandom, force);
            if (scatter > 0) {
                placed += scatter;
                anyDeferred = true;
            }
            int surface = generateSurfaceBoulder(plugin, world, chunk, ore, oreRandom, force);
            if (surface > 0) {
                placed += surface;
                anyDeferred = true;
            }
        }

        if (anyDeferred) {
            OreTracker.flushChunk(chunk);
        }
        return placed;
    }

    /**
     * Place boulders in air sitting on cave floors (solid below, open space above).
     * Scatters clusters when {@code cluster-extra} &gt; 0.
     */
    private static int generateCaveFloorScatter(
            CustomOrePlugin plugin,
            World world,
            Chunk chunk,
            OreDefinition ore,
            Random random,
            boolean force
    ) {
        if (!ore.isCaveFloorEnabled() || ore.getCaveFloorAttempts() <= 0) {
            return 0;
        }

        int minY = Math.max(ore.getMinY(), world.getMinHeight() + 1);
        int maxY = Math.min(ore.getMaxY(), world.getMaxHeight() - 2);
        if (minY > maxY) {
            return 0;
        }

        int attempts = force
                ? Math.max(ore.getCaveFloorAttempts(), 20)
                : ore.getCaveFloorAttempts();
        int placed = 0;
        int baseX = chunk.getX() << 4;
        int baseZ = chunk.getZ() << 4;

        for (int attempt = 0; attempt < attempts; attempt++) {
            if (!force && random.nextDouble() > ore.getCaveFloorChance()) {
                continue;
            }

            int x = baseX + random.nextInt(16);
            int z = baseZ + random.nextInt(16);
            int startY = minY + random.nextInt(maxY - minY + 1);

            Block floorAir = findCaveFloorSpot(world, x, startY, z, minY, maxY);
            if (floorAir == null) {
                continue;
            }
            if (!force && !ore.matchesBiome(floorAir.getBiome())) {
                continue;
            }

            if (tryPlaceOnFloor(plugin, ore, floorAir)) {
                placed++;
            }

            int extras = force
                    ? Math.max(ore.getCaveFloorClusterExtra(), 2)
                    : ore.getCaveFloorClusterExtra();
            for (int e = 0; e < extras; e++) {
                if (!force && random.nextDouble() > 0.55) {
                    continue;
                }
                int nx = floorAir.getX() + random.nextInt(5) - 2;
                int nz = floorAir.getZ() + random.nextInt(5) - 2;
                if ((nx >> 4) != chunk.getX() || (nz >> 4) != chunk.getZ()) {
                    continue;
                }
                Block near = findCaveFloorSpot(world, nx, floorAir.getY(), nz, minY, maxY);
                if (near != null && tryPlaceOnFloor(plugin, ore, near)) {
                    placed++;
                }
            }
        }
        return placed;
    }

    /** One lonely surface boulder — super rare by {@code surface.chance}. */
    private static int generateSurfaceBoulder(
            CustomOrePlugin plugin,
            World world,
            Chunk chunk,
            OreDefinition ore,
            Random random,
            boolean force
    ) {
        if (!ore.isSurfaceEnabled()) {
            return 0;
        }
        if (world.getEnvironment() != World.Environment.NORMAL) {
            return 0;
        }
        if (!force && random.nextDouble() > ore.getSurfaceChance()) {
            return 0;
        }

        int x = (chunk.getX() << 4) + random.nextInt(16);
        int z = (chunk.getZ() << 4) + random.nextInt(16);
        int surfaceY = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        if (surfaceY <= world.getMinHeight()) {
            return 0;
        }

        Block ground = world.getBlockAt(x, surfaceY, z);
        Block air = ground.getRelative(0, 1, 0);
        if (!isReplaceableAir(air.getType())) {
            return 0;
        }
        if (!isSurfaceSupport(ground.getType())) {
            return 0;
        }
        if (!force && !ore.matchesBiome(air.getBiome())) {
            return 0;
        }
        // Keep clear of trees / roofs — need sky exposure
        if (air.getLightFromSky() < 8 && !force) {
            return 0;
        }

        return tryPlaceOnFloor(plugin, ore, air) ? 1 : 0;
    }

    private static Block findCaveFloorSpot(World world, int x, int startY, int z, int minY, int maxY) {
        // Scan downward then upward for solid floor with air above, buried under stone ceiling.
        for (int y = startY; y >= minY; y--) {
            Block candidate = world.getBlockAt(x, y, z);
            if (isCaveFloorAir(candidate)) {
                return candidate;
            }
        }
        for (int y = startY + 1; y <= maxY; y++) {
            Block candidate = world.getBlockAt(x, y, z);
            if (isCaveFloorAir(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private static boolean isCaveFloorAir(Block air) {
        if (!isReplaceableAir(air.getType())) {
            return false;
        }
        Block below = air.getRelative(0, -1, 0);
        if (!below.getType().isSolid() || below.isLiquid()) {
            return false;
        }
        // Prefer true caves: some headroom
        Block above = air.getRelative(0, 1, 0);
        if (!isReplaceableAir(above.getType()) && above.getType() != Material.WATER) {
            return false;
        }
        // Avoid open surface sky pockets (surface gen handles those)
        return air.getLightFromSky() < 10;
    }

    private static boolean isSurfaceSupport(Material type) {
        if (type == null || !type.isSolid() || type.isAir()) {
            return false;
        }
        if (Tag.LEAVES.isTagged(type) || Tag.LOGS.isTagged(type) || Tag.FENCES.isTagged(type)) {
            return false;
        }
        String name = type.name();
        if (name.contains("LEAVES") || name.contains("LOG") || name.contains("FENCE")
                || name.contains("WALL") || name.contains("DOOR") || name.contains("SLAB")
                || name.contains("STAIR") || name.contains("GLASS") || name.contains("ICE")) {
            return false;
        }
        return true;
    }

    private static boolean tryPlaceOnFloor(CustomOrePlugin plugin, OreDefinition ore, Block air) {
        if (!isReplaceableAir(air.getType())) {
            return false;
        }
        if (air.getType() == OreDefinition.HOST_BLOCK
                || air.getType() == OreDefinition.DISPLAY_HOST_BLOCK) {
            return false;
        }
        placeOre(plugin, ore, air, true);
        return true;
    }

    private static int placeOre(CustomOrePlugin plugin, OreDefinition ore, Block block, boolean deferred) {
        if (deferred) {
            ore.placeDeferred(block);
        } else {
            ore.place(block);
        }
        if (ore.getLightLevel() > 0 && hasOpenFace(block)) {
            plugin.getLightService().updateForOre(block);
        }
        return 1;
    }

    public GenerateResult forceGenerateAround(Location center, int chunkRadius, OreDefinition onlyOre) {
        World world = center.getWorld();
        if (world == null) {
            return new GenerateResult(0, 0, Map.of());
        }

        refreshOreList();
        int cx = center.getBlockX() >> 4;
        int cz = center.getBlockZ() >> 4;
        int chunks = 0;
        int placed = 0;

        for (int dx = -chunkRadius; dx <= chunkRadius; dx++) {
            for (int dz = -chunkRadius; dz <= chunkRadius; dz++) {
                Chunk chunk = world.getChunkAt(cx + dx, cz + dz);
                placed += generateInChunk(chunk, true, onlyOre);
                chunks++;
            }
        }

        int blockRadius = (chunkRadius + 1) * 16;
        int fixed = refreshTrackedAround(center, blockRadius, onlyOre);
        Map<String, Integer> totals = scanAround(center, blockRadius);
        if (onlyOre != null) {
            totals = Map.of(onlyOre.getId(), totals.getOrDefault(onlyOre.getId(), 0));
        }
        return new GenerateResult(chunks, placed + fixed, totals);
    }

    /** Re-apply host state for cached ores in radius (no voxel scan). */
    public int refreshTrackedAround(Location center, int blockRadius, OreDefinition onlyOre) {
        World world = center.getWorld();
        if (world == null) {
            return 0;
        }

        int[] fixed = {0};
        OreTracker.forEachCachedInRadius(center, blockRadius, (xyz, id) -> {
            if (onlyOre != null && !onlyOre.getId().equals(id)) {
                return;
            }
            Optional<OreDefinition> ore = plugin.getOreManager().getOre(id);
            if (ore.isEmpty()) {
                return;
            }
            Block block = world.getBlockAt(xyz[0], xyz[1], xyz[2]);
            if (block.getType() != ore.get().getBlock() || !ore.get().matches(block)) {
                ore.get().ensureHost(block);
                fixed[0]++;
            } else if (ore.get().usesDisplayHost()) {
                ore.get().ensureHost(block);
            }
            if (ore.get().getLightLevel() > 0) {
                plugin.getLightService().updateForOre(block);
            }
        });
        return fixed[0];
    }

    public Map<String, Integer> scanAround(Location center, int blockRadius) {
        return new LinkedHashMap<>(OreTracker.countCachedInRadius(center, blockRadius));
    }

    public List<Location> findNearest(Location center, String oreId, int blockRadius, int limit) {
        World world = center.getWorld();
        List<Location> found = new ArrayList<>();
        if (world == null) {
            return found;
        }

        String want = oreId == null ? null : oreId.toLowerCase(Locale.ROOT);
        List<int[]> candidates = new ArrayList<>();
        OreTracker.forEachCachedInRadius(center, blockRadius, (xyz, id) -> {
            if (want != null && !want.equals(id)) {
                return;
            }
            candidates.add(xyz);
        });

        int cx = center.getBlockX();
        int cy = center.getBlockY();
        int cz = center.getBlockZ();
        candidates.sort(Comparator.comparingInt(a -> {
            int dx = a[0] - cx;
            int dy = a[1] - cy;
            int dz = a[2] - cz;
            return dx * dx + dy * dy + dz * dz;
        }));

        for (int[] xyz : candidates) {
            if (found.size() >= limit) {
                break;
            }
            found.add(world.getBlockAt(xyz[0], xyz[1], xyz[2]).getLocation());
        }
        return found;
    }

    private static boolean hasOpenFace(Block block) {
        return isReplaceableAir(block.getRelative(1, 0, 0).getType())
                || isReplaceableAir(block.getRelative(-1, 0, 0).getType())
                || isReplaceableAir(block.getRelative(0, 1, 0).getType())
                || isReplaceableAir(block.getRelative(0, -1, 0).getType())
                || isReplaceableAir(block.getRelative(0, 0, 1).getType())
                || isReplaceableAir(block.getRelative(0, 0, -1).getType());
    }

    private static boolean isReplaceableAir(Material type) {
        return type == Material.AIR || type == Material.CAVE_AIR || type == Material.LIGHT;
    }

    private static long chunkSeed(long worldSeed, int chunkX, int chunkZ) {
        long seed = worldSeed;
        seed ^= (long) chunkX * 341873128712L;
        seed ^= (long) chunkZ * 132897987541L;
        seed ^= 0xC05E07EL;
        return seed;
    }

    public record GenerateResult(int chunks, int placedAttempts, Map<String, Integer> totalsByOre) {
    }
}
