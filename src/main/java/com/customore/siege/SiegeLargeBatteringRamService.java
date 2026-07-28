package com.customore.siege;

import com.customore.CustomOrePlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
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
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Deployable Large Battering Ram: 3×5 footprint (2.5×4.5 visual), continuous-F QTE
 * wind-up, forward hemispherical wall smash with distance-based damage falloff.
 *
 * <p>Swing physics: historical rams slung the log from the shed's ridge beam with TWO
 * chains (front + rear). Equal parallel chains make the log a translating pendulum —
 * it stays horizontal and moves backward/up on the pull, forward/down into the strike.
 * The beam display only TRANSLATES along the chain arc. The two chain displays are
 * separate entities whose TOP (ridge mount) is the rotate point; they lean so their
 * bottoms stay locked to the beam shackles.
 */
public final class SiegeLargeBatteringRamService implements Listener {

    private static final int CMD_FRAME = 5033;
    private static final int CMD_BEAM = 5034;
    private static final int CMD_CHAIN = 5035;
    private static final float FRAME_SCALE = 3.0f;
    private static final float FRAME_CENTER_Y = FRAME_SCALE * 0.5f;
    /**
     * Chain length in blocks — must match the chain model (y 8.0 → 4.2 = 3.8 units)
     * and the ridge→shackle gap (13.4 → 9.6 = 3.8 units).
     */
    private static final float CHAIN_LEN_BLOCKS = 3.8f / 16f * FRAME_SCALE;
    /** Model-space X of the front / rear ridge mounts (model origin is at 8). */
    private static final float CHAIN_MOUNT_X_FRONT = 13.4f;
    private static final float CHAIN_MOUNT_X_REAR = -1.3f;
    /** Model-space Y of the ridge mounts (model origin is at 8). */
    private static final float CHAIN_MOUNT_Y = 13.4f;
    /** Chain swing angles (radians): + = pulled back, − = slammed forward past rest. */
    private static final float MAX_WINDUP_RAD = 1.1f;
    private static final float SLAM_OVERSHOOT_RAD = -0.7f;
    private static final float MOMENTUM_OVERSHOOT_RAD = 0.3f;
    private static final int SLAM_TICKS = 4;
    private static final int RETURN_TICKS = 10;
    private static final int ABORT_TICKS = 8;
    /** Max blocks straight into the wall (center column only) when the face cell is air. */
    private static final int AIM_SEARCH_RADIUS = 2;
    /** Shed shake duration after a slam (ticks). */
    private static final int SHAKE_TICKS = 8;
    private static final Color ARCANE_DUST = Color.fromRGB(86, 226, 214);
    private static final float HITBOX_WIDTH = 3.0f;
    private static final float HITBOX_HEIGHT = FRAME_SCALE;
    private static final double HOLO_ABOVE = HITBOX_HEIGHT + 0.95;
    private static final float HOLO_SCALE = 0.78f;
    private static final Color RANGE_GLOW = Color.fromRGB(160, 255, 170);
    private static final long HINT_PERIOD_TICKS = 20L;
    /** Operate-range disk is centered this many blocks toward the wall (ahead of floor). */
    private static final double OPERATE_CENTER_AHEAD = 1.0;

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final Map<UUID, DeployedLargeRam> byOwner = new ConcurrentHashMap<>();
    private final Map<UUID, DeployedLargeRam> byHitbox = new ConcurrentHashMap<>();
    private BukkitTask tickTask;
    private SiegeCastleGateService castleGateService;

    public SiegeLargeBatteringRamService(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
        startTicks();
    }

    public void setCastleGateService(SiegeCastleGateService castleGateService) {
        this.castleGateService = castleGateService;
    }

    private void startTicks() {
        if (tickTask != null) {
            tickTask.cancel();
        }
        tickTask = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tickAll, 1L, 1L);
    }

    public void clearAll() {
        for (DeployedLargeRam ram : List.copyOf(byOwner.values())) {
            refundAndRemove(null, ram, false);
        }
        byOwner.clear();
        byHitbox.clear();
    }

    public boolean hasActive(UUID ownerId) {
        return ownerId != null && byOwner.containsKey(ownerId);
    }

    /**
     * F belongs to the ram while the owner is in operate range or mid-wind.
     * Hand-swap itself is blocked globally; this only decides QTE ownership vs gate.
     */
    public boolean claimsSwapHands(Player player) {
        DeployedLargeRam ram = player == null ? null : byOwner.get(player.getUniqueId());
        if (ram == null) {
            return false;
        }
        return inOperateRange(player, ram) || ram.state == State.WINDING;
    }

    public Optional<DeployedLargeRam> getOwned(UUID ownerId) {
        return Optional.ofNullable(byOwner.get(ownerId));
    }

    public ItemStack previewFrameItem() {
        return visualPaper(CMD_FRAME);
    }

    public ItemStack previewBeamItem() {
        return visualPaper(CMD_BEAM);
    }

    public ItemStack previewChainItem() {
        return visualPaper(CMD_CHAIN);
    }

    /**
     * Resolve either a direct wall-face click or a ground click in the future ram
     * footprint. Ground placement searches first in the player's yaw direction, then
     * the other cardinals, matching Siege Ladder's floor-to-wall targeting behavior.
     */
    public Optional<LargeRamPlantSite> resolvePlantSite(Player player, Block clicked, BlockFace hitFace) {
        if (clicked == null || clicked.getWorld() == null || hitFace == null
                || clicked.getType().isAir()) {
            // Still allow gate plane via ray from player
            if (player != null && castleGateService != null) {
                Location eye = player.getEyeLocation();
                Optional<SiegeCastleGateService.DeployedGate> gateOpt =
                        castleGateService.findClosedGateHit(eye, eye.clone().add(eye.getDirection().multiply(6)));
                if (gateOpt.isPresent()) {
                    SiegeCastleGateService.DeployedGate g = gateOpt.get();
                    if (!g.open && !g.animating) {
                        Block wall = g.ramPlantWall();
                        if (wall != null) {
                            return Optional.of(new LargeRamPlantSite(wall, g.outward, g.key));
                        }
                    }
                }
            }
            return Optional.empty();
        }
        if (castleGateService != null) {
            Optional<SiegeCastleGateService.DeployedGate> gateOpt =
                    castleGateService.findGateAt(clicked.getLocation().add(0.5, 0.5, 0.5));
            if (gateOpt.isEmpty() && player != null) {
                Location eye = player.getEyeLocation();
                gateOpt = castleGateService.findClosedGateHit(eye, eye.clone().add(eye.getDirection().multiply(6)));
            }
            if (gateOpt.isEmpty() && player != null) {
                gateOpt = castleGateService.findClosedGateLookedAt(player, 6.0);
            }
            if (gateOpt.isPresent()) {
                SiegeCastleGateService.DeployedGate g = gateOpt.get();
                if (g.open || g.animating) {
                    return Optional.empty();
                }
                Block wall = g.ramPlantWall();
                if (wall != null) {
                    return Optional.of(new LargeRamPlantSite(wall, g.outward, g.key));
                }
            }
        }
        BlockFace side = normalizeHorizontal(hitFace);
        if (side != null && clicked.getType().isSolid()) {
            return Optional.of(new LargeRamPlantSite(clicked, side, null));
        }
        if (hitFace != BlockFace.UP || !clicked.getType().isSolid()) {
            // Floor miss — still allow aiming a closed gate from solid ground in front.
            if (player != null && castleGateService != null) {
                Optional<SiegeCastleGateService.DeployedGate> gateOpt =
                        castleGateService.findClosedGateLookedAt(player, 8.0);
                if (gateOpt.isEmpty()) {
                    Location eye = player.getEyeLocation();
                    gateOpt = castleGateService.findClosedGateHit(
                            eye, eye.clone().add(eye.getDirection().multiply(8)));
                }
                if (gateOpt.isPresent()) {
                    SiegeCastleGateService.DeployedGate g = gateOpt.get();
                    Block wall = g.ramPlantWall();
                    if (wall != null) {
                        return Optional.of(new LargeRamPlantSite(wall, g.outward, g.key));
                    }
                }
            }
            return Optional.empty();
        }

        for (BlockFace towardWall : orderedHorizontalFaces(horizontalFacing(player))) {
            for (int distance = 1; distance <= siegeService.getConfig().getLargeRamLength(); distance++) {
                Block wall = clicked.getRelative(towardWall, distance).getRelative(BlockFace.UP);
                if (!wall.getType().isSolid() || wall.getType().isAir()
                        || siegeService.findCoreBlock(wall).isPresent()) {
                    // Opening in front — try gate at this air cell
                    if (castleGateService != null && (wall.getType().isAir() || !wall.getType().isSolid())) {
                        Optional<SiegeCastleGateService.DeployedGate> gateOpt =
                                castleGateService.findGateAt(wall.getLocation().add(0.5, 0.5, 0.5));
                        if (gateOpt.isPresent() && !gateOpt.get().open && !gateOpt.get().animating) {
                            SiegeCastleGateService.DeployedGate g = gateOpt.get();
                            Block gateWall = g.ramPlantWall();
                            if (gateWall != null) {
                                PlantPose pose = buildPose(gateWall, g.outward);
                                if (pose != null && isFootprintFloor(clicked, pose)) {
                                    return Optional.of(new LargeRamPlantSite(gateWall, g.outward, g.key));
                                }
                            }
                        }
                    }
                    continue;
                }
                BlockFace outward = towardWall.getOppositeFace();
                PlantPose pose = buildPose(wall, outward);
                if (pose != null && isFootprintFloor(clicked, pose)) {
                    return Optional.of(new LargeRamPlantSite(wall, outward, null));
                }
            }
        }
        return Optional.empty();
    }

    public Optional<String> denyPlantReason(Player player, Block clicked, BlockFace hitFace) {
        if (player == null || clicked == null || hitFace == null) {
            return Optional.of("Invalid plant.");
        }
        if (hasActive(player.getUniqueId())) {
            return Optional.of("Only one Large Battering Ram at a time — pick it up first.");
        }
        Optional<LargeRamPlantSite> siteOpt = resolvePlantSite(player, clicked, hitFace);
        if (siteOpt.isEmpty()) {
            return Optional.of("Right-click a wall, a closed castle gate, or ground in front of either.");
        }
        LargeRamPlantSite site = siteOpt.get();
        Block wall = site.wall();
        BlockFace outward = site.outward();
        PlantPose pose = buildPose(wall, outward);
        if (pose == null) {
            return Optional.of(site.gateKey() != null
                    ? "Need solid ground in front of the castle gate."
                    : "Need solid ground under the ram.");
        }
        int width = siegeService.getConfig().getLargeRamWidth();
        int length = siegeService.getConfig().getLargeRamLength();
        int height = siegeService.getConfig().getLargeRamHeight();
        int halfW = width / 2;
        int halfL = length / 2;
        for (int along = -halfL; along <= halfL; along++) {
            for (int lat = -halfW; lat <= halfW; lat++) {
                Block floor = pose.floorCenter.getRelative(pose.outward, along).getRelative(pose.lateral, lat);
                Optional<String> cellDeny = denyFootprintCell(floor);
                if (cellDeny.isPresent()) {
                    return cellDeny;
                }
                for (int dy = 1; dy <= height; dy++) {
                    Block air = floor.getRelative(0, dy, 0);
                    if (!air.getType().isAir() && !air.isReplaceable()) {
                        return Optional.of("Need a clear " + width + "×" + length + "×" + height
                                + " space for the Large Battering Ram.");
                    }
                }
            }
        }
        Optional<SiegeCore> claimOpt = siegeService.findClaimAt(pose.floorCenter);
        if (claimOpt.isPresent()) {
            SiegeCore core = claimOpt.get();
            if (core.getState() == CoreState.DECAYED) {
                return Optional.of("This claim has decayed.");
            }
            if (siegeService.isRaidLootChest(core, pose.floorCenter)) {
                return Optional.of("Cannot plant on claim chests.");
            }
        }
        return Optional.empty();
    }

    public LargeRamPlantPreview buildPlantPreview(Player player, Block clicked, BlockFace hitFace) {
        if (player == null || clicked == null || clicked.getWorld() == null || hitFace == null) {
            return LargeRamPlantPreview.invalid();
        }
        Optional<LargeRamPlantSite> siteOpt = resolvePlantSite(player, clicked, hitFace);
        if (siteOpt.isEmpty()) {
            return LargeRamPlantPreview.invalid();
        }
        LargeRamPlantSite site = siteOpt.get();
        Block wall = site.wall();
        BlockFace outward = site.outward();
        boolean valid = denyPlantReason(player, clicked, hitFace).isEmpty();
        PlantPose pose = buildPose(wall, outward);
        if (pose == null) {
            return LargeRamPlantPreview.invalid();
        }
        Location frameLoc = frameLocation(pose);
        Location beamLoc = beamPivotLocation(frameLoc);
        Vector tipDir = pose.inward.getDirection();
        Location[] chainLocs = chainMountLocations(frameLoc, tipDir);
        return new LargeRamPlantPreview(
                valid,
                pose.floorCenter,
                wall,
                pose.outward,
                pose.inward,
                pose.lateral,
                frameLoc,
                beamLoc,
                chainLocs[0],
                chainLocs[1],
                frameTransform(tipDir),
                beamTransform(tipDir, 0f),
                chainTransform(tipDir, 0f),
                tipDir
        );
    }

    public record LargeRamPlantPreview(
            boolean valid,
            Block floorCenter,
            Block wall,
            BlockFace outward,
            BlockFace inward,
            BlockFace lateral,
            Location frameLoc,
            Location beamLoc,
            Location chainFrontLoc,
            Location chainRearLoc,
            Transformation frameTransform,
            Transformation beamTransform,
            Transformation chainTransform,
            Vector tipDirection
    ) {
        static LargeRamPlantPreview invalid() {
            return new LargeRamPlantPreview(false, null, null, null, null, null,
                    null, null, null, null, null, null, null, null);
        }

        boolean isUsable() {
            return floorCenter != null && frameLoc != null && beamLoc != null
                    && chainFrontLoc != null && chainRearLoc != null;
        }
    }

    public boolean deploy(Player player, Block clicked, BlockFace hitFace) {
        if (denyPlantReason(player, clicked, hitFace).isPresent()) {
            return false;
        }
        Optional<LargeRamPlantSite> siteOpt = resolvePlantSite(player, clicked, hitFace);
        if (siteOpt.isEmpty()) {
            return false;
        }
        LargeRamPlantSite site = siteOpt.get();
        Block wall = site.wall();
        BlockFace outward = site.outward();
        PlantPose pose = buildPose(wall, outward);
        if (pose == null || pose.floorCenter.getWorld() == null) {
            return false;
        }
        World world = pose.floorCenter.getWorld();
        Location frameLoc = frameLocation(pose);
        Location beamLoc = beamPivotLocation(frameLoc);
        Vector tipDir = pose.inward.getDirection();

        ItemDisplay frame = world.spawn(frameLoc, ItemDisplay.class, d -> {
            d.setItemStack(visualPaper(CMD_FRAME));
            d.setBillboard(Display.Billboard.FIXED);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(2);
            d.setTeleportDuration(1);
            d.setTransformation(frameTransform(tipDir));
            d.setPersistent(false);
        });

        ItemDisplay beam = world.spawn(beamLoc, ItemDisplay.class, d -> {
            d.setItemStack(visualPaper(CMD_BEAM));
            d.setBillboard(Display.Billboard.FIXED);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(2);
            d.setTeleportDuration(1);
            d.setTransformation(beamTransform(tipDir, 0f));
            d.setPersistent(false);
        });

        Location[] chainLocs = chainMountLocations(frameLoc, tipDir);
        List<ItemDisplay> chains = new ArrayList<>(2);
        for (Location chainLoc : chainLocs) {
            ItemDisplay chain = world.spawn(chainLoc, ItemDisplay.class, d -> {
                d.setItemStack(visualPaper(CMD_CHAIN));
                d.setBillboard(Display.Billboard.FIXED);
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                d.setBrightness(new Display.Brightness(15, 15));
                d.setInterpolationDelay(0);
                d.setInterpolationDuration(2);
                d.setTeleportDuration(1);
                d.setTransformation(chainTransform(tipDir, 0f));
                d.setPersistent(false);
            });
            chains.add(chain);
        }

        List<Interaction> hitboxes = new ArrayList<>(3);
        int length = siegeService.getConfig().getLargeRamLength();
        int halfL = length / 2;
        // Three longitudinal hitboxes: near wall, center, rear
        int[] alongOffsets = {-halfL + 1, 0, halfL - 1};
        Location floorTop = pose.floorCenter.getLocation().add(0.5, 1.0, 0.5);
        for (int along : alongOffsets) {
            Location hbLoc = floorTop.clone().add(pose.outward.getDirection().multiply(along));
            Interaction hitbox = world.spawn(hbLoc, Interaction.class, i -> {
                i.setInteractionWidth(HITBOX_WIDTH);
                i.setInteractionHeight(HITBOX_HEIGHT);
                i.setResponsive(true);
                i.setPersistent(false);
            });
            hitboxes.add(hitbox);
        }

        Location holoLoc = floorTop.clone().add(0, HOLO_ABOVE, 0);
        TextDisplay hologram = world.spawn(holoLoc, TextDisplay.class, d -> {
            d.setPersistent(false);
            d.setBillboard(Display.Billboard.CENTER);
            d.setAlignment(TextDisplay.TextAlignment.CENTER);
            d.setSeeThrough(true);
            d.setShadowed(true);
            d.setBackgroundColor(Color.fromARGB(160, 40, 28, 16));
            d.setTextOpacity((byte) 255);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTransformation(new Transformation(
                    new Vector3f(0f, 0f, 0f),
                    new AxisAngle4f(),
                    new Vector3f(HOLO_SCALE, HOLO_SCALE, HOLO_SCALE),
                    new AxisAngle4f()
            ));
            d.setLineWidth(160);
            d.text(Component.empty());
        });

        DeployedLargeRam ram = new DeployedLargeRam(
                player.getUniqueId(),
                pose.floorCenter,
                wall,
                pose.outward,
                pose.inward,
                pose.lateral,
                tipDir.clone(),
                frame,
                beam,
                chains,
                hitboxes,
                hologram,
                site.gateKey()
        );
        ram.lastNearbyAt = System.currentTimeMillis();
        byOwner.put(player.getUniqueId(), ram);
        for (Interaction hb : hitboxes) {
            byHitbox.put(hb.getUniqueId(), ram);
        }
        playConstructSounds(floorTop);
        updateHologram(ram);
        SiegeFeedback.success(player, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                SiegeFeedback.label("Large Battering Ram"),
                SiegeFeedback.plain(" planted", SiegeFeedback.SUCCESS),
                SiegeFeedback.dash(),
                SiegeFeedback.plain("hold ", SiegeFeedback.SUCCESS),
                SiegeFeedback.action("F"),
                SiegeFeedback.plain(" to strike", SiegeFeedback.SUCCESS)));
        return true;
    }

    public boolean tryPickup(Player player) {
        DeployedLargeRam ram = byOwner.get(player.getUniqueId());
        if (ram == null) {
            return false;
        }
        if (!inOperateRange(player, ram)) {
            SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY,
                    SiegeFeedback.bold("Too far", SiegeFeedback.DENY),
                    SiegeFeedback.plain(" from your Large Battering Ram.", SiegeFeedback.DENY)));
            return true;
        }
        if (ram.state == State.WINDING || ram.state == State.SLAMMING || ram.state == State.RETURNING) {
            SiegeFeedback.denyMessage(player, "Cannot pick up while the ram is swinging.");
            return true;
        }
        refundAndRemove(player, ram, true);
        SiegeFeedback.success(player, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                SiegeFeedback.label("Large Battering Ram"),
                SiegeFeedback.plain(" picked up.", SiegeFeedback.SUCCESS)));
        return true;
    }

    /**
     * Distinct F press advances QTE progress. Holding does nothing extra (each press once).
     * Dedupes Bukkit + PacketEvents double-fires within 2 ticks.
     */
    public boolean tryQtePress(Player player) {
        DeployedLargeRam ram = byOwner.get(player.getUniqueId());
        if (ram == null) {
            return false;
        }
        long nowTick = plugin.getServer().getCurrentTick();
        if (nowTick - ram.lastPressTick < 2) {
            return true;
        }
        ram.lastPressTick = nowTick;

        if (!inOperateRange(player, ram)) {
            SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY,
                    SiegeFeedback.bold("Too far", SiegeFeedback.DENY),
                    SiegeFeedback.plain(" from your Large Battering Ram.", SiegeFeedback.DENY)));
            return true;
        }
        long nowMs = System.currentTimeMillis();
        if (ram.state == State.SLAMMING || ram.state == State.RETURNING || ram.state == State.ABORTING) {
            return true;
        }
        if (nowMs < ram.readyAtMs) {
            return true;
        }

        int pressGain = siegeService.getConfig().getLargeRamQtePressProgressMillis();
        int complete = siegeService.getConfig().getLargeRamQteCompleteMillis();
        if (ram.state != State.WINDING) {
            ram.state = State.WINDING;
            ram.qteProgressMs = 0;
        }
        ram.lastQtePressAt = nowMs;
        ram.qteProgressMs = Math.min(complete, ram.qteProgressMs + pressGain);
        float progress = ram.qteProgressMs / (float) complete;
        ram.targetAngle = MAX_WINDUP_RAD * progress;
        syncBeamPose(ram, 2);
        updateHologram(ram);
        playWindupPress(ram, progress);

        if (ram.qteProgressMs >= complete) {
            beginSlam(ram);
        }
        return true;
    }

    /** Per-press tension feedback: rising ratchet creak + straining chain sparks. */
    private void playWindupPress(DeployedLargeRam ram, float progress) {
        World world = ram.floorCenter == null ? null : ram.floorCenter.getWorld();
        if (world == null) {
            return;
        }
        Location tail = beamWorldPoint(ram, -2.0);
        world.playSound(tail, Sound.BLOCK_CHAIN_PLACE, SoundCategory.BLOCKS,
                0.8f, 0.55f + 0.75f * progress);
        world.playSound(tail, Sound.BLOCK_WOOD_STEP, SoundCategory.BLOCKS,
                0.9f, 0.5f + 0.4f * progress);
        world.spawnParticle(Particle.CRIT, tail, 4 + (int) (8 * progress), 0.35, 0.3, 0.35, 0.08);
        Particle.DustOptions dust = new Particle.DustOptions(ARCANE_DUST, 0.8f + progress);
        for (Location mount : chainMountLocations(frameLocationOf(ram), ram.tipDirection)) {
            world.spawnParticle(Particle.DUST, mount, 3, 0.12, 0.25, 0.12, 0, dust);
        }
        if (progress >= 0.75f) {
            // Near-full charge: the whole engine strains
            world.spawnParticle(Particle.ELECTRIC_SPARK, tail, 6, 0.5, 0.4, 0.5, 0.05);
        }
    }

    public boolean isInOperateRange(Player player) {
        DeployedLargeRam ram = player == null ? null : byOwner.get(player.getUniqueId());
        return ram != null && inOperateRange(player, ram);
    }

    private boolean inOperateRange(Player player, DeployedLargeRam ram) {
        if (player == null || ram == null || ram.floorCenter == null || ram.floorCenter.getWorld() == null) {
            return false;
        }
        if (!player.getWorld().equals(ram.floorCenter.getWorld())) {
            return false;
        }
        double range = siegeService.getConfig().getLargeRamOperateRange();
        Location center = operateRangeCenter(ram, 1.0);
        Location feet = player.getLocation();
        if (feet.distanceSquared(center) > range * range) {
            return false;
        }
        // No operate from in front (between ram and wall / tip side).
        Vector toPlayer = feet.toVector().subtract(center.toVector());
        toPlayer.setY(0);
        if (toPlayer.lengthSquared() < 1e-6) {
            return true;
        }
        double towardWall = toPlayer.dot(ram.inward.getDirection());
        return towardWall <= 0.35;
    }

    /** Floor top, shifted {@link #OPERATE_CENTER_AHEAD} toward the wall. */
    private static Location operateRangeCenter(DeployedLargeRam ram, double y) {
        Location center = ram.floorCenter.getLocation().add(0.5, y, 0.5);
        if (ram.inward != null) {
            center.add(ram.inward.getDirection().multiply(OPERATE_CENTER_AHEAD));
        }
        return center;
    }

    private void beginSlam(DeployedLargeRam ram) {
        ram.state = State.SLAMMING;
        ram.animTick = 0;
        ram.animFromAngle = ram.currentAngle;
        ram.animToAngle = SLAM_OVERSHOOT_RAD;
        ram.qteProgressMs = siegeService.getConfig().getLargeRamQteCompleteMillis();
        resolveSlamAim(ram);
        updateHologram(ram);
        // Release: chains snap taut and the log whooshes forward
        World world = ram.floorCenter == null ? null : ram.floorCenter.getWorld();
        if (world != null) {
            Location tail = beamWorldPoint(ram, -2.0);
            Location mid = beamWorldPoint(ram, 0.0);
            world.playSound(mid, Sound.BLOCK_CHAIN_BREAK, SoundCategory.BLOCKS, 1.1f, 0.6f);
            world.playSound(mid, Sound.ENTITY_PLAYER_ATTACK_SWEEP, SoundCategory.BLOCKS, 1.2f, 0.55f);
            world.spawnParticle(Particle.CLOUD, tail, 14, 0.45, 0.35, 0.45, 0.06);
            world.spawnParticle(Particle.SWEEP_ATTACK, mid, 2, 0.3, 0.2, 0.3, 0);
        }
    }

    /**
     * Visual-only reach: if the planted face cell is empty, push the beam tip up to
     * {@link #AIM_SEARCH_RADIUS} blocks straight into the wall. Damage always uses
     * the planted wall center — aim never retargets the hitbox.
     */
    private void resolveSlamAim(DeployedLargeRam ram) {
        ram.aimDepth = 0;
        ram.aimOffsetX = 0f;
        ram.aimOffsetY = 0f;
        ram.aimOffsetZ = 0f;
        ram.aimBlend = 0f;
        if (ram.wall == null || ram.wall.getWorld() == null || ram.inward == null) {
            return;
        }
        Block visual = findSolidInFront(ram.wall, ram.inward, AIM_SEARCH_RADIUS);
        if (visual == null) {
            return;
        }
        int depth = Math.abs(visual.getX() - ram.wall.getX())
                + Math.abs(visual.getY() - ram.wall.getY())
                + Math.abs(visual.getZ() - ram.wall.getZ());
        if (depth <= 0) {
            return;
        }
        ram.aimDepth = depth;
        // Push the tip farther into the wall so it meets the solid, not empty air.
        Vector tip = ram.tipDirection.clone().normalize();
        ram.aimOffsetX = (float) (tip.getX() * depth);
        ram.aimOffsetY = (float) (tip.getY() * depth);
        ram.aimOffsetZ = (float) (tip.getZ() * depth);
    }

    /** First solid on the center column going into the wall, within maxDepth. */
    private static Block findSolidInFront(Block center, BlockFace inward, int maxDepth) {
        if (center == null || inward == null) {
            return null;
        }
        int depth = Math.max(0, maxDepth);
        for (int d = 0; d <= depth; d++) {
            Block candidate = d == 0 ? center : center.getRelative(inward, d);
            if (isAimableSolid(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private static boolean isAimableSolid(Block block) {
        return block != null
                && !block.getType().isAir()
                && block.getType().isSolid()
                && block.getType().isBlock();
    }

    private void beginAbort(DeployedLargeRam ram) {
        ram.state = State.ABORTING;
        ram.animTick = 0;
        ram.animFromAngle = ram.currentAngle;
        ram.animToAngle = 0f;
        ram.qteProgressMs = 0;
        updateHologram(ram);
    }

    private void beginMomentumReturn(DeployedLargeRam ram) {
        ram.state = State.RETURNING;
        ram.animTick = 0;
        // Overshoot past rest then settle — split into one smooth return with ease-out bounce.
        ram.animFromAngle = ram.currentAngle;
        ram.animToAngle = MOMENTUM_OVERSHOOT_RAD;
        ram.returnPhase = 0;
        updateHologram(ram);
    }

    private void applyImpact(DeployedLargeRam ram) {
        // Hitbox / damage center is always the planted wall cell — aim is visual only.
        if (ram.wall == null || ram.wall.getWorld() == null) {
            return;
        }
        Block strike = ram.wall;
        Block debris = findSolidInFront(ram.wall, ram.inward, AIM_SEARCH_RADIUS);
        if (debris == null) {
            debris = strike;
        }
        Location impactAt = strike.getLocation().add(0.5, 0.5, 0.5)
                .add(ram.outward.getDirection().multiply(0.55));
        World world = strike.getWorld();
        // Layered boom: deep golem thud + explosion + anvil clang, all pitched low
        world.playSound(impactAt, Sound.ENTITY_IRON_GOLEM_ATTACK, SoundCategory.BLOCKS, 1.3f, 0.45f);
        world.playSound(impactAt, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.BLOCKS, 0.9f, 0.7f);
        world.playSound(impactAt, Sound.BLOCK_ANVIL_LAND, SoundCategory.BLOCKS, 0.8f, 0.5f);
        world.playSound(impactAt, Sound.ENTITY_ZOMBIE_ATTACK_IRON_DOOR, SoundCategory.BLOCKS, 1.0f, 0.55f);
        // Debris burst of the nearest solid (or face cell) for visuals
        world.spawnParticle(Particle.EXPLOSION, impactAt, 2, 0.4, 0.4, 0.4, 0);
        world.spawnParticle(Particle.BLOCK, impactAt, 90, 1.2, 1.2, 0.6, 0.35, debris.getBlockData());
        world.spawnParticle(Particle.CRIT, impactAt, 55, 0.8, 0.8, 0.6, 0.35);
        world.spawnParticle(Particle.CLOUD, impactAt, 26, 0.6, 0.5, 0.5, 0.05);
        world.spawnParticle(Particle.ELECTRIC_SPARK, impactAt, 20, 0.8, 0.8, 0.5, 0.12);
        // Arcane shockwave ring expanding on the wall plane
        Vector lat = ram.lateral.getDirection();
        Particle.DustOptions ringDust = new Particle.DustOptions(ARCANE_DUST, 1.6f);
        int ringPoints = 32;
        for (int i = 0; i < ringPoints; i++) {
            double ang = (Math.PI * 2.0 * i) / ringPoints;
            double r = siegeService.getConfig().getLargeRamImpactRadius();
            Location p = impactAt.clone()
                    .add(lat.getX() * Math.cos(ang) * r, Math.sin(ang) * r, lat.getZ() * Math.cos(ang) * r);
            world.spawnParticle(Particle.DUST, p, 1, 0.05, 0.05, 0.05, 0, ringDust);
        }
        // The whole shed rocks from the recoil
        ram.shakeTicks = SHAKE_TICKS;

        RamStrikeResult result;
        if (ram.gateKey != null && castleGateService != null) {
            // Prefer stored gate key — impactAt is offset outward and can miss the door plane.
            Optional<SiegeCastleGateService.DeployedGate> gateOpt =
                    castleGateService.findGateByKey(ram.gateKey);
            if (gateOpt.isEmpty()) {
                gateOpt = castleGateService.findGateAt(impactAt);
            }
            if (gateOpt.isPresent()) {
                int dmg = castleGateService.ramDamageFor(gateOpt.get(),
                        siegeService.getConfig().getLargeRamDamage());
                boolean hit = castleGateService.damageGate(
                        gateOpt.get(), dmg, ram.outward, ram.ownerId);
                result = new RamStrikeResult(hit ? 1 : 0, gateOpt.get().hp <= 0 ? 1 : 0);
            } else {
                // Gate already breached — fall through to normal wall smash
                result = siegeService.strikeLargeBatteringRamAt(
                        strike, ram.inward, ram.ownerId);
            }
        } else {
            result = siegeService.strikeLargeBatteringRamAt(
                    strike, ram.inward, ram.ownerId);
        }
        Player owner = Bukkit.getPlayer(ram.ownerId);
        if (owner != null && owner.isOnline()) {
            if (result.damaged() <= 0) {
                SiegeFeedback.warn(owner, "The Large Battering Ram hit nothing breakable.");
            } else {
                SiegeFeedback.success(owner, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                        SiegeFeedback.bold("SMASH!", SiegeFeedback.SUCCESS),
                        SiegeFeedback.plain(" ", SiegeFeedback.HINT),
                        SiegeFeedback.value(String.valueOf(result.damaged())),
                        SiegeFeedback.plain(" blocks", SiegeFeedback.HINT),
                        result.destroyed() > 0
                                ? SiegeFeedback.join(
                                SiegeFeedback.sep(),
                                SiegeFeedback.value(String.valueOf(result.destroyed())),
                                SiegeFeedback.plain(" breached", SiegeFeedback.HINT))
                                : Component.empty()));
            }
        }
    }

    private void tickAll() {
        long nowMs = System.currentTimeMillis();
        for (DeployedLargeRam ram : List.copyOf(byOwner.values())) {
            if (tickAbandon(ram, nowMs)) {
                continue;
            }
            tickAnimation(ram);
            tickShake(ram);
            tickIdleAbort(ram, nowMs);
            if (plugin.getServer().getCurrentTick() % 5 == 0) {
                drawRangeGlow(ram);
            }
            updateHologram(ram);
            tickActionBar(ram);
        }
    }

    /** Recoil shake: jitter the shed for a few ticks after impact, decaying to rest. */
    private void tickShake(DeployedLargeRam ram) {
        if (ram.shakeTicks <= 0 || ram.frame == null || !ram.frame.isValid()) {
            return;
        }
        ram.shakeTicks--;
        Transformation xf = frameTransform(ram.tipDirection);
        if (ram.shakeTicks > 0) {
            float mag = 0.09f * ram.shakeTicks / (float) SHAKE_TICKS;
            xf.getTranslation().add(
                    (float) ((Math.random() - 0.5) * 2.0 * mag),
                    (float) ((Math.random() - 0.5) * mag),
                    (float) ((Math.random() - 0.5) * 2.0 * mag)
            );
        }
        ram.frame.setInterpolationDelay(0);
        ram.frame.setInterpolationDuration(1);
        ram.frame.setTransformation(xf);
    }

    private void tickIdleAbort(DeployedLargeRam ram, long nowMs) {
        if (ram.state != State.WINDING) {
            return;
        }
        int idleMs = siegeService.getConfig().getLargeRamQteIdleMillis();
        if (ram.lastQtePressAt > 0L && nowMs - ram.lastQtePressAt > idleMs) {
            beginAbort(ram);
        }
    }

    private void tickAnimation(DeployedLargeRam ram) {
        if (ram.state == State.READY || ram.state == State.WINDING) {
            // Smoothly chase target wind-up angle
            float diff = ram.targetAngle - ram.currentAngle;
            if (Math.abs(diff) > 0.0005f) {
                ram.currentAngle += diff * 0.35f;
                syncBeamPose(ram, 2);
            }
            return;
        }
        if (ram.state == State.SLAMMING) {
            ram.animTick++;
            float t = Math.min(1f, ram.animTick / (float) SLAM_TICKS);
            float eased = easeInCubic(t);
            ram.currentAngle = lerp(ram.animFromAngle, ram.animToAngle, eased);
            // Reach farther into the wall if the face cell is empty.
            ram.aimBlend = eased;
            syncBeamPose(ram, 1);
            if (ram.animTick >= SLAM_TICKS) {
                ram.aimBlend = 1f;
                applyImpact(ram);
                beginMomentumReturn(ram);
            }
            return;
        }
        if (ram.state == State.RETURNING) {
            ram.animTick++;
            if (ram.returnPhase == 0) {
                float t = Math.min(1f, ram.animTick / (float) Math.max(1, RETURN_TICKS - 4));
                float eased = easeOutCubic(t);
                ram.currentAngle = lerp(ram.animFromAngle, ram.animToAngle, eased);
                // Hold full aim through the first bounce, then unload on settle.
                ram.aimBlend = 1f;
                syncBeamPose(ram, 1);
                if (t >= 1f) {
                    ram.returnPhase = 1;
                    ram.animTick = 0;
                    ram.animFromAngle = ram.currentAngle;
                    ram.animToAngle = 0f;
                }
            } else {
                float t = Math.min(1f, ram.animTick / 4f);
                float eased = easeOutCubic(t);
                ram.currentAngle = lerp(ram.animFromAngle, ram.animToAngle, eased);
                ram.aimBlend = 1f - eased;
                syncBeamPose(ram, 1);
                if (t >= 1f) {
                    ram.currentAngle = 0f;
                    ram.targetAngle = 0f;
                    ram.qteProgressMs = 0;
                    ram.aimBlend = 0f;
                    ram.aimDepth = 0;
                    ram.aimOffsetX = 0f;
                    ram.aimOffsetY = 0f;
                    ram.aimOffsetZ = 0f;
                    ram.state = State.READY;
                    ram.readyAtMs = System.currentTimeMillis()
                            + siegeService.getConfig().getLargeRamPostSlamCooldownMillis();
                    syncBeamPose(ram, 2);
                    updateHologram(ram);
                }
            }
            return;
        }
        if (ram.state == State.ABORTING) {
            ram.animTick++;
            float t = Math.min(1f, ram.animTick / (float) ABORT_TICKS);
            float eased = easeOutCubic(t);
            ram.currentAngle = lerp(ram.animFromAngle, ram.animToAngle, eased);
            syncBeamPose(ram, 2);
            if (t >= 1f) {
                ram.currentAngle = 0f;
                ram.targetAngle = 0f;
                ram.qteProgressMs = 0;
                ram.state = State.READY;
                syncBeamPose(ram, 2);
                updateHologram(ram);
                Player owner = Bukkit.getPlayer(ram.ownerId);
                if (owner != null && owner.isOnline() && inOperateRange(owner, ram)) {
                    SiegeFeedback.softHint(owner, SiegeFeedback.line(SiegeFeedback.HINT,
                            SiegeFeedback.plain("Swing cancelled — hold ", SiegeFeedback.HINT),
                            SiegeFeedback.action("F"),
                            SiegeFeedback.plain(" to strike", SiegeFeedback.HINT)));
                }
            }
        }
    }

    private void tickActionBar(DeployedLargeRam ram) {
        Player owner = Bukkit.getPlayer(ram.ownerId);
        if (owner == null || !owner.isOnline() || !inOperateRange(owner, ram)) {
            return;
        }
        if (ram.state == State.SLAMMING || ram.state == State.RETURNING || ram.state == State.ABORTING) {
            return;
        }
        if (System.currentTimeMillis() < ram.readyAtMs) {
            return;
        }
        int complete = Math.max(1, siegeService.getConfig().getLargeRamQteCompleteMillis());
        int pct = Math.max(0, Math.min(100, (int) Math.round(100.0 * ram.qteProgressMs / complete)));
        String bar = progressBar(pct);
        Component msg = Component.text("Hold F to strike ", NamedTextColor.YELLOW, TextDecoration.BOLD)
                .append(Component.text(bar + " " + pct + "%", NamedTextColor.WHITE));
        owner.sendActionBar(msg);
    }

    private static String progressBar(int pct) {
        int filled = Math.max(0, Math.min(10, pct / 10));
        StringBuilder sb = new StringBuilder(12);
        sb.append('[');
        for (int i = 0; i < 10; i++) {
            sb.append(i < filled ? '|' : '.');
        }
        sb.append(']');
        return sb.toString();
    }

    private boolean tickAbandon(DeployedLargeRam ram, long nowMs) {
        int abandonMs = siegeService.getConfig().getLargeRamAbandonDespawnMillis();
        if (abandonMs <= 0) {
            return false;
        }
        Player owner = plugin.getServer().getPlayer(ram.ownerId);
        boolean nearby = owner != null
                && owner.isOnline()
                && ram.floorCenter != null
                && owner.getWorld().equals(ram.floorCenter.getWorld())
                && inOperateRange(owner, ram);
        if (nearby) {
            ram.lastNearbyAt = nowMs;
            return false;
        }
        if (ram.lastNearbyAt <= 0L) {
            ram.lastNearbyAt = nowMs;
            return false;
        }
        if (nowMs - ram.lastNearbyAt < abandonMs) {
            return false;
        }
        refundAndRemove(owner, ram, false);
        return true;
    }

    private void updateHologram(DeployedLargeRam ram) {
        if (ram.hologram == null || !ram.hologram.isValid() || ram.floorCenter == null) {
            return;
        }
        Location at = ram.floorCenter.getLocation().add(0.5, 1.0 + HOLO_ABOVE, 0.5);
        ram.hologram.teleport(at);

        int abandonMs = siegeService.getConfig().getLargeRamAbandonDespawnMillis();
        if (abandonMs > 0 && ram.lastNearbyAt > 0L) {
            Player owner = plugin.getServer().getPlayer(ram.ownerId);
            boolean nearby = owner != null && owner.isOnline()
                    && ram.floorCenter.getWorld() != null
                    && owner.getWorld().equals(ram.floorCenter.getWorld())
                    && inOperateRange(owner, ram);
            if (!nearby) {
                long left = abandonMs - (System.currentTimeMillis() - ram.lastNearbyAt);
                if (left > 0L) {
                    ram.hologram.text(Component.text()
                            .append(Component.text("ABANDON ", NamedTextColor.RED, TextDecoration.BOLD))
                            .append(Component.text(String.format("%.0fs", left / 1000.0), NamedTextColor.WHITE))
                            .build());
                    return;
                }
            }
        }

        long now = System.currentTimeMillis();
        if (now < ram.readyAtMs && ram.state == State.READY) {
            double left = (ram.readyAtMs - now) / 1000.0;
            ram.hologram.text(Component.text()
                    .append(Component.text("RECOVERING ", NamedTextColor.AQUA, TextDecoration.BOLD))
                    .append(Component.text(String.format("%.1fs", left), NamedTextColor.WHITE))
                    .build());
            return;
        }
        switch (ram.state) {
            case WINDING -> {
                int complete = Math.max(1, siegeService.getConfig().getLargeRamQteCompleteMillis());
                int pct = Math.max(0, Math.min(100, (int) Math.round(100.0 * ram.qteProgressMs / complete)));
                ram.hologram.text(Component.text()
                        .append(Component.text("HOLD F TO STRIKE", NamedTextColor.GOLD, TextDecoration.BOLD))
                        .append(Component.newline())
                        .append(Component.text(progressBar(pct) + " " + pct + "%", NamedTextColor.YELLOW))
                        .build());
            }
            case SLAMMING -> ram.hologram.text(Component.text("SLAMMING!", NamedTextColor.RED, TextDecoration.BOLD));
            case RETURNING -> ram.hologram.text(Component.text("RECOVERING", NamedTextColor.AQUA, TextDecoration.BOLD));
            case ABORTING -> ram.hologram.text(Component.text("RESETTING…", NamedTextColor.GRAY, TextDecoration.BOLD));
            default -> ram.hologram.text(Component.text()
                    .append(Component.text("READY", NamedTextColor.GREEN, TextDecoration.BOLD))
                    .append(Component.newline())
                    .append(Component.text("Hold F to strike", NamedTextColor.YELLOW))
                    .build());
        }
    }

    private void syncBeamPose(DeployedLargeRam ram, int interpTicks) {
        if (ram.beam == null || !ram.beam.isValid()) {
            return;
        }
        int ticks = Math.max(1, interpTicks);
        float steerX = ram.aimOffsetX * ram.aimBlend;
        float steerY = ram.aimOffsetY * ram.aimBlend;
        float steerZ = ram.aimOffsetZ * ram.aimBlend;
        ram.beam.setInterpolationDelay(0);
        ram.beam.setInterpolationDuration(ticks);
        ram.beam.setTransformation(beamTransform(
                ram.tipDirection, ram.currentAngle, steerX, steerY, steerZ));
        Transformation chainXf = chainTransform(
                ram.tipDirection, ram.currentAngle, steerX, steerY, steerZ);
        for (ItemDisplay chain : ram.chains) {
            if (chain == null || !chain.isValid()) {
                continue;
            }
            chain.setInterpolationDelay(0);
            chain.setInterpolationDuration(ticks);
            chain.setTransformation(chainXf);
        }
    }

    private void refundAndRemove(Player owner, DeployedLargeRam ram, boolean giveItems) {
        byOwner.remove(ram.ownerId);
        for (Interaction hb : ram.hitboxes) {
            if (hb != null) {
                byHitbox.remove(hb.getUniqueId());
                if (hb.isValid()) {
                    hb.remove();
                }
            }
        }
        Location dropAt = ram.frame != null && ram.frame.isValid()
                ? ram.frame.getLocation()
                : (ram.floorCenter != null ? ram.floorCenter.getLocation().add(0.5, 1, 0.5) : null);
        playDeconstructSounds(dropAt);
        if (ram.hologram != null && ram.hologram.isValid()) {
            ram.hologram.remove();
        }
        if (ram.beam != null && ram.beam.isValid()) {
            ram.beam.remove();
        }
        for (ItemDisplay chain : ram.chains) {
            if (chain != null && chain.isValid()) {
                chain.remove();
            }
        }
        if (ram.frame != null && ram.frame.isValid()) {
            ram.frame.remove();
        }
        if (giveItems) {
            ItemStack engine = siegeService.getItems().createToolItem(SiegeToolType.LARGE_BATTERING_RAM);
            if (owner != null && owner.isOnline()) {
                Map<Integer, ItemStack> leftover = owner.getInventory().addItem(engine);
                for (ItemStack left : leftover.values()) {
                    owner.getWorld().dropItemNaturally(owner.getLocation(), left);
                }
            } else if (dropAt != null && dropAt.getWorld() != null) {
                dropAt.getWorld().dropItemNaturally(dropAt, engine);
            }
        }
    }

    private void drawRangeGlow(DeployedLargeRam ram) {
        if (ram.floorCenter == null || ram.floorCenter.getWorld() == null
                || ram.outward == null || ram.lateral == null) {
            return;
        }
        World world = ram.floorCenter.getWorld();
        double range = siegeService.getConfig().getLargeRamOperateRange();
        // Same center as inOperateRange — shifted 1 block toward the wall.
        Location center = operateRangeCenter(ram, 1.08);
        Particle.DustOptions dust = new Particle.DustOptions(RANGE_GLOW, 1.2f);
        Vector outward = ram.outward.getDirection();
        Vector lateral = ram.lateral.getDirection();
        // Rear + side arc only (skip the wall / front half), matching towardWall <= 0.
        int points = 28;
        for (int i = 0; i <= points; i++) {
            double ang = -Math.PI / 2.0 + (Math.PI * i) / points;
            // cos >= 0 along +outward = behind the ram (away from wall).
            double ox = Math.cos(ang) * range;
            double lat = Math.sin(ang) * range;
            world.spawnParticle(
                    Particle.DUST,
                    center.getX() + outward.getX() * ox + lateral.getX() * lat,
                    center.getY(),
                    center.getZ() + outward.getZ() * ox + lateral.getZ() * lat,
                    1, 0, 0, 0, 0, dust
            );
        }
    }

    private Optional<String> denyFootprintCell(Block cell) {
        if (cell.getType().isAir() || !cell.getType().isSolid()) {
            return Optional.of("Need solid " + siegeService.getConfig().getLargeRamWidth()
                    + "×" + siegeService.getConfig().getLargeRamLength() + " ground under the ram.");
        }
        if (siegeService.findCoreBlock(cell).isPresent()) {
            return Optional.of("Cannot plant on the Castle Core.");
        }
        if (siegeService.getConfig().isMemberOnlyUnbreakable(cell.getType())) {
            return Optional.of("Cannot plant on beds.");
        }
        return Optional.empty();
    }

    private PlantPose buildPose(Block wall, BlockFace outward) {
        if (wall == null || outward == null) {
            return null;
        }
        BlockFace inward = outward.getOppositeFace();
        BlockFace lateral = lateralOf(outward);
        int halfL = siegeService.getConfig().getLargeRamLength() / 2;
        // Floor center: halfL blocks outward from the wall cell, same XY as wall then drop to solid.
        Block beside = wall.getRelative(outward, halfL + 1);
        Block floorCenter = findFloorUnder(beside, 6);
        if (floorCenter == null) {
            return null;
        }
        return new PlantPose(wall, floorCenter, outward, inward, lateral);
    }

    private static Block findFloorUnder(Block start, int maxDrop) {
        Block cursor = start;
        for (int i = 0; i <= maxDrop; i++) {
            Block below = cursor.getRelative(BlockFace.DOWN);
            if (below.getType().isSolid() && (cursor.getType().isAir() || cursor.isReplaceable()
                    || !cursor.getType().isSolid())) {
                return below;
            }
            if (cursor.getType().isSolid() && cursor.getRelative(BlockFace.UP).getType().isAir()) {
                return cursor;
            }
            cursor = below;
        }
        Block below = start.getRelative(BlockFace.DOWN);
        return below.getType().isSolid() ? below : null;
    }

    private Location frameLocation(PlantPose pose) {
        Location floorTop = pose.floorCenter.getLocation().add(0.5, 1.0, 0.5);
        Location loc = floorTop.clone().add(0, FRAME_CENTER_Y, 0);
        loc.setYaw(0f);
        loc.setPitch(0f);
        return loc;
    }

    private Location beamPivotLocation(Location frameLoc) {
        // Beam entity sits at frame center; the twin-chain pendulum swing is pure translation.
        Location loc = frameLoc.clone();
        loc.setYaw(0f);
        loc.setPitch(0f);
        return loc;
    }

    private Location frameLocationOf(DeployedLargeRam ram) {
        if (ram.frame != null && ram.frame.isValid()) {
            return ram.frame.getLocation();
        }
        return ram.floorCenter.getLocation().add(0.5, 1.0 + FRAME_CENTER_Y, 0.5);
    }

    /**
     * A point on the (swung) log: frame center + alongBlocks toward the tip,
     * plus the current pendulum translation. Used to anchor windup/slam effects.
     */
    private Location beamWorldPoint(DeployedLargeRam ram, double alongBlocks) {
        Location base = frameLocationOf(ram);
        Vector tip = ram.tipDirection;
        double back = -CHAIN_LEN_BLOCKS * Math.sin(ram.currentAngle);
        double rise = CHAIN_LEN_BLOCKS * (1.0 - Math.cos(ram.currentAngle));
        return base.add(
                tip.getX() * (alongBlocks + back) + ram.aimOffsetX * ram.aimBlend,
                rise - 0.4 + ram.aimOffsetY * ram.aimBlend,
                tip.getZ() * (alongBlocks + back) + ram.aimOffsetZ * ram.aimBlend
        );
    }

    /** World locations of the front and rear ridge mounts (chain rotate points). */
    private static Location[] chainMountLocations(Location frameLoc, Vector tipDir) {
        return new Location[]{
                mountLocation(frameLoc, tipDir, CHAIN_MOUNT_X_FRONT),
                mountLocation(frameLoc, tipDir, CHAIN_MOUNT_X_REAR)
        };
    }

    private static Location mountLocation(Location frameLoc, Vector tipDir, float modelX) {
        float mx = (modelX - 8f) / 16f * FRAME_SCALE;
        float my = (CHAIN_MOUNT_Y - 8f) / 16f * FRAME_SCALE;
        Location loc = frameLoc.clone().add(
                tipDir.getX() * mx,
                my,
                tipDir.getZ() * mx
        );
        loc.setYaw(0f);
        loc.setPitch(0f);
        return loc;
    }

    private static Transformation frameTransform(Vector tipDir) {
        return new Transformation(
                new Vector3f(0f, 0f, 0f),
                alignModelTipTo(tipDir),
                new Vector3f(FRAME_SCALE, FRAME_SCALE, FRAME_SCALE),
                new Quaternionf()
        );
    }

    /**
     * Twin-chain parallel-pendulum pose: the log stays horizontal and translates along
     * the arc set by the chain length. θ>0 pulls back and up; θ<0 thrusts forward
     * (also rising slightly — a real pendulum rises at both extremes).
     * Extra forward offset reaches a solid behind an empty face cell (center column only).
     */
    private static Transformation beamTransform(
            Vector tipDir, float swingRadians, float steerX, float steerY, float steerZ
    ) {
        float back = (float) (-CHAIN_LEN_BLOCKS * Math.sin(swingRadians));
        float rise = (float) (CHAIN_LEN_BLOCKS * (1.0 - Math.cos(swingRadians)));
        Vector3f offset = new Vector3f(
                (float) (tipDir.getX() * back) + steerX,
                rise + steerY,
                (float) (tipDir.getZ() * back) + steerZ
        );
        return new Transformation(
                offset,
                alignModelTipTo(tipDir),
                new Vector3f(FRAME_SCALE, FRAME_SCALE, FRAME_SCALE),
                new Quaternionf()
        );
    }

    private static Transformation beamTransform(Vector tipDir, float swingRadians) {
        return beamTransform(tipDir, swingRadians, 0f, 0f, 0f);
    }

    /**
     * Chain hangs from its model origin (the ridge mount). Points at the beam shackle
     * and stretches so the bottom stays locked as the log translates / reaches forward.
     */
    private static Transformation chainTransform(
            Vector tipDir, float swingRadians, float steerX, float steerY, float steerZ
    ) {
        float back = (float) (-CHAIN_LEN_BLOCKS * Math.sin(swingRadians));
        float rise = (float) (CHAIN_LEN_BLOCKS * (1.0 - Math.cos(swingRadians)));
        // World vector from ridge mount to the translating shackle.
        Vector3f hang = new Vector3f(
                (float) (tipDir.getX() * back) + steerX,
                rise - CHAIN_LEN_BLOCKS + steerY,
                (float) (tipDir.getZ() * back) + steerZ
        );
        float len = hang.length();
        if (len < 1.0e-4f) {
            hang.set(0f, -1f, 0f);
            len = CHAIN_LEN_BLOCKS;
        } else {
            hang.mul(1f / len);
        }
        float stretch = Math.max(0.05f, len / CHAIN_LEN_BLOCKS);
        Quaternionf rot = new Quaternionf().rotationTo(new Vector3f(0f, -1f, 0f), hang);
        return new Transformation(
                new Vector3f(0f, 0f, 0f),
                rot,
                new Vector3f(FRAME_SCALE, FRAME_SCALE * stretch, FRAME_SCALE),
                new Quaternionf()
        );
    }

    private static Transformation chainTransform(Vector tipDir, float swingRadians) {
        return chainTransform(tipDir, swingRadians, 0f, 0f, 0f);
    }

    /**
     * Model tip is +X in JSON, but ItemDisplay NONE flips that axis — align using −X.
     */
    private static Quaternionf alignModelTipTo(Vector worldDirection) {
        Vector3f to = new Vector3f(
                (float) worldDirection.getX(),
                (float) worldDirection.getY(),
                (float) worldDirection.getZ()
        );
        if (to.lengthSquared() < 1.0e-6f) {
            to.set(0f, 0f, -1f);
        } else {
            to.normalize();
        }
        return new Quaternionf().rotationTo(new Vector3f(-1f, 0f, 0f), to);
    }

    private static BlockFace normalizeHorizontal(BlockFace face) {
        if (face == null) {
            return null;
        }
        return switch (face) {
            case NORTH, SOUTH, EAST, WEST -> face;
            default -> null;
        };
    }

    private boolean isFootprintFloor(Block clicked, PlantPose pose) {
        if (clicked == null || pose == null || pose.floorCenter == null
                || clicked.getWorld() == null
                || !clicked.getWorld().equals(pose.floorCenter.getWorld())) {
            return false;
        }
        int halfW = siegeService.getConfig().getLargeRamWidth() / 2;
        int halfL = siegeService.getConfig().getLargeRamLength() / 2;
        for (int along = -halfL; along <= halfL; along++) {
            for (int lateral = -halfW; lateral <= halfW; lateral++) {
                Block floor = pose.floorCenter.getRelative(pose.outward, along)
                        .getRelative(pose.lateral, lateral);
                if (floor.equals(clicked)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static BlockFace[] orderedHorizontalFaces(BlockFace preferred) {
        BlockFace[] all = {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST};
        BlockFace normalized = normalizeHorizontal(preferred);
        if (normalized == null) {
            return all;
        }
        BlockFace[] ordered = new BlockFace[4];
        ordered[0] = normalized;
        int index = 1;
        for (BlockFace face : all) {
            if (face != normalized) {
                ordered[index++] = face;
            }
        }
        return ordered;
    }

    /** Cardinal direction from yaw; looking down at the ground does not affect it. */
    private static BlockFace horizontalFacing(Player player) {
        if (player == null) {
            return BlockFace.NORTH;
        }
        float yaw = ((player.getLocation().getYaw() % 360f) + 360f) % 360f;
        if (yaw >= 315f || yaw < 45f) {
            return BlockFace.SOUTH;
        }
        if (yaw < 135f) {
            return BlockFace.WEST;
        }
        if (yaw < 225f) {
            return BlockFace.NORTH;
        }
        return BlockFace.EAST;
    }

    private static BlockFace lateralOf(BlockFace outward) {
        return switch (outward) {
            case NORTH, SOUTH -> BlockFace.EAST;
            case EAST, WEST -> BlockFace.SOUTH;
            default -> BlockFace.EAST;
        };
    }

    private ItemStack visualPaper(int cmd) {
        ItemStack item = new ItemStack(org.bukkit.Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setCustomModelData(cmd);
            item.setItemMeta(meta);
        }
        return item;
    }

    private void playConstructSounds(Location at) {
        if (at == null || at.getWorld() == null) {
            return;
        }
        World world = at.getWorld();
        world.playSound(at, Sound.BLOCK_WOOD_PLACE, SoundCategory.BLOCKS, 1.0f, 0.5f);
        world.playSound(at, Sound.BLOCK_CHAIN_PLACE, SoundCategory.BLOCKS, 0.8f, 0.6f);
        world.playSound(at, Sound.ITEM_ARMOR_EQUIP_IRON, SoundCategory.PLAYERS, 0.85f, 0.5f);
        world.playSound(at, Sound.BLOCK_ANVIL_PLACE, SoundCategory.BLOCKS, 0.35f, 0.8f);
    }

    private void playDeconstructSounds(Location at) {
        if (at == null || at.getWorld() == null) {
            return;
        }
        World world = at.getWorld();
        world.playSound(at, Sound.BLOCK_WOOD_BREAK, SoundCategory.BLOCKS, 0.9f, 0.7f);
        world.playSound(at, Sound.BLOCK_CHAIN_BREAK, SoundCategory.BLOCKS, 0.7f, 0.8f);
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static float easeInCubic(float t) {
        return t * t * t;
    }

    private static float easeOutCubic(float t) {
        float u = 1f - t;
        return 1f - u * u * u;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onSwapHands(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        if (!claimsSwapHands(player)) {
            return;
        }
        event.setCancelled(true);
        tryQtePress(player);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onHitboxInteract(PlayerInteractEntityEvent event) {
        if (!(event.getRightClicked() instanceof Interaction interaction)) {
            return;
        }
        DeployedLargeRam ram = byHitbox.get(interaction.getUniqueId());
        if (ram == null) {
            return;
        }
        event.setCancelled(true);
        Player player = event.getPlayer();
        if (!player.getUniqueId().equals(ram.ownerId)) {
            SiegeFeedback.denyMessage(player, "Only the owner can operate this Large Battering Ram.");
            return;
        }
        SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                SiegeFeedback.plain("Keep pressing ", SiegeFeedback.HINT),
                SiegeFeedback.action("F"),
                SiegeFeedback.plain(" to swing", SiegeFeedback.HINT),
                SiegeFeedback.sep(),
                SiegeFeedback.action("Sneak+left-click"),
                SiegeFeedback.plain(" to pick up", SiegeFeedback.HINT)));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onHitboxAttack(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Interaction interaction)) {
            return;
        }
        if (!(event.getDamager() instanceof Player player)) {
            return;
        }
        DeployedLargeRam ram = byHitbox.get(interaction.getUniqueId());
        if (ram == null) {
            return;
        }
        event.setCancelled(true);
        if (!player.getUniqueId().equals(ram.ownerId)) {
            SiegeFeedback.denyMessage(player, "Only the owner can retrieve this Large Battering Ram.");
            return;
        }
        if (player.isSneaking()) {
            tryPickup(player);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        // Keep deployed; abandon timer handles despawn. No-op.
    }

    private enum State {
        READY,
        WINDING,
        SLAMMING,
        RETURNING,
        ABORTING
    }

    public record LargeRamPlantSite(Block wall, BlockFace outward, String gateKey) {
    }

    private static final class PlantPose {
        final Block wall;
        final Block floorCenter;
        final BlockFace outward;
        final BlockFace inward;
        final BlockFace lateral;

        PlantPose(Block wall, Block floorCenter, BlockFace outward, BlockFace inward, BlockFace lateral) {
            this.wall = wall;
            this.floorCenter = floorCenter;
            this.outward = outward;
            this.inward = inward;
            this.lateral = lateral;
        }
    }

    public static final class DeployedLargeRam {
        final UUID ownerId;
        final Block floorCenter;
        final Block wall;
        final BlockFace outward;
        final BlockFace inward;
        final BlockFace lateral;
        final Vector tipDirection;
        final ItemDisplay frame;
        final ItemDisplay beam;
        final List<ItemDisplay> chains;
        final List<Interaction> hitboxes;
        final TextDisplay hologram;
        final String gateKey;

        State state = State.READY;
        float currentAngle;
        float targetAngle;
        int qteProgressMs;
        long lastQtePressAt;
        long lastPressTick;
        long lastNearbyAt;
        long readyAtMs;
        int animTick;
        float animFromAngle;
        float animToAngle;
        int returnPhase;
        int shakeTicks;
        int aimDepth;
        float aimOffsetX;
        float aimOffsetY;
        float aimOffsetZ;
        float aimBlend;

        DeployedLargeRam(
                UUID ownerId,
                Block floorCenter,
                Block wall,
                BlockFace outward,
                BlockFace inward,
                BlockFace lateral,
                Vector tipDirection,
                ItemDisplay frame,
                ItemDisplay beam,
                List<ItemDisplay> chains,
                List<Interaction> hitboxes,
                TextDisplay hologram,
                String gateKey
        ) {
            this.ownerId = ownerId;
            this.floorCenter = floorCenter;
            this.wall = wall;
            this.outward = outward;
            this.inward = inward;
            this.lateral = lateral;
            this.tipDirection = tipDirection;
            this.frame = frame;
            this.beam = beam;
            this.chains = chains;
            this.hitboxes = hitboxes;
            this.hologram = hologram;
            this.gateKey = gateKey;
        }
    }
}
