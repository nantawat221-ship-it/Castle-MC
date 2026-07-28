package com.customore.siege;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.block.Block;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.entity.Interaction;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.persistence.PersistentDataType;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Stuck siege explosives wait for Flint and Steel before the fuse countdown starts.
 */
public final class SiegeStuckExplosiveFuse implements Listener {

    static final String KIND_BOOMSTICK = "stuck_boomstick";
    static final String KIND_CATAPULT = "stuck_catapult_explosive";
    static final String KIND_EXPLOSIVE = "stuck_explosive";

    @FunctionalInterface
    public interface FuseStarter {
        void start(ItemDisplay display, TextDisplay countdown);
    }

    private static final float HITBOX_WIDTH = 0.65f;
    private static final float HITBOX_HEIGHT = 0.55f;
    private static final double BLOCK_PRIME_RADIUS = 1.35;

    private final Map<UUID, StuckExplosiveRegistration> registrations = new ConcurrentHashMap<>();
    private final Map<UUID, StuckExplosiveRegistration> waiting = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> hitboxToDisplay = new ConcurrentHashMap<>();
    private final Set<UUID> lit = ConcurrentHashMap.newKeySet();

    public SiegeStuckExplosiveFuse() {
    }

    public void register(ItemDisplay display, TextDisplay countdown, String kind, FuseStarter starter) {
        if (display == null || starter == null) {
            return;
        }
        display.getPersistentDataContainer().set(
                SiegeItems.Keys.SIEGE_ITEM_KIND, PersistentDataType.STRING, kind);
        UUID hitboxId = spawnHitbox(display.getLocation());
        StuckExplosiveRegistration registration = new StuckExplosiveRegistration(
                display.getUniqueId(), entityId(countdown), hitboxId, starter);
        registrations.put(display.getUniqueId(), registration);
        waiting.put(display.getUniqueId(), registration);
        if (hitboxId != null) {
            hitboxToDisplay.put(hitboxId, display.getUniqueId());
        }
        if (countdown != null && countdown.isValid()) {
            countdown.text(Component.text("F&S", NamedTextColor.GOLD));
        }
    }

    public TextDisplay spawnCountdown(Location location) {
        World world = location == null ? null : location.getWorld();
        if (world == null) {
            return null;
        }
        return world.spawn(location, TextDisplay.class, d -> {
            d.setBillboard(Display.Billboard.CENTER);
            d.setAlignment(TextDisplay.TextAlignment.CENTER);
            d.setSeeThrough(true);
            d.setShadowed(true);
            d.setPersistent(false);
            d.text(Component.text("F&S", NamedTextColor.GOLD, TextDecoration.BOLD));
        });
    }

    public static boolean isStuckExplosiveKind(String kind) {
        return KIND_BOOMSTICK.equals(kind)
                || KIND_CATAPULT.equals(kind)
                || KIND_EXPLOSIVE.equals(kind);
    }

    public static Optional<String> readKind(ItemDisplay display) {
        if (display == null) {
            return Optional.empty();
        }
        String kind = display.getPersistentDataContainer().get(
                SiegeItems.Keys.SIEGE_ITEM_KIND, PersistentDataType.STRING);
        return isStuckExplosiveKind(kind) ? Optional.of(kind) : Optional.empty();
    }

    public boolean isFusing(UUID displayId) {
        return displayId != null && lit.contains(displayId);
    }

    /**
     * Sneak + left-click pickup: removes a stuck explosive and returns the siege item.
     *
     * @return true if the display was a stuck explosive (including deny cases)
     */
    public boolean tryPickup(Player player, ItemDisplay display, SiegeItems items) {
        Optional<String> kindOpt = readKind(display);
        if (kindOpt.isEmpty() || player == null || items == null) {
            return false;
        }
        Location at = display.getLocation();
        UUID displayId = display.getUniqueId();

        if (isFusing(displayId)) {
            SiegeFeedback.deny(player, at, "Can't retrieve — fuse is lit");
            return true;
        }

        ItemStack reward = rewardForKind(kindOpt.get(), display, items);
        if (reward == null || reward.getType().isAir()) {
            return true;
        }

        cleanup(displayId);
        if (display.isValid()) {
            display.remove();
        }

        SiegeFeedback.giveOrDrop(player, reward);
        player.playSound(at, Sound.ENTITY_ITEM_PICKUP, SoundCategory.PLAYERS, 0.65f, 1.15f);
        SiegeFeedback.success(player, pickupMessage(kindOpt.get(), reward, items));
        return true;
    }

    private static ItemStack rewardForKind(String kind, ItemDisplay display, SiegeItems items) {
        if (KIND_BOOMSTICK.equals(kind)) {
            return items.createToolItem(SiegeToolType.BOOMSTICK);
        }
        if (KIND_CATAPULT.equals(kind)) {
            int tier = items.readCatapultExplosiveTier(display.getItemStack()).orElse(1);
            return items.createCatapultExplosive(tier);
        }
        if (KIND_EXPLOSIVE.equals(kind)) {
            return items.createToolItem(SiegeToolType.EXPLOSIVE);
        }
        return null;
    }

    private static String pickupMessage(String kind, ItemStack reward, SiegeItems items) {
        if (KIND_BOOMSTICK.equals(kind)) {
            return "Boomstick retrieved.";
        }
        if (KIND_CATAPULT.equals(kind)) {
            int tier = items.readCatapultExplosiveTier(reward).orElse(1);
            return "Explosive " + tier + " retrieved.";
        }
        if (KIND_EXPLOSIVE.equals(kind)) {
            return "Explosive charge retrieved.";
        }
        return "Explosive retrieved.";
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPrime(PlayerInteractAtEntityEvent event) {
        if (!(event.getRightClicked() instanceof ItemDisplay display)) {
            return;
        }
        if (readKind(display).isEmpty()) {
            return;
        }
        event.setCancelled(true);
        tryPrime(event.getPlayer(), display, event.getHand());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHitboxPrime(PlayerInteractEntityEvent event) {
        UUID displayId = hitboxToDisplay.get(event.getRightClicked().getUniqueId());
        if (displayId == null) {
            return;
        }
        Entity entity = Bukkit.getEntity(displayId);
        if (!(entity instanceof ItemDisplay display)) {
            return;
        }
        event.setCancelled(true);
        tryPrime(event.getPlayer(), display, event.getHand());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockPrime(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        ItemStack hand = handStack(event.getPlayer(), event.getHand());
        if (!isFlintAndSteel(hand)) {
            return;
        }
        Block clicked = event.getClickedBlock();
        if (clicked == null) {
            return;
        }
        Location searchAt = clicked.getLocation().add(0.5, 1.05, 0.5);
        findWaitingDisplayNear(searchAt, BLOCK_PRIME_RADIUS).ifPresent(display -> {
            event.setCancelled(true);
            event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
            tryPrime(event.getPlayer(), display, event.getHand());
        });
    }

    private void tryPrime(Player player, ItemDisplay display, EquipmentSlot handSlot) {
        if (player == null || display == null || readKind(display).isEmpty()) {
            return;
        }
        Location at = display.getLocation();
        UUID displayId = display.getUniqueId();

        if (lit.contains(displayId)) {
            SiegeFeedback.deny(player, at, "Fuse already lit");
            return;
        }

        StuckExplosiveRegistration registration = waiting.get(displayId);
        if (registration == null) {
            return;
        }

        ItemStack hand = handStack(player, handSlot);
        if (!isFlintAndSteel(hand)) {
            SiegeFeedback.deny(player, at, "Use Flint and Steel to light the fuse");
            return;
        }

        waiting.remove(displayId);
        lit.add(displayId);
        consumeFlintUse(player, hand);

        WorldEffects.prime(at);
        registration.starter().start(display, findCountdown(registration.countdownId()));
        SiegeFeedback.success(player, "Fuse lit!");
    }

    private java.util.Optional<ItemDisplay> findWaitingDisplayNear(Location center, double radius) {
        if (center == null || center.getWorld() == null) {
            return java.util.Optional.empty();
        }
        double radiusSq = radius * radius;
        ItemDisplay closest = null;
        double closestSq = radiusSq;
        for (StuckExplosiveRegistration registration : waiting.values()) {
            Entity entity = Bukkit.getEntity(registration.displayId());
            if (!(entity instanceof ItemDisplay display) || !display.isValid()) {
                continue;
            }
            if (!center.getWorld().equals(display.getWorld())) {
                continue;
            }
            double distSq = display.getLocation().distanceSquared(center);
            if (distSq <= closestSq) {
                closestSq = distSq;
                closest = display;
            }
        }
        return java.util.Optional.ofNullable(closest);
    }

    private static ItemStack handStack(Player player, EquipmentSlot hand) {
        if (player == null || hand == null) {
            return null;
        }
        return hand == EquipmentSlot.OFF_HAND
                ? player.getInventory().getItemInOffHand()
                : player.getInventory().getItemInMainHand();
    }

    private static UUID spawnHitbox(Location at) {
        World world = at == null ? null : at.getWorld();
        if (world == null) {
            return null;
        }
        Interaction hitbox = world.spawn(at, Interaction.class, i -> {
            i.setInteractionWidth(HITBOX_WIDTH);
            i.setInteractionHeight(HITBOX_HEIGHT);
            i.setResponsive(true);
            i.setPersistent(false);
        });
        return hitbox.getUniqueId();
    }

    void clearLit(UUID displayId) {
        if (displayId != null) {
            lit.remove(displayId);
        }
    }

    /** Start fuse immediately (boomstick) instead of waiting for Flint and Steel. */
    void armImmediately(ItemDisplay display) {
        if (display == null) {
            return;
        }
        UUID id = display.getUniqueId();
        StuckExplosiveRegistration registration = waiting.remove(id);
        if (registration == null) {
            return;
        }
        lit.add(id);
        registration.starter().start(display, findCountdown(registration.countdownId()));
    }

    public void cleanup(UUID displayId) {
        if (displayId == null) {
            return;
        }
        lit.remove(displayId);
        waiting.remove(displayId);
        StuckExplosiveRegistration registration = registrations.remove(displayId);
        if (registration != null) {
            removeEntity(registration.countdownId());
            removeHitbox(registration.hitboxId());
        }
    }

    public void clearAll() {
        for (StuckExplosiveRegistration registration : registrations.values()) {
            removeEntity(registration.displayId());
            removeEntity(registration.countdownId());
            removeHitbox(registration.hitboxId());
        }
        registrations.clear();
        waiting.clear();
        hitboxToDisplay.clear();
        lit.clear();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChunkUnload(ChunkUnloadEvent event) {
        for (Entity entity : event.getChunk().getEntities()) {
            UUID displayId = trackedDisplayId(entity.getUniqueId());
            if (displayId != null) {
                cleanup(displayId);
            }
        }
    }

    private TextDisplay findCountdown(UUID countdownId) {
        if (countdownId == null) {
            return null;
        }
        Entity entity = Bukkit.getEntity(countdownId);
        return entity instanceof TextDisplay text && text.isValid() ? text : null;
    }

    private UUID trackedDisplayId(UUID entityId) {
        if (entityId == null) {
            return null;
        }
        if (registrations.containsKey(entityId) || lit.contains(entityId)) {
            return entityId;
        }
        UUID fromHitbox = hitboxToDisplay.get(entityId);
        if (fromHitbox != null) {
            return fromHitbox;
        }
        for (StuckExplosiveRegistration registration : registrations.values()) {
            if (entityId.equals(registration.countdownId())) {
                return registration.displayId();
            }
        }
        return null;
    }

    private void removeHitbox(UUID hitboxId) {
        if (hitboxId == null) {
            return;
        }
        hitboxToDisplay.remove(hitboxId);
        removeEntity(hitboxId);
    }

    private static UUID entityId(Entity entity) {
        return entity == null ? null : entity.getUniqueId();
    }

    private static void removeEntity(UUID entityId) {
        if (entityId == null) {
            return;
        }
        Entity entity = Bukkit.getEntity(entityId);
        if (entity != null) {
            entity.remove();
        }
    }

    static boolean isFlintAndSteel(ItemStack item) {
        return item != null && item.getType() == Material.FLINT_AND_STEEL;
    }

    private static void consumeFlintUse(Player player, ItemStack flint) {
        if (player == null || flint == null || player.getGameMode() == GameMode.CREATIVE) {
            return;
        }
        if (flint.getType().getMaxDurability() > 0) {
            var meta = flint.getItemMeta();
            if (meta instanceof Damageable damageable) {
                damageable.setDamage(damageable.getDamage() + 1);
                flint.setItemMeta(meta);
                if (damageable.getDamage() >= flint.getType().getMaxDurability()) {
                    flint.setAmount(0);
                }
            }
        }
    }

    private static final class WorldEffects {
        private WorldEffects() {
        }

        static void prime(Location at) {
            if (at == null || at.getWorld() == null) {
                return;
            }
            at.getWorld().playSound(at, Sound.ITEM_FLINTANDSTEEL_USE, SoundCategory.PLAYERS, 1f, 1f);
            at.getWorld().playSound(at, Sound.ITEM_FIRECHARGE_USE, SoundCategory.BLOCKS, 0.7f, 1.1f);
            at.getWorld().spawnParticle(org.bukkit.Particle.FLAME, at, 8, 0.12, 0.12, 0.12, 0.02);
        }
    }
}
