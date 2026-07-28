package com.customore.siege;

import com.customore.CustomOrePlugin;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Display;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.entity.Projectile;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Siege Ladder: stacked 1-block segments leaning against a wall.
 * Lean distance scales with height; climb follows the lean path.
 */
public final class SiegeLadderService implements Listener {

    /**
     * Tip distance from wall block center toward open air.
     * Wall face is at 0.5 — keep tip flush against that face (slight air-side inset).
     */
    private static final double TIP_OUT = 0.48;
    /** Visual tip extends this far past the wall top along the lean (not climbable). */
    private static final double TIP_OVERHANG = 0.5;
    /**
     * Horizontal foot distance per block of wall height (beyond tip inset).
     * Polybius siege rule: base ≈ half ladder length ≈ H/√3 → ~60° from ground / ~30° from vertical.
     */
    private static final double LEAN_PER_HEIGHT = 1.0 / Math.sqrt(3.0);
    /** Minimum lean tip on the wall — a single wall block can be the lean point. */
    private static final int MIN_HEIGHT = 1;
    /** Planted ladder must span at least this many blocks vertically (foot → tip). */
    private static final int MIN_LADDER_SPAN = 3;
    private static final int MAX_HEIGHT = 10;
    private static final float MODEL_BLOCKS = 2f;
    private static final long TICK_PERIOD = 1L;
    /** Vanilla ladder climb ≈ 2.35 blocks/sec → 0.1175 per tick. */
    private static final double CLIMB_STEP = 0.1175;
    /** Sneak slide — 3.5× climb step (2× the previous 1.75×). */
    private static final double DESCEND_STEP = CLIMB_STEP * 3.5;
    private static final double CLIMB_RADIUS = 1.85;
    /** Slightly larger grab bubble so players can jump onto mid-ladder. */
    private static final double CLIMB_MOUNT_RADIUS = 2.2;
    /** Stand this far out from the lean axis so the ladder stays visible in front. */
    private static final double CLIMB_VIEW_OUT = 0.42;
    /** Only the actual tip of the lean path auto-mounts onto the wall. */
    private static final double WALL_MOUNT_ZONE = 0.35;
    /** Phase 1: rise clear of the lip. */
    private static final double WALL_MOUNT_UP = 0.5;
    /** Phase 2: slide onto the wall top. */
    private static final double WALL_MOUNT_FORWARD = 0.1;
    private static final int WALL_MOUNT_FORWARD_DELAY_TICKS = 3;
    private static final long JUMP_OFF_MS = 450L;
    /** After tip mount — no climb re-grab while vaulting onto the wall. */
    private static final long MOUNT_IMMUNITY_MS = 500L;
    /** Must climb at least this far on the ladder before tip-mount can fire. */
    private static final double MIN_CLIMB_BEFORE_MOUNT = 1.5;
    /** Must travel at least this far along the ladder (up or down) before Space can jump off. */
    private static final double MIN_CLIMB_BEFORE_JUMP = 0.5;
    /** Sneak leave: smooth ~1 block away via short velocity bursts. */
    private static final double SNEAK_STEPOFF_SPEED = 0.26;
    private static final int SNEAK_STEPOFF_TICKS = 5;
    /** Place anim: brief upright hold, then lean duration scales with height. */
    private static final int PLANT_UPRIGHT_TICKS = 2;
    /** Lean ticks = base + per block of height (taller = slower tip-in). */
    private static final int PLANT_LEAN_BASE_TICKS = 6;
    private static final int PLANT_LEAN_TICKS_PER_HEIGHT = 2;
    /** Shatter/despawn tween after physics settles (visual only). */
    private static final int COLLAPSE_BREAK_TICKS = 8;
    /** Gravity (m/s²); 1 block ≈ 1 m for tipping physics. */
    private static final double COLLAPSE_G = 9.81;
    /** Playback sample rate — matches Minecraft tick (real physics time). */
    private static final double COLLAPSE_SAMPLE_DT = 0.05;
    /** Coefficient of restitution tip↔floor (wood ladder, fairly inelastic). */
    private static final double COLLAPSE_RESTITUTION = 0.38;
    /** Stop bouncing when tip angular speed is below this (rad/s). */
    private static final double COLLAPSE_BOUNCE_OMEGA_MIN = 0.55;
    /** Safety ceiling only — settle is driven by restitution + damping. */
    private static final double COLLAPSE_SIM_MAX_SECONDS = 45.0;

    private static int plantLeanTicks(int height) {
        int h = Math.max(MIN_HEIGHT, Math.min(MAX_HEIGHT, height));
        return PLANT_LEAN_BASE_TICKS + h * PLANT_LEAN_TICKS_PER_HEIGHT;
    }
    /** Climb step FX throttle (ticks between wood creaks). */
    private static final int CLIMB_FX_EVERY = 8;
    private static final org.bukkit.block.data.BlockData WOOD_FX =
            Material.OAK_PLANKS.createBlockData();

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final Map<UUID, List<DeployedLadder>> byOwner = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> ownerByDisplay = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> ownerByHitbox = new ConcurrentHashMap<>();
    /** Entity UUID (display/hitbox) → ladder instance for multi-ladder retrieve. */
    private final Map<UUID, DeployedLadder> ladderByEntity = new ConcurrentHashMap<>();
    private final Set<UUID> climbingNow = ConcurrentHashMap.newKeySet();
    /** Which ladder a climber is currently on (any player can climb any planted ladder). */
    private final Map<UUID, DeployedLadder> climbingOn = new ConcurrentHashMap<>();
    /** mayfly granted only while climbing / brief hop — never setFlying(true). */
    private final Set<UUID> climbFlightGranted = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> jumpOffUntil = new ConcurrentHashMap<>();
    /** Distance along lean axis from foot while climbing / idle. */
    private final Map<UUID, Double> climbProgress = new ConcurrentHashMap<>();
    /** Progress when the player first grabbed this climb session. */
    private final Map<UUID, Double> climbAttachAt = new ConcurrentHashMap<>();
    /** Highest progress reached during this climb session. */
    private final Map<UUID, Double> climbMaxProgress = new ConcurrentHashMap<>();
    /** Absolute distance traveled along the lean this session (up + down). */
    private final Map<UUID, Double> climbTravel = new ConcurrentHashMap<>();
    private final Map<UUID, KickChannel> kickChannels = new ConcurrentHashMap<>();
    private BukkitTask kickTicker;
    /** Collapse animation tasks — cancelled on clearAll. */
    private final List<BukkitTask> collapseTasks = new CopyOnWriteArrayList<>();

    public SiegeLadderService(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
        this.kickTicker = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tickKickChannels, 1L, 1L);
    }

    public boolean hasActive(UUID ownerId) {
        return activeCount(ownerId) > 0;
    }

    public int activeCount(UUID ownerId) {
        if (ownerId == null) {
            return 0;
        }
        List<DeployedLadder> list = byOwner.get(ownerId);
        return list == null ? 0 : list.size();
    }

    public int maxLaddersPerPlayer() {
        return Math.max(1, siegeService.getConfig().getSiegeLadderMaxPerPlayer());
    }

    private boolean isTracked(DeployedLadder ladder) {
        if (ladder == null || ladder.ownerId == null) {
            return false;
        }
        List<DeployedLadder> list = byOwner.get(ladder.ownerId);
        return list != null && list.contains(ladder);
    }

    /**
     * Resolve plant target from a wall face, or from footing / floor in front of a wall.
     * Solid floor is required only at the lean-line footing (ladder bottom), not under the wall.
     */
    public Optional<PlantSite> resolvePlantSite(Player player, Block clicked, BlockFace hitFace) {
        if (clicked == null || clicked.getType().isAir()) {
            return Optional.empty();
        }
        BlockFace side = normalizeVerticalFace(hitFace);
        if (side != null && clicked.getType().isSolid()) {
            Block base = findWallColumnBase(clicked, side);
            if (isPlantableWallColumn(base, side)) {
                return Optional.of(new PlantSite(base, side, null));
            }
            // Side-click on footing / short block — find the real wall from this floor
            PlantSite fromFooting = siteFromFootingFloor(clicked, player, side.getOppositeFace());
            if (fromFooting != null) {
                return Optional.of(fromFooting);
            }
        }
        // Top of footing / floor in front of wall
        if (hitFace == BlockFace.UP && clicked.getType().isSolid()) {
            PlantSite fromFooting = siteFromFootingFloor(clicked, player, horizontalFacing(player));
            if (fromFooting != null) {
                return Optional.of(fromFooting);
            }
        }
        return Optional.empty();
    }

    /** Wall column tall enough to plant a ladder against. */
    private boolean isPlantableWallColumn(Block base, BlockFace outward) {
        return base != null && isValidSupport(base) && resolveHeight(base, outward) >= MIN_HEIGHT;
    }

    /**
     * From a footing/floor block, find a plantable wall whose foot lands such that
     * this floor sits horizontally between the wall and that footing.
     */
    private PlantSite siteFromFootingFloor(Block floor, Player player, BlockFace preferTowardWall) {
        if (floor == null || !floor.getType().isSolid()) {
            return null;
        }
        BlockFace[] order = orderedHorizontalFaces(preferTowardWall);
        for (BlockFace toward : order) {
            PlantSite site = findWallFromFloor(floor, toward);
            if (site != null) {
                return site;
            }
        }
        return null;
    }

    private static BlockFace[] orderedHorizontalFaces(BlockFace prefer) {
        BlockFace[] all = {
                BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST
        };
        if (prefer == null || !prefer.isCartesian()
                || prefer == BlockFace.UP || prefer == BlockFace.DOWN) {
            return all;
        }
        BlockFace[] ordered = new BlockFace[4];
        ordered[0] = prefer;
        int i = 1;
        for (BlockFace f : all) {
            if (f != prefer) {
                ordered[i++] = f;
            }
        }
        return ordered;
    }

    private static BlockFace horizontalFacing(Player player) {
        if (player == null) {
            return BlockFace.NORTH;
        }
        // Always use yaw — getFacing() is unreliable while looking down at floors
        float yaw = player.getLocation().getYaw();
        float n = ((yaw % 360f) + 360f) % 360f;
        if (n >= 315 || n < 45) {
            return BlockFace.SOUTH;
        }
        if (n < 135) {
            return BlockFace.WEST;
        }
        if (n < 225) {
            return BlockFace.NORTH;
        }
        return BlockFace.EAST;
    }

    /**
     * Walk down to the lowest plantable wall block of this column.
     * Stops at the exposed wall bottom — does not enter under-wall dirt/foundation.
     * Includes a flush-floor wall base block (same wall material). Tiny mid-wall gaps OK.
     */
    private Block findWallColumnBase(Block start, BlockFace outward) {
        if (start == null) {
            return null;
        }
        Block cur = start;
        for (int i = 0; i < 48; i++) {
            Block below = cur.getRelative(BlockFace.DOWN);
            if (!isValidSupport(below)) {
                Block found = null;
                Block probe = below;
                for (int g = 0; g < 2; g++) {
                    probe = probe.getRelative(BlockFace.DOWN);
                    if (!isValidSupport(probe)) {
                        continue;
                    }
                    if (isBuriedBeside(probe, outward)) {
                        break;
                    }
                    found = probe;
                    break;
                }
                if (found == null) {
                    break;
                }
                below = found;
            }
            if (isBuriedBeside(below, outward)) {
                break;
            }

            // More exposed wall continuing down
            if (isExposedPlantFace(below, outward)) {
                cur = below;
                continue;
            }
            // Flush-floor wall base (same column material) — include it, then stop
            if (isFloorLevel(below, outward) && below.getType() == cur.getType()) {
                cur = below;
                break;
            }
            // Under-wall foundation / terrain — stay on current exposed wall bottom
            break;
        }
        return cur;
    }

    /** Plant face is open air / replaceable (climb side). */
    private static boolean isExposedPlantFace(Block wallBlock, BlockFace outward) {
        if (wallBlock == null || outward == null) {
            return false;
        }
        return isClear(wallBlock.getRelative(outward));
    }

    /** Solid beside with solid above — wall column is underground / buried. */
    private static boolean isBuriedBeside(Block wallBlock, BlockFace outward) {
        if (wallBlock == null || outward == null) {
            return false;
        }
        Block beside = wallBlock.getRelative(outward);
        if (isClear(beside) || !beside.getType().isSolid()) {
            return false;
        }
        return !isClear(beside.getRelative(BlockFace.UP));
    }

    /** Solid floor beside this wall block with air to stand in above it. */
    private static boolean isFloorLevel(Block wallBlock, BlockFace outward) {
        if (wallBlock == null || outward == null) {
            return false;
        }
        Block beside = wallBlock.getRelative(outward);
        if (isClear(beside) || !beside.getType().isSolid()) {
            return false;
        }
        return isClear(beside.getRelative(BlockFace.UP));
    }

    /**
     * From a floor/footing block, find a solid wall toward {@code towardWall}.
     * Only accepts if the clicked floor lies horizontally between the wall and the ladder foot.
     */
    private PlantSite findWallFromFloor(Block floor, BlockFace towardWall) {
        if (floor == null || towardWall == null || !towardWall.isCartesian()
                || towardWall == BlockFace.UP || towardWall == BlockFace.DOWN) {
            return null;
        }
        // Search as far as a max-height foot can sit (wall → footing strip)
        int maxH = Math.min(MAX_HEIGHT, siegeService.getConfig().getSiegeLadderHeight());
        int max = Math.max(1, (int) Math.ceil(leanOutForHeight(maxH)) + 1);
        // Wall may start several blocks above the clicked floor (elevated / stilt wall)
        int maxUp = Math.max(2, maxH);
        for (int d = 1; d <= max; d++) {
            for (int dy = 0; dy <= maxUp; dy++) {
                Block wall = floor.getRelative(
                        towardWall.getModX() * d, dy, towardWall.getModZ() * d);
                if (!wall.getType().isSolid() || wall.getType().isAir()) {
                    continue;
                }
                if (siegeService.findCoreBlock(wall).isPresent()) {
                    continue;
                }
                BlockFace outward = towardWall.getOppositeFace();
                Block base = findWallColumnBase(wall, outward);
                if (!isPlantableWallColumn(base, outward)) {
                    continue;
                }
                PlantSite site = new PlantSite(base, outward, floor);
                FootingResult footing = resolveFooting(site);
                if (footing == null) {
                    continue;
                }
                if (!isBetweenWallAndFoot(floor, base, outward, footing)) {
                    continue;
                }
                return site;
            }
        }
        return null;
    }

    /**
     * True if {@code floor} is on the horizontal strip between the wall column and the
     * resolved ladder footing (inclusive of the foot block, exclusive of the wall).
     */
    private boolean isBetweenWallAndFoot(
            Block floor, Block wallBase, BlockFace outward, FootingResult footing
    ) {
        if (floor == null || wallBase == null || outward == null || footing == null
                || footing.foot() == null || footing.foot().getWorld() == null
                || floor.getWorld() == null
                || !floor.getWorld().equals(wallBase.getWorld())
                || !floor.getWorld().equals(footing.foot().getWorld())) {
            return false;
        }
        int maxH = Math.min(MAX_HEIGHT, siegeService.getConfig().getSiegeLadderHeight());
        int maxDrop = Math.max(0, maxH - MIN_HEIGHT);
        int dy = floor.getY() - wallBase.getY();
        if (dy < -maxDrop || dy > 0) {
            return false;
        }

        int ox = outward.getModX();
        int oz = outward.getModZ();
        Block footBlock = footing.foot().getBlock();
        // Foot sits on top of footing — under block is the floor you click
        Block footFloor = footBlock.getRelative(BlockFace.DOWN);
        if (!footFloor.getType().isSolid()) {
            footFloor = footBlock;
        }

        if (ox != 0) {
            if (floor.getZ() != wallBase.getZ() || footFloor.getZ() != wallBase.getZ()) {
                return false;
            }
            int alongFloor = (floor.getX() - wallBase.getX()) * ox;
            int alongFoot = (footFloor.getX() - wallBase.getX()) * ox;
            return alongFoot >= 1 && alongFloor >= 1 && alongFloor <= alongFoot;
        }
        if (oz != 0) {
            if (floor.getX() != wallBase.getX() || footFloor.getX() != wallBase.getX()) {
                return false;
            }
            int alongFloor = (floor.getZ() - wallBase.getZ()) * oz;
            int alongFoot = (footFloor.getZ() - wallBase.getZ()) * oz;
            return alongFoot >= 1 && alongFloor >= 1 && alongFloor <= alongFoot;
        }
        return false;
    }

    public Optional<String> plantDenyReason(Player player, Block clicked, BlockFace hitFace) {
        Optional<PlantSite> siteOpt = resolvePlantSite(player, clicked, hitFace);
        if (siteOpt.isEmpty()) {
            return Optional.of("Right-click a wall face, or the footing / floor in front of a wall.");
        }
        return plantDenyReason(player, siteOpt.get());
    }

    public Optional<String> plantDenyReason(Player player, PlantSite site) {
        if (player == null || site == null || site.wall() == null || site.face() == null) {
            return Optional.of("Invalid plant.");
        }
        if (activeCount(player.getUniqueId()) >= maxLaddersPerPlayer()) {
            return Optional.of("You already have " + maxLaddersPerPlayer()
                    + " Siege Ladders out — retrieve or wait for one to expire.");
        }
        Block wall = site.wall();
        BlockFace face = site.face();
        if (wall.getType().isAir() || !wall.getType().isSolid()) {
            return Optional.of("Need a solid wall to lean the ladder against.");
        }
        if (siegeService.findCoreBlock(wall).isPresent()) {
            return Optional.of("Cannot plant on the Castle Core.");
        }
        Optional<SiegeCore> claimOpt = siegeService.findClaimAt(wall);
        if (claimOpt.isPresent()) {
            SiegeCore core = claimOpt.get();
            if (core.getState() == CoreState.DECAYED) {
                return Optional.of("This claim has decayed.");
            }
            if (siegeService.isRaidLootChest(core, wall)) {
                return Optional.of("Cannot plant on claim chests.");
            }
            if (siegeService.getConfig().isMemberOnlyUnbreakable(wall.getType())) {
                return Optional.of("Cannot plant on beds.");
            }
        } else if (!SiegeBlockEligibility.isWildernessBreakable(siegeService.getConfig(), wall)) {
            return Optional.of("Need a breakable wall in wilderness.");
        }

        int wallHeight = resolveHeight(wall, face);
        if (wallHeight < MIN_HEIGHT) {
            if (countWallSolids(wall) < MIN_HEIGHT) {
                return Optional.of("Need a solid wall block to lean on.");
            }
            return Optional.of("Need clear air beside the wall to plant the ladder.");
        }
        FootingResult footing = resolveFooting(site);
        if (footing == null) {
            return Optional.of("Need solid floor at the ladder footing (lean-line bottom).");
        }
        if (footing.height() < MIN_LADDER_SPAN) {
            return Optional.of("Ladder must be at least " + MIN_LADDER_SPAN
                    + " blocks high vertically.");
        }
        Location foot = footing.foot();
        int height = footing.height();
        Block footBlock = foot.getBlock();
        if (!isClear(footBlock)) {
            return Optional.of("Need clear space for the ladder foot.");
        }
        if (!isLeanPathClearForFoot(wall, face, foot, footing.tipHeight())) {
            return Optional.of("Need clear air along the lean path to the wall.");
        }
        if (isLadderSlotOccupied(wall, face, foot)) {
            return Optional.of("A Siege Ladder is already planted here.");
        }
        return Optional.empty();
    }

    /** True if another ladder already uses this wall column / foot spot. */
    private boolean isLadderSlotOccupied(Block wall, BlockFace face, Location foot) {
        if (wall == null || face == null || foot == null || foot.getWorld() == null) {
            return false;
        }
        int wx = wall.getX();
        int wz = wall.getZ();
        World world = foot.getWorld();
        double footTolSq = 1.15 * 1.15;
        for (List<DeployedLadder> list : byOwner.values()) {
            for (DeployedLadder existing : list) {
                if (existing == null || existing.footLoc == null || existing.wallLoc == null) {
                    continue;
                }
                if (existing.footLoc.getWorld() == null
                        || !existing.footLoc.getWorld().equals(world)) {
                    continue;
                }
                // Same wall column + same lean face
                if (existing.face == face
                        && existing.wallLoc.getBlockX() == wx
                        && existing.wallLoc.getBlockZ() == wz) {
                    return true;
                }
                // Same foot landing (any owner)
                if (existing.footLoc.distanceSquared(foot) <= footTolSq) {
                    return true;
                }
            }
        }
        return false;
    }

    public boolean deploy(Player player, Block clicked, BlockFace hitFace) {
        return deploy(player, clicked, hitFace, siegeService.getConfig().getSiegeLadderDefaultTier());
    }

    public boolean deploy(Player player, Block clicked, BlockFace hitFace, String tierId) {
        Optional<PlantSite> siteOpt = resolvePlantSite(player, clicked, hitFace);
        if (siteOpt.isEmpty()) {
            return false;
        }
        if (plantDenyReason(player, siteOpt.get()).isPresent()) {
            return false;
        }
        return deploy(player, siteOpt.get(), tierId);
    }

    public boolean deploy(Player player, PlantSite site) {
        return deploy(player, site, siegeService.getConfig().getSiegeLadderDefaultTier());
    }

    public boolean deploy(Player player, PlantSite site, String tierId) {
        if (player == null || site == null || site.wall() == null || site.face() == null) {
            return false;
        }
        SiegeLadderTierDefinition tier = siegeService.getConfig().requireSiegeLadderTier(tierId);
        LadderGeometry geo = buildGeometry(site);
        if (geo == null) {
            return false;
        }
        Block wall = site.wall();
        BlockFace face = site.face();
        World world = wall.getWorld();
        if (world == null) {
            return false;
        }

        int height = geo.height;
        Location foot = geo.foot;
        Location top = geo.climbTop; // climb/mount tip at wall top (overhang is visual only)
        Quaternionf uprightRot = rotationFacingWall(face, new Vector(0, height, 0));

        ItemStack segment = siegeService.getItems().createSiegeLadderSegment();
        List<UUID> displayIds = new ArrayList<>(height);
        Color glow = tier.glowColor() == null ? Color.fromRGB(180, 140, 70) : tier.glowColor();

        Location spawnAt = foot.clone();
        spawnAt.setYaw(0f);
        spawnAt.setPitch(0f);
        for (int i = 0; i < height; i++) {
            final int index = i;
            Transformation upright = new Transformation(
                    new Vector3f(0f, index + 0.5f, 0f),
                    new Quaternionf(uprightRot),
                    new Vector3f(1f, 1f, 1f),
                    new Quaternionf()
            );
            ItemDisplay display = world.spawn(spawnAt, ItemDisplay.class, d -> {
                d.setItemStack(segment.clone());
                d.setBillboard(Display.Billboard.FIXED);
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                d.setGlowColorOverride(glow);
                d.setGlowing(index == 0 || index == height - 1);
                d.setBrightness(new Display.Brightness(12, 12));
                d.setPersistent(false);
                d.setInterpolationDelay(0);
                d.setInterpolationDuration(0);
                d.setTeleportDuration(0);
                d.setTransformation(upright);
            });
            displayIds.add(display.getUniqueId());
            ownerByDisplay.put(display.getUniqueId(), player.getUniqueId());
        }

        Interaction footHitbox = world.spawn(foot.clone().add(0, 0.6, 0), Interaction.class, i -> {
            i.setInteractionWidth(0.9f);
            i.setInteractionHeight(1.2f);
            i.setResponsive(true);
            i.setPersistent(false);
        });
        // Kick target sits at the wall tip so defenders push from the top of the wall.
        Location kickAt = top.clone().add(0, -0.35, 0);
        Interaction kickHitbox = world.spawn(kickAt, Interaction.class, i -> {
            i.setInteractionWidth(1.15f);
            i.setInteractionHeight(1.4f);
            i.setResponsive(true);
            i.setPersistent(false);
        });

        int durationSec = tier.durationSeconds();
        DeployedLadder ladder = new DeployedLadder(
                player.getUniqueId(),
                face,
                wall.getLocation().clone(),
                foot.clone(),
                top.clone(),
                height,
                displayIds,
                footHitbox.getUniqueId(),
                kickHitbox.getUniqueId(),
                durationSec,
                tier.id(),
                tier.hp(),
                tier.hp()
        );
        ladder.planting = true;
        byOwner.computeIfAbsent(player.getUniqueId(), id -> new CopyOnWriteArrayList<>()).add(ladder);
        ownerByHitbox.put(footHitbox.getUniqueId(), player.getUniqueId());
        ownerByHitbox.put(kickHitbox.getUniqueId(), player.getUniqueId());
        ladderByEntity.put(footHitbox.getUniqueId(), ladder);
        ladderByEntity.put(kickHitbox.getUniqueId(), ladder);
        for (UUID displayId : displayIds) {
            ladderByEntity.put(displayId, ladder);
        }

        int placed = activeCount(player.getUniqueId());
        playPlantRaiseFx(world, foot, height);
        SiegeFeedback.success(player, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                SiegeFeedback.label("Siege Ladder"),
                SiegeFeedback.plain(" ", SiegeFeedback.SUCCESS),
                SiegeFeedback.value(tier.id()),
                SiegeFeedback.plain(" ×", SiegeFeedback.SUCCESS),
                SiegeFeedback.value(String.valueOf(height)),
                SiegeFeedback.plain(" (", SiegeFeedback.HINT),
                SiegeFeedback.value(placed + "/" + maxLaddersPerPlayer()),
                SiegeFeedback.plain(")", SiegeFeedback.HINT),
                SiegeFeedback.dash(),
                SiegeFeedback.value(tier.hp() + " HP"),
                SiegeFeedback.sep(),
                SiegeFeedback.value(durationSec + "s")));

        startPlantLeanAnimation(ladder, geo);

        ladder.task = plugin.getServer().getScheduler().runTaskTimer(plugin,
                () -> tick(ladder), TICK_PERIOD, TICK_PERIOD);
        return true;
    }

    /** Upright → lean toward wall. Same foot origin + transform lerp = segments stay aligned. */
    private void startPlantLeanAnimation(DeployedLadder ladder, LadderGeometry geo) {
        final Location foot = ladder.footLoc.clone();
        final World world = foot.getWorld();
        if (world == null || geo == null) {
            ladder.planting = false;
            return;
        }
        final List<UUID> ids = List.copyOf(ladder.displayIds);
        final Location tip = ladder.topLoc.clone();
        final int leanTicks = plantLeanTicks(ladder.height);
        final Vector leanDir = geo.leanDir;
        final float leanAlong = geo.leanAlong;
        // Identical list to placement preview — must stay in sync
        final List<Transformation> finalXforms = geo.leanTransforms();

        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (!isTracked(ladder)) {
                return;
            }
            for (int i = 0; i < ids.size() && i < finalXforms.size(); i++) {
                ItemDisplay display = findDisplay(ids.get(i));
                if (display == null || !display.isValid()) {
                    continue;
                }
                Transformation leanXform = copyTransform(finalXforms.get(i));
                // Force a no-duration refresh so the client has a clean start pose
                display.setInterpolationDelay(0);
                display.setInterpolationDuration(0);
                display.setTeleportDuration(0);
                display.setTransformation(display.getTransformation());
                display.setInterpolationDelay(0);
                display.setInterpolationDuration(leanTicks);
                display.setTeleportDuration(0);
                display.setTransformation(leanXform);
            }
            playLeanStartFx(world, foot, tip);
            int dustStep = Math.max(2, leanTicks / 5);
            for (int step = dustStep; step < leanTicks; step += dustStep) {
                final int at = step;
                plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                    if (!isTracked(ladder)) {
                        return;
                    }
                    double t = at / (double) leanTicks;
                    Location alongLean = foot.clone().add(leanDir.clone().multiply(t * ladder.height * leanAlong));
                    world.spawnParticle(Particle.BLOCK, alongLean, 6, 0.2, 0.15, 0.2, 0.01, WOOD_FX);
                    world.spawnParticle(Particle.CLOUD, alongLean, 2, 0.12, 0.08, 0.12, 0.01);
                    playLeanCreakFx(world, alongLean, t);
                }, at);
            }
        }, PLANT_UPRIGHT_TICKS);

        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (isTracked(ladder)) {
                ladder.planting = false;
                // Snap exact final transforms (same as preview — no leftover client tween drift)
                for (int i = 0; i < ids.size() && i < finalXforms.size(); i++) {
                    ItemDisplay display = findDisplay(ids.get(i));
                    if (display == null || !display.isValid()) {
                        continue;
                    }
                    display.setInterpolationDuration(0);
                    display.setTeleportDuration(0);
                    display.setTransformation(copyTransform(finalXforms.get(i)));
                }
                playLeanImpactFx(world, tip, foot);
                Player owner = Bukkit.getPlayer(ladder.ownerId);
                if (owner != null && owner.isOnline()) {
                    SiegeFeedback.softHint(owner, SiegeFeedback.line(SiegeFeedback.HINT,
                            SiegeFeedback.label("Siege Ladder"),
                            SiegeFeedback.plain(" ready"),
                            SiegeFeedback.sep(),
                            SiegeFeedback.plain("anyone can climb"),
                            SiegeFeedback.sep(),
                            SiegeFeedback.action("sneak down"),
                            SiegeFeedback.sep(),
                            SiegeFeedback.plain("tip = onto wall")));
                }
            }
        }, PLANT_UPRIGHT_TICKS + leanTicks);
    }

    public void clearAll() {
        kickChannels.clear();
        if (kickTicker != null) {
            kickTicker.cancel();
            kickTicker = null;
        }
        for (BukkitTask task : List.copyOf(collapseTasks)) {
            if (task != null) {
                task.cancel();
            }
        }
        collapseTasks.clear();
        for (List<DeployedLadder> list : List.copyOf(byOwner.values())) {
            for (DeployedLadder ladder : List.copyOf(list)) {
                removeLadder(ladder, false, false);
            }
        }
        byOwner.clear();
        ownerByDisplay.clear();
        ownerByHitbox.clear();
        ladderByEntity.clear();
        for (UUID id : Set.copyOf(climbingNow)) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                leaveClimb(p);
            }
        }
        for (UUID id : Set.copyOf(climbFlightGranted)) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                clearClimbFlight(p);
            } else {
                climbFlightGranted.remove(id);
            }
        }
        climbingNow.clear();
        climbingOn.clear();
        jumpOffUntil.clear();
        climbProgress.clear();
        climbAttachAt.clear();
        climbMaxProgress.clear();
        climbTravel.clear();
    }

    public int previewHeight(Block wall, BlockFace hitFace) {
        BlockFace face = normalizeVerticalFace(hitFace);
        if (face == null || wall == null) {
            return 0;
        }
        return resolveHeight(wall, face);
    }

    public BlockFace previewFace(BlockFace hitFace) {
        return normalizeVerticalFace(hitFace);
    }

    public int previewRungCount(Block wall, BlockFace hitFace) {
        return previewHeight(wall, hitFace);
    }

    public boolean isSiegeLadderRung(Block block) {
        return false;
    }

    public LadderPlantPreview buildPlantPreview(Player player, Block clicked, BlockFace hitFace) {
        Optional<PlantSite> siteOpt = resolvePlantSite(player, clicked, hitFace);
        if (siteOpt.isEmpty() || clicked == null || clicked.getWorld() == null) {
            return LadderPlantPreview.invalid();
        }
        PlantSite site = siteOpt.get();
        boolean valid = plantDenyReason(player, site).isEmpty();
        LadderGeometry geo = buildGeometry(site);
        if (geo == null) {
            return LadderPlantPreview.invalid();
        }
        return new LadderPlantPreview(
                valid, site.face(), geo.height, geo.foot,
                geo.leanTransforms(),
                siegeService.getItems().createSiegeLadderSegment()
        );
    }

    /**
     * Shared foot/tip/segment math for deploy + preview (must stay identical).
     * Visual tip overhangs the wall by {@link #TIP_OVERHANG}; climb stops at the wall top.
     */
    private LadderGeometry buildGeometry(PlantSite site) {
        if (site == null || site.wall() == null || site.face() == null) {
            return null;
        }
        FootingResult footing = resolveFooting(site);
        if (footing == null) {
            return null;
        }
        Block wall = site.wall();
        BlockFace face = site.face();
        int height = footing.height();
        int tipHeight = footing.tipHeight();
        if (height < MIN_LADDER_SPAN || tipHeight < MIN_HEIGHT) {
            return null;
        }
        Location foot = footing.foot().clone();
        foot.setYaw(0f);
        foot.setPitch(0f);
        Location climbTop = tipLocation(wall, face, tipHeight);
        if (climbTop.getY() <= foot.getY() + 0.5) {
            climbTop.setY(foot.getY() + Math.max(MIN_HEIGHT, tipHeight));
        }
        Vector climbRel = climbTop.toVector().subtract(foot.toVector());
        double climbSlant = climbRel.length();
        Vector leanDir = climbSlant > 1e-4
                ? climbRel.clone().multiply(1.0 / climbSlant)
                : new Vector(0, 1, 0);
        // Visual tip: 0.5 past the wall along the lean — not part of the climb path
        Location visualTop = climbTop.clone().add(leanDir.clone().multiply(TIP_OVERHANG));
        Vector tipRel = visualTop.toVector().subtract(foot.toVector());
        float leanAlong = (float) (tipRel.length() / Math.max(1, height));
        Quaternionf leanRot = rotationFacingWall(face, tipRel);
        return new LadderGeometry(
                height, foot, visualTop, climbTop, tipRel, leanDir, leanAlong, leanRot, climbSlant);
    }

    private record LadderGeometry(
            int height,
            Location foot,
            Location top,
            Location climbTop,
            Vector tipRel,
            Vector leanDir,
            float leanAlong,
            Quaternionf leanRot,
            double climbLength
    ) {
        List<Transformation> leanTransforms() {
            List<Transformation> list = new ArrayList<>(height);
            Vector3f axis = new Vector3f(
                    (float) leanDir.getX(),
                    (float) leanDir.getY(),
                    (float) leanDir.getZ()
            );
            for (int i = 0; i < height; i++) {
                Vector3f local = new Vector3f(axis).mul((i + 0.5f) * leanAlong);
                list.add(new Transformation(
                        local,
                        new Quaternionf(leanRot),
                        new Vector3f(1f, leanAlong, 1f),
                        new Quaternionf()
                ));
            }
            return list;
        }
    }

    private static Transformation copyTransform(Transformation src) {
        return new Transformation(
                new Vector3f(src.getTranslation()),
                new Quaternionf(src.getLeftRotation()),
                new Vector3f(src.getScale()),
                new Quaternionf(src.getRightRotation())
        );
    }

    private void tick(DeployedLadder ladder) {
        if (ladder == null || !isTracked(ladder)) {
            return;
        }
        boolean anyAlive = false;
        for (UUID id : ladder.displayIds) {
            ItemDisplay display = findDisplay(id);
            if (display != null && display.isValid()) {
                anyAlive = true;
                break;
            }
        }
        if (!anyAlive) {
            finish(ladder, false);
            return;
        }

        if (!ladder.planting) {
            applyClimb(ladder);
        }

        ladder.tickCounter++;
        if (ladder.tickCounter % 20 == 0) {
            ladder.secondsLeft--;
            if (ladder.secondsLeft <= 0) {
                finish(ladder, false);
                return;
            }
            if (ladder.secondsLeft <= 10 || ladder.secondsLeft % 15 == 0) {
                Player owner = Bukkit.getPlayer(ladder.ownerId);
                if (owner != null && owner.isOnline()) {
                    SiegeFeedback.info(owner, SiegeFeedback.line(SiegeFeedback.INFO,
                            SiegeFeedback.label("Siege Ladder"),
                            SiegeFeedback.sep(),
                            SiegeFeedback.value(ladder.secondsLeft + "s"),
                            SiegeFeedback.plain(" left", SiegeFeedback.HINT)));
                }
            }
        }
    }

    /** Climb along the lean path: W up, sneak down, release = still.
     * Reach tip = auto velocity onto wall top (0.5s immunity).
     * Space mid = jump off after traveling ≥ 0.5 blocks. */
    private void applyClimb(DeployedLadder ladder) {
        World world = ladder.footLoc.getWorld();
        if (world == null) {
            return;
        }
        Vector axis = ladder.topLoc.toVector().subtract(ladder.footLoc.toVector());
        double len = axis.length();
        if (len < 0.75) {
            return;
        }
        Vector dir = axis.clone().multiply(1.0 / len);
        Vector outward = ladder.face.getDirection().clone().normalize();
        Location mid = midpoint(ladder.footLoc, ladder.topLoc);
        double rangeSq = (len + 3.5) * (len + 3.5);
        long now = System.currentTimeMillis();

        for (Player player : world.getPlayers()) {
            if (!player.isValid() || player.isDead()) {
                leaveClimb(player);
                continue;
            }
            Long until = jumpOffUntil.get(player.getUniqueId());
            if (until != null) {
                if (until > now) {
                    // Keep mayfly during hop so idle/air frames don't trigger flying kick
                    grantClimbFlight(player);
                    continue;
                }
                jumpOffUntil.remove(player.getUniqueId());
                clearClimbFlight(player);
            }

            Location loc = player.getLocation();
            if (loc.distanceSquared(mid) > rangeSq) {
                if (climbingOn.get(player.getUniqueId()) == ladder) {
                    leaveClimb(player);
                }
                continue;
            }

            UUID id = player.getUniqueId();
            DeployedLadder current = climbingOn.get(id);
            // Stay on the ladder you're already climbing; don't steal from another nearby ladder
            if (current != null && current != ladder) {
                continue;
            }
            boolean wasClimbing = current == ladder;
            Input input = player.getCurrentInput();
            boolean up = input != null && input.isForward();
            boolean down = player.isSneaking() || (input != null && input.isSneak());

            // Use torso for mid-ladder grabs (feet alone miss the slanted path)
            Vector feet = loc.toVector();
            Vector sample = feet.clone().add(new Vector(0, 0.9, 0));

            // Mount height from player Y — NOT 3D closest-point on the lean.
            // Closest-point on a slanted ladder pulls ground players toward the tip.
            double footY = ladder.footLoc.getY();
            double topY = ladder.topLoc.getY();
            double ySpan = Math.max(0.01, topY - footY);
            double yFrac = (sample.getY() - footY) / ySpan;
            yFrac = Math.max(0.0, Math.min(1.0, yFrac));
            double t = yFrac * len;

            Vector heightPoint = ladder.footLoc.toVector().add(dir.clone().multiply(t));
            Vector lateral = sample.clone().subtract(heightPoint);
            double grabR = wasClimbing ? CLIMB_RADIUS : CLIMB_MOUNT_RADIUS;
            double mountFrom = Math.max(0.0, len - WALL_MOUNT_ZONE);
            if (lateral.lengthSquared() > grabR * grabR) {
                if (climbingOn.get(id) == ladder) {
                    leaveClimb(player);
                }
                continue;
            }
            // On the wall / past the lean toward the wall — never remagnet or remount-push
            if (lateral.dot(outward) < 0.12) {
                if (climbingOn.get(id) == ladder) {
                    leaveClimb(player);
                }
                continue;
            }
            // Standing on solid at the tip (already on wall top) — do not grab for a remount
            if (!wasClimbing && t >= mountFrom - 0.25) {
                Block under = loc.clone().subtract(0, 0.25, 0).getBlock();
                if (player.isOnGround() || (under.getType().isSolid() && !under.isLiquid())) {
                    continue;
                }
            }
            // Sneaking at the foot = walk off; do not remagnet onto the bottom rung
            if (!wasClimbing && down && t <= 0.85) {
                continue;
            }

            climbingNow.add(id);
            climbingOn.put(id, ladder);
            grantClimbFlight(player);

            double progress;
            if (!wasClimbing) {
                // Attach at the rung matching your height — never snap toward the tip
                progress = t;
                climbAttachAt.put(id, progress);
                climbMaxProgress.put(id, progress);
                climbTravel.put(id, 0.0);
                playMountFx(world, loc);
            } else {
                double prev = climbProgress.getOrDefault(id, t);
                progress = prev;
                // Soft re-sync if you jumped to a very different height on the same ladder
                if (Math.abs(progress - t) > 1.35) {
                    progress = t;
                    prev = t;
                }
                if (up) {
                    progress = Math.min(len - 0.12, progress + CLIMB_STEP);
                } else if (down) {
                    progress = Math.max(0.0, progress - DESCEND_STEP);
                }
                climbMaxProgress.merge(id, progress, Math::max);
                // Count both climb-up and sneak-slide distance toward jump-off
                double step = Math.abs(progress - prev);
                if (step > 1.0e-6) {
                    climbTravel.merge(id, step, Double::sum);
                }
            }

            double climbed = climbMaxProgress.getOrDefault(id, progress)
                    - climbAttachAt.getOrDefault(id, progress);
            double traveled = climbTravel.getOrDefault(id, 0.0);

            // Space mid-ladder = jump off only after traveling ≥ 0.5 blocks up or down
            if (input != null && input.isJump() && traveled >= MIN_CLIMB_BEFORE_JUMP) {
                leaveClimb(player);
                jumpOffUntil.put(id, now + JUMP_OFF_MS);
                Vector push = outward.clone().multiply(0.42);
                push.setY(0.38);
                player.setVelocity(push);
                player.setFallDistance(0f);
                playJumpOffFx(world, loc);
                continue;
            }

            if (wasClimbing && down && progress <= 0.35) {
                leaveClimb(player);
                // Brief immunity so the foot magnet cannot re-grab while still sneaking
                jumpOffUntil.put(id, now + Math.max(JUMP_OFF_MS, 350L));
                startSneakStepOff(player, outward);
                continue;
            }

            // Tip vault only if: in hop zone AND climbed ≥ 1.5 blocks this session
            if (wasClimbing
                    && progress >= mountFrom
                    && climbed >= MIN_CLIMB_BEFORE_MOUNT
                    && !down
                    && lateral.dot(outward) >= 0.12) {
                leaveClimb(player);
                startWallMount(player, ladder);
                playHopFx(world, loc);
                continue;
            }

            climbProgress.put(id, progress);
            Vector at = ladder.footLoc.toVector().add(dir.clone().multiply(progress));
            at.add(outward.clone().multiply(CLIMB_VIEW_OUT));

            Vector delta = at.clone().subtract(feet);
            double errSq = delta.lengthSquared();

            if (!wasClimbing) {
                // Pull onto the rung at current height (mostly horizontal — no yank up the rails)
                Vector vel = delta.clone();
                vel.setY(vel.getY() * 0.2);
                vel.multiply(0.38);
                if (vel.lengthSquared() > 0.26 * 0.26) {
                    vel.normalize().multiply(0.26);
                }
                player.setVelocity(vel);
            } else if (!up && !down) {
                Vector vel = delta.clone().multiply(0.4);
                if (vel.lengthSquared() > 0.12 * 0.12) {
                    vel.normalize().multiply(0.12);
                }
                player.setVelocity(vel);
            } else if (down) {
                Vector vel = dir.clone().multiply(-DESCEND_STEP);
                if (errSq > 0.25) {
                    vel.add(delta.clone().multiply(0.14));
                }
                player.setVelocity(vel);
            } else {
                Vector vel = dir.clone().multiply(CLIMB_STEP);
                if (errSq > 0.25) {
                    vel.add(delta.clone().multiply(0.14));
                }
                player.setVelocity(vel);
            }
            player.setFallDistance(0f);
            if (wasClimbing && (up || down) && ladder.tickCounter % CLIMB_FX_EVERY == 0) {
                playClimbStepFx(world, loc, up);
            }
        }
    }

    /**
     * Smooth ~1-block step-off when sneaking off the ladder foot (velocity only).
     */
    private void startSneakStepOff(Player player, Vector outward) {
        if (player == null || outward == null) {
            return;
        }
        final Vector dir = outward.clone().normalize();
        player.setFallDistance(0f);
        for (int i = 0; i < SNEAK_STEPOFF_TICKS; i++) {
            final int tick = i;
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                if (!player.isOnline() || !player.isValid() || player.isDead()) {
                    return;
                }
                if (climbingNow.contains(player.getUniqueId())) {
                    return;
                }
                Vector push = dir.clone().multiply(SNEAK_STEPOFF_SPEED);
                push.setY(tick == 0 ? 0.10 : 0.02);
                player.setVelocity(push);
                player.setFallDistance(0f);
            }, tick);
        }
    }

    /**
     * Vault onto the wall: 0.5 up, then 0.1 forward onto the top.
     * 0.5s climb immunity so the magnet cannot pull the player back.
     */
    private void startWallMount(Player player, DeployedLadder ladder) {
        if (player == null || ladder == null || ladder.face == null) {
            return;
        }
        UUID id = player.getUniqueId();
        jumpOffUntil.put(id, System.currentTimeMillis() + MOUNT_IMMUNITY_MS);
        grantClimbFlight(player);

        Vector outward = ladder.face.getDirection().clone().normalize();

        // Phase 1: 0.5 up
        player.setVelocity(new Vector(0, WALL_MOUNT_UP, 0));
        player.setFallDistance(0f);

        // Phase 2: 0.1 forward onto the wall
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline() || !player.isValid() || player.isDead()) {
                return;
            }
            jumpOffUntil.put(id, System.currentTimeMillis() + MOUNT_IMMUNITY_MS);
            Vector forward = outward.clone().multiply(-WALL_MOUNT_FORWARD);
            forward.setY(0.05);
            player.setVelocity(forward);
            player.setFallDistance(0f);
        }, WALL_MOUNT_FORWARD_DELAY_TICKS);
    }

    private void leaveClimb(Player player) {
        if (player == null) {
            return;
        }
        UUID id = player.getUniqueId();
        climbProgress.remove(id);
        climbAttachAt.remove(id);
        climbMaxProgress.remove(id);
        climbTravel.remove(id);
        climbingNow.remove(id);
        climbingOn.remove(id);
        if (player.isValid()) {
            player.setFallDistance(0f);
        }
        // Keep mayfly if a hop/jump-off immunity window is still open
        Long until = jumpOffUntil.get(id);
        if (until == null || until <= System.currentTimeMillis()) {
            clearClimbFlight(player);
        }
    }

    /**
     * Prevents "Flying is not enabled" kicks while suspended on the lean path.
     * Grants mayfly only — never enables fly mode ({@code setFlying(true)}).
     */
    private void grantClimbFlight(Player player) {
        if (player == null || !player.isValid()) {
            return;
        }
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) {
            return;
        }
        UUID id = player.getUniqueId();
        if (!player.getAllowFlight()) {
            player.setAllowFlight(true);
            climbFlightGranted.add(id);
        }
        // Pin fly mode off so Space cannot enter creative-style flight
        if (climbFlightGranted.contains(id) && player.isFlying()) {
            player.setFlying(false);
        }
    }

    private void clearClimbFlight(Player player) {
        if (player == null) {
            return;
        }
        UUID id = player.getUniqueId();
        if (!climbFlightGranted.remove(id)) {
            return;
        }
        if (!player.isValid()) {
            return;
        }
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) {
            return;
        }
        player.setFlying(false);
        player.setAllowFlight(false);
    }

    private void finish(DeployedLadder ladder, boolean returnItem) {
        if (ladder == null || ladder.collapsing) {
            return;
        }
        List<DeployedLadder> list = byOwner.get(ladder.ownerId);
        if (list != null) {
            list.remove(ladder);
            if (list.isEmpty()) {
                byOwner.remove(ladder.ownerId);
            }
        }
        if (returnItem) {
            removeLadder(ladder, true, false);
        } else {
            beginCollapseAnimation(ladder);
        }
    }

    /**
     * Destroy path: tip falls from the planted wall lean at real rigid-rod timing,
     * then tip↔floor bounces with restitution until settled, then all segments shatter.
     * Retrieve path stays instant via {@link #removeLadder}.
     */
    private void beginCollapseAnimation(DeployedLadder ladder) {
        if (ladder == null || ladder.collapsing) {
            return;
        }
        ladder.collapsing = true;
        detachGameplay(ladder);

        World world = ladder.footLoc.getWorld();
        List<UUID> ids = List.copyOf(ladder.displayIds);
        int height = Math.max(1, ladder.height);
        BlockFace face = ladder.face == null ? BlockFace.NORTH : ladder.face;

        // Signed angle from vertical in the fall plane:
        //   α < 0 = lean toward wall (planted), α = 0 upright, α = +π/2 flat on open ground.
        // Use the same visual tip as plant (climb top + overhang) so α₀ matches the displays.
        Vector climbRel = ladder.topLoc.toVector().subtract(ladder.footLoc.toVector());
        Vector leanDir = climbRel.lengthSquared() > 1e-8
                ? climbRel.clone().multiply(1.0 / climbRel.length())
                : new Vector(0, 1, 0);
        Vector tipVec = ladder.topLoc.clone().add(leanDir.clone().multiply(TIP_OVERHANG))
                .toVector().subtract(ladder.footLoc.toVector());
        double tipOut = tipVec.getX() * face.getModX() + tipVec.getZ() * face.getModZ();
        double tipVert = Math.max(0.05, tipVec.getY());
        double alpha0 = Math.atan2(tipOut, tipVert);
        // Planted ladders tip toward the wall — keep that sign even if topLoc is slightly off.
        if (alpha0 > -0.05) {
            alpha0 = -Math.max(0.12, Math.abs(alpha0));
        }
        double rodLength = Math.max(height, tipVec.length());
        FallSim fallSim = buildFallAngleCurve(alpha0, rodLength);
        double[] alphaCurve = fallSim.alphas();
        double impactOmega = fallSim.impactOmega();
        int fallTicks = Math.max(1, alphaCurve.length - 1);

        if (world != null) {
            world.playSound(ladder.footLoc, Sound.BLOCK_WOODEN_DOOR_CLOSE, SoundCategory.BLOCKS, 0.95f, 0.35f);
            world.playSound(ladder.topLoc, Sound.BLOCK_SCAFFOLDING_BREAK, SoundCategory.BLOCKS, 0.7f, 0.55f);
            world.spawnParticle(Particle.CLOUD, midpoint(ladder.footLoc, ladder.topLoc),
                    10, 0.35, 0.8, 0.35, 0.02);
        }

        // Snap displays to current pose with no client tween leftover, then match physics α₀.
        for (UUID id : ids) {
            ItemDisplay display = findDisplay(id);
            if (display == null || !display.isValid()) {
                continue;
            }
            display.setInterpolationDelay(0);
            display.setInterpolationDuration(0);
            display.setTeleportDuration(0);
            display.setTransformation(display.getTransformation());
        }
        applyCollapsedAngle(ids, face, height, alphaCurve[0], rodLength);
        // Hard-snap α₀ (no tween) so collapse begins exactly on the planted lean.
        for (UUID id : ids) {
            ItemDisplay display = findDisplay(id);
            if (display == null || !display.isValid()) {
                continue;
            }
            display.setInterpolationDuration(0);
            display.setTransformation(display.getTransformation());
        }

        // One sample per server tick = real physics clock (no time remapping).
        for (int tick = 1; tick <= fallTicks; tick++) {
            final int t = tick;
            BukkitTask fallTick = plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                double alpha = alphaCurve[Math.min(t, alphaCurve.length - 1)];
                applyCollapsedAngle(ids, face, height, alpha, rodLength);
                double u = t / (double) fallTicks;

                if (world != null && (t % 4 == 0 || t == fallTicks)) {
                    double sin = Math.sin(alpha);
                    double cos = Math.cos(alpha);
                    Location tipFx = ladder.footLoc.clone().add(
                            face.getDirection().multiply(sin * rodLength * 0.85)).add(0, cos * rodLength * 0.85, 0);
                    float pitch = (float) (0.85 - u * 0.4);
                    world.playSound(tipFx, Sound.BLOCK_WOOD_HIT, SoundCategory.BLOCKS, 0.28f + (float) u * 0.35f, pitch);
                    if (u > 0.35) {
                        world.playSound(tipFx, Sound.BLOCK_WOODEN_DOOR_CLOSE, SoundCategory.BLOCKS,
                                0.2f + (float) u * 0.25f, pitch * 0.8f);
                    }
                    world.spawnParticle(Particle.CLOUD, tipFx, 2, 0.15, 0.1, 0.15, 0.01);
                    if (u > 0.7) {
                        world.spawnParticle(Particle.BLOCK, tipFx, 4, 0.2, 0.1, 0.2, 0.02, WOOD_FX);
                    }
                }
            }, t);
            collapseTasks.add(fallTick);
        }

        BukkitTask impact = plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            applyCollapsedAngle(ids, face, height, Math.PI * 0.5, rodLength);
            if (world != null) {
                Location impactAt = ladder.footLoc.clone().add(
                        face.getDirection().multiply(rodLength * 0.45)).add(0, 0.2, 0);
                world.playSound(impactAt, Sound.BLOCK_WOOD_PLACE, SoundCategory.BLOCKS, 1.15f, 0.4f);
                world.playSound(impactAt, Sound.BLOCK_ANVIL_LAND, SoundCategory.BLOCKS, 0.28f, 1.45f);
                world.playSound(impactAt, Sound.BLOCK_SCAFFOLDING_HIT, SoundCategory.BLOCKS, 0.95f, 0.65f);
                world.playSound(impactAt, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.BLOCKS, 0.15f, 1.4f);
                world.spawnParticle(Particle.BLOCK, impactAt, 50, 0.6, 0.2, 0.6, 0.07, WOOD_FX);
                world.spawnParticle(Particle.CLOUD, impactAt, 16, 0.45, 0.15, 0.45, 0.03);
                world.spawnParticle(Particle.CRIT, impactAt, 12, 0.4, 0.15, 0.4, 0.15);
            }
            bounceThenShatter(ladder, ids, height, face, impactOmega, rodLength);
        }, fallTicks);
        collapseTasks.add(impact);

        Player owner = Bukkit.getPlayer(ladder.ownerId);
        if (owner != null && owner.isOnline()) {
            SiegeFeedback.warn(owner, SiegeFeedback.line(SiegeFeedback.WARN,
                    SiegeFeedback.label("Siege Ladder"),
                    SiegeFeedback.plain(" collapsed.", SiegeFeedback.WARN)));
        }
    }

    /**
     * Uniform rod pivoting at the foot: α'' = (3g/(2L)) sin(α), α from vertical.
     * Starts at planted lean (α &lt; 0 toward wall), kick must clear upright, then falls to +π/2.
     * Samples at real wall-clock time (20 Hz).
     */
    private static FallSim buildFallAngleCurve(double alpha0, double rodLength) {
        double L = Math.max(3.0, rodLength);
        double k = 3.0 * COLLAPSE_G / (2.0 * L);
        double alpha = alpha0;
        // Kick tip away from wall: enough KE to clear the upright PE peak, plus a little extra.
        double escape = Math.sqrt(Math.max(0.0, (3.0 * COLLAPSE_G / L) * (1.0 - Math.cos(alpha0))));
        double omega = escape + 0.55;
        double dt = 0.0005;
        double nextSample = COLLAPSE_SAMPLE_DT;
        java.util.ArrayList<Double> samples = new java.util.ArrayList<>(256);
        samples.add(alpha);
        double t = 0.0;
        int steps = 0;
        while (alpha < Math.PI * 0.5 - 0.01 && t < COLLAPSE_SIM_MAX_SECONDS) {
            double acc = k * Math.sin(alpha);
            omega += acc * dt;
            alpha += omega * dt;
            t += dt;
            steps++;
            if (alpha > Math.PI * 0.5) {
                alpha = Math.PI * 0.5;
            }
            if (t >= nextSample) {
                samples.add(alpha);
                nextSample += COLLAPSE_SAMPLE_DT;
            }
            if (steps > 200_000) {
                break;
            }
        }
        samples.add(Math.PI * 0.5);
        double[] curve = new double[samples.size()];
        for (int i = 0; i < samples.size(); i++) {
            curve[i] = samples.get(i);
        }
        return new FallSim(curve, Math.max(1.2, Math.abs(omega)));
    }

    private record FallSim(double[] alphas, double impactOmega) {
    }

    /**
     * Place segments along the tipping axis at signed angle α from vertical.
     * α &lt; 0 toward wall, α &gt; 0 toward open ground (+face). Rod length matches plant slant.
     */
    private void applyCollapsedAngle(List<UUID> ids, BlockFace face, int height, double alpha, double rodLength) {
        double L = Math.max(height, rodLength);
        double sin = Math.sin(alpha);
        double cos = Math.cos(alpha);
        Vector tipRel = face.getDirection().clone().multiply(sin * L);
        tipRel.setY(cos * L);
        // Keep tip slightly above floor when flat so segments don't z-fight.
        if (tipRel.getY() < 0.18) {
            tipRel.setY(0.18);
        }
        Quaternionf rot = rotationFacingWall(face, tipRel);
        float along = (float) (tipRel.length() / (double) Math.max(1, height));
        Vector3f axis = new Vector3f(
                (float) tipRel.getX(), (float) tipRel.getY(), (float) tipRel.getZ()
        );
        if (axis.lengthSquared() > 1e-8f) {
            axis.normalize();
        } else {
            axis.set(face.getModX(), 0f, face.getModZ());
        }
        for (int i = 0; i < ids.size(); i++) {
            ItemDisplay display = findDisplay(ids.get(i));
            if (display == null || !display.isValid()) {
                continue;
            }
            Vector3f local = new Vector3f(axis).mul((i + 0.5f) * along);
            Transformation xf = new Transformation(
                    local,
                    new Quaternionf(rot),
                    new Vector3f(1f, along, 1f),
                    new Quaternionf()
            );
            display.setInterpolationDelay(0);
            // Short tween between physics samples so motion reads continuous.
            display.setInterpolationDuration(1);
            display.setTeleportDuration(0);
            display.setTransformation(xf);
        }
    }

    /**
     * After first floor contact: tip↔floor bounces with restitution + air damping,
     * then all segments shatter and despawn together.
     */
    private void bounceThenShatter(
            DeployedLadder ladder,
            List<UUID> ids,
            int height,
            BlockFace face,
            double impactOmega,
            double rodLength
    ) {
        World world = ladder.footLoc.getWorld();
        BounceSim bounce = buildBounceAngleCurve(rodLength, impactOmega);
        int bounceTicks = Math.max(1, bounce.alphas.length - 1);

        for (int tick = 1; tick <= bounceTicks; tick++) {
            final int t = tick;
            BukkitTask bounceTick = plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                double alpha = bounce.alphas[Math.min(t, bounce.alphas.length - 1)];
                applyCollapsedAngle(ids, face, height, alpha, rodLength);
                if (world != null && bounce.hitTicks.contains(t)) {
                    Location hitAt = ladder.footLoc.clone().add(
                            face.getDirection().multiply(rodLength * 0.45)).add(0, 0.2, 0);
                    float strength = 0.45f + 0.4f * (1f - t / (float) bounceTicks);
                    world.playSound(hitAt, Sound.BLOCK_WOOD_PLACE, SoundCategory.BLOCKS, strength, 0.45f);
                    world.playSound(hitAt, Sound.BLOCK_SCAFFOLDING_HIT, SoundCategory.BLOCKS,
                            strength * 0.85f, 0.7f + t * 0.01f);
                    world.spawnParticle(Particle.BLOCK, hitAt, 18, 0.45, 0.12, 0.45, 0.04, WOOD_FX);
                    world.spawnParticle(Particle.CLOUD, hitAt, 6, 0.3, 0.08, 0.3, 0.015);
                }
            }, t);
            collapseTasks.add(bounceTick);
        }

        java.util.concurrent.ThreadLocalRandom rng = java.util.concurrent.ThreadLocalRandom.current();
        BukkitTask shatterTask = plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            applyCollapsedAngle(ids, face, height, Math.PI * 0.5, rodLength);
            Location burst = ladder.footLoc.clone().add(
                    face.getDirection().multiply(rodLength * 0.45)).add(0, 0.3, 0);
            if (world != null) {
                world.playSound(burst, Sound.ENTITY_ZOMBIE_BREAK_WOODEN_DOOR, SoundCategory.BLOCKS, 1.0f, 0.7f);
                world.playSound(burst, Sound.BLOCK_WOOD_BREAK, SoundCategory.BLOCKS, 1.05f, 0.55f);
                world.playSound(burst, Sound.BLOCK_SCAFFOLDING_BREAK, SoundCategory.BLOCKS, 0.95f, 0.8f);
                world.spawnParticle(Particle.BLOCK, burst, 55, 0.7, 0.35, 0.7, 0.08, WOOD_FX);
                world.spawnParticle(Particle.CLOUD, burst, 18, 0.55, 0.25, 0.55, 0.03);
                world.spawnParticle(Particle.CRIT, burst, 20, 0.5, 0.3, 0.5, 0.2);
            }

            for (UUID id : ids) {
                ItemDisplay display = findDisplay(id);
                if (display == null || !display.isValid()) {
                    continue;
                }
                Transformation cur = display.getTransformation();
                float scatterX = (rng.nextFloat() - 0.5f) * 1.6f;
                float scatterY = 0.2f + rng.nextFloat() * 0.7f;
                float scatterZ = (rng.nextFloat() - 0.5f) * 1.6f;
                scatterX += face.getModX() * (0.4f + rng.nextFloat() * 0.5f);
                scatterZ += face.getModZ() * (0.4f + rng.nextFloat() * 0.5f);
                Vector3f trans = new Vector3f(cur.getTranslation()).add(scatterX, scatterY, scatterZ);
                Quaternionf spin = new Quaternionf(cur.getLeftRotation())
                        .rotateLocalZ((float) Math.toRadians((rng.nextFloat() - 0.5f) * 180f))
                        .rotateLocalX((float) Math.toRadians((rng.nextFloat() - 0.5f) * 140f));
                display.setInterpolationDelay(0);
                display.setInterpolationDuration(0);
                display.setTransformation(cur);
                display.setInterpolationDuration(COLLAPSE_BREAK_TICKS);
                display.setTransformation(new Transformation(
                        trans,
                        spin,
                        new Vector3f(0.06f, 0.06f, 0.06f),
                        new Quaternionf()
                ));
            }

            BukkitTask despawn = plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                for (UUID id : ids) {
                    ItemDisplay d = findDisplay(id);
                    if (d != null && d.isValid()) {
                        Location puff = d.getLocation();
                        if (puff.getWorld() != null) {
                            puff.getWorld().spawnParticle(Particle.BLOCK, puff.add(0, 0.1, 0),
                                    6, 0.12, 0.08, 0.12, 0.02, WOOD_FX);
                        }
                        d.remove();
                    }
                    ownerByDisplay.remove(id);
                    ladderByEntity.remove(id);
                }
                Interaction hitbox = findHitbox(ladder.hitboxId);
                if (hitbox != null && hitbox.isValid()) {
                    hitbox.remove();
                }
                Interaction kick = findHitbox(ladder.kickHitboxId);
                if (kick != null && kick.isValid()) {
                    kick.remove();
                }
                ownerByHitbox.remove(ladder.hitboxId);
                ownerByHitbox.remove(ladder.kickHitboxId);
                ladderByEntity.remove(ladder.hitboxId);
                ladderByEntity.remove(ladder.kickHitboxId);
            }, COLLAPSE_BREAK_TICKS);
            collapseTasks.add(despawn);
        }, bounceTicks);
        collapseTasks.add(shatterTask);
    }

    /**
     * Tip↔floor contact: ω ← −e·ω, free flight uses the same rod equation with light damping.
     * Duration is whatever the physics needs to settle (sampled at 20 Hz).
     */
    private static BounceSim buildBounceAngleCurve(double rodLength, double impactOmega) {
        double L = Math.max(3.0, rodLength);
        double k = 3.0 * COLLAPSE_G / (2.0 * L);
        double damp = 1.35;
        double alpha = Math.PI * 0.5;
        // First contact: reverse impact speed by restitution (tip lifts off).
        double omega = -COLLAPSE_RESTITUTION * Math.max(1.2, Math.abs(impactOmega));
        double dt = 0.0005;
        double nextSample = COLLAPSE_SAMPLE_DT;
        double t = 0.0;
        java.util.ArrayList<Double> samples = new java.util.ArrayList<>(128);
        java.util.HashSet<Integer> hitTicks = new java.util.HashSet<>();
        samples.add(alpha);
        int steps = 0;
        int bounceCount = 0;
        while (t < COLLAPSE_SIM_MAX_SECONDS && bounceCount < 24) {
            if (alpha >= Math.PI * 0.5 - 1e-4 && omega > 0.0) {
                alpha = Math.PI * 0.5;
                omega = -COLLAPSE_RESTITUTION * omega;
                bounceCount++;
                int tick = (int) Math.round(t / COLLAPSE_SAMPLE_DT);
                if (tick > 0) {
                    hitTicks.add(tick);
                }
                if (Math.abs(omega) < COLLAPSE_BOUNCE_OMEGA_MIN) {
                    break;
                }
            }
            double acc = k * Math.sin(alpha) - damp * omega;
            omega += acc * dt;
            alpha += omega * dt;
            if (alpha > Math.PI * 0.5) {
                alpha = Math.PI * 0.5;
            }
            // Don't fold back through upright during bounce settle (open-ground side only).
            if (alpha < 0.08) {
                alpha = 0.08;
                if (omega < 0.0) {
                    omega = -omega * 0.25;
                }
            }
            t += dt;
            steps++;
            if (t >= nextSample) {
                samples.add(alpha);
                nextSample += COLLAPSE_SAMPLE_DT;
            }
            // Settled flat with almost no motion.
            if (alpha > Math.PI * 0.5 - 0.02 && Math.abs(omega) < COLLAPSE_BOUNCE_OMEGA_MIN * 0.5) {
                break;
            }
            if (steps > 200_000) {
                break;
            }
        }
        samples.add(Math.PI * 0.5);
        double[] curve = new double[samples.size()];
        for (int i = 0; i < samples.size(); i++) {
            curve[i] = samples.get(i);
        }
        return new BounceSim(curve, hitTicks);
    }

    private record BounceSim(double[] alphas, java.util.Set<Integer> hitTicks) {
    }

    /** Stop climb/kick/timer; displays may still animate. */
    private void detachGameplay(DeployedLadder ladder) {
        if (ladder.task != null) {
            ladder.task.cancel();
            ladder.task = null;
        }
        // Cancel kick channels aimed at this ladder
        for (Map.Entry<UUID, KickChannel> entry : List.copyOf(kickChannels.entrySet())) {
            if (entry.getValue().ladder == ladder) {
                kickChannels.remove(entry.getKey(), entry.getValue());
            }
        }
        ownerByHitbox.remove(ladder.hitboxId);
        ownerByHitbox.remove(ladder.kickHitboxId);
        ladderByEntity.remove(ladder.hitboxId);
        ladderByEntity.remove(ladder.kickHitboxId);
        for (UUID id : ladder.displayIds) {
            ladderByEntity.remove(id);
            // keep ownerByDisplay until despawn so clearAll can still find them if needed
        }
        for (UUID id : Set.copyOf(climbingOn.keySet())) {
            if (climbingOn.get(id) == ladder) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) {
                    leaveClimb(p);
                } else {
                    climbingOn.remove(id);
                    climbingNow.remove(id);
                    climbProgress.remove(id);
                }
            }
        }
        Interaction hitbox = findHitbox(ladder.hitboxId);
        if (hitbox != null && hitbox.isValid()) {
            hitbox.remove();
        }
        Interaction kick = findHitbox(ladder.kickHitboxId);
        if (kick != null && kick.isValid()) {
            kick.remove();
        }
    }

    private void removeLadder(DeployedLadder ladder, boolean returnItem) {
        removeLadder(ladder, returnItem, true);
    }

    private void removeLadder(DeployedLadder ladder, boolean returnItem, boolean notifyOwner) {
        if (ladder == null) {
            return;
        }
        ladder.collapsing = true;
        if (ladder.task != null) {
            ladder.task.cancel();
            ladder.task = null;
        }
        ownerByHitbox.remove(ladder.hitboxId);
        ownerByHitbox.remove(ladder.kickHitboxId);
        ladderByEntity.remove(ladder.hitboxId);
        ladderByEntity.remove(ladder.kickHitboxId);
        for (UUID id : Set.copyOf(climbingOn.keySet())) {
            if (climbingOn.get(id) == ladder) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) {
                    leaveClimb(p);
                } else {
                    climbingOn.remove(id);
                    climbingNow.remove(id);
                    climbProgress.remove(id);
                }
            }
        }

        Location fx = ladder.footLoc;
        for (UUID id : ladder.displayIds) {
            ownerByDisplay.remove(id);
            ladderByEntity.remove(id);
            ItemDisplay display = findDisplay(id);
            if (display != null && display.isValid()) {
                fx = display.getLocation();
                display.remove();
            }
        }
        Interaction hitbox = findHitbox(ladder.hitboxId);
        if (hitbox != null && hitbox.isValid()) {
            hitbox.remove();
        }
        Interaction kick = findHitbox(ladder.kickHitboxId);
        if (kick != null && kick.isValid()) {
            kick.remove();
        }
        World world = fx.getWorld();
        if (world != null) {
            if (returnItem) {
                playRetrieveFx(world, ladder.footLoc);
            } else {
                playCollapseFx(world, ladder.footLoc, ladder.topLoc);
            }
        }
        if (!notifyOwner) {
            return;
        }
        Player owner = Bukkit.getPlayer(ladder.ownerId);
        if (returnItem) {
            if (owner != null && owner.isOnline()) {
                ItemStack item = siegeService.getItems().createSiegeLadder(ladder.tierId);
                Map<Integer, ItemStack> overflow = owner.getInventory().addItem(item);
                for (ItemStack drop : overflow.values()) {
                    owner.getWorld().dropItemNaturally(owner.getLocation(), drop);
                }
                SiegeFeedback.success(owner, SiegeFeedback.line(SiegeFeedback.SUCCESS, SiegeFeedback.label("Siege Ladder"), SiegeFeedback.plain(" retrieved.", SiegeFeedback.SUCCESS)));
            }
        } else if (owner != null && owner.isOnline()) {
            SiegeFeedback.warn(owner, SiegeFeedback.line(SiegeFeedback.WARN, SiegeFeedback.label("Siege Ladder"), SiegeFeedback.plain(" collapsed.", SiegeFeedback.WARN)));
        }
    }

    private void playPlantRaiseFx(World world, Location foot, int height) {
        world.playSound(foot, Sound.BLOCK_WOOD_PLACE, SoundCategory.BLOCKS, 1.05f, 0.7f);
        world.playSound(foot, Sound.BLOCK_WOODEN_DOOR_OPEN, SoundCategory.BLOCKS, 0.55f, 0.55f);
        world.playSound(foot, Sound.ITEM_ARMOR_EQUIP_GENERIC, SoundCategory.BLOCKS, 0.55f, 0.55f);
        world.spawnParticle(Particle.BLOCK, foot.clone().add(0, 0.2, 0),
                28, 0.35, 0.2, 0.35, 0.03, WOOD_FX);
        world.spawnParticle(Particle.CLOUD, foot.clone().add(0, 0.4, 0),
                8, 0.25, 0.2, 0.25, 0.02);
        for (int y = 1; y <= height; y++) {
            Location rung = foot.clone().add(0, y, 0);
            world.spawnParticle(Particle.BLOCK, rung, 4, 0.15, 0.08, 0.15, 0.01, WOOD_FX);
        }
    }

    private void playLeanStartFx(World world, Location foot, Location tip) {
        world.playSound(foot, Sound.BLOCK_WOODEN_DOOR_CLOSE, SoundCategory.BLOCKS, 0.85f, 0.4f);
        world.playSound(foot, Sound.BLOCK_FENCE_GATE_CLOSE, SoundCategory.BLOCKS, 0.7f, 0.45f);
        world.playSound(foot, Sound.BLOCK_SCAFFOLDING_PLACE, SoundCategory.BLOCKS, 0.85f, 0.55f);
        world.playSound(midpoint(foot, tip), Sound.BLOCK_WOOD_HIT, SoundCategory.BLOCKS, 0.55f, 0.55f);
        world.spawnParticle(Particle.CLOUD, midpoint(foot, tip), 10, 0.3, 0.5, 0.3, 0.02);
    }

    /** Creaking wood as the ladder leans in (pitch drops toward impact). */
    private void playLeanCreakFx(World world, Location at, double progress) {
        float t = (float) Math.max(0.0, Math.min(1.0, progress));
        float pitch = 0.75f - t * 0.35f;
        world.playSound(at, Sound.BLOCK_WOODEN_DOOR_CLOSE, SoundCategory.BLOCKS, 0.45f, pitch);
        world.playSound(at, Sound.BLOCK_WOOD_HIT, SoundCategory.BLOCKS, 0.35f, pitch * 0.85f);
        if (t > 0.45f) {
            world.playSound(at, Sound.BLOCK_FENCE_GATE_CLOSE, SoundCategory.BLOCKS, 0.3f, pitch * 0.9f);
        }
    }

    private void playLeanImpactFx(World world, Location tip, Location foot) {
        world.playSound(tip, Sound.BLOCK_WOOD_PLACE, SoundCategory.BLOCKS, 1.1f, 0.5f);
        world.playSound(tip, Sound.BLOCK_WOODEN_DOOR_CLOSE, SoundCategory.BLOCKS, 0.9f, 0.35f);
        world.playSound(tip, Sound.BLOCK_ANVIL_LAND, SoundCategory.BLOCKS, 0.25f, 1.6f);
        world.playSound(foot, Sound.BLOCK_SCAFFOLDING_HIT, SoundCategory.BLOCKS, 0.7f, 0.8f);
        world.spawnParticle(Particle.BLOCK, tip.clone().add(0, -0.2, 0),
                22, 0.3, 0.25, 0.3, 0.04, WOOD_FX);
        world.spawnParticle(Particle.CRIT, tip, 12, 0.25, 0.2, 0.25, 0.15);
        world.spawnParticle(Particle.CLOUD, tip, 6, 0.2, 0.15, 0.2, 0.02);
    }

    private void playClimbStepFx(World world, Location at, boolean climbingUp) {
        float pitch = climbingUp ? 1.15f : 0.85f;
        world.playSound(at, Sound.BLOCK_LADDER_STEP, SoundCategory.PLAYERS, 0.45f, pitch);
        world.playSound(at, Sound.BLOCK_WOOD_STEP, SoundCategory.PLAYERS, 0.25f, pitch * 0.9f);
        world.spawnParticle(Particle.BLOCK, at.clone().add(0, 0.1, 0),
                3, 0.12, 0.05, 0.12, 0.01, WOOD_FX);
    }

    /** First grab onto the ladder. */
    private void playMountFx(World world, Location at) {
        world.playSound(at, Sound.BLOCK_LADDER_STEP, SoundCategory.PLAYERS, 0.85f, 0.75f);
        world.playSound(at, Sound.BLOCK_WOOD_HIT, SoundCategory.PLAYERS, 0.55f, 1.05f);
        world.playSound(at, Sound.ITEM_ARMOR_EQUIP_GENERIC, SoundCategory.PLAYERS, 0.45f, 0.85f);
        world.spawnParticle(Particle.BLOCK, at.clone().add(0, 0.35, 0),
                8, 0.18, 0.2, 0.18, 0.02, WOOD_FX);
        world.spawnParticle(Particle.CLOUD, at.clone().add(0, 0.4, 0), 4, 0.15, 0.1, 0.15, 0.02);
    }

    private void playHopFx(World world, Location at) {
        world.playSound(at, Sound.ENTITY_PLAYER_ATTACK_WEAK, SoundCategory.PLAYERS, 0.55f, 0.9f);
        world.playSound(at, Sound.BLOCK_WOOD_HIT, SoundCategory.PLAYERS, 0.5f, 1.2f);
        world.spawnParticle(Particle.CLOUD, at.clone().add(0, 0.5, 0), 8, 0.2, 0.15, 0.2, 0.03);
        world.spawnParticle(Particle.CRIT, at.clone().add(0, 0.6, 0), 6, 0.15, 0.2, 0.15, 0.05);
    }

    private void playJumpOffFx(World world, Location at) {
        world.playSound(at, Sound.ENTITY_PLAYER_ATTACK_SWEEP, SoundCategory.PLAYERS, 0.4f, 0.8f);
        world.playSound(at, Sound.BLOCK_WOOD_HIT, SoundCategory.PLAYERS, 0.35f, 1.4f);
        world.spawnParticle(Particle.CLOUD, at.clone().add(0, 0.4, 0), 6, 0.2, 0.12, 0.2, 0.04);
    }

    private void playRetrieveFx(World world, Location foot) {
        world.playSound(foot, Sound.BLOCK_WOOD_BREAK, SoundCategory.BLOCKS, 0.7f, 1.2f);
        world.playSound(foot, Sound.ITEM_ARMOR_EQUIP_GENERIC, SoundCategory.BLOCKS, 0.5f, 1.1f);
        world.spawnParticle(Particle.BLOCK, foot.clone().add(0, 0.8, 0),
                24, 0.35, 0.7, 0.35, 0.03, WOOD_FX);
        world.spawnParticle(Particle.CLOUD, foot.clone().add(0, 1.0, 0), 8, 0.25, 0.4, 0.25, 0.02);
    }

    private void playCollapseFx(World world, Location foot, Location tip) {
        Location mid = midpoint(foot, tip);
        world.playSound(mid, Sound.BLOCK_WOOD_BREAK, SoundCategory.BLOCKS, 1.0f, 0.7f);
        world.playSound(foot, Sound.BLOCK_SCAFFOLDING_BREAK, SoundCategory.BLOCKS, 0.9f, 0.75f);
        world.playSound(tip, Sound.BLOCK_WOOD_HIT, SoundCategory.BLOCKS, 0.6f, 0.55f);
        world.spawnParticle(Particle.BLOCK, mid, 36, 0.4, 1.2, 0.4, 0.05, WOOD_FX);
        world.spawnParticle(Particle.CLOUD, mid, 14, 0.35, 0.9, 0.35, 0.03);
        world.spawnParticle(Particle.BLOCK, tip, 12, 0.25, 0.25, 0.25, 0.03, WOOD_FX);
        world.spawnParticle(Particle.BLOCK, foot.clone().add(0, 0.3, 0),
                16, 0.3, 0.2, 0.3, 0.03, WOOD_FX);
    }

    /**
     * Ladder height from wall column:
     * - Gaps in the wall are OK — tip leans on the highest reachable solid within max.
     * - Climb needs clear air beside the wall from the foot up to that tip.
     * - Solid floor at the base is allowed (not treated as a blockage).
     */
    private int resolveHeight(Block wall, BlockFace face) {
        int max = Math.min(MAX_HEIGHT, siegeService.getConfig().getSiegeLadderHeight());
        if (wall == null || face == null || !isValidSupport(wall)) {
            return 0;
        }

        int bestHeight = 0;
        for (int y = 0; y < max; y++) {
            if (!isValidSupport(wall.getRelative(0, y, 0))) {
                continue; // gap in wall — keep looking higher
            }
            int candidate = y + 1; // tip on top of this block
            if (!isClimbAirClear(wall, face, candidate)) {
                // Blocked beside below this tip — no higher tip can work either
                break;
            }
            bestHeight = candidate;
        }
        return bestHeight;
    }

    /** Clear air beside the wall for climb segments {@code [0, height)}. */
    private boolean isClimbAirClear(Block wall, BlockFace face, int height) {
        for (int y = 0; y < height; y++) {
            Block beside = wall.getRelative(face.getModX(), y, face.getModZ());
            if (isClear(beside)) {
                continue;
            }
            // Flush floor against the base is optional — allowed if present, not required
            if (y == 0 && beside.getType().isSolid()) {
                continue;
            }
            return false;
        }
        return true;
    }

    /** How many solid wall blocks exist within max height (gaps ignored). */
    private int countWallSolids(Block wall) {
        int max = Math.min(MAX_HEIGHT, siegeService.getConfig().getSiegeLadderHeight());
        if (wall == null) {
            return 0;
        }
        int n = 0;
        for (int y = 0; y < max; y++) {
            if (isValidSupport(wall.getRelative(0, y, 0))) {
                n++;
            }
        }
        return n;
    }

    /** Climb/mount tip flush against the wall face at wall-top height (no overhang). */
    private Location tipLocation(Block wall, BlockFace face, int height) {
        return wall.getLocation().add(0.5, Math.max(MIN_HEIGHT, height), 0.5)
                .add(face.getDirection().multiply(TIP_OUT));
    }

    /**
     * Resolve foot by walking down the Polybius lean line from the tip.
     * Solid floor is required only where the lean hits the ground (footing) —
     * never under or beside the wall column.
     */
    private FootingResult resolveFooting(PlantSite site) {
        if (site == null || site.wall() == null || site.face() == null) {
            return null;
        }
        Block wall = site.wall();
        BlockFace face = site.face();
        if (wall.getWorld() == null) {
            return null;
        }
        int maxH = Math.min(MAX_HEIGHT, siegeService.getConfig().getSiegeLadderHeight());
        int wallH = resolveHeight(wall, face);
        if (wallH < MIN_HEIGHT) {
            return null;
        }

        // Prefer tall tip; for each tip try short spans first (near/high floors),
        // then extend outward/down if the ideal lean has no footing yet.
        for (int tipHeight = Math.min(wallH, maxH); tipHeight >= MIN_HEIGHT; tipHeight--) {
            if (!isValidSupport(wall.getRelative(0, tipHeight - 1, 0))) {
                continue;
            }
            int tipWorldY = wall.getY() + tipHeight;
            for (int span = MIN_LADDER_SPAN; span <= maxH; span++) {
                // Feet stand in this cell; solid floor is directly under it (lean-line bottom)
                int footY = tipWorldY - span;
                double leanOut = TIP_OUT + span * LEAN_PER_HEIGHT;
                Location foot = tryStandAtLeanFooting(wall, face, leanOut, footY);
                if (foot == null) {
                    continue;
                }
                if (!isLeanPathClearForFoot(wall, face, foot, tipHeight)) {
                    continue;
                }
                return new FootingResult(foot, tipHeight, span);
            }
        }
        return null;
    }

    /**
     * Solid floor only at lean-line footing: clear cell at {@code footY}, solid under it.
     * Never uses the wall column.
     */
    private Location tryStandAtLeanFooting(Block wall, BlockFace face, double leanOut, int footY) {
        if (wall == null || face == null || wall.getWorld() == null || leanOut < 1.0) {
            return null;
        }
        World world = wall.getWorld();
        double x = wall.getX() + 0.5 + face.getModX() * leanOut;
        double z = wall.getZ() + 0.5 + face.getModZ() * leanOut;
        int bx = Location.locToBlock(x);
        int bz = Location.locToBlock(z);
        if (bx == wall.getX() && bz == wall.getZ()) {
            return null;
        }
        Block at = world.getBlockAt(bx, footY, bz);
        if (!isClear(at)) {
            return null;
        }
        Block under = at.getRelative(BlockFace.DOWN);
        if (!under.getType().isSolid()) {
            return null;
        }
        if (under.getX() == wall.getX() && under.getZ() == wall.getZ()) {
            return null;
        }
        Location foot = new Location(world, x, under.getY() + 1.0, z);
        foot.setYaw(0f);
        foot.setPitch(0f);
        return foot;
    }

    /**
     * Foot at Polybius lean-line bottom. Requires solid floor there only (not under the wall).
     */
    private Location resolveFootLocation(PlantSite site, int height) {
        FootingResult result = resolveFooting(site);
        if (result != null) {
            return result.foot().clone();
        }
        Block wall = site.wall();
        BlockFace face = site.face();
        Location foot = footLocation(wall, face, height);
        foot.setY(wall.getY() + 0.02);
        return foot;
    }

    private Location footLocation(Block wall, BlockFace face, int height) {
        return wall.getLocation().add(0.5, 0.02, 0.5)
                .add(face.getDirection().multiply(leanOutForHeight(height)));
    }

    /** Foot distance from wall center — grows with ladder height (Polybius ~30° from vertical). */
    public static double leanOutForHeight(int height) {
        int h = Math.max(MIN_HEIGHT, Math.min(MAX_HEIGHT, height));
        return TIP_OUT + h * LEAN_PER_HEIGHT;
    }

    /**
     * Clear air along the lean from footing to wall tip.
     * Solid is allowed only at the footing (lean-line bottom), not under the wall.
     */
    private boolean isLeanPathClearForFoot(Block wall, BlockFace face, Location foot, int tipHeight) {
        if (wall == null || face == null || foot == null || tipHeight < MIN_HEIGHT) {
            return false;
        }
        Location tip = tipLocation(wall, face, tipHeight);
        Vector delta = tip.toVector().subtract(foot.toVector());
        int samples = Math.max(8, (int) Math.ceil(delta.length() * 2));
        for (int i = 1; i < samples; i++) {
            double t = i / (double) samples;
            Location p = foot.clone().add(delta.clone().multiply(t));
            Block b = p.getBlock();
            if (isClear(b)) {
                continue;
            }
            // Solid only OK at the footing end of the lean
            if (p.distanceSquared(foot) <= 1.15 * 1.15 && b.getType().isSolid()) {
                continue;
            }
            // Tip against wall column is expected
            if (b.getX() == wall.getX() && b.getZ() == wall.getZ()) {
                continue;
            }
            return false;
        }
        return true;
    }

    private boolean isLeanPathClear(Block wall, BlockFace face, int height) {
        Location foot = footLocation(wall, face, height);
        foot.setY(wall.getY() + 0.02);
        return isLeanPathClearForFoot(wall, face, foot, height);
    }

    private record FootingResult(Location foot, int tipHeight, int height) {
    }

    private static Location midpoint(Location a, Location b) {
        return new Location(
                a.getWorld(),
                (a.getX() + b.getX()) * 0.5,
                (a.getY() + b.getY()) * 0.5,
                (a.getZ() + b.getZ()) * 0.5
        );
    }

    /**
     * Preview/icon transform (single model). World placement uses {@link #segmentTransformation}.
     */
    public Transformation leanTransformation(BlockFace wallFace, int height) {
        float h = Math.max((float) MIN_HEIGHT, Math.min((float) MAX_HEIGHT, height));
        float scale = h / MODEL_BLOCKS;
        double leanOut = leanOutForHeight(height);
        double leanIn = leanOut - TIP_OUT;
        Vector tip = wallFace.getDirection().clone().multiply(-leanIn);
        tip.setY(h);
        Quaternionf rot = rotationFacingWall(wallFace, tip);
        Vector3f axis = new Vector3f((float) tip.getX(), (float) tip.getY(), (float) tip.getZ()).normalize();
        Vector3f lift = new Vector3f(axis).mul(h * 0.5f);
        return new Transformation(
                lift,
                rot,
                new Vector3f(scale, scale, scale),
                new Quaternionf()
        );
    }

    /**
     * One segment transform. Preview still parents to foot; translation is along the lean in world space.
     */
    public Transformation segmentTransformation(BlockFace face, Vector tipRel, int height, int index) {
        double slant = tipRel.length();
        if (slant < 1.0e-4) {
            return new Transformation(
                    new Vector3f(0f, index + 0.5f, 0f),
                    new Quaternionf(),
                    new Vector3f(1f, 1f, 1f),
                    new Quaternionf()
            );
        }
        float along = (float) (slant / Math.max(1, height));
        Vector3f axis = new Vector3f(
                (float) tipRel.getX(),
                (float) tipRel.getY(),
                (float) tipRel.getZ()
        ).normalize();
        Quaternionf rot = rotationFacingWall(face, tipRel);
        // Offset along lean in world space (translation is not rotated by leftRotation)
        Vector3f local = new Vector3f(axis).mul((index + 0.5f) * along);
        return new Transformation(
                local,
                rot,
                new Vector3f(1f, along, 1f),
                new Quaternionf()
        );
    }

    /**
     * Keep ladder width horizontal along the wall for every cardinal face.
     * Model: +Y up the rails, +X width, +Z thickness toward the player (outward).
     */
    private static Quaternionf rotationFacingWall(BlockFace face, Vector tipRel) {
        Vector3f lean = new Vector3f(
                (float) tipRel.getX(),
                (float) tipRel.getY(),
                (float) tipRel.getZ()
        );
        if (lean.lengthSquared() < 1.0e-10f) {
            return new Quaternionf();
        }
        lean.normalize();

        Vector3f outward = new Vector3f(face.getModX(), 0f, face.getModZ());
        if (outward.lengthSquared() < 1.0e-10f) {
            return new Quaternionf().rotationTo(new Vector3f(0f, 1f, 0f), lean);
        }
        outward.normalize();

        // Width along the wall (horizontal)
        Vector3f width = new Vector3f(0f, 1f, 0f).cross(outward);
        if (width.lengthSquared() < 1.0e-10f) {
            width.set(1f, 0f, 0f);
        }
        width.normalize();
        // Keep width perpendicular to lean
        width.sub(new Vector3f(lean).mul(lean.dot(width)));
        if (width.lengthSquared() < 1.0e-10f) {
            width.set(outward).cross(lean);
        }
        width.normalize();

        Vector3f thickness = new Vector3f(width).cross(lean).normalize();
        // +Z (thickness) should face the player / air side
        if (thickness.dot(outward) < 0f) {
            width.mul(-1f);
            thickness.mul(-1f);
        }

        // Columns = where model +X, +Y, +Z go in world
        Matrix3f basis = new Matrix3f().set(width, lean, thickness);
        return new Quaternionf().setFromNormalized(basis);
    }



    private boolean isValidSupport(Block support) {
        if (support == null || support.getType().isAir() || !support.getType().isSolid()) {
            return false;
        }
        if (siegeService.findCoreBlock(support).isPresent()) {
            return false;
        }
        return !siegeService.getConfig().isWorldIndestructible(support.getType());
    }

    private static boolean isClear(Block block) {
        return block != null && (block.getType().isAir() || block.isReplaceable());
    }

    private static BlockFace normalizeVerticalFace(BlockFace hitFace) {
        if (hitFace == null || hitFace == BlockFace.SELF
                || hitFace == BlockFace.UP || hitFace == BlockFace.DOWN) {
            return null;
        }
        if (!hitFace.isCartesian()) {
            return null;
        }
        return hitFace;
    }

    private ItemDisplay findDisplay(UUID id) {
        if (id == null) {
            return null;
        }
        var entity = Bukkit.getEntity(id);
        return entity instanceof ItemDisplay d ? d : null;
    }

    private Interaction findHitbox(UUID id) {
        if (id == null) {
            return null;
        }
        var entity = Bukkit.getEntity(id);
        return entity instanceof Interaction i ? i : null;
    }

    private void tryRetrieve(Player player, DeployedLadder ladder) {
        if (player == null || ladder == null) {
            return;
        }
        if (!player.getUniqueId().equals(ladder.ownerId)) {
            SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.plain("Only the planter can retrieve this ", SiegeFeedback.DENY), SiegeFeedback.label("Siege Ladder"), SiegeFeedback.plain(".", SiegeFeedback.DENY)));
            return;
        }
        if (!player.isSneaking()) {
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT, SiegeFeedback.action("Sneak + left-click"), SiegeFeedback.plain(" the ladder foot to retrieve it.")));
            return;
        }
        if (isTracked(ladder)) {
            finish(ladder, true);
        }
    }

    private boolean isClaimMemberAtLadder(Player player, DeployedLadder ladder) {
        if (player == null || ladder == null || ladder.wallLoc == null || ladder.wallLoc.getWorld() == null) {
            return false;
        }
        Optional<SiegeCore> claim = siegeService.findClaimAt(ladder.wallLoc.getBlock());
        return claim.isPresent() && siegeService.isMember(claim.get(), player.getUniqueId());
    }

    private void damageLadder(DeployedLadder ladder, double rawDamage, Player attacker) {
        if (ladder == null || !isTracked(ladder)) {
            return;
        }
        int amount = Math.max(1, (int) Math.ceil(rawDamage));
        ladder.hp = Math.max(0, ladder.hp - amount);
        World world = ladder.footLoc.getWorld();
        if (world != null) {
            world.playSound(ladder.footLoc, Sound.BLOCK_WOOD_HIT, SoundCategory.BLOCKS, 0.85f, 0.85f);
            world.spawnParticle(Particle.BLOCK, ladder.footLoc.clone().add(0, 0.6, 0),
                    10, 0.2, 0.25, 0.2, 0.02, WOOD_FX);
        }
        if (attacker != null) {
            SiegeFeedback.softHint(attacker, SiegeFeedback.line(SiegeFeedback.HINT,
                    SiegeFeedback.label("Siege Ladder"),
                    SiegeFeedback.plain(" "),
                    SiegeFeedback.value(ladder.hp + "/" + ladder.maxHp),
                    SiegeFeedback.plain(" HP")));
        }
        if (ladder.hp <= 0) {
            finish(ladder, false);
            if (attacker != null) {
                SiegeFeedback.success(attacker, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                        SiegeFeedback.label("Siege Ladder"),
                        SiegeFeedback.plain(" destroyed.", SiegeFeedback.SUCCESS)));
            }
        }
    }

    private void pulseKickChannel(Player player, DeployedLadder ladder) {
        if (player == null || ladder == null || !isTracked(ladder)) {
            return;
        }
        if (!isClaimMemberAtLadder(player, ladder)) {
            SiegeFeedback.denyMessage(player, "Only claim members can kick this ladder (or just damage its HP).");
            return;
        }
        long now = System.currentTimeMillis();
        KickChannel existing = kickChannels.get(player.getUniqueId());
        if (existing == null || existing.ladder != ladder) {
            kickChannels.put(player.getUniqueId(), new KickChannel(ladder, now, now));
            SiegeFeedback.info(player, SiegeFeedback.line(SiegeFeedback.INFO,
                    SiegeFeedback.plain("Kicking ", SiegeFeedback.INFO),
                    SiegeFeedback.label("Siege Ladder"),
                    SiegeFeedback.plain(" from the top — hold right-click…", SiegeFeedback.INFO)));
        } else {
            existing.lastPulseMs = now;
        }
    }

    private void tickKickChannels() {
        long now = System.currentTimeMillis();
        long need = siegeService.getConfig().getSiegeLadderKickChannelMillis();
        long holdTimeout = 450L;
        for (Map.Entry<UUID, KickChannel> entry : List.copyOf(kickChannels.entrySet())) {
            UUID playerId = entry.getKey();
            KickChannel channel = entry.getValue();
            Player player = Bukkit.getPlayer(playerId);
            if (player == null || !player.isOnline() || !isTracked(channel.ladder)) {
                kickChannels.remove(playerId, channel);
                continue;
            }
            if (now - channel.lastPulseMs > holdTimeout) {
                kickChannels.remove(playerId, channel);
                SiegeFeedback.softHint(player, "Kick cancelled — keep holding right-click at the top.");
                continue;
            }
            double pct = Math.min(1.0, (now - channel.startedMs) / (double) need);
            int bar = (int) Math.round(pct * 10.0);
            String filled = "|".repeat(Math.max(0, bar));
            String empty = ".".repeat(Math.max(0, 10 - bar));
            player.sendActionBar(net.kyori.adventure.text.Component.text(
                    "Kick [" + filled + empty + "] " + (int) Math.round(pct * 100) + "%"));
            if (now - channel.startedMs >= need) {
                kickChannels.remove(playerId, channel);
                if (isTracked(channel.ladder)) {
                    finish(channel.ladder, false);
                    SiegeFeedback.success(player, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                            SiegeFeedback.bold("Kicked", SiegeFeedback.SUCCESS),
                            SiegeFeedback.plain(" the ", SiegeFeedback.SUCCESS),
                            SiegeFeedback.label("Siege Ladder"),
                            SiegeFeedback.plain("!", SiegeFeedback.SUCCESS)));
                    World world = channel.ladder.topLoc.getWorld();
                    if (world != null) {
                        world.playSound(channel.ladder.topLoc, Sound.ENTITY_ZOMBIE_BREAK_WOODEN_DOOR,
                                SoundCategory.BLOCKS, 0.9f, 0.75f);
                    }
                }
            }
        }
    }

    /** Left-click / any damage: planter sneak-retrieve, otherwise HP damage. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHitboxDamage(EntityDamageEvent event) {
        DeployedLadder ladder = ladderByEntity.get(event.getEntity().getUniqueId());
        if (ladder == null) {
            return;
        }
        event.setCancelled(true);
        double amount = Math.max(1.0, event.getFinalDamage());
        Player attacker = null;
        if (event instanceof EntityDamageByEntityEvent by) {
            if (by.getDamager() instanceof Player player) {
                attacker = player;
                if (player.getUniqueId().equals(ladder.ownerId) && player.isSneaking()) {
                    tryRetrieve(player, ladder);
                    return;
                }
                if (player.getUniqueId().equals(ladder.ownerId) && !player.isSneaking()) {
                    SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                            SiegeFeedback.action("Sneak + left-click"),
                            SiegeFeedback.plain(" to retrieve · otherwise you damage your own ladder.")));
                }
            } else if (by.getDamager() instanceof Projectile projectile) {
                ProjectileSource src = projectile.getShooter();
                if (src instanceof Player player) {
                    attacker = player;
                }
            }
        }
        damageLadder(ladder, amount, attacker);
    }

    /** Claim members hold right-click on the top (wall tip) hitbox to kick (5s channel). */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHitboxInteract(PlayerInteractEntityEvent event) {
        DeployedLadder ladder = ladderByEntity.get(event.getRightClicked().getUniqueId());
        if (ladder == null) {
            return;
        }
        event.setCancelled(true);
        UUID clicked = event.getRightClicked().getUniqueId();
        if (ladder.kickHitboxId != null && ladder.kickHitboxId.equals(clicked)) {
            pulseKickChannel(event.getPlayer(), ladder);
            return;
        }
        if (ladder.hitboxId != null && ladder.hitboxId.equals(clicked)
                && isClaimMemberAtLadder(event.getPlayer(), ladder)) {
            SiegeFeedback.softHint(event.getPlayer(), SiegeFeedback.line(SiegeFeedback.HINT,
                    SiegeFeedback.plain("Kick from the ", SiegeFeedback.HINT),
                    SiegeFeedback.action("top of the wall"),
                    SiegeFeedback.plain(" (hold right-click on the ladder tip).", SiegeFeedback.HINT)));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHitboxInteractAt(PlayerInteractAtEntityEvent event) {
        DeployedLadder ladder = ladderByEntity.get(event.getRightClicked().getUniqueId());
        if (ladder == null) {
            return;
        }
        event.setCancelled(true);
        UUID clicked = event.getRightClicked().getUniqueId();
        if (ladder.kickHitboxId != null && ladder.kickHitboxId.equals(clicked)) {
            pulseKickChannel(event.getPlayer(), ladder);
            return;
        }
        if (ladder.hitboxId != null && ladder.hitboxId.equals(clicked)
                && isClaimMemberAtLadder(event.getPlayer(), ladder)) {
            SiegeFeedback.softHint(event.getPlayer(), SiegeFeedback.line(SiegeFeedback.HINT,
                    SiegeFeedback.plain("Kick from the ", SiegeFeedback.HINT),
                    SiegeFeedback.action("top of the wall"),
                    SiegeFeedback.plain(" (hold right-click on the ladder tip).", SiegeFeedback.HINT)));
        }
    }

    /** @param footFloor clicked floor when planting from ground; null for wall-face plant */
    public record PlantSite(Block wall, BlockFace face, Block footFloor) {
    }

    public record LadderPlantPreview(
            boolean valid,
            BlockFace face,
            int height,
            Location footLoc,
            List<Transformation> segmentTransforms,
            ItemStack segmentVisual
    ) {
        static LadderPlantPreview invalid() {
            return new LadderPlantPreview(false, BlockFace.NORTH, 0, null, List.of(), null);
        }

        public boolean isUsable() {
            return footLoc != null
                    && segmentTransforms != null
                    && !segmentTransforms.isEmpty()
                    && segmentVisual != null
                    && height >= MIN_LADDER_SPAN;
        }
    }

    private static final class DeployedLadder {
        final UUID ownerId;
        final BlockFace face;
        final Location wallLoc;
        final Location footLoc;
        final Location topLoc;
        final int height;
        final List<UUID> displayIds;
        final UUID hitboxId;
        final UUID kickHitboxId;
        final String tierId;
        final int maxHp;
        int hp;
        int secondsLeft;
        int tickCounter;
        boolean planting;
        boolean collapsing;
        BukkitTask task;

        DeployedLadder(
                UUID ownerId,
                BlockFace face,
                Location wallLoc,
                Location footLoc,
                Location topLoc,
                int height,
                List<UUID> displayIds,
                UUID hitboxId,
                UUID kickHitboxId,
                int secondsLeft,
                String tierId,
                int hp,
                int maxHp
        ) {
            this.ownerId = ownerId;
            this.face = face;
            this.wallLoc = wallLoc;
            this.footLoc = footLoc;
            this.topLoc = topLoc;
            this.height = height;
            this.displayIds = displayIds;
            this.hitboxId = hitboxId;
            this.kickHitboxId = kickHitboxId;
            this.secondsLeft = secondsLeft;
            this.tierId = tierId == null ? "wood" : tierId;
            this.hp = Math.max(1, hp);
            this.maxHp = Math.max(this.hp, maxHp);
            this.planting = false;
            this.collapsing = false;
        }
    }

    private static final class KickChannel {
        final DeployedLadder ladder;
        final long startedMs;
        long lastPulseMs;

        KickChannel(DeployedLadder ladder, long startedMs, long lastPulseMs) {
            this.ladder = ladder;
            this.startedMs = startedMs;
            this.lastPulseMs = lastPulseMs;
        }
    }
}
