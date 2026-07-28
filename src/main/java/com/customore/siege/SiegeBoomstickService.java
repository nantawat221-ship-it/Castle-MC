package com.customore.siege;

import com.customore.CustomOrePlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Boomstick: thrown like a potion, sticks to surfaces, then auto-fuses and explodes.
 * Damages claim block HP or breaks soft wilderness blocks — never liquids or hard blocks.
 */
public final class SiegeBoomstickService implements Listener {

    private static final String PROJECTILE_TAG = "boomstick";
    // JSON pivot is at 8/16 and the tip ends at 16.5/16, rendered at 0.85 scale.
    private static final double PLANTED_CENTER_TO_TIP = 0.46;
    private static final double PLANTED_SURFACE_CLEARANCE = 0.06;

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final SiegeStuckExplosiveFuse stuckFuse;
    private final Map<UUID, Long> throwCooldown = new ConcurrentHashMap<>();
    private final Map<UUID, FlightVisual> flightVisuals = new ConcurrentHashMap<>();
    private SiegeCastleGateService castleGateService;

    public SiegeBoomstickService(
            CustomOrePlugin plugin, SiegeService siegeService, SiegeStuckExplosiveFuse stuckFuse
    ) {
        this.plugin = plugin;
        this.siegeService = siegeService;
        this.stuckFuse = stuckFuse;
    }

    public void setCastleGateService(SiegeCastleGateService castleGateService) {
        this.castleGateService = castleGateService;
    }

    public static boolean isBoomstickProjectile(org.bukkit.entity.Projectile projectile) {
        if (projectile == null) {
            return false;
        }
        String kind = projectile.getPersistentDataContainer().get(
                SiegeItems.Keys.SIEGE_ITEM_KIND, PersistentDataType.STRING);
        if (PROJECTILE_TAG.equals(kind)) {
            return true;
        }
        // Fallback: in-flight boomsticks always have a tracked visual.
        return false;
    }

    public boolean isInFlightBoomstick(UUID projectileId) {
        return projectileId != null && flightVisuals.containsKey(projectileId);
    }

    public boolean isBoomstickEntity(org.bukkit.entity.Projectile projectile) {
        return isBoomstickProjectile(projectile)
                || (projectile != null && isInFlightBoomstick(projectile.getUniqueId()));
    }

    /**
     * Stick a boomstick snowball onto a closed castle gate and start the fuse.
     * Called from gate projectile blocking (displays are not solid blocks).
     */
    public boolean tryStickProjectileToGate(
            org.bukkit.entity.Projectile projectile, SiegeCastleGateService.DeployedGate gate
    ) {
        if (!(projectile instanceof Snowball ball) || gate == null || !ball.isValid()) {
            return false;
        }
        if (!isBoomstickEntity(ball)) {
            return false;
        }
        // Fully open doors do not catch boomsticks.
        if (gate.open && !gate.animating) {
            return false;
        }
        if (gate.breached) {
            return false;
        }

        Vector impactVelocity = ball.getVelocity().clone();
        if (impactVelocity.lengthSquared() < 1e-6) {
            impactVelocity = gate.outward.getDirection().multiply(-0.4);
        }

        UUID throwerId = null;
        try {
            String raw = ball.getPersistentDataContainer().get(
                    SiegeItems.Keys.SIEGE_ITEM_ID, PersistentDataType.STRING);
            if (raw != null) {
                throwerId = UUID.fromString(raw);
            }
        } catch (Exception ignored) {
        }
        if (throwerId == null && ball.getShooter() instanceof Player shooter) {
            throwerId = shooter.getUniqueId();
        }

        BlockFace face = stickFaceForGate(gate, impactVelocity);
        Location hitLoc = impactPointOnGate(gate, ball.getLocation(), face);

        ItemStack visual = removeFlightVisual(ball.getUniqueId());
        if (visual == null || visual.getType().isAir()) {
            visual = siegeService.getItems().createToolItem(SiegeToolType.BOOMSTICK);
        }
        // Remove projectile first so gate tick cannot absorb it mid-stick.
        ball.remove();
        stickExplosive(hitLoc, face, impactVelocity, throwerId, visual, gate.key);
        return true;
    }

    private static BlockFace stickFaceForGate(
            SiegeCastleGateService.DeployedGate gate, Vector impactVelocity
    ) {
        Vector out = gate.outward.getDirection();
        // Approaching from outside (against outward) → stick on outside face.
        if (impactVelocity.dot(out) < 0) {
            return gate.outward;
        }
        return gate.outward.getOppositeFace();
    }

    private static Location impactPointOnGate(
            SiegeCastleGateService.DeployedGate gate, Location at, BlockFace face
    ) {
        Location hit = at.clone();
        double inset = 0.25;
        if (gate.axisEastWest) {
            hit.setZ(gate.minZ + 0.5);
            hit.setX(clamp(hit.getX(), gate.minX + inset, gate.minX + gate.width - inset));
            hit.setY(clamp(hit.getY(), gate.minY + inset, gate.minY + gate.height - inset));
        } else {
            hit.setX(gate.minX + 0.5);
            hit.setZ(clamp(hit.getZ(), gate.minZ + inset, gate.minZ + gate.width - inset));
            hit.setY(clamp(hit.getY(), gate.minY + inset, gate.minY + gate.height - inset));
        }
        // Sit proud of the door so the stick is visible (not buried in the leaf mesh).
        hit.add(face.getDirection().multiply(0.42));
        return hit;
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onThrow(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        if (event.getHand() != null && event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Player player = event.getPlayer();
        ItemStack hand = player.getInventory().getItemInMainHand();
        Optional<SiegeToolType> tool = siegeService.getItems().readToolType(hand);
        if (tool.isEmpty() || tool.get() != SiegeToolType.BOOMSTICK) {
            return;
        }
        if (action == Action.RIGHT_CLICK_BLOCK && event.getClickedBlock() != null
                && siegeService.findCoreBlock(event.getClickedBlock()).isPresent()) {
            return;
        }

        event.setCancelled(true);
        event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
        event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);

        long now = System.currentTimeMillis();
        int cooldownMs = siegeService.getConfig().getBoomstickCooldownMillis();
        if (SiegeFeedback.onCooldown(player, throwCooldown, cooldownMs, "Boomstick")) {
            return;
        }
        if (!siegeService.consumeSupplyForPlant(player, "boomstick")) {
            return;
        }
        throwCooldown.put(player.getUniqueId(), now);

        Location eye = player.getEyeLocation();
        Vector direction = eye.getDirection().normalize();
        double speed = siegeService.getConfig().getBoomstickThrowSpeed();
        Vector velocity = direction.multiply(speed).add(new Vector(0, 0.18, 0));

        Snowball ball = player.launchProjectile(Snowball.class, velocity);
        ball.setGravity(true);
        ball.setShooter(player);
        ItemStack flightItem = hand.clone();
        flightItem.setAmount(1);
        ball.setItem(new ItemStack(Material.AIR));
        ball.getPersistentDataContainer().set(
                SiegeItems.Keys.SIEGE_ITEM_KIND,
                PersistentDataType.STRING,
                PROJECTILE_TAG
        );
        ball.getPersistentDataContainer().set(
                SiegeItems.Keys.SIEGE_ITEM_ID,
                PersistentDataType.STRING,
                player.getUniqueId().toString()
        );
        spawnFlightVisual(ball, flightItem);

        if (player.getGameMode() != GameMode.CREATIVE
                && siegeService.getConfig().isBoomstickConsume()) {
            hand.setAmount(hand.getAmount() - 1);
        }

        World world = player.getWorld();
        world.playSound(eye, Sound.ENTITY_SPLASH_POTION_THROW, SoundCategory.PLAYERS, 0.9f, 0.75f);
        world.spawnParticle(Particle.FLAME, eye, 6, 0.05, 0.05, 0.05, 0.01);
        SiegeFeedback.success(player, SiegeFeedback.line(SiegeFeedback.SUCCESS, SiegeFeedback.label("Boomstick"), SiegeFeedback.plain(" thrown", SiegeFeedback.SUCCESS), SiegeFeedback.dash(), SiegeFeedback.plain("fuse starts on impact", SiegeFeedback.SUCCESS)));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        throwCooldown.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onHit(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof Snowball ball)) {
            return;
        }
        if (!isBoomstickEntity(ball)) {
            return;
        }
        event.setCancelled(true);

        UUID throwerId = null;
        try {
            String raw = ball.getPersistentDataContainer().get(
                    SiegeItems.Keys.SIEGE_ITEM_ID, PersistentDataType.STRING);
            if (raw != null) {
                throwerId = UUID.fromString(raw);
            }
        } catch (Exception ignored) {
        }
        if (throwerId == null && ball.getShooter() instanceof Player shooter) {
            throwerId = shooter.getUniqueId();
        }

        Vector impactVelocity = ball.getVelocity().clone();
        Location hitLoc = ball.getLocation().clone();
        BlockFace face = BlockFace.UP;
        Block hitBlock = event.getHitBlock();
        String gateKey = null;

        // Prefer sticking to a closed castle gate whenever the projectile hits near one.
        if (castleGateService != null) {
            Optional<SiegeCastleGateService.DeployedGate> gateOpt = Optional.empty();
            if (event.getHitEntity() != null) {
                gateOpt = castleGateService.findGateByHitbox(event.getHitEntity().getUniqueId());
            }
            if (gateOpt.isEmpty()) {
                Location from = ball.getLocation().clone();
                Vector dir = impactVelocity.lengthSquared() > 1e-6
                        ? impactVelocity.clone().normalize()
                        : new Vector(0, 0, 1);
                gateOpt = castleGateService.findClosedGateHit(
                        from.clone().subtract(dir.clone().multiply(1.0)),
                        from.clone().add(dir.clone().multiply(1.0)));
            }
            if (gateOpt.isEmpty()) {
                gateOpt = castleGateService.findGateAt(ball.getLocation());
            }
            if (gateOpt.isPresent() && !(gateOpt.get().open && !gateOpt.get().animating)) {
                SiegeCastleGateService.DeployedGate g = gateOpt.get();
                // Delegate to the shared stick path (also used by gate projectile blocking).
                if (tryStickProjectileToGate(ball, g)) {
                    return;
                }
            }
        }

        if (gateKey == null && hitBlock != null && event.getHitBlockFace() != null) {
            face = event.getHitBlockFace();
            hitLoc = hitBlock.getLocation().add(0.5, 0.5, 0.5)
                    .add(face.getDirection().multiply(0.5));
        } else if (gateKey == null && event.getHitEntity() != null) {
            hitLoc = event.getHitEntity().getLocation().add(0, 0.5, 0);
            face = BlockFace.UP;
        } else if (gateKey == null) {
            Vector vel = ball.getVelocity();
            if (vel.lengthSquared() > 0.0001) {
                RayTraceResult ray = ball.getWorld().rayTraceBlocks(
                        ball.getLocation().subtract(vel.clone().normalize().multiply(0.4)),
                        vel,
                        1.5,
                        FluidCollisionMode.NEVER,
                        true
                );
                if (ray != null && ray.getHitBlock() != null && ray.getHitBlockFace() != null) {
                    hitBlock = ray.getHitBlock();
                    face = ray.getHitBlockFace();
                    hitLoc = hitBlock.getLocation().add(0.5, 0.5, 0.5)
                            .add(face.getDirection().multiply(0.5));
                }
            }
        }

        ItemStack visual = removeFlightVisual(ball.getUniqueId());
        if (visual == null || visual.getType().isAir()) {
            visual = siegeService.getItems().createToolItem(SiegeToolType.BOOMSTICK);
        }
        ball.remove();
        stickExplosive(hitLoc, face, impactVelocity, throwerId, visual, gateKey);
    }

    private void stickExplosive(
            Location location, BlockFace face, Vector impactVelocity, UUID throwerId, ItemStack visual,
            String gateKey
    ) {
        World world = location.getWorld();
        if (world == null) {
            return;
        }
        ItemStack displayItem = visual == null || visual.getType().isAir()
                ? siegeService.getItems().createToolItem(SiegeToolType.BOOMSTICK)
                : visual.clone();
        displayItem.setAmount(1);

        final BlockFace attachFace = face;
        Vector tipDirection = plantedTipDirection(attachFace, impactVelocity);
        Quaternionf plantedRotation = plantedRotation(tipDirection);
        // The ItemDisplay location is its center, not the model tip. Place its center
        // behind the contact point so only the pointed tip touches the surface.
        Location displayLocation = location.clone()
                .subtract(tipDirection.clone().multiply(PLANTED_CENTER_TO_TIP))
                .add(attachFace.getDirection().multiply(PLANTED_SURFACE_CLEARANCE));
        ItemDisplay display = world.spawn(displayLocation, ItemDisplay.class, d -> {
            d.setItemStack(displayItem);
            d.setBillboard(org.bukkit.entity.Display.Billboard.FIXED);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setGlowColorOverride(Color.ORANGE);
            d.setGlowing(true);
            d.setTransformation(new Transformation(
                    new Vector3f(0f, 0f, 0f),
                    plantedRotation,
                    new Vector3f(0.85f, 0.85f, 0.85f),
                    new Quaternionf()
            ));
            d.setPersistent(false);
        });

        TextDisplay countdown = stuckFuse.spawnCountdown(location.clone().add(0, 0.65, 0));

        world.playSound(location, Sound.BLOCK_WOOD_PLACE, SoundCategory.BLOCKS, 0.8f, 0.6f);
        world.spawnParticle(Particle.LAVA, location, 4, 0.1, 0.1, 0.1, 0);

        final UUID thrower = throwerId;
        final String stuckGateKey = gateKey;
        stuckFuse.register(display, countdown, SiegeStuckExplosiveFuse.KIND_BOOMSTICK,
                (disp, cd) -> beginFuse(disp, cd, thrower, attachFace, stuckGateKey));
        stuckFuse.armImmediately(display);
    }

    private void beginFuse(
            ItemDisplay display, TextDisplay countdown, UUID throwerId, BlockFace attachFace, String gateKey
    ) {
        int fuse = siegeService.getConfig().getBoomstickFuseTicks();
        if (countdown != null && countdown.isValid()) {
            countdown.text(Component.text(formatCountdown(fuse),
                    NamedTextColor.RED, TextDecoration.BOLD));
        }
        final int[] ticks = {0};
        final BukkitTask[] sparkRef = new BukkitTask[1];
        sparkRef[0] = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            if (!display.isValid()) {
                if (sparkRef[0] != null) {
                    sparkRef[0].cancel();
                }
                cleanupFuse(display, countdown);
                return;
            }
            ticks[0]++;
            int left = Math.max(0, fuse - ticks[0]);
            Location at = display.getLocation();
            if (countdown != null && countdown.isValid()) {
                countdown.text(Component.text(formatCountdown(left),
                        NamedTextColor.RED, TextDecoration.BOLD));
                countdown.teleport(at.clone().add(0, 0.65, 0));
            }
            at.getWorld().spawnParticle(Particle.FLAME, at, 2, 0.08, 0.08, 0.08, 0.001);
            at.getWorld().spawnParticle(Particle.SMOKE, at, 1, 0.05, 0.05, 0.05, 0.0);
            if (ticks[0] % 4 == 0) {
                at.getWorld().playSound(at, Sound.BLOCK_FIRE_AMBIENT, SoundCategory.BLOCKS, 0.35f, 1.4f);
            }
        }, 1L, 2L);

        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (sparkRef[0] != null) {
                sparkRef[0].cancel();
            }
            cleanupFuse(display, countdown);
            if (display.isValid()) {
                Location at = display.getLocation();
                display.remove();
                detonate(at, throwerId, attachFace, gateKey);
            }
        }, Math.max(1L, fuse));
    }

    private void cleanupFuse(ItemDisplay display, TextDisplay countdown) {
        stuckFuse.cleanup(display.getUniqueId());
        if (countdown != null && countdown.isValid()) {
            countdown.remove();
        }
    }

    private static String formatCountdown(int ticksLeft) {
        return String.format("%.1f", Math.max(0, ticksLeft) / 20.0);
    }

    private void detonate(Location at, UUID throwerId, BlockFace stickFace, String gateKey) {
        World world = at.getWorld();
        if (world == null) {
            return;
        }
        world.playSound(at, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.BLOCKS, 1.1f, 0.85f);
        world.playSound(at, Sound.ITEM_FIRECHARGE_USE, SoundCategory.BLOCKS, 1f, 0.7f);
        world.spawnParticle(Particle.EXPLOSION, at, 1);
        world.spawnParticle(Particle.FLAME, at, 22, 0.28, 0.28, 0.28, 0.04);
        world.spawnParticle(Particle.LAVA, at, 6, 0.2, 0.2, 0.2, 0);
        world.spawnParticle(Particle.SMOKE, at, 12, 0.25, 0.25, 0.25, 0.01);

        int radius = siegeService.getConfig().getBoomstickRadius();
        int damage = siegeService.getConfig().getBoomstickDamagePerBlast();
        if (gateKey != null && castleGateService != null) {
            Optional<SiegeCastleGateService.DeployedGate> gateOpt =
                    castleGateService.findGateByKey(gateKey);
            if (gateOpt.isEmpty()) {
                gateOpt = castleGateService.findGateAt(at);
            }
            if (gateOpt.isPresent()) {
                castleGateService.damageGate(gateOpt.get(), damage, stickFace, throwerId);
                Player thrower = throwerId == null ? null : plugin.getServer().getPlayer(throwerId);
                if (thrower != null && thrower.isOnline()) {
                    SiegeFeedback.success(thrower, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                            SiegeFeedback.label("Boomstick"),
                            SiegeFeedback.plain(" blasted the ", SiegeFeedback.SUCCESS),
                            SiegeFeedback.label("castle gate"),
                            SiegeFeedback.plain(" for ", SiegeFeedback.SUCCESS),
                            SiegeFeedback.value(String.valueOf(damage)),
                            SiegeFeedback.plain(" HP", SiegeFeedback.SUCCESS)));
                }
                // Still splash nearby walls, but gate already took the primary hit.
            }
        }
        BlastResult blast = siegeService.blastSiegeSphere(
                at, radius, damage, throwerId, stickFace, null);
        int damaged = blast.damaged();
        int destroyed = blast.destroyed();

        Player thrower = throwerId == null ? null : plugin.getServer().getPlayer(throwerId);
        if (thrower != null && thrower.isOnline() && gateKey == null) {
            if (destroyed > 0 || damaged > 0) {
                SiegeFeedback.success(thrower, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                        SiegeFeedback.label("Boomstick"),
                        SiegeFeedback.plain(" hit ", SiegeFeedback.SUCCESS),
                        SiegeFeedback.value(String.valueOf(damaged)),
                        SiegeFeedback.plain(" block(s)", SiegeFeedback.SUCCESS),
                        SiegeFeedback.sep(),
                        SiegeFeedback.plain("destroyed ", SiegeFeedback.SUCCESS),
                        SiegeFeedback.value(String.valueOf(destroyed))));
            } else {
                SiegeFeedback.warn(thrower, SiegeFeedback.line(SiegeFeedback.WARN, SiegeFeedback.label("Boomstick"), SiegeFeedback.plain(" burst", SiegeFeedback.WARN), SiegeFeedback.dash(), SiegeFeedback.bold("nothing in range", SiegeFeedback.WARN)));
            }
        } else if (thrower != null && thrower.isOnline() && gateKey != null && (destroyed > 0 || damaged > 0)) {
            SiegeFeedback.success(thrower, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                    SiegeFeedback.plain("Also hit ", SiegeFeedback.SUCCESS),
                    SiegeFeedback.value(String.valueOf(damaged)),
                    SiegeFeedback.plain(" nearby block(s)", SiegeFeedback.SUCCESS)));
        }
    }

    private void spawnFlightVisual(Snowball ball, ItemStack item) {
        ItemDisplay display = ball.getWorld().spawn(ball.getLocation(), ItemDisplay.class, d -> {
            d.setItemStack(item);
            d.setBillboard(org.bukkit.entity.Display.Billboard.FIXED);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setGlowColorOverride(Color.fromRGB(110, 245, 255));
            d.setGlowing(true);
            d.setBrightness(new org.bukkit.entity.Display.Brightness(14, 14));
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(1);
            d.setTeleportDuration(1);
            d.setPersistent(false);
        });

        final float[] spin = {0f};
        BukkitTask task = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            if (!ball.isValid() || !display.isValid()) {
                removeFlightVisual(ball.getUniqueId());
                return;
            }
            Vector velocity = ball.getVelocity();
            Vector3f direction = new Vector3f(
                    (float) velocity.getX(), (float) velocity.getY(), (float) velocity.getZ());
            if (direction.lengthSquared() < 1.0e-6f) {
                direction.set(0f, -1f, 0f);
            } else {
                direction.normalize();
            }
            spin[0] += 0.72f;
            Quaternionf rotation = new Quaternionf()
                    .rotationTo(new Vector3f(-1f, 0f, 0f), direction)
                    .rotateAxis(spin[0], -1f, 0f, 0f);
            display.teleport(ball.getLocation());
            display.setTransformation(new Transformation(
                    new Vector3f(), rotation, new Vector3f(0.72f), new Quaternionf()));
            ball.getWorld().spawnParticle(
                    Particle.ENCHANT, ball.getLocation(), 2, 0.04, 0.04, 0.04, 0.01);
        }, 0L, 1L);
        flightVisuals.put(ball.getUniqueId(), new FlightVisual(display, task, item.clone()));
    }

    private ItemStack removeFlightVisual(UUID projectileId) {
        FlightVisual flight = flightVisuals.remove(projectileId);
        if (flight == null) {
            return null;
        }
        flight.task.cancel();
        if (flight.display.isValid()) {
            flight.display.remove();
        }
        return flight.item.clone();
    }

    private static Vector plantedTipDirection(BlockFace face, Vector impactVelocity) {
        Vector inward = face.getDirection().multiply(-1.0);
        Vector tangent = impactVelocity == null ? new Vector() : impactVelocity.clone();
        tangent.subtract(face.getDirection().multiply(tangent.dot(face.getDirection())));
        if (tangent.lengthSquared() < 1.0e-5) {
            tangent = face == BlockFace.UP || face == BlockFace.DOWN
                    ? new Vector(0.65, 0, 0.25)
                    : new Vector(0, -0.45, 0);
        } else {
            tangent.normalize();
        }

        // Tip points into the surface; tangent component leaves the shaft visibly leaned.
        return inward.multiply(0.88).add(tangent.multiply(0.48)).normalize();
    }

    private static Quaternionf plantedRotation(Vector tipDirection) {
        Vector3f target = new Vector3f(
                (float) tipDirection.getX(),
                (float) tipDirection.getY(),
                (float) tipDirection.getZ());
        return new Quaternionf().rotationTo(new Vector3f(-1f, 0f, 0f), target);
    }

    private record FlightVisual(ItemDisplay display, BukkitTask task, ItemStack item) {
    }
}
