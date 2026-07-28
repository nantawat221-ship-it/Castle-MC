package com.customore.siege;

import com.customore.CustomOrePlugin;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class SiegeStorage {

    private final CustomOrePlugin plugin;
    private final File file;

    public SiegeStorage(CustomOrePlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "siege-cores.yml");
    }

    public List<SiegeCore> loadCores() {
        List<SiegeCore> cores = new ArrayList<>();
        if (!file.exists()) {
            return cores;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection root = yaml.getConfigurationSection("cores");
        if (root == null) {
            return cores;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection section = root.getConfigurationSection(id);
            if (section == null) {
                continue;
            }
            try {
                UUID coreId = UUID.fromString(id);
                UUID leader = UUID.fromString(section.getString("leader"));
                LinkedHashSet<UUID> members = new LinkedHashSet<>();
                for (String raw : section.getStringList("members")) {
                    members.add(UUID.fromString(raw));
                }
                List<ItemStack> fuelContents = new ArrayList<>();
                for (Object entry : section.getList("fuel-contents", List.of())) {
                    fuelContents.add(entry instanceof ItemStack item ? item : null);
                }
                UUID worldUid = null;
                String rawUid = section.getString("world-uid");
                if (rawUid != null && !rawUid.isBlank()) {
                    try {
                        worldUid = UUID.fromString(rawUid);
                    } catch (IllegalArgumentException ignored) {
                        worldUid = null;
                    }
                }
                cores.add(new SiegeCore(
                        coreId,
                        section.getString("world"),
                        worldUid,
                        section.getInt("x"),
                        section.getInt("y"),
                        section.getInt("z"),
                        leader,
                        members,
                        CoreTier.valueOf(section.getString("tier", CoreTier.TIER1.name())),
                        CoreState.valueOf(section.getString("state", CoreState.ONLINE.name())),
                        section.getLong("last-damage-at", 0L),
                        section.getLong("last-fuel-consume-at", 0L),
                        section.getLong("offline-buffer-started-at", 0L),
                        section.getLong("downed-until", 0L),
                        section.getLong("raid-started-at", 0L),
                        section.getLong("rebuild-cooldown-until", 0L),
                        fuelContents
                ));
            } catch (Exception ex) {
                plugin.getLogger().warning("Skipping invalid siege core '" + id + "': " + ex.getMessage());
            }
        }
        return cores;
    }

    /**
     * Load persisted Protected-block HP. Damage does not auto-heal;
     * members repair by interacting with the damaged block.
     * Entries in unloaded worlds are skipped until that world is available.
     */
    public List<SiegeService.ClaimHit> loadBlockDamage() {
        List<SiegeService.ClaimHit> hits = new ArrayList<>();
        if (!file.exists()) {
            return hits;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection root = yaml.getConfigurationSection("block-damage");
        if (root == null) {
            return hits;
        }
        for (String key : root.getKeys(false)) {
            ConfigurationSection section = root.getConfigurationSection(key);
            if (section == null) {
                continue;
            }
            try {
                String worldName = section.getString("world");
                if (worldName == null || worldName.isBlank()) {
                    continue;
                }
                World world = Bukkit.getWorld(worldName);
                if (world == null) {
                    continue;
                }
                UUID coreId = UUID.fromString(section.getString("core-id"));
                int x = section.getInt("x");
                int y = section.getInt("y");
                int z = section.getInt("z");
                long remaining = section.getLong("remaining");
                long maxHits = section.getLong("max-hits");
                if (remaining <= 0L || maxHits <= 0L || remaining >= maxHits) {
                    continue;
                }
                SiegeService.BlockDamageKey dmgKey =
                        new SiegeService.BlockDamageKey(world.getUID(), x, y, z);
                hits.add(new SiegeService.ClaimHit(
                        dmgKey, coreId, remaining, maxHits, Long.MAX_VALUE));
            } catch (Exception ex) {
                plugin.getLogger().warning("Skipping invalid block damage '" + key + "': " + ex.getMessage());
            }
        }
        return hits;
    }

    public void saveCores(Map<UUID, SiegeCore> cores, Collection<SiegeService.ClaimHit> blockDamage) {
        YamlConfiguration yaml = new YamlConfiguration();
        ConfigurationSection root = yaml.createSection("cores");
        for (SiegeCore core : cores.values()) {
            ConfigurationSection section = root.createSection(core.getId().toString());
            section.set("world", core.getWorldName());
            if (core.getWorldUid() != null) {
                section.set("world-uid", core.getWorldUid().toString());
            }
            section.set("x", core.getX());
            section.set("y", core.getY());
            section.set("z", core.getZ());
            section.set("leader", core.getLeader().toString());
            section.set("members", core.getMembers().stream().map(UUID::toString).toList());
            section.set("tier", core.getTier().name());
            section.set("state", core.getState().name());
            section.set("last-damage-at", core.getLastDamageAt());
            section.set("last-fuel-consume-at", core.getLastFuelConsumeAt());
            section.set("offline-buffer-started-at", core.getOfflineBufferStartedAt());
            section.set("downed-until", core.getDownedUntil());
            section.set("raid-started-at", core.getRaidStartedAt());
            section.set("rebuild-cooldown-until", core.getRebuildCooldownUntil());
            section.set("fuel-contents", core.getFuelContents());
        }

        ConfigurationSection damageRoot = yaml.createSection("block-damage");
        Set<String> written = new HashSet<>();
        if (blockDamage != null) {
            for (SiegeService.ClaimHit hit : blockDamage) {
                if (hit == null || hit.remaining() <= 0L || hit.remaining() >= hit.maxHits()) {
                    continue;
                }
                World world = Bukkit.getWorld(hit.key().worldId());
                if (world == null) {
                    continue;
                }
                String id = world.getName()
                        + ":" + hit.key().x()
                        + ":" + hit.key().y()
                        + ":" + hit.key().z();
                written.add(id);
                ConfigurationSection section = damageRoot.createSection(id);
                section.set("world", world.getName());
                section.set("x", hit.key().x());
                section.set("y", hit.key().y());
                section.set("z", hit.key().z());
                section.set("core-id", hit.coreId().toString());
                section.set("remaining", hit.remaining());
                section.set("max-hits", hit.maxHits());
            }
        }
        // Keep damage for worlds that are currently unloaded so a save cannot wipe them.
        preserveUnloadedBlockDamage(damageRoot, written);

        try {
            yaml.save(file);
        } catch (IOException ex) {
            plugin.getLogger().warning("Failed to save siege cores: " + ex.getMessage());
        }
    }

    private void preserveUnloadedBlockDamage(ConfigurationSection damageRoot, Set<String> written) {
        if (!file.exists()) {
            return;
        }
        YamlConfiguration existing = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection old = existing.getConfigurationSection("block-damage");
        if (old == null) {
            return;
        }
        for (String key : old.getKeys(false)) {
            if (written.contains(key)) {
                continue;
            }
            ConfigurationSection section = old.getConfigurationSection(key);
            if (section == null) {
                continue;
            }
            String worldName = section.getString("world");
            if (worldName == null || worldName.isBlank()) {
                continue;
            }
            if (Bukkit.getWorld(worldName) != null) {
                // World is loaded — if not in memory, damage was cleared/repaired; do not keep.
                continue;
            }
            ConfigurationSection copy = damageRoot.createSection(key);
            for (String field : section.getKeys(false)) {
                copy.set(field, section.get(field));
            }
        }
    }
}
