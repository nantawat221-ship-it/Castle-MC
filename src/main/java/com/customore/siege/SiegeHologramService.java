package com.customore.siege;

import com.customore.CustomOrePlugin;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.TextDisplay;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Invisible armor-stand holograms above castle cores showing mana upkeep time left.
 * Also temporary TextDisplay HP labels on Protected blocks after boomstick hits.
 * Uses resource-pack fonts {@code customore:timer} and {@code customore:downed}.
 */
public final class SiegeHologramService {

    private static final Key TIMER_FONT = Key.key("customore", "timer");
    private static final Key DOWNED_FONT = Key.key("customore", "downed");
    private static final TextColor DECAY_COLOR = TextColor.color(0xFF5566);
    /** Bright ink on near-black banner — dark reds washed out against the old crimson plate. */
    private static final TextColor RAID_TITLE = TextColor.color(0xFFE566);
    private static final TextColor RAID_SUB = TextColor.color(0xFFF3D0);
    private static final TextColor RAID_WHISPER = TextColor.color(0xFFC8A0);
    private static final TextColor DOWNED_TITLE = TextColor.color(0xFFD080);
    private static final TextColor DOWNED_HEAD = TextColor.color(0xFFFFFF);
    private static final TextColor DOWNED_WHISPER = TextColor.color(0xFFB888);
    private static final long BLOCK_HP_DISPLAY_TICKS = 80L;

    private final org.bukkit.NamespacedKey hologramCoreId;
    private final org.bukkit.NamespacedKey raidBannerTag;
    private final org.bukkit.NamespacedKey blockHpTag;
    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final Map<UUID, UUID> hologramByCore = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> raidBannerByCore = new ConcurrentHashMap<>();
    private final Map<SiegeService.BlockDamageKey, UUID> blockHpDisplays = new ConcurrentHashMap<>();
    private final Map<SiegeService.BlockDamageKey, BukkitTask> blockHpExpiry = new ConcurrentHashMap<>();

    public SiegeHologramService(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
        this.hologramCoreId = new org.bukkit.NamespacedKey(plugin, "castle_core_hologram");
        this.raidBannerTag = new org.bukkit.NamespacedKey(plugin, "castle_raid_banner");
        this.blockHpTag = new org.bukkit.NamespacedKey(plugin, "block_hp_hologram");
    }

    public void spawnOrUpdate(SiegeCore core) {
        World world = Bukkit.getWorld(core.getWorldName());
        if (world == null) {
            return;
        }
        Location location = new Location(world, core.getX() + 0.5, core.getY() + 1.45, core.getZ() + 0.5);
        ArmorStand stand = findStand(core.getId());
        if (stand == null || stand.isDead() || !stand.isValid()) {
            stand = (ArmorStand) world.spawnEntity(location, EntityType.ARMOR_STAND);
            stand.setVisible(false);
            stand.setGravity(false);
            stand.setMarker(true);
            stand.setSmall(true);
            stand.setBasePlate(false);
            stand.setArms(false);
            stand.setCollidable(false);
            stand.setInvulnerable(true);
            stand.setSilent(true);
            stand.setCustomNameVisible(true);
            stand.setPersistent(false);
            stand.getPersistentDataContainer().set(hologramCoreId, PersistentDataType.STRING, core.getId().toString());
            hologramByCore.put(core.getId(), stand.getUniqueId());
        } else if (stand.getLocation().distanceSquared(location) > 0.01) {
            stand.teleport(location);
        }

        boolean terrifying = core.getState() == CoreState.DOWNED || siegeService.isRaidActive(core);
        if (terrifying) {
            stand.setCustomNameVisible(false);
            stand.customName(Component.empty());
            spawnOrUpdateRaidBanner(core, world);
            pulseRaidAtmosphere(core, world);
        } else {
            clearRaidBanner(core.getId());
            stand.setCustomNameVisible(true);
            stand.customName(formatLabel(core));
        }
    }

    private void spawnOrUpdateRaidBanner(SiegeCore core, World world) {
        Location loc = new Location(world, core.getX() + 0.5, core.getY() + 2.15, core.getZ() + 0.5);
        TextDisplay display = findRaidBanner(core.getId());
        if (display == null || display.isDead() || !display.isValid()) {
            display = world.spawn(loc, TextDisplay.class, d -> {
                d.setPersistent(false);
                d.setBillboard(Display.Billboard.CENTER);
                d.setAlignment(TextDisplay.TextAlignment.CENTER);
                d.setSeeThrough(false);
                d.setShadowed(true);
                d.setDefaultBackground(false);
                d.setBackgroundColor(Color.fromARGB(230, 8, 4, 4));
                d.setTextOpacity((byte) 255);
                d.setBrightness(new Display.Brightness(15, 15));
                d.setLineWidth(140);
                d.getPersistentDataContainer().set(raidBannerTag, PersistentDataType.STRING, core.getId().toString());
                d.setTransformation(new Transformation(
                        new Vector3f(0f, 0f, 0f),
                        new AxisAngle4f(),
                        new Vector3f(1.55f, 1.55f, 1.55f),
                        new AxisAngle4f()
                ));
            });
            raidBannerByCore.put(core.getId(), display.getUniqueId());
        } else if (display.getLocation().distanceSquared(loc) > 0.01) {
            display.teleport(loc);
        }
        display.text(formatRaidBanner(core));
        long left = core.getState() == CoreState.DOWNED
                ? Math.max(0L, core.getDownedUntil() - System.currentTimeMillis())
                : siegeService.raidIdleRemainingMillis(core);
        float ratio = core.getState() == CoreState.DOWNED
                ? (float) left / Math.max(1f, siegeService.getConfig().getCoreDownedMillis())
                : (float) left / Math.max(1f, siegeService.getConfig().getRaidIdleMillis());
        // Near-black plate (slight red pulse when urgent) so bright ink stays readable.
        int alpha = ratio < 0.25f ? 240 : 230;
        int red = ratio < 0.25f ? 36 : 8;
        display.setBackgroundColor(Color.fromARGB(alpha, red, 4, 4));
    }

    private void pulseRaidAtmosphere(SiegeCore core, World world) {
        Location at = new Location(world, core.getX() + 0.5, core.getY() + 0.8, core.getZ() + 0.5);
        world.spawnParticle(Particle.SMOKE, at, 8, 0.35, 0.45, 0.35, 0.01);
        world.spawnParticle(Particle.SOUL, at, 3, 0.28, 0.35, 0.28, 0.01);
        world.spawnParticle(Particle.ASH, at, 10, 0.4, 0.5, 0.4, 0.0);
        if (core.getState() == CoreState.DOWNED || siegeService.raidIdleRemainingMillis(core) < 60_000L) {
            world.spawnParticle(Particle.DAMAGE_INDICATOR, at.clone().add(0, 0.6, 0), 2, 0.25, 0.2, 0.25, 0);
        }
    }

    private Component formatRaidBanner(SiegeCore core) {
        if (core.getState() == CoreState.DOWNED) {
            long left = Math.max(0L, core.getDownedUntil() - System.currentTimeMillis());
            return Component.text()
                    .append(Component.text("THE WALLS BLEED", Style.style(DOWNED_TITLE, TextDecoration.BOLD)))
                    .append(Component.newline())
                    .append(Component.text("CORE DOWNED", Style.style(DOWNED_HEAD, TextDecoration.BOLD)))
                    .append(Component.newline())
                    .append(Component.text(formatDuration(left),
                            // White tint — bitmap glyphs already carry orange fill.
                            Style.style(TextColor.color(0xFFFFFF), TextDecoration.BOLD).font(DOWNED_FONT)))
                    .append(Component.newline())
                    .append(Component.text("loot what you can", Style.style(DOWNED_WHISPER, TextDecoration.ITALIC)))
                    .build();
        }

        long left = siegeService.raidIdleRemainingMillis(core);
        float ratio = (float) left / Math.max(1f, siegeService.getConfig().getRaidIdleMillis());
        TextColor timerColor = ratio < 0.25f
                ? TextColor.color(0xFFFFFF)
                : (ratio < 0.5f ? TextColor.color(0xFFE0E0) : TextColor.color(0xFFFFFF));
        Style title = Style.style(RAID_TITLE, TextDecoration.BOLD);
        Style sub = Style.style(RAID_SUB, TextDecoration.BOLD);
        Style whisper = Style.style(RAID_WHISPER, TextDecoration.ITALIC);

        return Component.text()
                .append(Component.text("UNDER SIEGE", title))
                .append(Component.newline())
                .append(Component.text("THE RAID HAS BEGUN", sub))
                .append(Component.newline())
                .append(Component.text(left > 0 ? formatDuration(left) : "--",
                        Style.style(timerColor, TextDecoration.BOLD).font(TIMER_FONT)))
                .append(Component.newline())
                .append(Component.text(ratio < 0.25f ? "they are at the gate..." : "breach the walls", whisper))
                .build();
    }

    private TextDisplay findRaidBanner(UUID coreId) {
        UUID entityId = raidBannerByCore.get(coreId);
        if (entityId == null) {
            return null;
        }
        Entity entity = Bukkit.getEntity(entityId);
        if (entity instanceof TextDisplay display) {
            return display;
        }
        raidBannerByCore.remove(coreId);
        return null;
    }

    private void clearRaidBanner(UUID coreId) {
        UUID entityId = raidBannerByCore.remove(coreId);
        if (entityId == null) {
            return;
        }
        Entity entity = Bukkit.getEntity(entityId);
        if (entity != null) {
            entity.remove();
        }
    }

    /**
     * Shows remaining Protected-block HP on the face the boomstick stuck to.
     */
    public void showBlockHp(Block block, BlockFace stickFace, long remaining, long maxHits) {
        if (block == null || block.getWorld() == null || remaining <= 0) {
            return;
        }
        BlockFace face = stickFace == null ? BlockFace.UP : stickFace;
        SiegeService.BlockDamageKey key = new SiegeService.BlockDamageKey(
                block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());

        BukkitTask prior = blockHpExpiry.remove(key);
        if (prior != null) {
            prior.cancel();
        }

        Location loc = blockHpLocation(block, face);
        TextDisplay display = findBlockHpDisplay(key);
        if (display == null || display.isDead() || !display.isValid()) {
            display = block.getWorld().spawn(loc, TextDisplay.class, d -> {
                d.setPersistent(false);
                d.setBillboard(Display.Billboard.FIXED);
                d.setAlignment(TextDisplay.TextAlignment.CENTER);
                d.setSeeThrough(true);
                d.setShadowed(true);
                d.setBackgroundColor(Color.fromARGB(150, 48, 34, 22));
                d.setTextOpacity((byte) 255);
                d.setBrightness(new Display.Brightness(15, 15));
                d.getPersistentDataContainer().set(blockHpTag, PersistentDataType.BYTE, (byte) 1);
                d.setTransformation(new Transformation(
                        new Vector3f(0f, 0f, 0f),
                        new AxisAngle4f(),
                        new Vector3f(0.42f, 0.42f, 0.42f),
                        new AxisAngle4f()
                ));
                d.setLineWidth(60);
            });
            blockHpDisplays.put(key, display.getUniqueId());
        } else {
            display.teleport(loc);
        }

        orientTowardFace(display, face);
        display.text(blockHpLabel(remaining, maxHits));

        TextDisplay finalDisplay = display;
        BukkitTask expiry = plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            blockHpExpiry.remove(key);
            UUID id = blockHpDisplays.remove(key);
            if (id != null) {
                Entity entity = Bukkit.getEntity(id);
                if (entity != null) {
                    entity.remove();
                }
            } else if (finalDisplay.isValid()) {
                finalDisplay.remove();
            }
        }, BLOCK_HP_DISPLAY_TICKS);
        blockHpExpiry.put(key, expiry);
    }

    public void clearBlockHp(Block block) {
        if (block == null || block.getWorld() == null) {
            return;
        }
        SiegeService.BlockDamageKey key = new SiegeService.BlockDamageKey(
                block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        BukkitTask prior = blockHpExpiry.remove(key);
        if (prior != null) {
            prior.cancel();
        }
        UUID id = blockHpDisplays.remove(key);
        if (id != null) {
            Entity entity = Bukkit.getEntity(id);
            if (entity != null) {
                entity.remove();
            }
        }
    }

    public void updateAll() {
        for (SiegeCore core : siegeService.getCores().values()) {
            spawnOrUpdate(core);
        }
        hologramByCore.keySet().removeIf(id -> !siegeService.getCores().containsKey(id));
        raidBannerByCore.keySet().removeIf(id -> {
            if (siegeService.getCores().containsKey(id)) {
                return false;
            }
            clearRaidBanner(id);
            return true;
        });
    }

    public void remove(UUID coreId) {
        clearRaidBanner(coreId);
        UUID entityId = hologramByCore.remove(coreId);
        if (entityId == null) {
            return;
        }
        Entity entity = Bukkit.getEntity(entityId);
        if (entity != null) {
            entity.remove();
        }
    }

    public void removeAll() {
        for (UUID coreId : new java.util.HashSet<>(raidBannerByCore.keySet())) {
            clearRaidBanner(coreId);
        }
        raidBannerByCore.clear();
        for (UUID entityId : hologramByCore.values()) {
            Entity entity = Bukkit.getEntity(entityId);
            if (entity != null) {
                entity.remove();
            }
        }
        hologramByCore.clear();
        for (BukkitTask task : blockHpExpiry.values()) {
            task.cancel();
        }
        blockHpExpiry.clear();
        for (UUID entityId : blockHpDisplays.values()) {
            Entity entity = Bukkit.getEntity(entityId);
            if (entity != null) {
                entity.remove();
            }
        }
        blockHpDisplays.clear();
        for (World world : Bukkit.getWorlds()) {
            for (Entity entity : world.getEntities()) {
                if (entity.getPersistentDataContainer().has(hologramCoreId, PersistentDataType.STRING)
                        || entity.getPersistentDataContainer().has(raidBannerTag, PersistentDataType.STRING)
                        || entity.getPersistentDataContainer().has(blockHpTag, PersistentDataType.BYTE)) {
                    entity.remove();
                }
            }
        }
    }

    public boolean isHologram(Entity entity) {
        return entity != null
                && (entity.getPersistentDataContainer().has(hologramCoreId, PersistentDataType.STRING)
                || entity.getPersistentDataContainer().has(raidBannerTag, PersistentDataType.STRING)
                || entity.getPersistentDataContainer().has(blockHpTag, PersistentDataType.BYTE));
    }

    private TextDisplay findBlockHpDisplay(SiegeService.BlockDamageKey key) {
        UUID entityId = blockHpDisplays.get(key);
        if (entityId == null) {
            return null;
        }
        Entity entity = Bukkit.getEntity(entityId);
        if (entity instanceof TextDisplay display) {
            return display;
        }
        blockHpDisplays.remove(key);
        return null;
    }

    private static Location blockHpLocation(Block block, BlockFace face) {
        double ox = face.getModX() * 0.52;
        double oy = face.getModY() * 0.52;
        double oz = face.getModZ() * 0.52;
        Location loc = block.getLocation().add(0.5 + ox, 0.5 + oy, 0.5 + oz);
        applyFaceLook(loc, face);
        return loc;
    }

    private static void orientTowardFace(TextDisplay display, BlockFace face) {
        Location loc = display.getLocation();
        applyFaceLook(loc, face);
        display.teleport(loc);
    }

    /** Point the text outward from the stuck face so it reads from that side. */
    private static void applyFaceLook(Location loc, BlockFace face) {
        if (face == BlockFace.NORTH) {
            loc.setYaw(180f);
            loc.setPitch(0f);
        } else if (face == BlockFace.SOUTH) {
            loc.setYaw(0f);
            loc.setPitch(0f);
        } else if (face == BlockFace.WEST) {
            loc.setYaw(90f);
            loc.setPitch(0f);
        } else if (face == BlockFace.EAST) {
            loc.setYaw(-90f);
            loc.setPitch(0f);
        } else if (face == BlockFace.DOWN) {
            loc.setYaw(0f);
            loc.setPitch(90f);
        } else {
            loc.setYaw(0f);
            loc.setPitch(-90f);
        }
    }

    private static Component blockHpLabel(long remaining, long maxHits) {
        float ratio = maxHits <= 0 ? 0f : (float) remaining / (float) maxHits;
        TextColor ink;
        if (ratio > 0.6f) {
            ink = TextColor.color(0x4ADE80); // green
        } else if (ratio > 0.3f) {
            ink = TextColor.color(0xFB923C); // orange
        } else {
            ink = TextColor.color(0xEF4444); // red
        }
        Style numbers = Style.style(ink, TextDecoration.BOLD).font(TIMER_FONT);
        Style sep = Style.style(ink);
        return Component.text()
                .append(Component.text(Long.toString(Math.max(0L, remaining)), numbers))
                .append(Component.text(" / ", sep))
                .append(Component.text(Long.toString(Math.max(0L, maxHits)), numbers))
                .build();
    }

    private ArmorStand findStand(UUID coreId) {
        UUID entityId = hologramByCore.get(coreId);
        if (entityId != null) {
            Entity entity = Bukkit.getEntity(entityId);
            if (entity instanceof ArmorStand stand) {
                return stand;
            }
        }
        for (World world : Bukkit.getWorlds()) {
            for (Entity entity : world.getEntitiesByClass(ArmorStand.class)) {
                String id = entity.getPersistentDataContainer().get(hologramCoreId, PersistentDataType.STRING);
                if (coreId.toString().equals(id)) {
                    hologramByCore.put(coreId, entity.getUniqueId());
                    return (ArmorStand) entity;
                }
            }
        }
        return null;
    }

    private Component formatLabel(SiegeCore core) {
        if (siegeService.countManaCrystals(core) <= 0 || core.getState() == CoreState.DECAYED) {
            return Component.text("DECAY", Style.style(DECAY_COLOR, TextDecoration.BOLD).font(TIMER_FONT));
        }
        if (core.getState() == CoreState.DOWNED) {
            long left = Math.max(0L, core.getDownedUntil() - System.currentTimeMillis());
            return Component.text("DOWNED  " + formatDuration(left),
                    Style.style(TextColor.color(0xFFFFFF), TextDecoration.BOLD).font(DOWNED_FONT));
        }
        if (siegeService.isRaidActive(core)) {
            // Raid uses the large TextDisplay banner; armor-stand label stays empty.
            return Component.empty();
        }
        String time = formatDuration(siegeService.totalUpkeepMillisRemaining(core));
        return Component.text(time, Style.style(tierColor(core.getTier())).font(TIMER_FONT));
    }

    private static TextColor tierColor(CoreTier tier) {
        if (tier == CoreTier.TIER2) {
            return TextColor.color(0xFFC86E); // Hearth amber
        }
        if (tier == CoreTier.TIER3) {
            return TextColor.color(0x8CDCFF); // Citadel cyan
        }
        if (tier == CoreTier.TIER4) {
            return TextColor.color(0x78FFAA); // Fortress green
        }
        if (tier == CoreTier.TIER5) {
            return TextColor.color(0xFFDC5A); // Stronghold gold
        }
        return TextColor.color(0xD2AAFF); // Altar purple
    }

    public static String formatDuration(long millis) {
        long totalSeconds = Math.max(0L, millis / 1000L);
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds % 3600L) / 60L;
        long seconds = totalSeconds % 60L;
        if (hours > 0) {
            return hours + "h   " + pad(minutes) + "m   " + pad(seconds) + "s";
        }
        if (minutes > 0) {
            return minutes + "m   " + pad(seconds) + "s";
        }
        return seconds + "s";
    }

    private static String pad(long value) {
        return value < 10 ? "0" + value : Long.toString(value);
    }
}
