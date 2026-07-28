package com.customore.ore;

import com.customore.CustomOrePlugin;
import org.bukkit.Instrument;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public final class OreManager {

    private final CustomOrePlugin plugin;
    private final Map<String, OreDefinition> definitions = new HashMap<>();
    private List<String> globalWorlds = List.of();
    private FileConfiguration blocksConfig;

    public OreManager(CustomOrePlugin plugin) {
        this.plugin = plugin;
    }

    public void load() {
        definitions.clear();
        OreDefinition.OreKeys.init(plugin);
        OreTracker.init(plugin);

        globalWorlds = plugin.getConfig().getStringList("worlds");

        loadSection(
                plugin.getConfig().getConfigurationSection("ores"),
                OreDefinition.Kind.ORE,
                true
        );

        blocksConfig = loadBlocksFile();
        loadSection(
                blocksConfig.getConfigurationSection("blocks"),
                OreDefinition.Kind.BLOCK,
                false
        );

        validateUniqueNotes();

        long ores = definitions.values().stream().filter(d -> d.getKind() == OreDefinition.Kind.ORE).count();
        long blocks = definitions.values().stream().filter(d -> d.getKind() == OreDefinition.Kind.BLOCK).count();
        plugin.getLogger().info("Loaded " + ores + " ore(s) and " + blocks + " block(s).");
    }

    private FileConfiguration loadBlocksFile() {
        File file = new File(plugin.getDataFolder(), "blocks.yml");
        if (!file.exists()) {
            plugin.saveResourceIfAbsent("blocks.yml");
        }
        return YamlConfiguration.loadConfiguration(file);
    }

    private void loadSection(ConfigurationSection section, OreDefinition.Kind kind, boolean generationDefault) {
        if (section == null) {
            if (kind == OreDefinition.Kind.ORE) {
                plugin.getLogger().warning("No ores defined in config.yml");
            }
            return;
        }

        for (String id : section.getKeys(false)) {
            ConfigurationSection entry = section.getConfigurationSection(id);
            if (entry == null) {
                continue;
            }

            String key = id.toLowerCase(Locale.ROOT);
            if (definitions.containsKey(key)) {
                plugin.getLogger().warning("Duplicate id '" + id + "' - skipping " + kind.name().toLowerCase(Locale.ROOT));
                continue;
            }

            try {
                definitions.put(key, parse(id, entry, kind, generationDefault));
            } catch (IllegalArgumentException ex) {
                plugin.getLogger().warning("Skipping " + kind.name().toLowerCase(Locale.ROOT)
                        + " '" + id + "': " + ex.getMessage());
            }
        }
    }

    private void validateUniqueNotes() {
        Set<String> used = new HashSet<>();
        for (OreDefinition def : definitions.values()) {
            String noteKey = def.getInstrument().name() + ":" + def.getNoteId();
            if (!used.add(noteKey)) {
                plugin.getLogger().warning("Duplicate note state " + noteKey
                        + " used by more than one definition (id=" + def.getId() + ")");
            }
        }
    }

    private OreDefinition parse(
            String id,
            ConfigurationSection section,
            OreDefinition.Kind kind,
            boolean generationDefault
    ) {
        Instrument instrument;
        try {
            instrument = Instrument.valueOf(
                    section.getString("instrument", "CUSTOM_HEAD").trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("invalid instrument");
        }

        int note = section.getInt("note", section.getInt("pattern", -1));
        if (note < 0 || note > 24) {
            throw new IllegalArgumentException("note must be 0-24");
        }

        Set<Material> replaceable = EnumSet.noneOf(Material.class);
        for (String name : section.getStringList("replace")) {
            Material material = Material.matchMaterial(name);
            if (material != null && material.isBlock()) {
                replaceable.add(material);
            }
        }
        if (replaceable.isEmpty()) {
            replaceable.add(Material.STONE);
        }

        ConfigurationSection drop = section.getConfigurationSection("drop");
        if (drop == null) {
            throw new IllegalArgumentException("missing drop section");
        }

        Material dropMaterial = Material.matchMaterial(drop.getString("material", ""));
        if (dropMaterial == null) {
            throw new IllegalArgumentException("invalid drop material");
        }

        ConfigurationSection generation = section.getConfigurationSection("generation");
        List<String> worlds = generation != null ? generation.getStringList("worlds") : List.of();
        if (worlds.isEmpty()) {
            worlds = globalWorlds;
        }
        List<String> biomes = generation != null ? generation.getStringList("biomes") : List.of();

        boolean genEnabled = generation != null
                ? generation.getBoolean("enabled", generationDefault)
                : generationDefault;

        String defaultTier = kind == OreDefinition.Kind.BLOCK ? "WOOD" : "IRON";
        double defaultHardness = kind == OreDefinition.Kind.BLOCK ? 2.0 : 3.0;
        boolean defaultFortune = kind == OreDefinition.Kind.ORE;
        boolean defaultSilkTouch = kind == OreDefinition.Kind.ORE;

        int dropAmount = drop.getInt("amount", 1);
        int minDrop = drop.getInt("min-amount", dropAmount);
        int maxDrop = drop.getInt("max-amount", dropAmount);

        ConfigurationSection caveFloor = generation != null
                ? generation.getConfigurationSection("cave-floor")
                : null;
        ConfigurationSection surface = generation != null
                ? generation.getConfigurationSection("surface")
                : null;

        return new OreDefinition(
                id.toLowerCase(Locale.ROOT),
                kind,
                section.getString("display-name", id),
                instrument,
                note,
                replaceable,
                dropMaterial,
                drop.getString("name", id),
                drop.getStringList("lore"),
                dropAmount,
                minDrop,
                maxDrop,
                drop.getInt("custom-model-data", 0),
                section.getInt("block-custom-model-data", drop.getInt("custom-model-data", 0) + 1000),
                drop.getBoolean("fortune", defaultFortune),
                drop.getBoolean("silk-touch", defaultSilkTouch),
                section.getInt("light-level", 0),
                section.getDouble("hardness", defaultHardness),
                ToolTier.fromConfig(section.getString("min-tier", defaultTier)),
                genEnabled,
                generation == null ? -64 : generation.getInt("min-y", -64),
                generation == null ? 64 : generation.getInt("max-y", 64),
                generation == null ? 4 : generation.getInt("vein-size", 4),
                generation == null ? (generationDefault ? 2 : 0) : generation.getInt("veins-per-chunk", generationDefault ? 2 : 0),
                generation == null ? (generationDefault ? 0.5 : 0.0) : generation.getDouble("chance", generationDefault ? 0.5 : 0.0),
                worlds,
                biomes,
                caveFloor != null && caveFloor.getBoolean("enabled", false),
                caveFloor == null ? 0 : caveFloor.getInt("attempts-per-chunk", 8),
                caveFloor == null ? 0.0 : caveFloor.getDouble("chance", 0.35),
                caveFloor == null ? 0 : caveFloor.getInt("cluster-extra", 2),
                surface != null && surface.getBoolean("enabled", false),
                surface == null ? 0.0 : surface.getDouble("chance", 0.004)
        );
    }

    public Optional<OreDefinition> getOre(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(definitions.get(id.toLowerCase(Locale.ROOT)));
    }

    /**
     * Drop item for mining / give. Runestone yields the siege {@code Rune Shard}
     * (amethyst CMD 5005 + PDC) so it stacks and crafts with siege fuel.
     */
    public ItemStack createDropItem(OreDefinition ore, int amount) {
        if (ore == null) {
            return new ItemStack(Material.AIR);
        }
        if ("runestone".equals(ore.getId()) && plugin.getSiegeService() != null) {
            return plugin.getSiegeService().getItems().createManaCrystal(amount);
        }
        return ore.createDrop(amount);
    }

    /**
     * Resolve a give/list id, including reinforce aliases:
     * {@code reinforce1}, {@code reinforce_plank_slab}, {@code reinforce5_stairs},
     * {@code reinforce_wood_stairs} → north-facing stairs item.
     */
    public Optional<OreDefinition> resolveGiveId(String rawId) {
        if (rawId == null || rawId.isBlank()) {
            return Optional.empty();
        }
        String giveId = rawId.toLowerCase(Locale.ROOT).trim();
        if (giveId.endsWith("_stairs") && !giveId.matches(".*_stairs_[nesw]")) {
            giveId = giveId + "_n";
        }
        Optional<OreDefinition> direct = getOre(giveId);
        if (direct.isPresent()) {
            return direct;
        }
        return resolveReinforceShapeAlias(giveId);
    }

    private Optional<OreDefinition> resolveReinforceShapeAlias(String giveId) {
        // reinforce3 / protection12 / reinforce3_slab / reinforce3_stairs / reinforce3_stairs_e
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^(reinforce|protection)(\\d{1,2})(_slab|_stairs(?:_[nesw])?)?$")
                .matcher(giveId);
        if (!m.matches()) {
            return Optional.empty();
        }
        int tier;
        try {
            tier = Integer.parseInt(m.group(2));
        } catch (NumberFormatException ex) {
            return Optional.empty();
        }
        if (plugin.getSiegeConfig() == null) {
            return Optional.empty();
        }
        Optional<String> blockId = plugin.getSiegeConfig().protectionTier(tier)
                .map(pt -> pt.blockId());
        if (blockId.isEmpty()) {
            return Optional.empty();
        }
        String shape = m.group(3);
        String id = blockId.get();
        if (shape == null) {
            return getOre(id);
        }
        if ("_stairs".equals(shape)) {
            return getOre(id + "_stairs_n");
        }
        return getOre(id + shape);
    }

    /** Alias - ores and blocks share one registry. */
    public Optional<OreDefinition> getDefinition(String id) {
        return getOre(id);
    }

    /** Match by note-block instrument/note (WorldEdit paste recovery). */
    public Optional<OreDefinition> findOreByHostData(Instrument instrument, int noteId, boolean powered) {
        if (powered || instrument == null) {
            return Optional.empty();
        }
        for (OreDefinition ore : definitions.values()) {
            if (ore.getInstrument() == instrument && ore.getNoteId() == noteId) {
                return Optional.of(ore);
            }
        }
        return Optional.empty();
    }

    public Optional<OreDefinition> findOreForBlock(Block block) {
        if (block == null || block.getWorld() == null) {
            return Optional.empty();
        }
        // Never treat a Castle Core note-block as a custom ore.
        if (plugin.getSiegeService() != null
                && plugin.getSiegeService().isCorePosition(
                block.getWorld().getName(), block.getX(), block.getY(), block.getZ())) {
            return Optional.empty();
        }
        // Cache-first (loads chunk PDC once on miss)
        Optional<String> tracked = OreTracker.getOreId(block);
        if (tracked.isPresent()) {
            return getOre(tracked.get());
        }
        // Recovery: match note-block instrument/note without tracker entry
        for (OreDefinition ore : definitions.values()) {
            if (ore.matches(block)) {
                return Optional.of(ore);
            }
        }
        return Optional.empty();
    }

    /** Hot path: memory cache only (no PDC, no instrument scan). */
    public Optional<OreDefinition> findOreCached(UUID worldId, int x, int y, int z) {
        return OreTracker.getCachedOreId(worldId, x, y, z).flatMap(this::getOre);
    }

    public Optional<String> readOreId(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return Optional.empty();
        }
        ItemMeta meta = item.getItemMeta();
        return Optional.ofNullable(meta.getPersistentDataContainer().get(
                OreDefinition.OreKeys.ORE_ID,
                PersistentDataType.STRING
        ));
    }

    public boolean isOreBlockItem(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return false;
        }
        String kind = item.getItemMeta().getPersistentDataContainer().get(
                OreDefinition.OreKeys.ITEM_KIND,
                PersistentDataType.STRING
        );
        return "block".equals(kind);
    }

    /**
     * Places a custom ore/block item against a face (works against other custom hosts).
     */
    public boolean placeCustomBlockItem(
            org.bukkit.entity.Player player,
            Block against,
            org.bukkit.block.BlockFace face,
            ItemStack item,
            org.bukkit.inventory.EquipmentSlot hand
    ) {
        if (player == null || against == null || item == null || !isOreBlockItem(item)) {
            return false;
        }
        if (!CustomPlaceCooldown.tryAcquire(player)) {
            return false;
        }
        Optional<String> oreId = readOreId(item);
        if (oreId.isEmpty()) {
            return false;
        }
        String placeId = resolvePlaceOreId(player, oreId.get());
        Optional<OreDefinition> oreOpt = getOre(placeId);
        if (oreOpt.isEmpty()) {
            return false;
        }

        // Sneak + higher-tier reinforce on an existing reinforce wall → upgrade in place.
        if (player.isSneaking() && plugin.getSiegeService() != null) {
            var upgrade = plugin.getSiegeService().tryUpgradeReinforce(player, against, placeId);
            if (upgrade == com.customore.siege.SiegeService.ReinforceUpgradeResult.SUCCESS) {
                if (player.getGameMode() != org.bukkit.GameMode.CREATIVE) {
                    ItemStack handStack = hand == org.bukkit.inventory.EquipmentSlot.OFF_HAND
                            ? player.getInventory().getItemInOffHand()
                            : player.getInventory().getItemInMainHand();
                    if (handStack != null && isOreBlockItem(handStack)) {
                        handStack.setAmount(handStack.getAmount() - 1);
                    } else {
                        item.setAmount(item.getAmount() - 1);
                    }
                }
                player.swingHand(hand);
                return true;
            }
            if (upgrade == com.customore.siege.SiegeService.ReinforceUpgradeResult.DENIED) {
                // Keep the item — do not place adjacent over the wall either.
                player.swingHand(hand);
                return true;
            }
        }

        org.bukkit.block.BlockFace placeFace = face == null || face == org.bukkit.block.BlockFace.SELF
                ? org.bukkit.block.BlockFace.UP
                : face;
        Block target = against.getRelative(placeFace);
        if (!target.isReplaceable()) {
            return false;
        }

        OreDefinition ore = oreOpt.get();
        // Custom hosts are solid cubes — match vanilla entity blocking.
        if (PlaceEntityCheck.isBlockedFullCube(target, player)) {
            return false;
        }
        BlockState before = target.getState();
        if (ore.usesDisplayHost()) {
            ore.place(target, RunestoneDisplayService.yawFacingPlayer(player));
        } else {
            ore.place(target);
        }

        BlockPlaceEvent placeEvent = new BlockPlaceEvent(
                target, before, against, item.clone(), player, true, hand);
        org.bukkit.Bukkit.getPluginManager().callEvent(placeEvent);
        if (placeEvent.isCancelled() || !placeEvent.canBuild()) {
            if (ore.usesDisplayHost() && plugin.getRunestoneDisplayService() != null) {
                plugin.getRunestoneDisplayService().removeVisual(target);
            }
            before.update(true, false);
            OreTracker.unmark(target);
            return false;
        }

        plugin.getHostBlockSync().sync(target, ore);
        plugin.getLightService().updateForOre(target);
        player.swingHand(hand);

        if (player.getGameMode() != org.bukkit.GameMode.CREATIVE) {
            ItemStack handStack = hand == org.bukkit.inventory.EquipmentSlot.OFF_HAND
                    ? player.getInventory().getItemInOffHand()
                    : player.getInventory().getItemInMainHand();
            if (handStack != null && isOreBlockItem(handStack)) {
                handStack.setAmount(handStack.getAmount() - 1);
            } else {
                item.setAmount(item.getAmount() - 1);
            }
        }

        plugin.getServer().getScheduler().runTask(plugin, () ->
                target.getWorld().playSound(
                        target.getLocation().add(0.5, 0.5, 0.5),
                        org.bukkit.Sound.BLOCK_STONE_PLACE,
                        org.bukkit.SoundCategory.BLOCKS,
                        1.0f,
                        0.8f
                )
        );
        return true;
    }

    /**
     * Deco stairs items face the player; world ids are {@code reinforce_*_stairs_[nesw]}.
     */
    private static String resolvePlaceOreId(org.bukkit.entity.Player player, String oreId) {
        if (oreId == null) {
            return null;
        }
        String id = oreId.toLowerCase(java.util.Locale.ROOT);
        String base;
        if (id.matches(".*_stairs_[nesw]")) {
            base = id.substring(0, id.length() - 2);
        } else if (id.endsWith("_stairs")) {
            base = id;
        } else {
            return id;
        }
        return base + "_" + yawToStairsFacing(player);
    }

    /** Horizontal facing for deco stairs (matches note-block model rotations). */
    private static char yawToStairsFacing(org.bukkit.entity.Player player) {
        if (player == null) {
            return 'n';
        }
        float yaw = player.getLocation().getYaw();
        while (yaw < 0.0f) {
            yaw += 360.0f;
        }
        yaw %= 360.0f;
        // Place so the riser faces the player (vanilla stair placement feel).
        if (yaw >= 315.0f || yaw < 45.0f) {
            return 's';
        }
        if (yaw < 135.0f) {
            return 'w';
        }
        if (yaw < 225.0f) {
            return 'n';
        }
        return 'e';
    }

    public Map<String, OreDefinition> getOres() {
        return definitions.values().stream()
                .filter(d -> d.getKind() == OreDefinition.Kind.ORE)
                .collect(Collectors.toUnmodifiableMap(OreDefinition::getId, d -> d));
    }

    public Map<String, OreDefinition> getBlocks() {
        return definitions.values().stream()
                .filter(d -> d.getKind() == OreDefinition.Kind.BLOCK)
                .collect(Collectors.toUnmodifiableMap(OreDefinition::getId, d -> d));
    }

    public Map<String, OreDefinition> getAll() {
        return Map.copyOf(definitions);
    }

    public List<String> getGlobalWorlds() {
        return globalWorlds;
    }
}
