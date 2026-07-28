package com.customore.siege;

import com.customore.CustomOrePlugin;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.entity.Entity;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-player ghost previews while holding plantable siege tools.
 * Green glow = valid placement; red glow = denied. Only the holding player can see it.
 */
public final class SiegePlacementPreviewService implements Listener {

    private static final NamespacedKey PREVIEW_MARKER = new NamespacedKey("customore", "siege_plant_preview");
    private static final int UPDATE_PERIOD = 2;
    private static final int HINT_PERIOD = 40;
    private static final double REACH = 6.0;
    private static final Color VALID_GLOW = Color.fromRGB(100, 255, 140);
    private static final Color INVALID_GLOW = Color.fromRGB(255, 90, 90);
    private static final float GHOST_ALPHA_SCALE = 0.88f;
    private static final Display.Brightness PREVIEW_BRIGHTNESS = new Display.Brightness(15, 15);
    private static final Display.Brightness LADDER_BRIGHTNESS = new Display.Brightness(12, 12);

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final SiegeListener listener;
    private final Map<UUID, PreviewState> states = new ConcurrentHashMap<>();
    private BukkitTask tickTask;

    public SiegePlacementPreviewService(
            CustomOrePlugin plugin,
            SiegeService siegeService,
            SiegeListener listener
    ) {
        this.plugin = plugin;
        this.siegeService = siegeService;
        this.listener = listener;
    }

    public void start() {
        if (tickTask != null) {
            tickTask.cancel();
        }
        tickTask = plugin.getServer().getScheduler().runTaskTimer(
                plugin, this::tickAll, UPDATE_PERIOD, UPDATE_PERIOD);
    }

    public void stop() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        for (UUID id : new HashSet<>(states.keySet())) {
            clearPreview(id);
        }
        states.clear();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        clearPreview(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        // New players must never see others' client-only ghosts
        hideAllPreviewsFrom(event.getPlayer());
    }

    @EventHandler
    public void onChangedWorld(PlayerChangedWorldEvent event) {
        clearPreview(event.getPlayer().getUniqueId());
        hideAllPreviewsFrom(event.getPlayer());
    }

    @EventHandler
    public void onItemHeld(PlayerItemHeldEvent event) {
        clearPreview(event.getPlayer().getUniqueId());
    }

    private void tickAll() {
        if (!plugin.isEnabled()) {
            return;
        }
        Set<UUID> online = new HashSet<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            online.add(player.getUniqueId());
            tickPlayer(player);
        }
        for (UUID id : new HashSet<>(states.keySet())) {
            if (!online.contains(id)) {
                clearPreview(id);
            }
        }
    }

    private void tickPlayer(Player player) {
        if (player == null || !player.isOnline() || player.getGameMode() == org.bukkit.GameMode.SPECTATOR) {
            clearPreview(player == null ? null : player.getUniqueId());
            return;
        }

        // Brace install/retrieve owns the action bar — do not interrupt with plant hints.
        if (listener.getCastleGateService() != null
                && listener.getCastleGateService().isBraceChanneling(player.getUniqueId())) {
            PreviewState channeling = states.get(player.getUniqueId());
            if (channeling != null) {
                clearEntities(channeling);
                channeling.lastKey = null;
            }
            return;
        }

        ItemStack hand = player.getInventory().getItemInMainHand();
        Optional<SiegeToolType> toolOpt = siegeService.getItems().readToolType(hand);
        Optional<Integer> explosiveTier = toolOpt.isEmpty() && hand != null
                ? siegeService.getItems().readCatapultExplosiveTier(hand)
                : Optional.empty();

        PreviewState state = states.computeIfAbsent(player.getUniqueId(), ignored -> new PreviewState());
        state.hintTick++;

        if (toolOpt.isPresent()) {
            SiegeToolType type = toolOpt.get();
            if (state.hintTick % HINT_PERIOD == 0) {
                var hint = SiegeFeedback.holdHint(type);
                if (hint != null) {
                    SiegeFeedback.softHint(player, hint);
                }
            }
            if (isPlantPreviewTool(type)) {
                updatePlantPreview(player, type, state);
                return;
            }
        } else if (explosiveTier.isPresent()) {
            if (state.hintTick % HINT_PERIOD == 0) {
                SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                        SiegeFeedback.label("Catapult Explosive"), SiegeFeedback.sep(),
                        SiegeFeedback.action("Right-click"),
                        SiegeFeedback.plain(" near a planted "),
                        SiegeFeedback.label("Catapult"),
                        SiegeFeedback.plain(" to load")));
            }
            clearEntities(state);
            state.lastKey = null;
            return;
        }

        clearPreview(player.getUniqueId());
    }

    private static boolean isPlantPreviewTool(SiegeToolType type) {
        return type == SiegeToolType.CATAPULT
                || type == SiegeToolType.BATTERING_RAM
                || type == SiegeToolType.LARGE_BATTERING_RAM
                || type == SiegeToolType.FLAME_DRILL
                || type == SiegeToolType.SAPPER_CHARGE
                || type == SiegeToolType.SIEGE_LADDER
                || type == SiegeToolType.CASTLE_GATE
                || type == SiegeToolType.GATE_BRACE;
    }

    private void updatePlantPreview(Player player, SiegeToolType type, PreviewState state) {
        // Brace aims the portal rectangle (air), not a block face.
        if (type == SiegeToolType.GATE_BRACE) {
            updateBracePreview(player, state);
            return;
        }

        RayTraceResult ray = player.rayTraceBlocks(REACH, FluidCollisionMode.NEVER);
        Block block = ray == null ? null : ray.getHitBlock();
        BlockFace face = ray == null || ray.getHitBlockFace() == null
                ? BlockFace.NORTH
                : ray.getHitBlockFace();

        if (block == null || block.getType().isAir()) {
            clearEntities(state);
            state.lastKey = null;
            return;
        }

        Block targetBlock = block;
        if (type == SiegeToolType.SAPPER_CHARGE) {
            Block floor = resolveSapperFloor(block, face);
            if (floor == null) {
                clearEntities(state);
                state.lastKey = null;
                return;
            }
            targetBlock = floor;
        }

        PoseKey key = buildPoseKey(player, type, targetBlock, face);
        if (key.equals(state.lastKey)) {
            if (type == SiegeToolType.CATAPULT && key.valid()) {
                drawCatapultFootprint(player, targetBlock, key.yawSector());
            }
            if (type == SiegeToolType.LARGE_BATTERING_RAM && key.valid()) {
                drawLargeRamFootprint(player, targetBlock, face);
            }
            if (type == SiegeToolType.CASTLE_GATE) {
                SiegeCastleGateService.GatePlantPreview preview =
                        listener.getCastleGateService().buildPlantPreview(player, targetBlock, face);
                if (preview.isUsable()) {
                    drawCastleGateFootprint(player, preview);
                }
            }
            return;
        }
        state.lastKey = key;
        clearEntities(state);

        switch (type) {
            case CATAPULT -> renderCatapultPreview(player, targetBlock, key, state);
            case BATTERING_RAM -> renderFaceStickPreview(
                    player, targetBlock, face,
                    listener.getBatteringRamService().plantDenyReason(player, targetBlock).isEmpty(),
                    listener.getBatteringRamService().previewStick(targetBlock, face),
                    siegeService.getItems().createBatteringRamWithCharges(
                            Math.max(1, siegeService.getItems().getSiegeCharges(
                                    player.getInventory().getItemInMainHand()))),
                    key, state);
            case LARGE_BATTERING_RAM -> renderLargeRamPreview(player, targetBlock, face, key, state);
            case FLAME_DRILL -> renderFaceStickPreview(
                    player, targetBlock, face,
                    listener.getFlameDrillService().plantDenyReason(player, targetBlock).isEmpty(),
                    listener.getFlameDrillService().previewStick(targetBlock, face),
                    siegeService.getItems().createFlameDrillWithDamage(
                            Math.max(1, siegeService.getItems().getSiegeCharges(
                                    player.getInventory().getItemInMainHand()))),
                    key, state);
            case SAPPER_CHARGE -> renderSapperPreview(
                    player, targetBlock, key.valid(), state);
            case SIEGE_LADDER -> renderLadderPreview(player, targetBlock, face, key.valid(), state);
            case CASTLE_GATE -> renderCastleGatePreview(player, targetBlock, face, key.valid(), state);
            default -> {
            }
        }

        if (state.hintTick % (HINT_PERIOD / 2) == 0) {
            if (type == SiegeToolType.CASTLE_GATE && !key.valid()) {
                SiegeCastleGateService.GatePlantPreview preview =
                        listener.getCastleGateService().buildPlantPreview(player, targetBlock, face);
                if (preview.denyReason() != null && !preview.denyReason().isBlank()) {
                    SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.DENY,
                            SiegeFeedback.plain(preview.denyReason())));
                } else {
                    SiegeFeedback.softHint(player, SiegeFeedback.plantPreviewHint(type, key.valid()));
                }
            } else {
                SiegeFeedback.softHint(player, SiegeFeedback.plantPreviewHint(type, key.valid()));
            }
        }
    }

    private void renderCatapultPreview(Player player, Block floor, PoseKey key, PreviewState state) {
        SiegeCatapultService catapult = listener.getCatapultService();
        SiegeCatapultService.CatapultPlantPreview preview = catapult.buildPlantPreview(player, floor);
        if (!preview.isUsable()) {
            return;
        }
        Color glow = preview.valid() ? VALID_GLOW : INVALID_GLOW;
        spawnGhost(player, preview.frameLoc(), catapult.previewBaseItem(),
                preview.baseTransform(), glow, state);
        spawnGhost(player, preview.armLoc(), catapult.previewArmItem(),
                preview.armTransform(), glow, state);
        if (preview.valid()) {
            drawCatapultFootprint(player, floor, key.yawSector());
        }
    }

    private void renderLargeRamPreview(
            Player player, Block wall, BlockFace face, PoseKey key, PreviewState state
    ) {
        SiegeLargeBatteringRamService largeRam = listener.getLargeBatteringRamService();
        SiegeLargeBatteringRamService.LargeRamPlantPreview preview =
                largeRam.buildPlantPreview(player, wall, face);
        if (!preview.isUsable()) {
            return;
        }
        Color glow = preview.valid() ? VALID_GLOW : INVALID_GLOW;
        spawnGhost(player, preview.frameLoc(), largeRam.previewFrameItem(),
                preview.frameTransform(), glow, state);
        spawnGhost(player, preview.beamLoc(), largeRam.previewBeamItem(),
                preview.beamTransform(), glow, state);
        spawnGhost(player, preview.chainFrontLoc(), largeRam.previewChainItem(),
                preview.chainTransform(), glow, state);
        spawnGhost(player, preview.chainRearLoc(), largeRam.previewChainItem(),
                preview.chainTransform(), glow, state);
        if (preview.valid()) {
            drawLargeRamFootprint(player, wall, face);
        }
    }

    private void renderFaceStickPreview(
            Player player,
            Block block,
            BlockFace face,
            boolean valid,
            SiegeBatteringRamService.FaceStickPreview pose,
            ItemStack visual,
            PoseKey key,
            PreviewState state
    ) {
        if (!pose.isUsable()) {
            return;
        }
        Color glow = valid ? VALID_GLOW : INVALID_GLOW;
        Transformation xform = new Transformation(
                new Vector3f(0f, 0f, 0f),
                pose.rotation(),
                scaleGhost(pose.scale()),
                new Quaternionf()
        );
        spawnGhost(player, pose.location(), visual, xform, glow, state);
    }

    private void renderSapperPreview(
            Player player,
            Block floor,
            boolean valid,
            PreviewState state
    ) {
        if (player == null || floor == null) {
            return;
        }
        Color glow = valid ? VALID_GLOW : INVALID_GLOW;
        SiegeSapperChargeService sapper = listener.getSapperChargeService();

        Location ghostAt = sapper.floorPlantLocation(floor);
        if (ghostAt == null) {
            return;
        }
        Transformation xform = sapper.previewFloorPlantTransformation(
                floor, player, SiegeSapperChargeService.PLANT_SCALE);
        spawnGhost(player, ghostAt,
                siegeService.getItems().createToolItem(SiegeToolType.SAPPER_CHARGE),
                xform, glow, state, ItemDisplay.ItemDisplayTransform.FIXED);

        sapper.previewTargetWall(player, floor).ifPresent(wall ->
                spawnBlockGlow(player, wall, glow, state));
    }

    private void renderLadderPreview(
            Player player,
            Block clicked,
            BlockFace hitFace,
            boolean valid,
            PreviewState state
    ) {
        if (player == null || clicked == null) {
            return;
        }
        SiegeLadderService ladder = listener.getSiegeLadderService();
        SiegeLadderService.LadderPlantPreview preview = ladder.buildPlantPreview(player, clicked, hitFace);
        if (!preview.isUsable()) {
            return;
        }
        Color glow = valid ? VALID_GLOW : INVALID_GLOW;
        ItemStack seg = preview.segmentVisual();
        Location foot = preview.footLoc().clone();
        foot.setYaw(0f);
        foot.setPitch(0f);
        // Exact placement transforms (no ghost scale)
        List<Transformation> xforms = preview.segmentTransforms();
        for (int i = 0; i < xforms.size(); i++) {
            boolean endGlow = i == 0 || i == xforms.size() - 1;
            spawnLadderGhost(player, foot, seg, xforms.get(i), glow, endGlow, state);
        }
        Block glowBlock = ladder.resolvePlantSite(player, clicked, hitFace)
                .map(SiegeLadderService.PlantSite::wall)
                .orElse(clicked);
        spawnBlockGlow(player, glowBlock, glow, state);
    }

    private void renderCastleGatePreview(
            Player player, Block clicked, BlockFace face, boolean valid, PreviewState state
    ) {
        SiegeCastleGateService.GatePlantPreview preview =
                listener.getCastleGateService().buildPlantPreview(player, clicked, face);
        if (!preview.isUsable()) {
            return;
        }
        Color glow = valid && preview.valid() ? VALID_GLOW : INVALID_GLOW;
        spawnGhost(player, preview.leftLoc(), preview.leftItem(),
                preview.leftTransform(), glow, state, ItemDisplay.ItemDisplayTransform.NONE);
        spawnGhost(player, preview.rightLoc(), preview.rightItem(),
                preview.rightTransform(), glow, state, ItemDisplay.ItemDisplayTransform.NONE);
        drawCastleGateFootprint(player, preview);
    }

    private void updateBracePreview(Player player, PreviewState state) {
        SiegeCastleGateService.BracePlantPreview preview =
                listener.getCastleGateService().buildBracePreview(player);
        if (!preview.isUsable()) {
            clearEntities(state);
            state.lastKey = null;
            return;
        }
        PoseKey key = new PoseKey(
                SiegeToolType.GATE_BRACE.name(),
                preview.minX(),
                preview.minY(),
                preview.minZ(),
                preview.width(),
                preview.valid() ? 1 : 0,
                preview.valid(),
                preview.gateKey() == null ? 0 : preview.gateKey().hashCode(),
                0,
                0
        );
        if (!key.equals(state.lastKey)) {
            state.lastKey = key;
            clearEntities(state);
            Color glow = preview.valid() ? VALID_GLOW : INVALID_GLOW;
            spawnGhost(player, preview.loc(), preview.item(),
                    preview.transform(), glow, state, ItemDisplay.ItemDisplayTransform.NONE);
        }
        if (state.hintTick % (HINT_PERIOD / 2) == 0) {
            if (!preview.valid() && preview.denyReason() != null && !preview.denyReason().isBlank()) {
                SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.DENY,
                        SiegeFeedback.plain(preview.denyReason())));
            } else {
                SiegeFeedback.softHint(player,
                        SiegeFeedback.plantPreviewHint(SiegeToolType.GATE_BRACE, preview.valid()));
            }
        }
    }

    private void drawCastleGateFootprint(Player player, SiegeCastleGateService.GatePlantPreview preview) {
        if (player == null || preview == null || player.getWorld() == null) {
            return;
        }
        Particle.DustOptions dust = new Particle.DustOptions(
                preview.valid() ? VALID_GLOW : INVALID_GLOW, 0.85f);
        org.bukkit.World world = player.getWorld();
        for (int i = 0; i < preview.width(); i++) {
            int x = preview.axisEastWest() ? preview.minX() + i : preview.minX();
            int z = preview.axisEastWest() ? preview.minZ() : preview.minZ() + i;
            for (int y = 0; y < preview.height(); y++) {
                Location at = new Location(world, x + 0.5, preview.minY() + y + 0.5, z + 0.5);
                player.spawnParticle(Particle.DUST, at, 1, 0.12, 0.12, 0.12, 0, dust);
            }
        }
    }

    private void spawnLadderGhost(
            Player viewer,
            Location at,
            ItemStack item,
            Transformation transform,
            Color glow,
            boolean glowing,
            PreviewState state
    ) {
        if (viewer == null || at == null || at.getWorld() == null || item == null || transform == null) {
            return;
        }
        Location spawnAt = at.clone();
        spawnAt.setYaw(0f);
        spawnAt.setPitch(0f);
        Transformation xform = new Transformation(
                new Vector3f(transform.getTranslation()),
                new Quaternionf(transform.getLeftRotation()),
                new Vector3f(transform.getScale()),
                new Quaternionf(transform.getRightRotation())
        );
        ItemDisplay display = spawnAt.getWorld().spawn(spawnAt, ItemDisplay.class, d -> {
            d.setItemStack(item.clone());
            d.setBillboard(Display.Billboard.FIXED);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setTransformation(xform);
            d.setGlowColorOverride(glow);
            d.setGlowing(glowing);
            d.setBrightness(LADDER_BRIGHTNESS);
            d.setShadowRadius(0f);
            d.setShadowStrength(0f);
            d.setPersistent(false);
            d.setVisibleByDefault(false);
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(0);
            d.setTeleportDuration(0);
            d.getPersistentDataContainer().set(PREVIEW_MARKER, PersistentDataType.BYTE, (byte) 1);
        });
        revealOnlyTo(viewer, display);
        // Re-apply after reveal so client-only ghosts get the full transform packet
        display.setInterpolationDuration(0);
        display.setTeleportDuration(0);
        display.setTransformation(xform);
        state.entities.add(display.getUniqueId());
    }

    private void spawnBlockGlow(Player viewer, Block block, Color glow, PreviewState state) {
        if (viewer == null || block == null || block.getWorld() == null) {
            return;
        }
        BlockData data = block.getBlockData();
        Location loc = block.getLocation();
        BlockDisplay display = loc.getWorld().spawn(loc, BlockDisplay.class, d -> {
            d.setBlock(data);
            d.setGlowing(true);
            d.setGlowColorOverride(glow);
            d.setPersistent(false);
            d.setShadowRadius(0f);
            d.setShadowStrength(0f);
            d.setBrightness(PREVIEW_BRIGHTNESS);
            d.setVisibleByDefault(false);
            d.setTransformation(new Transformation(
                    new Vector3f(-0.01f, -0.01f, -0.01f),
                    new AxisAngle4f(),
                    new Vector3f(1.02f, 1.02f, 1.02f),
                    new AxisAngle4f()
            ));
            d.getPersistentDataContainer().set(PREVIEW_MARKER, PersistentDataType.BYTE, (byte) 1);
        });
        revealOnlyTo(viewer, display);
        state.entities.add(display.getUniqueId());
    }

    /** Footprint dust — placer-only via player.spawnParticle (not world). */
    private void drawCatapultFootprint(Player player, Block floor, int yawSector) {
        if (player == null || floor == null || floor.getWorld() == null) {
            return;
        }
        Particle.DustOptions dust = new Particle.DustOptions(VALID_GLOW, 0.9f);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                Block cell = floor.getRelative(dx, 0, dz);
                Location corner = cell.getLocation().add(0.5, 1.02, 0.5);
                player.spawnParticle(Particle.DUST, corner, 2, 0.35, 0.02, 0.35, 0, dust);
            }
        }
        float yaw = yawSector * 90f;
        org.bukkit.util.Vector forward = new org.bukkit.util.Vector(
                -Math.sin(Math.toRadians(yaw)), 0, Math.cos(Math.toRadians(yaw)));
        Location center = floor.getLocation().add(0.5, 1.05, 0.5);
        Location tip = center.clone().add(forward.multiply(1.6));
        player.spawnParticle(Particle.DUST, tip, 3, 0.05, 0.05, 0.05, 0, dust);
    }

    private void drawLargeRamFootprint(Player player, Block wall, BlockFace hitFace) {
        if (player == null || wall == null || hitFace == null || wall.getWorld() == null) {
            return;
        }
        SiegeLargeBatteringRamService.LargeRamPlantPreview preview =
                listener.getLargeBatteringRamService().buildPlantPreview(player, wall, hitFace);
        if (!preview.isUsable() || preview.floorCenter() == null) {
            return;
        }
        Particle.DustOptions dust = new Particle.DustOptions(VALID_GLOW, 0.9f);
        int halfW = siegeService.getConfig().getLargeRamWidth() / 2;
        int halfL = siegeService.getConfig().getLargeRamLength() / 2;
        for (int along = -halfL; along <= halfL; along++) {
            for (int lat = -halfW; lat <= halfW; lat++) {
                Block cell = preview.floorCenter()
                        .getRelative(preview.outward(), along)
                        .getRelative(preview.lateral(), lat);
                Location corner = cell.getLocation().add(0.5, 1.02, 0.5);
                player.spawnParticle(Particle.DUST, corner, 2, 0.35, 0.02, 0.35, 0, dust);
            }
        }
        Location tip = wall.getLocation().add(0.5, 0.5, 0.5)
                .add(hitFace.getDirection().multiply(0.55));
        player.spawnParticle(Particle.DUST, tip, 4, 0.08, 0.08, 0.08, 0, dust);
    }

    private void spawnGhost(
            Player viewer,
            Location at,
            ItemStack item,
            Transformation transform,
            Color glow,
            PreviewState state
    ) {
        spawnGhost(viewer, at, item, transform, glow, state, ItemDisplay.ItemDisplayTransform.NONE);
    }

    private void spawnGhost(
            Player viewer,
            Location at,
            ItemStack item,
            Transformation transform,
            Color glow,
            PreviewState state,
            ItemDisplay.ItemDisplayTransform itemTransform
    ) {
        if (viewer == null || at == null || at.getWorld() == null || item == null || transform == null) {
            return;
        }
        ItemDisplay display = at.getWorld().spawn(at, ItemDisplay.class, d -> {
            d.setItemStack(item.clone());
            d.setBillboard(Display.Billboard.FIXED);
            d.setItemDisplayTransform(itemTransform);
            d.setTransformation(ghostTransform(transform));
            d.setGlowColorOverride(glow);
            d.setGlowing(true);
            d.setBrightness(PREVIEW_BRIGHTNESS);
            d.setShadowRadius(0f);
            d.setShadowStrength(0f);
            d.setPersistent(false);
            d.setVisibleByDefault(false);
            d.setInterpolationDuration(2);
            d.setTeleportDuration(2);
            d.getPersistentDataContainer().set(PREVIEW_MARKER, PersistentDataType.BYTE, (byte) 1);
        });
        revealOnlyTo(viewer, display);
        state.entities.add(display.getUniqueId());
    }

    /**
     * Show preview entity only to the placer; hide from every other online player.
     */
    private void revealOnlyTo(Player viewer, Entity entity) {
        if (viewer == null || entity == null) {
            return;
        }
        viewer.showEntity(plugin, entity);
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (!other.getUniqueId().equals(viewer.getUniqueId())) {
                other.hideEntity(plugin, entity);
            }
        }
    }

    /** Ensure a joining/world-changing player never sees existing ghosts. */
    private void hideAllPreviewsFrom(Player player) {
        if (player == null) {
            return;
        }
        for (PreviewState state : states.values()) {
            for (UUID entityId : state.entities) {
                Entity entity = Bukkit.getEntity(entityId);
                if (entity != null) {
                    player.hideEntity(plugin, entity);
                }
            }
        }
    }

    private static Transformation ghostTransform(Transformation base) {
        Vector3f scale = new Vector3f(base.getScale());
        scale.mul(GHOST_ALPHA_SCALE);
        return new Transformation(
                new Vector3f(base.getTranslation()),
                new Quaternionf(base.getLeftRotation()),
                scale,
                new Quaternionf(base.getRightRotation())
        );
    }

    private static Vector3f scaleGhost(Vector3f base) {
        return new Vector3f(base).mul(GHOST_ALPHA_SCALE);
    }

    private static Block resolveSapperFloor(Block hit, BlockFace face) {
        if (hit == null) {
            return null;
        }
        if (face == BlockFace.UP) {
            return hit;
        }
        if (face == BlockFace.DOWN) {
            return hit.getRelative(BlockFace.DOWN);
        }
        // Clicked wall — plant on floor block in front of the wall (same Y as base)
        Block floor = hit.getRelative(face.getOppositeFace());
        if (floor.getType().isAir() || floor.isLiquid()) {
            floor = hit.getRelative(BlockFace.DOWN);
        }
        return floor;
    }

    private PoseKey buildPoseKey(Player player, SiegeToolType type, Block block, BlockFace face) {
        boolean valid = switch (type) {
            case CATAPULT -> listener.getCatapultService().denyPlantReason(player, block).isEmpty();
            case BATTERING_RAM -> listener.getBatteringRamService().plantDenyReason(player, block).isEmpty();
            case LARGE_BATTERING_RAM -> listener.getLargeBatteringRamService()
                    .denyPlantReason(player, block, face).isEmpty();
            case FLAME_DRILL -> listener.getFlameDrillService().plantDenyReason(player, block).isEmpty();
            case SAPPER_CHARGE -> listener.getSapperChargeService().denyReason(player, block).isEmpty();
            case SIEGE_LADDER -> listener.getSiegeLadderService().plantDenyReason(player, block, face).isEmpty();
            case CASTLE_GATE -> listener.getCastleGateService().denyPlantReason(player, block, face).isEmpty();
            default -> false;
        };
        int yawSector = Math.round(SiegeDisplayMath.snapCardinalYaw(player.getLocation().getYaw()) / 90f) % 4;

        int px = block.getX();
        int py = block.getY();
        int pz = block.getZ();
        int wallX = Integer.MIN_VALUE;
        int wallY = Integer.MIN_VALUE;
        int wallZ = Integer.MIN_VALUE;
        if (type == SiegeToolType.SAPPER_CHARGE) {
            Optional<Block> wall = listener.getSapperChargeService().previewTargetWall(player, block);
            if (wall.isPresent()) {
                wallX = wall.get().getX();
                wallY = wall.get().getY();
                wallZ = wall.get().getZ();
            }
        }
        int poseFace = face.ordinal();
        if (type == SiegeToolType.SIEGE_LADDER) {
            Optional<SiegeLadderService.PlantSite> site =
                    listener.getSiegeLadderService().resolvePlantSite(player, block, face);
            if (site.isPresent()) {
                Block wall = site.get().wall();
                wallX = wall.getX();
                wallY = wall.getY();
                wallZ = wall.getZ();
                // Key off resolved wall base + outward face so mid-wall / floor aim matches plant
                px = wallX;
                py = wallY;
                pz = wallZ;
                poseFace = site.get().face().ordinal();
            }
        }
        if (type == SiegeToolType.CASTLE_GATE) {
            SiegeCastleGateService.GatePlantPreview preview =
                    listener.getCastleGateService().buildPlantPreview(player, block, face);
            if (preview.isUsable()) {
                px = preview.minX();
                py = preview.minY();
                pz = preview.minZ();
                wallX = preview.width();
                wallY = preview.height();
                wallZ = preview.axisEastWest() ? 1 : 0;
                poseFace = 0;
            }
        }

        return new PoseKey(
                type.name(),
                px,
                py,
                pz,
                poseFace,
                yawSector,
                valid,
                wallX,
                wallY,
                wallZ
        );
    }

    private void clearPreview(UUID playerId) {
        if (playerId == null) {
            return;
        }
        PreviewState state = states.remove(playerId);
        if (state != null) {
            clearEntities(state);
        }
    }

    private void clearEntities(PreviewState state) {
        if (state == null || state.entities.isEmpty()) {
            return;
        }
        for (UUID entityId : state.entities) {
            var entity = Bukkit.getEntity(entityId);
            if (entity != null) {
                entity.remove();
            }
        }
        state.entities.clear();
    }

    private record PoseKey(
            String tool,
            int x,
            int y,
            int z,
            int face,
            int yawSector,
            boolean valid,
            int wallX,
            int wallY,
            int wallZ
    ) {
    }

    private static final class PreviewState {
        private PoseKey lastKey;
        private final List<UUID> entities = new ArrayList<>();
        private int hintTick;
    }
}
