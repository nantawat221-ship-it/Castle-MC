package com.customore.siege;

import com.customore.CustomOrePlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Catapult explosives: ammo for planted catapults. Lob shots detonate on impact.
 * Hand-planting is disabled — load on a catapult only.
 */
public final class SiegeCatapultExplosiveService implements Listener {

    public static final String CATAPULT_SHOT_TAG = "catapult_shot";

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final SiegeStuckExplosiveFuse stuckFuse;
    private final Map<UUID, Long> plantCooldown = new ConcurrentHashMap<>();
    private SiegeCastleGateService castleGateService;

    public SiegeCatapultExplosiveService(
            CustomOrePlugin plugin, SiegeService siegeService, SiegeStuckExplosiveFuse stuckFuse
    ) {
        this.plugin = plugin;
        this.siegeService = siegeService;
        this.stuckFuse = stuckFuse;
    }

    public void setCastleGateService(SiegeCastleGateService castleGateService) {
        this.castleGateService = castleGateService;
    }

    /** Always denied — catapult explosives cannot be planted by hand. */
    public Optional<String> denyPlantReason(Player player, Block clicked, BlockFace hitFace) {
        return Optional.of("Catapult Explosives load on a planted Catapult only");
    }

    public void tryPlant(
            Player player,
            Block clicked,
            BlockFace hitFace,
            ItemStack explosiveItem,
            EquipmentSlot hand
    ) {
        if (player == null) {
            return;
        }
        Location at = clicked != null ? clicked.getLocation() : player.getLocation();
        SiegeFeedback.deny(player, at, "Catapult Explosives load on a planted Catapult only");
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plantCooldown.remove(event.getPlayer().getUniqueId());
    }

    /** Catapult lob shots detonate on impact — no stick / fuse. */
    public void handleCatapultShotHit(ProjectileHitEvent event, Snowball ball) {
        event.setCancelled(true);
        ResolvedHit hit = resolveProjectileHit(event, ball);
        ball.remove();
        detonate(hit.location(), hit.throwerId(), hit.tier(), hit.face(), null);
    }

    /**
     * Gate plane / hitbox caught this shot mid-flight — boom on the door instead of eating it.
     */
    public void detonateOnGate(Snowball ball, SiegeCastleGateService.DeployedGate gate) {
        if (ball == null || !ball.isValid()) {
            return;
        }
        UUID throwerId = null;
        try {
            String owner = ball.getPersistentDataContainer().get(
                    SiegeItems.Keys.SIEGE_ITEM_ID, PersistentDataType.STRING);
            if (owner != null && !owner.isBlank()) {
                throwerId = UUID.fromString(owner);
            }
        } catch (IllegalArgumentException ignored) {
        }
        if (throwerId == null && ball.getShooter() instanceof Player p) {
            throwerId = p.getUniqueId();
        }
        int tier = ball.getPersistentDataContainer().getOrDefault(
                SiegeItems.Keys.CATAPULT_EXPLOSIVE_TIER, PersistentDataType.INTEGER, 1);
        Location at = ball.getLocation().clone();
        String gateKey = gate != null ? gate.key : null;
        BlockFace face = gate != null ? gate.outward : BlockFace.NORTH;
        ball.remove();
        detonate(at, throwerId, tier, face, gateKey);
    }

    private record ResolvedHit(Location location, BlockFace face, UUID throwerId, int tier) {
    }

    private static ResolvedHit resolveProjectileHit(ProjectileHitEvent event, Snowball ball) {
        UUID throwerId = null;
        try {
            String raw = ball.getPersistentDataContainer().get(
                    SiegeItems.Keys.SIEGE_ITEM_ID, PersistentDataType.STRING);
            if (raw != null) {
                throwerId = UUID.fromString(raw);
            }
        } catch (Exception ignored) {
        }

        Integer tierBox = ball.getPersistentDataContainer().get(
                SiegeItems.Keys.CATAPULT_EXPLOSIVE_TIER, PersistentDataType.INTEGER);
        int tier = tierBox == null ? 1 : tierBox;

        Location hitLoc = ball.getLocation().clone();
        BlockFace face = BlockFace.UP;
        Block hitBlock = event.getHitBlock();
        if (hitBlock != null && event.getHitBlockFace() != null) {
            face = event.getHitBlockFace();
            hitLoc = hitBlock.getLocation().add(0.5, 0.5, 0.5)
                    .add(face.getDirection().multiply(0.52));
        } else if (event.getHitEntity() != null) {
            hitLoc = event.getHitEntity().getLocation().add(0, 0.5, 0);
        } else {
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
                            .add(face.getDirection().multiply(0.52));
                }
            }
        }
        return new ResolvedHit(hitLoc, face, throwerId, tier);
    }

    private void stickExplosive(Location location, BlockFace face, UUID throwerId, int tier, ItemStack visual) {
        World world = location.getWorld();
        if (world == null) {
            return;
        }
        int t = Math.max(1, Math.min(5, tier));
        ItemStack displayItem = visual == null || visual.getType().isAir()
                ? siegeService.getItems().createCatapultExplosive(t)
                : visual.clone();
        displayItem.setAmount(1);

        final BlockFace attachFace = face;
        Color glow = trailColorForTier(t);
        ItemDisplay display = world.spawn(location, ItemDisplay.class, d -> {
            d.setItemStack(displayItem);
            d.setBillboard(Display.Billboard.FIXED);
            d.setGlowColorOverride(glow);
            d.setGlowing(true);
            d.setTransformation(new Transformation(
                    new Vector3f(0f, 0f, 0f),
                    rotationForFace(attachFace),
                    new Vector3f(0.85f, 0.85f, 0.85f),
                    new AxisAngle4f()
            ));
            d.setPersistent(false);
        });

        TextDisplay countdown = stuckFuse.spawnCountdown(location.clone().add(0, 0.65, 0));

        world.playSound(location, Sound.BLOCK_WOOD_PLACE, SoundCategory.BLOCKS, 0.8f, 0.6f);
        world.spawnParticle(Particle.LAVA, location, 4, 0.1, 0.1, 0.1, 0);

        final UUID thrower = throwerId;
        stuckFuse.register(display, countdown, SiegeStuckExplosiveFuse.KIND_CATAPULT,
                (disp, cd) -> beginFuse(disp, cd, thrower, t, attachFace));
    }

    private void beginFuse(
            ItemDisplay display, TextDisplay countdown, UUID throwerId, int tier, BlockFace attachFace
    ) {
        int fuse = siegeService.getConfig().getCatapultExplosiveFuseTicks();
        Color glow = trailColorForTier(tier);
        Particle.DustOptions dust = new Particle.DustOptions(glow, 1.3f);
        World world = display.getWorld();
        if (world == null) {
            return;
        }
        final int t = tier;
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
            int left = fuse - ticks[0];
            if (left > 0 && countdown != null && countdown.isValid()) {
                double secs = left / 20.0;
                countdown.text(Component.text(String.format("%.1f", secs),
                        NamedTextColor.RED, TextDecoration.BOLD));
                countdown.teleport(display.getLocation().clone().add(0, 0.65, 0));
            }
            Location at = display.getLocation();
            at.getWorld().spawnParticle(Particle.DUST, at, 3, 0.1, 0.1, 0.1, 0.0, dust);
            at.getWorld().spawnParticle(Particle.FLAME, at, 2, 0.08, 0.08, 0.08, 0.001);
            at.getWorld().spawnParticle(Particle.SMOKE, at, 1, 0.05, 0.05, 0.05, 0.0);
            if (left <= fuse / 3) {
                at.getWorld().spawnParticle(Particle.SMALL_FLAME, at, 2, 0.1, 0.1, 0.1, 0.02);
            }
            if (ticks[0] % 4 == 0) {
                float pitch = 1.2f + (float) ticks[0] / Math.max(1f, fuse) * 0.8f;
                at.getWorld().playSound(at, Sound.BLOCK_FIRE_AMBIENT, SoundCategory.BLOCKS, 0.4f, pitch);
            }
            if (ticks[0] % 10 == 0 && throwerId != null) {
                Player thrower = plugin.getServer().getPlayer(throwerId);
                if (thrower != null && thrower.isOnline()) {
                    thrower.playSound(at, Sound.BLOCK_NOTE_BLOCK_HAT, SoundCategory.PLAYERS, 0.35f, 1.4f);
                }
            }
        }, 1L, 1L);

        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (sparkRef[0] != null) {
                sparkRef[0].cancel();
            }
            cleanupFuse(display, countdown);
            if (display.isValid()) {
                Location at = display.getLocation();
                display.remove();
                detonate(at, throwerId, t, attachFace, null);
            }
        }, Math.max(1L, fuse));
    }

    private void cleanupFuse(ItemDisplay display, TextDisplay countdown) {
        stuckFuse.cleanup(display.getUniqueId());
        if (countdown != null && countdown.isValid()) {
            countdown.remove();
        }
    }

    private void detonate(Location at, UUID throwerId, int tier, BlockFace stickFace, String gateKey) {
        World world = at.getWorld();
        if (world == null) {
            return;
        }
        CatapultExplosiveDefinition def = siegeService.getConfig().catapultExplosive(tier)
                .orElse(new CatapultExplosiveDefinition(tier, 25, 1, 5015, "Explosive"));
        int radius = def.radius();
        int damage = def.damage();

        if (throwerId != null) {
            Player shooter = plugin.getServer().getPlayer(throwerId);
            if (shooter != null && shooter.isOnline() && shooter.getWorld().equals(world)) {
                float rangeVol = (float) Math.max(2.5, shooter.getLocation().distance(at) / 10.0);
                shooter.playSound(at, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.BLOCKS, rangeVol, 0.75f);
                shooter.playSound(at, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, SoundCategory.WEATHER, rangeVol * 0.35f, 0.8f);
            }
        }
        playImpactBurst(at, tier, radius);

        boolean gateHit = false;
        if (castleGateService != null) {
            if (gateKey != null) {
                Optional<SiegeCastleGateService.DeployedGate> gateOpt =
                        castleGateService.findGateByKey(gateKey);
                if (gateOpt.isEmpty()) {
                    gateOpt = castleGateService.findGateAt(at);
                }
                if (gateOpt.isPresent()) {
                    gateHit = castleGateService.damageGate(
                            gateOpt.get(), damage, stickFace, throwerId);
                }
            }
            if (!gateHit) {
                gateHit = castleGateService.damageGatesNear(
                        at, Math.max(1.0, radius) + 1.25, damage, stickFace, throwerId) > 0;
            }
        }

        BlastResult blast = siegeService.blastSiegeSphere(
                at, radius, damage, throwerId, stickFace, null);
        int damaged = blast.damaged();
        int destroyed = blast.destroyed();

        Player thrower = throwerId == null ? null : plugin.getServer().getPlayer(throwerId);
        if (thrower != null && thrower.isOnline()) {
            if (gateHit) {
                SiegeFeedback.success(thrower, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                        SiegeFeedback.label("Explosive"),
                        SiegeFeedback.plain(" blasted the ", SiegeFeedback.SUCCESS),
                        SiegeFeedback.label("castle gate"),
                        SiegeFeedback.plain(" for ", SiegeFeedback.SUCCESS),
                        SiegeFeedback.value(String.valueOf(damage)),
                        SiegeFeedback.plain(" HP", SiegeFeedback.SUCCESS),
                        SiegeFeedback.sep(),
                        SiegeFeedback.value("T" + tier)));
            }
            if (destroyed > 0 || damaged > 0) {
                SiegeFeedback.success(thrower, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                        SiegeFeedback.label("Explosive"),
                        SiegeFeedback.plain(" hit ", SiegeFeedback.SUCCESS),
                        SiegeFeedback.value(String.valueOf(damaged)),
                        SiegeFeedback.plain(" block(s)", SiegeFeedback.SUCCESS),
                        SiegeFeedback.sep(),
                        SiegeFeedback.plain("destroyed ", SiegeFeedback.SUCCESS),
                        SiegeFeedback.value(String.valueOf(destroyed)),
                        SiegeFeedback.sep(),
                        SiegeFeedback.value("T" + tier)));
            } else if (!gateHit) {
                SiegeFeedback.warn(thrower, SiegeFeedback.line(SiegeFeedback.WARN, SiegeFeedback.label("Explosive"), SiegeFeedback.plain(" burst", SiegeFeedback.WARN), SiegeFeedback.dash(), SiegeFeedback.bold("nothing in range", SiegeFeedback.WARN)));
            }
        }
    }

    private void playImpactBurst(Location at, int tier, int radius) {
        World world = at.getWorld();
        if (world == null) {
            return;
        }
        int t = Math.max(1, Math.min(5, tier));
        double r = Math.max(1.0, radius);
        Color glow = trailColorForTier(t);
        Particle.DustOptions core = new Particle.DustOptions(glow, 2.0f);
        Particle.DustOptions spark = new Particle.DustOptions(Color.fromRGB(255, 240, 180), 1.2f);

        world.playSound(at, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.BLOCKS, 1.35f, 0.55f + t * 0.05f);
        world.playSound(at, Sound.ENTITY_DRAGON_FIREBALL_EXPLODE, SoundCategory.BLOCKS, 0.7f, 0.85f);
        world.playSound(at, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, SoundCategory.WEATHER, 0.55f, 0.7f + t * 0.05f);
        world.playSound(at, Sound.BLOCK_ANVIL_LAND, SoundCategory.BLOCKS, 0.45f, 0.4f);
        world.playSound(at, Sound.ITEM_FIRECHARGE_USE, SoundCategory.BLOCKS, 0.9f, 0.55f);

        world.spawnParticle(Particle.EXPLOSION, at, 1 + t / 2, 0.15, 0.15, 0.15, 0);
        world.spawnParticle(Particle.EXPLOSION_EMITTER, at, Math.max(1, t / 2));
        world.spawnParticle(Particle.FLASH, at, 1, 0, 0, 0, 0, Color.fromRGB(255, 255, 240));
        world.spawnParticle(Particle.FLAME, at, 28 + t * 8, r * 0.35, r * 0.35, r * 0.35, 0.06);
        world.spawnParticle(Particle.SMALL_FLAME, at, 20 + t * 6, r * 0.45, r * 0.45, r * 0.45, 0.04);
        world.spawnParticle(Particle.LAVA, at, 10 + t * 3, r * 0.3, r * 0.25, r * 0.3, 0);
        world.spawnParticle(Particle.DUST, at, 40 + t * 12, r * 0.55, r * 0.45, r * 0.55, 0.0, core);
        world.spawnParticle(Particle.DUST, at, 24 + t * 8, r * 0.7, r * 0.55, r * 0.7, 0.0, spark);
        world.spawnParticle(Particle.CRIT, at, 30 + t * 10, r * 0.5, r * 0.5, r * 0.5, 0.35);
        world.spawnParticle(Particle.SMOKE, at, 30 + t * 8, r * 0.5, r * 0.4, r * 0.5, 0.04);
        world.spawnParticle(Particle.LARGE_SMOKE, at, 12 + t * 3, r * 0.4, r * 0.35, r * 0.4, 0.03);
        world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, at, 14 + t * 4, r * 0.45, r * 0.3, r * 0.45, 0.02);

        Particle.DustOptions ring = new Particle.DustOptions(glow, 1.6f);
        for (int i = 0; i < 24; i++) {
            double ang = (Math.PI * 2.0 * i) / 24.0;
            double rad = r * 0.85;
            Location p = at.clone().add(Math.cos(ang) * rad, 0.15, Math.sin(ang) * rad);
            world.spawnParticle(Particle.DUST, p, 2, 0.05, 0.05, 0.05, 0.0, ring);
            world.spawnParticle(Particle.FLAME, p, 1, 0.02, 0.02, 0.02, 0.01);
        }
    }

    static Color trailColorForTier(int tier) {
        return switch (Math.max(1, Math.min(5, tier))) {
            case 1 -> Color.fromRGB(210, 170, 90);
            case 2 -> Color.fromRGB(255, 140, 40);
            case 3 -> Color.fromRGB(255, 60, 40);
            case 4 -> Color.fromRGB(200, 70, 255);
            default -> Color.fromRGB(80, 220, 255);
        };
    }

    private static AxisAngle4f rotationForFace(BlockFace face) {
        if (face == BlockFace.NORTH) {
            return new AxisAngle4f((float) Math.PI, 0f, 1f, 0f);
        }
        if (face == BlockFace.SOUTH) {
            return new AxisAngle4f(0f, 0f, 1f, 0f);
        }
        if (face == BlockFace.WEST) {
            return new AxisAngle4f((float) (Math.PI / 2.0), 0f, 1f, 0f);
        }
        if (face == BlockFace.EAST) {
            return new AxisAngle4f((float) (-Math.PI / 2.0), 0f, 1f, 0f);
        }
        if (face == BlockFace.DOWN) {
            return new AxisAngle4f((float) (Math.PI / 2.0), 1f, 0f, 0f);
        }
        return new AxisAngle4f((float) (-Math.PI / 2.0), 1f, 0f, 0f);
    }
}
