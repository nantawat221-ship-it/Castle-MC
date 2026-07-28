package com.customore.siege;

import com.customore.CustomOrePlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Siege Blast Charge: plant on floor as an entity, prime with Flint and Steel, then detonate.
 */
public final class SiegeExplosivePlantService {

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final SiegeStuckExplosiveFuse stuckFuse;
    private final Map<UUID, Long> plantCooldown = new ConcurrentHashMap<>();

    public SiegeExplosivePlantService(
            CustomOrePlugin plugin,
            SiegeService siegeService,
            SiegeStuckExplosiveFuse stuckFuse
    ) {
        this.plugin = plugin;
        this.siegeService = siegeService;
        this.stuckFuse = stuckFuse;
    }

    public void onQuit(UUID playerId) {
        if (playerId != null) {
            plantCooldown.remove(playerId);
        }
    }

    public Optional<String> denyPlantReason(Player player, Block clicked, BlockFace hitFace) {
        if (player == null || clicked == null) {
            return Optional.of("Invalid plant.");
        }
        Optional<Block> floorOpt = SiegeBlockEligibility.resolveFloorPlant(clicked, hitFace);
        if (floorOpt.isEmpty()) {
            return Optional.of("Right-click the top of a floor block to plant.");
        }
        Block floor = floorOpt.get();
        if (siegeService.findCoreBlock(floor).isPresent()) {
            return Optional.of("Cannot plant on the Castle Core.");
        }
        if (siegeService.findClaimAt(floor).isEmpty()
                && !SiegeBlockEligibility.isWildernessBreakable(siegeService.getConfig(), floor)) {
            return Optional.of("Need a breakable floor in wilderness.");
        }
        return Optional.empty();
    }

    public void tryPlant(
            Player player,
            Block clicked,
            BlockFace hitFace,
            ItemStack explosiveItem,
            EquipmentSlot hand
    ) {
        if (player == null || clicked == null || explosiveItem == null || explosiveItem.getType().isAir()) {
            return;
        }
        if (siegeService.getItems().readToolType(explosiveItem)
                .filter(t -> t == SiegeToolType.EXPLOSIVE).isEmpty()) {
            return;
        }

        Optional<String> deny = denyPlantReason(player, clicked, hitFace);
        if (deny.isPresent()) {
            SiegeFeedback.deny(player, clicked.getLocation(), deny.get());
            return;
        }

        long now = System.currentTimeMillis();
        if (SiegeFeedback.onCooldown(player, plantCooldown, 500L, "Explosive")) {
            return;
        }
        if (!siegeService.consumeSupplyForPlant(player, "explosive")) {
            return;
        }
        plantCooldown.put(player.getUniqueId(), now);

        Block floor = SiegeBlockEligibility.resolveFloorPlant(clicked, hitFace).get();
        Location plantAt = floor.getLocation().add(0.5, 1.02, 0.5);
        ItemStack displayItem = explosiveItem.clone();
        displayItem.setAmount(1);

        ItemDisplay display = plantAt.getWorld().spawn(plantAt, ItemDisplay.class, d -> {
            d.setItemStack(displayItem);
            d.setBillboard(Display.Billboard.FIXED);
            d.setGlowColorOverride(Color.ORANGE);
            d.setGlowing(true);
            d.setTransformation(new Transformation(
                    new Vector3f(0f, 0f, 0f),
                    new AxisAngle4f(),
                    new Vector3f(0.85f, 0.85f, 0.85f),
                    new AxisAngle4f()
            ));
            d.setPersistent(false);
        });

        TextDisplay countdown = stuckFuse.spawnCountdown(plantAt.clone().add(0, 0.65, 0));
        stuckFuse.register(display, countdown, SiegeStuckExplosiveFuse.KIND_EXPLOSIVE,
                (disp, cd) -> beginFuse(disp, cd, player.getUniqueId()));

        plantAt.getWorld().playSound(plantAt, Sound.BLOCK_WOOD_PLACE, SoundCategory.BLOCKS, 0.8f, 0.6f);
        plantAt.getWorld().spawnParticle(Particle.LAVA, plantAt, 4, 0.1, 0.1, 0.1, 0);

        if (siegeService.getConfig().isExplosiveConsume()
                && player.getGameMode() != GameMode.CREATIVE
                && hand != null) {
            ItemStack handStack = hand == EquipmentSlot.OFF_HAND
                    ? player.getInventory().getItemInOffHand()
                    : player.getInventory().getItemInMainHand();
            if (handStack != null && handStack.getAmount() > 0) {
                handStack.setAmount(handStack.getAmount() - 1);
            }
        }
        SiegeFeedback.success(player, SiegeFeedback.line(SiegeFeedback.SUCCESS, SiegeFeedback.label("Blast charge"), SiegeFeedback.plain(" planted", SiegeFeedback.SUCCESS), SiegeFeedback.dash(), SiegeFeedback.action("Flint and Steel"), SiegeFeedback.plain(" to light the fuse", SiegeFeedback.SUCCESS)));
    }

    private void beginFuse(ItemDisplay display, TextDisplay countdown, UUID planterId) {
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
                detonate(at, planterId);
            }
        }, Math.max(1L, fuse));
    }

    private void cleanupFuse(ItemDisplay display, TextDisplay countdown) {
        stuckFuse.cleanup(display.getUniqueId());
        if (countdown != null && countdown.isValid()) {
            countdown.remove();
        }
    }

    private void detonate(Location at, UUID planterId) {
        if (at == null || at.getWorld() == null) {
            return;
        }
        at.getWorld().playSound(at, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.BLOCKS, 1.1f, 0.85f);
        at.getWorld().playSound(at, Sound.ITEM_FIRECHARGE_USE, SoundCategory.BLOCKS, 1f, 0.7f);
        at.getWorld().spawnParticle(Particle.EXPLOSION, at, 1);
        at.getWorld().spawnParticle(Particle.FLAME, at, 22, 0.28, 0.28, 0.28, 0.04);
        at.getWorld().spawnParticle(Particle.SMOKE, at, 12, 0.25, 0.25, 0.25, 0.01);

        int radius = siegeService.getConfig().getExplosiveRadius();
        int damage = siegeService.getConfig().getExplosiveDamagePerBlast();
        BlastResult blast = siegeService.blastSiegeSphere(
                at, radius, damage, planterId, BlockFace.UP, null);

        Player planter = planterId == null ? null : plugin.getServer().getPlayer(planterId);
        if (planter != null && planter.isOnline()) {
            if (blast.destroyed() > 0 || blast.damaged() > 0) {
                SiegeFeedback.success(planter, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                        SiegeFeedback.label("Blast"),
                        SiegeFeedback.plain(" hit ", SiegeFeedback.SUCCESS),
                        SiegeFeedback.value(String.valueOf(blast.damaged())),
                        SiegeFeedback.plain(" block(s)", SiegeFeedback.SUCCESS),
                        SiegeFeedback.sep(),
                        SiegeFeedback.plain("destroyed ", SiegeFeedback.SUCCESS),
                        SiegeFeedback.value(String.valueOf(blast.destroyed()))));
            } else {
                SiegeFeedback.warn(planter, SiegeFeedback.line(SiegeFeedback.WARN, SiegeFeedback.label("Blast charge"), SiegeFeedback.plain(" burst", SiegeFeedback.WARN), SiegeFeedback.dash(), SiegeFeedback.bold("nothing in range", SiegeFeedback.WARN)));
            }
        }
    }

    private static String formatCountdown(int ticksLeft) {
        return String.format("%.1f", Math.max(0, ticksLeft) / 20.0);
    }
}
