package com.customore.siege;

import com.customore.CustomOrePlugin;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Castle Core sky marker.
 * <p>Host is the custom note-block. Default beam is a thin full-height
 * {@link BlockDisplay} laser column. Optional particle fallback.
 */
public final class SiegeCoreBeaconService {

    private static final double VIEW_RANGE_SQ = 96.0 * 96.0;

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final Map<UUID, GlowColumn> columns = new ConcurrentHashMap<>();
    private BukkitTask task;

    public SiegeCoreBeaconService(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
    }

    public void start() {
        stop();
        for (SiegeCore core : siegeService.getCores().values()) {
            refresh(core);
        }
        if (!siegeService.getConfig().isCoreBeaconEnabled()) {
            return;
        }
        long period = Math.max(1L, siegeService.getConfig().getCoreBeamPeriodTicks());
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, period, period);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (GlowColumn col : columns.values()) {
            if (col.sheath != null && col.sheath.isValid()) {
                col.sheath.remove();
            }
            if (col.core != null && col.core.isValid()) {
                col.core.remove();
            }
            if (col.needle != null && col.needle.isValid()) {
                col.needle.remove();
            }
        }
        columns.clear();
    }

    public void refresh(SiegeCore core) {
        if (core == null) {
            return;
        }
        clearLegacyBeaconStack(core);
        if (!siegeService.getConfig().isCoreBeaconEnabled()) {
            removeColumn(core);
            return;
        }
        ensureNoteHost(core);
        if (siegeService.getConfig().isCoreDisplayBeam()) {
            ensureColumn(core);
        } else {
            removeColumn(core);
        }
    }

    public void clear(SiegeCore core) {
        if (core == null) {
            return;
        }
        removeColumn(core);
        columns.remove(core.getId());
        clearLegacyBeaconStack(core);
    }

    public void refreshAll() {
        for (SiegeCore core : siegeService.getCores().values()) {
            refresh(core);
        }
        if (task == null && siegeService.getConfig().isCoreBeaconEnabled()) {
            start();
        }
    }

    public boolean isStructureBlock(Block block) {
        return false;
    }

    public boolean isProtectedCoreHardware(Block block) {
        return false;
    }

    public SiegeCore findOwningCore(Block block) {
        return null;
    }

    public SiegeCore findCoreByHitbox(Entity entity) {
        return null;
    }

    /** @deprecated */
    public boolean isBeaconStackBlock(Block block) {
        return false;
    }

    public static boolean isStainedGlass(Material type) {
        if (type == null) {
            return false;
        }
        String name = type.name();
        return name.endsWith("_STAINED_GLASS") && !name.endsWith("_STAINED_GLASS_PANE");
    }

    private void tick() {
        if (!siegeService.getConfig().isCoreBeaconEnabled()) {
            return;
        }
        if (siegeService.getConfig().isCoreDisplayBeam()) {
            float spin = siegeService.getConfig().getCoreDisplaySpinDegrees();
            for (SiegeCore core : siegeService.getCores().values()) {
                GlowColumn col = columns.get(core.getId());
                if (col == null || !col.isValid()) {
                    ensureColumn(core);
                    col = columns.get(core.getId());
                }
                if (col == null) {
                    continue;
                }
                // Keep block data in sync with tier / state.
                applyColumnMaterials(col, core);
                if (core.getState() != CoreState.DECAYED && spin > 0f) {
                    col.yaw = (col.yaw + spin) % 360f;
                }
                applyColumnPose(col, core);
            }
            return;
        }
        for (SiegeCore core : siegeService.getCores().values()) {
            if (core.getState() != CoreState.DECAYED) {
                drawParticleBeam(core);
            }
        }
    }

    private void ensureNoteHost(SiegeCore core) {
        World world = Bukkit.getWorld(core.getWorldName());
        if (world == null) {
            return;
        }
        Block host = world.getBlockAt(core.getX(), core.getY(), core.getZ());
        host.setBlockData(
                siegeService.getItems().createCoreBlockData(core.getState(), core.getTier()),
                false);
    }

    private void ensureColumn(SiegeCore core) {
        World world = Bukkit.getWorld(core.getWorldName());
        if (world == null || !world.isChunkLoaded(core.getX() >> 4, core.getZ() >> 4)) {
            return;
        }
        GlowColumn col = columns.computeIfAbsent(core.getId(), id -> new GlowColumn());
        Location base = columnBase(core, world);
        if (col.sheath != null && col.sheath.isValid()) {
            col.sheath.teleport(base);
        } else {
            col.sheath = spawnDisplay(world, base);
        }
        if (col.core != null && col.core.isValid()) {
            col.core.teleport(base);
        } else {
            col.core = spawnDisplay(world, base);
        }
        if (col.needle != null && col.needle.isValid()) {
            col.needle.teleport(base);
        } else {
            col.needle = spawnDisplay(world, base);
        }
        applyColumnMaterials(col, core);
        applyColumnPose(col, core);
    }

    private static Location columnBase(SiegeCore core, World world) {
        // Exact center of the core block footprint; column grows +Y from the top face.
        return new Location(world, core.getX() + 0.5, core.getY() + 1.0, core.getZ() + 0.5, 0f, 0f);
    }

    private static final Display.Brightness FULL_BRIGHT = new Display.Brightness(15, 15);

    private static BlockDisplay spawnDisplay(World world, Location loc) {
        return world.spawn(loc, BlockDisplay.class, d -> {
            d.setPersistent(false);
            d.setBillboard(Display.Billboard.FIXED);
            forceFullBright(d);
            d.setShadowRadius(0f);
            d.setShadowStrength(0f);
            // Tall lasers need a long view distance so they don't pop out mid-sky.
            d.setViewRange(160f);
        });
    }

    /** Override world lighting so the laser never dims at night or in shade. */
    private static void forceFullBright(BlockDisplay display) {
        if (display == null || !display.isValid()) {
            return;
        }
        display.setBrightness(FULL_BRIGHT);
    }

    private void applyColumnMaterials(GlowColumn col, SiegeCore core) {
        BlockData sheath = columnSheath(core).createBlockData();
        BlockData glow = columnCore(core).createBlockData();
        BlockData needle = columnNeedle(core).createBlockData();
        if (col.sheath != null && col.sheath.isValid()) {
            col.sheath.setBlock(sheath);
            forceFullBright(col.sheath);
        }
        if (col.core != null && col.core.isValid()) {
            col.core.setBlock(glow);
            forceFullBright(col.core);
        }
        if (col.needle != null && col.needle.isValid()) {
            col.needle.setBlock(needle);
            forceFullBright(col.needle);
        }
    }

    private void applyColumnPose(GlowColumn col, SiegeCore core) {
        World world = col.sheath != null ? col.sheath.getWorld() : null;
        float xz = siegeService.getConfig().getCoreDisplayScaleXZ();
        float y = resolveColumnHeight(core, world);
        if (core.getState() == CoreState.DECAYED) {
            y *= 0.25f;
            xz *= 0.9f;
        } else if (core.getState() == CoreState.DOWNED) {
            xz *= 1.1f;
        }
        float yawRad = (float) Math.toRadians(col.yaw);
        int interp = Math.max(1, (int) siegeService.getConfig().getCoreBeamPeriodTicks());
        Quaternionf rot = new Quaternionf().rotateY(yawRad);
        Quaternionf identity = new Quaternionf();

        // Outer soft glow sheath
        poseDisplay(col.sheath, xz, y, 0f, rot, identity, interp);
        // Mid bright tube
        poseDisplay(col.core, xz * 0.42f, y, 0.01f, rot, identity, interp);
        // Hot laser needle
        poseDisplay(col.needle, xz * 0.16f, y, 0.02f, rot, identity, interp);
    }

    private float resolveColumnHeight(SiegeCore core, World world) {
        if (siegeService.getConfig().isCoreDisplayToMaxHeight() && world != null) {
            int fromY = core.getY() + 1;
            int maxY = world.getMaxHeight();
            return Math.max(16f, (float) (maxY - fromY));
        }
        return siegeService.getConfig().getCoreDisplayScaleY();
    }

    private static void poseDisplay(
            BlockDisplay display, float xz, float y, float yPad,
            Quaternionf rot, Quaternionf identity, int interp
    ) {
        if (display == null || !display.isValid()) {
            return;
        }
        Vector3f scale = new Vector3f(xz, Math.max(0.5f, y - yPad), xz);
        Vector3f offset = new Vector3f(-0.5f * xz, yPad, -0.5f * xz);
        rot.transform(offset);
        forceFullBright(display);
        display.setInterpolationDelay(0);
        display.setInterpolationDuration(interp);
        display.setTransformation(new Transformation(offset, new Quaternionf(rot), scale, identity));
    }

    private Material columnSheath(SiegeCore core) {
        if (core.getState() == CoreState.DECAYED) {
            return Material.GRAY_STAINED_GLASS;
        }
        if (core.getState() == CoreState.DOWNED) {
            return Material.RED_STAINED_GLASS;
        }
        if (core.getState() == CoreState.OFFLINE) {
            return Material.LIGHT_GRAY_STAINED_GLASS;
        }
        return switch (core.getTier()) {
            case TIER1 -> Material.WHITE_STAINED_GLASS;
            case TIER2 -> Material.YELLOW_STAINED_GLASS;
            case TIER3 -> Material.LIME_STAINED_GLASS;
            case TIER4 -> Material.LIGHT_BLUE_STAINED_GLASS;
            case TIER5 -> Material.MAGENTA_STAINED_GLASS;
        };
    }

    private Material columnCore(SiegeCore core) {
        if (core.getState() == CoreState.DECAYED) {
            return Material.GRAY_STAINED_GLASS;
        }
        if (core.getState() == CoreState.DOWNED) {
            return Material.RED_STAINED_GLASS;
        }
        if (core.getState() == CoreState.OFFLINE) {
            return Material.LIGHT_GRAY_STAINED_GLASS;
        }
        // Emissive mid layer — stays bright even when display lighting glitches.
        return switch (core.getTier()) {
            case TIER1 -> Material.SEA_LANTERN;
            case TIER2 -> Material.GLOWSTONE;
            case TIER3 -> Material.OCHRE_FROGLIGHT;
            case TIER4 -> Material.SEA_LANTERN;
            case TIER5 -> Material.PEARLESCENT_FROGLIGHT;
        };
    }

    private Material columnNeedle(SiegeCore core) {
        if (core.getState() == CoreState.DECAYED) {
            return Material.LIGHT_GRAY_CONCRETE;
        }
        if (core.getState() == CoreState.DOWNED) {
            return Material.REDSTONE_BLOCK;
        }
        if (core.getState() == CoreState.OFFLINE) {
            return Material.WHITE_CONCRETE;
        }
        // Hottest white-hot center needle.
        return Material.SHROOMLIGHT;
    }

    private void removeColumn(SiegeCore core) {
        GlowColumn col = columns.remove(core.getId());
        if (col == null) {
            return;
        }
        if (col.sheath != null && col.sheath.isValid()) {
            col.sheath.remove();
        }
        if (col.core != null && col.core.isValid()) {
            col.core.remove();
        }
        if (col.needle != null && col.needle.isValid()) {
            col.needle.remove();
        }
        col.sheath = null;
        col.core = null;
        col.needle = null;
    }

    private void clearLegacyBeaconStack(SiegeCore core) {
        World world = Bukkit.getWorld(core.getWorldName());
        if (world == null) {
            return;
        }
        int x = core.getX();
        int y = core.getY();
        int z = core.getZ();
        for (int dy = 1; dy <= 3; dy++) {
            Block b = world.getBlockAt(x, y + dy, z);
            if (b.getType() == Material.BEACON
                    || b.getType() == Material.IRON_BLOCK
                    || isStainedGlass(b.getType())
                    || b.getType() == Material.GLASS) {
                b.setType(Material.AIR, false);
            }
        }
        Block host = world.getBlockAt(x, y, z);
        if (host.getType() == Material.BEACON) {
            host.setType(Material.AIR, false);
        }
    }

    private void drawParticleBeam(SiegeCore core) {
        World world = Bukkit.getWorld(core.getWorldName());
        if (world == null || !world.isChunkLoaded(core.getX() >> 4, core.getZ() >> 4)) {
            return;
        }
        if (!hasNearbyViewer(world, core.getX() + 0.5, core.getY() + 0.5, core.getZ() + 0.5)) {
            return;
        }
        Color color = particleColor(core);
        float size = siegeService.getConfig().getCoreBeamParticleSize();
        double step = Math.max(0.25, siegeService.getConfig().getCoreBeamStep());
        int maxHeight = siegeService.getConfig().getCoreBeamHeight();
        double x = core.getX() + 0.5;
        double z = core.getZ() + 0.5;
        double startY = core.getY() + 1.05;
        int worldMax = world.getMaxHeight();
        Particle.DustOptions dust = new Particle.DustOptions(color, size);
        for (double y = startY, traveled = 0; traveled < maxHeight && y < worldMax; y += step, traveled += step) {
            Block at = world.getBlockAt(core.getX(), (int) Math.floor(y), core.getZ());
            if (SiegeService.blocksOpenSky(at.getType())) {
                break;
            }
            world.spawnParticle(Particle.DUST, x, y, z, 1, 0.02, 0.0, 0.02, 0.0, dust);
        }
    }

    private Color particleColor(SiegeCore core) {
        if (core.getState() == CoreState.DOWNED) {
            return siegeService.getConfig().getCoreBeamDownedColor();
        }
        Color base = siegeService.getConfig().getCoreBeamColor(core.getTier());
        if (core.getState() == CoreState.OFFLINE) {
            return Color.fromRGB(
                    Math.max(0, (int) (base.getRed() * 0.55)),
                    Math.max(0, (int) (base.getGreen() * 0.55)),
                    Math.max(0, (int) (base.getBlue() * 0.55)));
        }
        return base;
    }

    private static boolean hasNearbyViewer(World world, double x, double y, double z) {
        for (Player player : world.getPlayers()) {
            Location loc = player.getLocation();
            double dx = loc.getX() - x;
            double dy = loc.getY() - y;
            double dz = loc.getZ() - z;
            if (dx * dx + dy * dy + dz * dz <= VIEW_RANGE_SQ) {
                return true;
            }
        }
        return false;
    }

    private static final class GlowColumn {
        BlockDisplay sheath;
        BlockDisplay core;
        BlockDisplay needle;
        float yaw;

        boolean isValid() {
            return sheath != null && sheath.isValid()
                    && core != null && core.isValid()
                    && needle != null && needle.isValid();
        }
    }
}
