package com.customore.ore;

import com.customore.CustomOrePlugin;
import com.customore.siege.CoreState;
import com.customore.siege.SiegeCore;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Light;

import java.util.Optional;
import java.util.UUID;

/**
 * Places invisible {@link Material#LIGHT} blocks in air next to glowing custom ores and castle cores.
 */
public final class OreLightService {

    private static final BlockFace[] FACES = {
            BlockFace.UP, BlockFace.DOWN,
            BlockFace.NORTH, BlockFace.SOUTH,
            BlockFace.EAST, BlockFace.WEST
    };

    private final CustomOrePlugin plugin;
    private volatile boolean anyOreGlow;
    private volatile boolean anyCoreGlow;

    public OreLightService(CustomOrePlugin plugin) {
        this.plugin = plugin;
        refreshGlowFlag();
    }

    public void refreshGlowFlag() {
        anyOreGlow = plugin.getOreManager().getAll().values().stream()
                .anyMatch(d -> d.getLightLevel() > 0);
        anyCoreGlow = plugin.getSiegeConfig() != null && plugin.getSiegeConfig().getCoreLightLevel() > 0;
    }

    public void updateForOre(Block oreBlock) {
        updateEmissiveNeighbors(oreBlock);
    }

    public void updateForCore(Block coreBlock) {
        updateEmissiveNeighbors(coreBlock);
    }

    private void updateEmissiveNeighbors(Block source) {
        if (!anyOreGlow && !anyCoreGlow) {
            return;
        }
        for (BlockFace face : FACES) {
            refreshLightAt(source.getRelative(face));
        }
    }

    public void updateAround(Block center) {
        if (!anyOreGlow && !anyCoreGlow) {
            return;
        }
        UUID worldId = center.getWorld().getUID();
        boolean near = OreTracker.isTrackedCached(worldId, center.getX(), center.getY(), center.getZ());
        if (!near) {
            for (BlockFace face : FACES) {
                Block neighbor = center.getRelative(face);
                if (OreTracker.isTrackedCached(worldId, neighbor.getX(), neighbor.getY(), neighbor.getZ())) {
                    near = true;
                    break;
                }
                if (isActiveCoreBlock(neighbor)) {
                    near = true;
                    break;
                }
            }
        }
        if (!near && center.getType() != Material.LIGHT) {
            return;
        }

        refreshLightAt(center);
        for (BlockFace face : FACES) {
            Block neighbor = center.getRelative(face);
            refreshLightAt(neighbor);
            if (OreTracker.isTrackedCached(worldId, neighbor.getX(), neighbor.getY(), neighbor.getZ())) {
                updateForOre(neighbor);
            } else if (isActiveCoreBlock(neighbor)) {
                updateForCore(neighbor);
            }
        }
    }

    private void refreshLightAt(Block block) {
        int level = maxLightFromNeighbors(block);
        Material type = block.getType();

        if (level <= 0) {
            if (type == Material.LIGHT) {
                block.setType(Material.AIR, false);
            }
            return;
        }

        if (type != Material.AIR && type != Material.LIGHT && type != Material.CAVE_AIR) {
            return;
        }

        if (type == Material.LIGHT && block.getBlockData() instanceof Light existing
                && existing.getLevel() == level) {
            return;
        }

        Light data = (Light) Material.LIGHT.createBlockData();
        data.setLevel(level);
        block.setBlockData(data, false);
    }

    private int maxLightFromNeighbors(Block airOrLight) {
        int max = 0;
        UUID worldId = airOrLight.getWorld().getUID();
        for (BlockFace face : FACES) {
            Block neighbor = airOrLight.getRelative(face);
            max = Math.max(max, lightFromOreNeighbor(worldId, neighbor));
            max = Math.max(max, lightFromCoreNeighbor(neighbor));
        }
        return max;
    }

    private int lightFromOreNeighbor(UUID worldId, Block neighbor) {
        Optional<String> id = OreTracker.getCachedOreId(
                worldId, neighbor.getX(), neighbor.getY(), neighbor.getZ());
        if (id.isEmpty()) {
            return 0;
        }
        return plugin.getOreManager().getOre(id.get())
                .map(ore -> ore.getLightLevel())
                .orElse(0);
    }

    private int lightFromCoreNeighbor(Block neighbor) {
        if (plugin.getSiegeService() == null || plugin.getSiegeItems() == null) {
            return 0;
        }
        if (!plugin.getSiegeItems().isCoreBlock(neighbor)) {
            return 0;
        }
        return plugin.getSiegeService().findCoreBlock(neighbor)
                .filter(core -> core.getState() != CoreState.DECAYED)
                .map(core -> plugin.getSiegeConfig().getCoreLightLevel())
                .orElse(0);
    }

    private boolean isActiveCoreBlock(Block block) {
        if (plugin.getSiegeService() == null || plugin.getSiegeItems() == null) {
            return false;
        }
        if (!plugin.getSiegeItems().isCoreBlock(block)) {
            return false;
        }
        Optional<SiegeCore> core = plugin.getSiegeService().findCoreBlock(block);
        return core.isPresent() && core.get().getState() != CoreState.DECAYED;
    }
}
