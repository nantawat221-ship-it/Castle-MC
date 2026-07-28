package com.customore.ore;

import com.customore.CustomOrePlugin;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Visual + dig hitbox for display-hosted ores (runestone): BARRIER collision,
 * ItemDisplay mesh, Interaction for punches that miss the 1x1 barrier cell.
 * <p>
 * Facing is snapped to 0/90/180/270 and stored in chunk PDC so respawns keep
 * the same cardinal orientation (player place faces the player; worldgen is
 * random or coord-stable).
 */
public final class RunestoneDisplayService {

    public static final String DISPLAY_ORE_ID = "runestone";

    private static final float HIT_WIDTH = 1.05f;
    private static final float HIT_HEIGHT = 1.25f;
    /** Model sits on top of the barrier cell, not inside it. */
    private static final double VISUAL_Y = 0.5;

    private final CustomOrePlugin plugin;
    private org.bukkit.NamespacedKey displayKey;
    private org.bukkit.NamespacedKey hitboxKey;
    private org.bukkit.NamespacedKey blockXKey;
    private org.bukkit.NamespacedKey blockYKey;
    private org.bukkit.NamespacedKey blockZKey;
    private org.bukkit.NamespacedKey yawKey;
    private org.bukkit.NamespacedKey facingMapKey;

    public RunestoneDisplayService(CustomOrePlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        displayKey = new org.bukkit.NamespacedKey(plugin, "runestone_display");
        hitboxKey = new org.bukkit.NamespacedKey(plugin, "runestone_hitbox");
        blockXKey = new org.bukkit.NamespacedKey(plugin, "runestone_x");
        blockYKey = new org.bukkit.NamespacedKey(plugin, "runestone_y");
        blockZKey = new org.bukkit.NamespacedKey(plugin, "runestone_z");
        yawKey = new org.bukkit.NamespacedKey(plugin, "runestone_yaw");
        facingMapKey = new org.bukkit.NamespacedKey(plugin, "runestone_facing");
    }

    public void stop() {
    }

    public static boolean isDisplayHosted(OreDefinition ore) {
        return ore != null && DISPLAY_ORE_ID.equals(ore.getId());
    }

    public static boolean isDisplayHostedId(String oreId) {
        return DISPLAY_ORE_ID.equalsIgnoreCase(oreId);
    }

    /** Snap player look so the shrine front faces them (same feel as deco stairs). */
    public static float yawFacingPlayer(Player player) {
        if (player == null) {
            return 0f;
        }
        float yaw = player.getLocation().getYaw();
        while (yaw < 0.0f) {
            yaw += 360.0f;
        }
        yaw %= 360.0f;
        // Player looking south → front faces south (blockstate y=180).
        if (yaw >= 315.0f || yaw < 45.0f) {
            return 180f;
        }
        if (yaw < 135.0f) {
            return 270f;
        }
        if (yaw < 225.0f) {
            return 0f;
        }
        return 90f;
    }

    public static float snapYaw(float yaw) {
        while (yaw < 0.0f) {
            yaw += 360.0f;
        }
        int step = Math.round(yaw / 90.0f) % 4;
        if (step < 0) {
            step += 4;
        }
        return step * 90.0f;
    }

    /** Stable 4-way facing from block coords (used when no stored yaw). */
    public static float yawFromCoords(Block block) {
        if (block == null) {
            return 0f;
        }
        int h = block.getX() * 374761393 + block.getZ() * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        return (Math.floorMod(h, 4)) * 90.0f;
    }

    public static float randomYaw() {
        return ThreadLocalRandom.current().nextInt(4) * 90.0f;
    }

    public void ensureVisual(Block block, OreDefinition ore) {
        ensureVisual(block, ore, Float.NaN);
    }

    public void ensureVisual(Block block, OreDefinition ore, float preferredYaw) {
        if (block == null || !isDisplayHosted(ore)) {
            return;
        }
        float yaw = resolveYaw(block, preferredYaw);
        Optional<ItemDisplay> display = findDisplay(block);
        Optional<Interaction> hitbox = findHitbox(block);
        Location base = baseLocation(block, yaw);
        if (display.isPresent() && hitbox.isPresent()) {
            display.get().teleport(base);
            hitbox.get().teleport(base.clone().add(0, 0.02, 0));
            writeFacing(block, yaw);
            return;
        }
        removeVisual(block);
        spawnVisual(block, ore, yaw);
    }

    public void spawnVisual(Block block, OreDefinition ore) {
        spawnVisual(block, ore, resolveYaw(block, Float.NaN));
    }

    public void spawnVisual(Block block, OreDefinition ore, float yaw) {
        if (block == null || !isDisplayHosted(ore) || block.getWorld() == null) {
            return;
        }
        yaw = snapYaw(yaw);
        writeFacing(block, yaw);

        World world = block.getWorld();
        Location base = baseLocation(block, yaw);
        ItemStack visual = ore.createOreBlockItem(1);
        float spawnYaw = yaw;

        world.spawn(base, ItemDisplay.class, d -> {
            d.setItemStack(visual);
            d.setBillboard(Display.Billboard.FIXED);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setPersistent(true);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTransformation(new Transformation(
                    new Vector3f(0f, 0f, 0f),
                    new AxisAngle4f(0f, 0f, 1f, 0f),
                    new Vector3f(1f, 1f, 1f),
                    new AxisAngle4f(0f, 0f, 1f, 0f)
            ));
            tagEntity(d, block, true, spawnYaw);
        });

        world.spawn(base.clone().add(0, 0.02, 0), Interaction.class, i -> {
            i.setPersistent(true);
            i.setResponsive(true);
            i.setInteractionWidth(HIT_WIDTH);
            i.setInteractionHeight(HIT_HEIGHT);
            tagEntity(i, block, false, spawnYaw);
        });
    }

    public void removeVisual(Block block) {
        if (block == null || block.getWorld() == null) {
            return;
        }
        World world = block.getWorld();
        Location center = block.getLocation().add(0.5, VISUAL_Y + 0.6, 0.5);
        for (Entity entity : world.getNearbyEntities(center, 1.5, 2.0, 1.5)) {
            if (isOurs(entity, block)) {
                entity.remove();
            }
        }
        clearFacing(block);
    }

    public void ensureChunkVisuals(Chunk chunk) {
        if (chunk == null || !chunk.isLoaded()) {
            return;
        }
        OreTracker.forEachCachedInChunk(chunk, (xyz, id) -> {
            if (!isDisplayHostedId(id)) {
                return;
            }
            Optional<OreDefinition> ore = plugin.getOreManager().getOre(id);
            if (ore.isEmpty()) {
                return;
            }
            Block block = chunk.getWorld().getBlockAt(xyz[0], xyz[1], xyz[2]);
            if (block.getType() != Material.BARRIER
                    && block.getType() != OreDefinition.HOST_BLOCK) {
                return;
            }
            if (block.getType() != Material.BARRIER) {
                ore.get().place(block);
                return;
            }
            ensureVisual(block, ore.get());
        });
    }

    public Optional<Block> blockFromEntity(Entity entity) {
        if (entity == null || !hasOurTag(entity)) {
            return Optional.empty();
        }
        var pdc = entity.getPersistentDataContainer();
        Integer x = pdc.get(blockXKey, PersistentDataType.INTEGER);
        Integer y = pdc.get(blockYKey, PersistentDataType.INTEGER);
        Integer z = pdc.get(blockZKey, PersistentDataType.INTEGER);
        if (x == null || y == null || z == null || entity.getWorld() == null) {
            return Optional.empty();
        }
        return Optional.of(entity.getWorld().getBlockAt(x, y, z));
    }

    public boolean isHitbox(Entity entity) {
        return entity instanceof Interaction
                && entity.getPersistentDataContainer().has(hitboxKey, PersistentDataType.BYTE);
    }

    public boolean isDisplay(Entity entity) {
        return entity instanceof ItemDisplay
                && entity.getPersistentDataContainer().has(displayKey, PersistentDataType.BYTE);
    }

    private float resolveYaw(Block block, float preferredYaw) {
        if (!Float.isNaN(preferredYaw)) {
            return snapYaw(preferredYaw);
        }
        Optional<Float> stored = readFacing(block);
        if (stored.isPresent()) {
            return stored.get();
        }
        Optional<ItemDisplay> display = findDisplay(block);
        if (display.isPresent()) {
            Float tagged = display.get().getPersistentDataContainer().get(yawKey, PersistentDataType.FLOAT);
            if (tagged != null) {
                return snapYaw(tagged);
            }
            return snapYaw(display.get().getLocation().getYaw());
        }
        return yawFromCoords(block);
    }

    private Location baseLocation(Block block, float yaw) {
        Location base = block.getLocation().add(0.5, VISUAL_Y, 0.5);
        base.setYaw(snapYaw(yaw));
        base.setPitch(0f);
        return base;
    }

    private void tagEntity(Entity entity, Block block, boolean display, float yaw) {
        var pdc = entity.getPersistentDataContainer();
        pdc.set(display ? displayKey : hitboxKey, PersistentDataType.BYTE, (byte) 1);
        pdc.set(blockXKey, PersistentDataType.INTEGER, block.getX());
        pdc.set(blockYKey, PersistentDataType.INTEGER, block.getY());
        pdc.set(blockZKey, PersistentDataType.INTEGER, block.getZ());
        pdc.set(OreDefinition.OreKeys.ORE_ID, PersistentDataType.STRING, DISPLAY_ORE_ID);
        pdc.set(yawKey, PersistentDataType.FLOAT, snapYaw(yaw));
    }

    private boolean hasOurTag(Entity entity) {
        var pdc = entity.getPersistentDataContainer();
        return pdc.has(displayKey, PersistentDataType.BYTE) || pdc.has(hitboxKey, PersistentDataType.BYTE);
    }

    private boolean isOurs(Entity entity, Block block) {
        if (!hasOurTag(entity)) {
            return false;
        }
        var pdc = entity.getPersistentDataContainer();
        Integer x = pdc.get(blockXKey, PersistentDataType.INTEGER);
        Integer y = pdc.get(blockYKey, PersistentDataType.INTEGER);
        Integer z = pdc.get(blockZKey, PersistentDataType.INTEGER);
        return x != null && y != null && z != null
                && x == block.getX() && y == block.getY() && z == block.getZ();
    }

    private Optional<ItemDisplay> findDisplay(Block block) {
        for (Entity entity : nearby(block)) {
            if (isDisplay(entity) && isOurs(entity, block)) {
                return Optional.of((ItemDisplay) entity);
            }
        }
        return Optional.empty();
    }

    private Optional<Interaction> findHitbox(Block block) {
        for (Entity entity : nearby(block)) {
            if (isHitbox(entity) && isOurs(entity, block)) {
                return Optional.of((Interaction) entity);
            }
        }
        return Optional.empty();
    }

    private Iterable<Entity> nearby(Block block) {
        return block.getWorld().getNearbyEntities(
                block.getLocation().add(0.5, VISUAL_Y + 0.6, 0.5), 1.5, 2.0, 1.5);
    }

    private void writeFacing(Block block, float yaw) {
        Chunk chunk = block.getChunk();
        PersistentDataContainer container = chunk.getPersistentDataContainer();
        Map<String, Float> map = readFacingMap(container);
        map.put(localKey(block), snapYaw(yaw));
        writeFacingMap(container, map);
    }

    private void clearFacing(Block block) {
        Chunk chunk = block.getChunk();
        PersistentDataContainer container = chunk.getPersistentDataContainer();
        Map<String, Float> map = readFacingMap(container);
        if (map.remove(localKey(block)) != null) {
            writeFacingMap(container, map);
        }
    }

    private Optional<Float> readFacing(Block block) {
        Map<String, Float> map = readFacingMap(block.getChunk().getPersistentDataContainer());
        return Optional.ofNullable(map.get(localKey(block)));
    }

    private static String localKey(Block block) {
        int lx = block.getX() & 15;
        int lz = block.getZ() & 15;
        return lx + "," + block.getY() + "," + lz;
    }

    private Map<String, Float> readFacingMap(PersistentDataContainer container) {
        Map<String, Float> entries = new HashMap<>();
        String raw = container.get(facingMapKey, PersistentDataType.STRING);
        if (raw == null || raw.isBlank()) {
            return entries;
        }
        for (String part : raw.split(";")) {
            if (part.isBlank()) {
                continue;
            }
            int sep = part.indexOf('|');
            if (sep <= 0) {
                continue;
            }
            try {
                entries.put(part.substring(0, sep), Float.parseFloat(part.substring(sep + 1)));
            } catch (NumberFormatException ignored) {
                // skip bad entry
            }
        }
        return entries;
    }

    private void writeFacingMap(PersistentDataContainer container, Map<String, Float> map) {
        if (map.isEmpty()) {
            container.remove(facingMapKey);
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Float> e : map.entrySet()) {
            if (!sb.isEmpty()) {
                sb.append(';');
            }
            sb.append(e.getKey()).append('|').append(e.getValue());
        }
        container.set(facingMapKey, PersistentDataType.STRING, sb.toString());
    }
}
