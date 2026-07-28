package com.customore.ore;

import com.customore.CustomOrePlugin;
import org.bukkit.ChatColor;
import org.bukkit.Instrument;
import org.bukkit.Material;
import org.bukkit.Note;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.NoteBlock;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Custom note-block hosted content (ItemsAdder REAL_NOTE style).
 * Pair with Paper {@code block-updates.disable-noteblock-updates: true} to stop texture flash.
 * <p>
 * Exception: {@code runestone} uses a BARRIER host + ItemDisplay visual so neighbours
 * are not culled (see {@link RunestoneDisplayService}).
 */
public final class OreDefinition {

    public enum Kind {
        ORE,
        BLOCK
    }

    public static final Material HOST_BLOCK = Material.NOTE_BLOCK;
    public static final Material DISPLAY_HOST_BLOCK = Material.BARRIER;
    public static final String DISPLAY_HOST_ID = RunestoneDisplayService.DISPLAY_ORE_ID;

    private static JavaPlugin pluginRef;

    private final String id;
    private final Kind kind;
    private final String displayName;
    private final Instrument instrument;
    private final int noteId;
    private final Set<Material> replaceable;
    private final Material dropMaterial;
    private final String dropName;
    private final List<String> dropLore;
    private final int dropAmount;
    private final int minDropAmount;
    private final int maxDropAmount;
    private final int dropModelData;
    private final int blockModelData;
    private final boolean fortune;
    private final boolean silkTouch;
    private final int lightLevel;
    private final boolean generationEnabled;
    private final int minY;
    private final int maxY;
    private final int veinSize;
    private final int veinsPerChunk;
    private final double chance;
    private final double hardness;
    private final ToolTier minTier;
    private final List<String> worlds;
    private final List<String> biomes;
    private final boolean caveFloorEnabled;
    private final int caveFloorAttempts;
    private final double caveFloorChance;
    private final int caveFloorClusterExtra;
    private final boolean surfaceEnabled;
    private final double surfaceChance;

    public OreDefinition(
            String id,
            Kind kind,
            String displayName,
            Instrument instrument,
            int noteId,
            Set<Material> replaceable,
            Material dropMaterial,
            String dropName,
            List<String> dropLore,
            int dropAmount,
            int minDropAmount,
            int maxDropAmount,
            int dropModelData,
            int blockModelData,
            boolean fortune,
            boolean silkTouch,
            int lightLevel,
            double hardness,
            ToolTier minTier,
            boolean generationEnabled,
            int minY,
            int maxY,
            int veinSize,
            int veinsPerChunk,
            double chance,
            List<String> worlds,
            List<String> biomes,
            boolean caveFloorEnabled,
            int caveFloorAttempts,
            double caveFloorChance,
            int caveFloorClusterExtra,
            boolean surfaceEnabled,
            double surfaceChance
    ) {
        this.id = id;
        this.kind = kind == null ? Kind.ORE : kind;
        this.displayName = color(displayName);
        this.instrument = instrument == null ? Instrument.CUSTOM_HEAD : instrument;
        this.noteId = Math.max(0, Math.min(24, noteId));
        this.replaceable = replaceable;
        this.dropMaterial = dropMaterial;
        this.dropName = color(dropName);
        this.dropLore = dropLore.stream().map(OreDefinition::color).toList();
        this.dropAmount = Math.max(1, dropAmount);
        this.minDropAmount = Math.max(1, minDropAmount);
        this.maxDropAmount = Math.max(this.minDropAmount, maxDropAmount);
        this.dropModelData = dropModelData;
        this.blockModelData = blockModelData;
        this.fortune = fortune;
        this.silkTouch = silkTouch;
        this.lightLevel = Math.max(0, Math.min(15, lightLevel));
        this.hardness = Math.max(0.1, hardness);
        this.minTier = minTier == null ? ToolTier.IRON : minTier;
        this.generationEnabled = generationEnabled;
        this.minY = minY;
        this.maxY = maxY;
        this.veinSize = Math.max(1, veinSize);
        this.veinsPerChunk = Math.max(0, veinsPerChunk);
        this.chance = Math.max(0.0, Math.min(1.0, chance));
        this.worlds = worlds == null ? List.of() : List.copyOf(worlds);
        this.biomes = normalizeBiomes(biomes);
        this.caveFloorEnabled = caveFloorEnabled;
        this.caveFloorAttempts = Math.max(0, caveFloorAttempts);
        this.caveFloorChance = Math.max(0.0, Math.min(1.0, caveFloorChance));
        this.caveFloorClusterExtra = Math.max(0, caveFloorClusterExtra);
        this.surfaceEnabled = surfaceEnabled;
        this.surfaceChance = Math.max(0.0, Math.min(1.0, surfaceChance));
    }

    public void place(Block block) {
        place(block, Float.NaN);
    }

    /** @param yawDegrees NaN = coord-stable facing; otherwise snapped to 0/90/180/270 */
    public void place(Block block, float yawDegrees) {
        OreTracker.mark(block, id);
        block.setBlockData(createBlockData(), false);
        spawnDisplayIfNeeded(block, yawDegrees);
    }

    /** Bulk generation: defer PDC write until {@link OreTracker#flushChunk}. */
    public void placeDeferred(Block block) {
        placeDeferred(block, RunestoneDisplayService.randomYaw());
    }

    public void placeDeferred(Block block, float yawDegrees) {
        OreTracker.markDeferred(block, id);
        block.setBlockData(createBlockData(), false);
        spawnDisplayIfNeeded(block, yawDegrees);
    }

    public BlockData createBlockData() {
        if (usesDisplayHost()) {
            return DISPLAY_HOST_BLOCK.createBlockData();
        }
        NoteBlock data = (NoteBlock) HOST_BLOCK.createBlockData();
        data.setInstrument(instrument);
        data.setNote(new Note(noteId));
        data.setPowered(false);
        return data;
    }

    public void applyBlockData(Block block) {
        if (matches(block)) {
            return;
        }
        block.setBlockData(createBlockData(), false);
        spawnDisplayIfNeeded(block, Float.NaN);
    }

    /** Ensure correct host (migrates old note-block runestones to barrier + display). */
    public void ensureHost(Block block) {
        if (block.getType() != getBlock() || !matches(block)) {
            place(block, Float.NaN);
            return;
        }
        spawnDisplayIfNeeded(block, Float.NaN);
    }

    public boolean matches(Block block) {
        if (usesDisplayHost()) {
            return block.getType() == DISPLAY_HOST_BLOCK
                    && OreTracker.getOreId(block).filter(id::equalsIgnoreCase).isPresent();
        }
        if (block.getType() != HOST_BLOCK) {
            return false;
        }
        NoteBlock data = (NoteBlock) block.getBlockData();
        return data.getInstrument() == instrument
                && data.getNote().getId() == noteId
                && !data.isPowered();
    }

    public boolean usesDisplayHost() {
        return DISPLAY_HOST_ID.equalsIgnoreCase(id);
    }

    private void spawnDisplayIfNeeded(Block block, float yawDegrees) {
        if (!usesDisplayHost() || pluginRef == null) {
            return;
        }
        CustomOrePlugin plugin = (CustomOrePlugin) pluginRef;
        if (plugin.getRunestoneDisplayService() == null) {
            return;
        }
        plugin.getServer().getScheduler().runTask(plugin, () ->
                plugin.getRunestoneDisplayService().ensureVisual(block, this, yawDegrees));
    }

    public ItemStack createDrop(int amount) {
        ItemStack item = new ItemStack(dropMaterial, Math.max(1, amount));
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(dropName);
            meta.setLore(new ArrayList<>(dropLore));
            if (dropModelData > 0) {
                meta.setCustomModelData(dropModelData);
            }
            meta.getPersistentDataContainer().set(OreKeys.ORE_ID, PersistentDataType.STRING, id);
            meta.getPersistentDataContainer().set(OreKeys.ITEM_KIND, PersistentDataType.STRING, "drop");
            item.setItemMeta(meta);
        }
        return item;
    }

    public ItemStack createOreBlockItem(int amount) {
        ItemStack item = new ItemStack(Material.PAPER, Math.max(1, amount));
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(displayName);
            if (kind == Kind.BLOCK && dropLore != null && !dropLore.isEmpty()) {
                meta.setLore(new ArrayList<>(dropLore));
            } else {
                meta.setLore(List.of(
                        ChatColor.GRAY + (kind == Kind.BLOCK ? "Custom block: " : "Custom ore: ") + id,
                        ChatColor.DARK_GRAY + "Right-click to place"
                ));
            }
            if (blockModelData > 0) {
                meta.setCustomModelData(blockModelData);
            }
            meta.getPersistentDataContainer().set(OreKeys.ORE_ID, PersistentDataType.STRING, id);
            meta.getPersistentDataContainer().set(OreKeys.ITEM_KIND, PersistentDataType.STRING, "block");
            item.setItemMeta(meta);
        }
        return item;
    }

    public boolean matchesWorld(String worldName) {
        return worlds.isEmpty() || worlds.contains(worldName);
    }

    public boolean matchesBiome(org.bukkit.block.Biome biome) {
        if (biomes.isEmpty()) {
            return true;
        }
        if (biome == null) {
            return false;
        }
        String key = biome.getKey().getKey().toLowerCase(Locale.ROOT);
        String full = biome.getKey().toString().toLowerCase(Locale.ROOT);
        String enumName = biome.toString().toLowerCase(Locale.ROOT);
        return biomes.contains(key) || biomes.contains(full) || biomes.contains(enumName);
    }

    public boolean canReplace(Material material) {
        return replaceable.contains(material);
    }

    public String stateKey() {
        return "instrument=" + instrumentName()
                + ",note=" + noteId
                + ",powered=false";
    }

    public String instrumentName() {
        return instrument.name().toLowerCase(Locale.ROOT);
    }

    private static String color(String input) {
        return ChatColor.translateAlternateColorCodes('&', input == null ? "" : input);
    }

    public String getId() {
        return id;
    }

    public Kind getKind() {
        return kind;
    }

    public boolean isDecorativeBlock() {
        return kind == Kind.BLOCK;
    }

    public String getDisplayName() {
        return displayName;
    }

    public Material getBlock() {
        return usesDisplayHost() ? DISPLAY_HOST_BLOCK : HOST_BLOCK;
    }

    public Instrument getInstrument() {
        return instrument;
    }

    public int getNoteId() {
        return noteId;
    }

    public Set<Material> getReplaceable() {
        return Collections.unmodifiableSet(replaceable);
    }

    public boolean isFortune() {
        return fortune;
    }

    /** When true, Silk Touch drops the placeable ore block instead of the normal drop. */
    public boolean isSilkTouch() {
        return silkTouch;
    }

    /** World light 0-15 (0 = off). Emitted via adjacent LIGHT blocks when the ore is exposed. */
    public int getLightLevel() {
        return lightLevel;
    }

    public double getHardness() {
        return hardness;
    }

    public ToolTier getMinTier() {
        return minTier;
    }

    public int getDropAmount() {
        return dropAmount;
    }

    public int getMinDropAmount() {
        return minDropAmount;
    }

    public int getMaxDropAmount() {
        return maxDropAmount;
    }

    /** Random amount between minDropAmount and maxDropAmount (inclusive). */
    public int getRandomDropAmount() {
        if (minDropAmount >= maxDropAmount) {
            return minDropAmount;
        }
        return ThreadLocalRandom.current().nextInt(minDropAmount, maxDropAmount + 1);
    }

    public int getDropModelData() {
        return dropModelData;
    }

    public int getBlockModelData() {
        return blockModelData;
    }

    public boolean isGenerationEnabled() {
        return generationEnabled;
    }

    public int getMinY() {
        return minY;
    }

    public int getMaxY() {
        return maxY;
    }

    public int getVeinSize() {
        return veinSize;
    }

    public int getVeinsPerChunk() {
        return veinsPerChunk;
    }

    public double getChance() {
        return chance;
    }

    public List<String> getWorlds() {
        return worlds;
    }

    public List<String> getBiomes() {
        return biomes;
    }

    public boolean isCaveFloorEnabled() {
        return caveFloorEnabled;
    }

    public int getCaveFloorAttempts() {
        return caveFloorAttempts;
    }

    public double getCaveFloorChance() {
        return caveFloorChance;
    }

    public int getCaveFloorClusterExtra() {
        return caveFloorClusterExtra;
    }

    public boolean isSurfaceEnabled() {
        return surfaceEnabled;
    }

    public double getSurfaceChance() {
        return surfaceChance;
    }

    private static List<String> normalizeBiomes(List<String> input) {
        if (input == null || input.isEmpty()) {
            return List.of();
        }
        return input.stream()
                .filter(s -> s != null && !s.isBlank())
                .map(s -> s.trim().toLowerCase(Locale.ROOT))
                .toList();
    }

    public static final class OreKeys {
        public static org.bukkit.NamespacedKey ORE_ID;
        public static org.bukkit.NamespacedKey ITEM_KIND;

        private OreKeys() {
        }

        public static void init(JavaPlugin plugin) {
            ORE_ID = new org.bukkit.NamespacedKey(plugin, "ore_id");
            ITEM_KIND = new org.bukkit.NamespacedKey(plugin, "item_kind");
            pluginRef = plugin;
        }
    }
}
