package com.customore.siege;

import com.customore.CustomOrePlugin;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.Note;
import org.bukkit.block.data.type.NoteBlock;
import org.bukkit.DyeColor;
import org.bukkit.block.banner.Pattern;
import org.bukkit.block.banner.PatternType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BannerMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.io.BukkitObjectInputStream;
import org.bukkit.util.io.BukkitObjectOutputStream;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public final class SiegeItems {

    public static final class Keys {
        public static org.bukkit.NamespacedKey SIEGE_ITEM_KIND;
        public static org.bukkit.NamespacedKey SIEGE_ITEM_ID;
        public static org.bukkit.NamespacedKey PORTABLE_CORE_ID;
        public static org.bukkit.NamespacedKey PORTABLE_LEADER;
        public static org.bukkit.NamespacedKey PORTABLE_MEMBERS;
        public static org.bukkit.NamespacedKey PORTABLE_TIER;
        public static org.bukkit.NamespacedKey PORTABLE_STATE;
        public static org.bukkit.NamespacedKey PORTABLE_LAST_DAMAGE;
        public static org.bukkit.NamespacedKey PORTABLE_LAST_CONSUME;
        public static org.bukkit.NamespacedKey PORTABLE_OFFLINE_BUFFER;
        public static org.bukkit.NamespacedKey PORTABLE_DOWNED_UNTIL;
        public static org.bukkit.NamespacedKey PORTABLE_RAID_STARTED;
        public static org.bukkit.NamespacedKey PORTABLE_FUEL;
        public static org.bukkit.NamespacedKey PORTABLE_CRYSTALS;
        public static org.bukkit.NamespacedKey CORE_BREAKER_TIER;
        public static org.bukkit.NamespacedKey RAID_FLAG_TIER;
        public static org.bukkit.NamespacedKey RAID_WAR_BANNER;
        public static org.bukkit.NamespacedKey REPAIR_WAND_TIER;
        public static org.bukkit.NamespacedKey TOOL_USES_LEFT;
        /** Marks TOOL_USES_LEFT as shared siege charges (not legacy ram smash count). */
        public static org.bukkit.NamespacedKey SIEGE_CHARGE_V2;
        /** Tier 1–5 for Catapult Explosive ammo. */
        public static org.bukkit.NamespacedKey CATAPULT_EXPLOSIVE_TIER;
        /** Stored HP on a retrieved Castle Gate item (absent = fresh / full). */
        public static org.bukkit.NamespacedKey GATE_HP;
        /** Absolute millis when brace re-install unlocks (0 / absent = none). */
        public static org.bukkit.NamespacedKey GATE_BRACE_BROKEN_UNTIL;
        /** Siege ladder material tier id (wood / iron / …). */
        public static org.bukkit.NamespacedKey LADDER_TIER;

        private Keys() {
        }

        public static void init(JavaPlugin plugin) {
            SIEGE_ITEM_KIND = new org.bukkit.NamespacedKey(plugin, "siege_item_kind");
            SIEGE_ITEM_ID = new org.bukkit.NamespacedKey(plugin, "siege_item_id");
            PORTABLE_CORE_ID = new org.bukkit.NamespacedKey(plugin, "portable_core_id");
            PORTABLE_LEADER = new org.bukkit.NamespacedKey(plugin, "portable_leader");
            PORTABLE_MEMBERS = new org.bukkit.NamespacedKey(plugin, "portable_members");
            PORTABLE_TIER = new org.bukkit.NamespacedKey(plugin, "portable_tier");
            PORTABLE_STATE = new org.bukkit.NamespacedKey(plugin, "portable_state");
            PORTABLE_LAST_DAMAGE = new org.bukkit.NamespacedKey(plugin, "portable_last_damage");
            PORTABLE_LAST_CONSUME = new org.bukkit.NamespacedKey(plugin, "portable_last_consume");
            PORTABLE_OFFLINE_BUFFER = new org.bukkit.NamespacedKey(plugin, "portable_offline_buffer");
            PORTABLE_DOWNED_UNTIL = new org.bukkit.NamespacedKey(plugin, "portable_downed_until");
            PORTABLE_RAID_STARTED = new org.bukkit.NamespacedKey(plugin, "portable_raid_started");
            PORTABLE_FUEL = new org.bukkit.NamespacedKey(plugin, "portable_fuel");
            PORTABLE_CRYSTALS = new org.bukkit.NamespacedKey(plugin, "portable_crystals");
            CORE_BREAKER_TIER = new org.bukkit.NamespacedKey(plugin, "core_breaker_tier");
            RAID_FLAG_TIER = new org.bukkit.NamespacedKey(plugin, "raid_flag_tier");
            RAID_WAR_BANNER = new org.bukkit.NamespacedKey(plugin, "raid_war_banner");
            REPAIR_WAND_TIER = new org.bukkit.NamespacedKey(plugin, "repair_wand_tier");
            TOOL_USES_LEFT = new org.bukkit.NamespacedKey(plugin, "tool_uses_left");
            SIEGE_CHARGE_V2 = new org.bukkit.NamespacedKey(plugin, "siege_charge_v2");
            CATAPULT_EXPLOSIVE_TIER = new org.bukkit.NamespacedKey(plugin, "catapult_explosive_tier");
            GATE_HP = new org.bukkit.NamespacedKey(plugin, "gate_hp");
            GATE_BRACE_BROKEN_UNTIL = new org.bukkit.NamespacedKey(plugin, "gate_brace_broken_until");
            LADDER_TIER = new org.bukkit.NamespacedKey(plugin, "ladder_tier");
        }
    }

    public record PortableCoreData(
            UUID coreId,
            UUID leader,
            Set<UUID> members,
            CoreTier tier,
            CoreState state,
            long lastDamageAt,
            long lastFuelConsumeAt,
            long offlineBufferStartedAt,
            long downedUntil,
            long raidStartedAt,
            List<ItemStack> fuelContents
    ) {
    }

    private final CustomOrePlugin plugin;
    private final SiegeConfig config;

    public SiegeItems(CustomOrePlugin plugin, SiegeConfig config) {
        this.plugin = plugin;
        this.config = config;
        Keys.init(plugin);
    }

    public ItemStack createCoreItem() {
        ItemStack item = new ItemStack(config.getCoreItemMaterial());
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(config.getCoreItemName());
            meta.setLore(List.of(
                    ChatColor.YELLOW + "Place" + ChatColor.GRAY + " to found a castle claim",
                    ChatColor.GRAY + "Requires open sky ("
                            + config.getCoreOpenSkySize() + "×" + config.getCoreOpenSkySize() + ")",
                    ChatColor.DARK_GRAY + "You become the leader"
            ));
            if (config.getCoreItemModelData() > 0) {
                meta.setCustomModelData(config.getCoreItemModelData());
            }
            tag(meta.getPersistentDataContainer(), "core", "castle_core");
            item.setItemMeta(meta);
        }
        return item;
    }

    public ItemStack createPortableCoreItem(SiegeCore core, int crystalCount) {
        ItemStack item = new ItemStack(config.getCoreItemMaterial());
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }
        meta.setDisplayName(ChatColor.GOLD + "Portable Castle Core");
        List<String> lore = new ArrayList<>();
        lore.add(ChatColor.GRAY + "Tier: " + ChatColor.WHITE + core.getTier().displayName()
                + " (" + core.getTier().toNumber() + "/5)");
        lore.add(ChatColor.GRAY + "Runes: " + ChatColor.AQUA + crystalCount + " shard(s)");
        lore.add(ChatColor.GRAY + "Members: " + ChatColor.WHITE + core.getAttunedCount()
                + "/" + config.getMaxMembers());
        lore.add(ChatColor.GRAY + "State: " + ChatColor.WHITE + core.getState().name());
        lore.add("");
        lore.add(ChatColor.YELLOW + "Place" + ChatColor.GRAY + " to relocate this castle");
        lore.add(ChatColor.GRAY + "Requires open sky ("
                + config.getCoreOpenSkySize() + "×" + config.getCoreOpenSkySize() + ")");
        meta.setLore(lore);
        int model = 5000 + core.getTier().toNumber();
        meta.setCustomModelData(model);

        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        tag(pdc, "core", "portable_core");
        pdc.set(Keys.PORTABLE_CORE_ID, PersistentDataType.STRING, core.getId().toString());
        pdc.set(Keys.PORTABLE_LEADER, PersistentDataType.STRING, core.getLeader().toString());
        pdc.set(Keys.PORTABLE_MEMBERS, PersistentDataType.STRING, core.getMembers().stream()
                .map(UUID::toString)
                .collect(Collectors.joining(",")));
        pdc.set(Keys.PORTABLE_TIER, PersistentDataType.STRING, core.getTier().name());
        pdc.set(Keys.PORTABLE_STATE, PersistentDataType.STRING, core.getState().name());
        pdc.set(Keys.PORTABLE_LAST_DAMAGE, PersistentDataType.LONG, core.getLastDamageAt());
        pdc.set(Keys.PORTABLE_LAST_CONSUME, PersistentDataType.LONG, core.getLastFuelConsumeAt());
        pdc.set(Keys.PORTABLE_OFFLINE_BUFFER, PersistentDataType.LONG, core.getOfflineBufferStartedAt());
        pdc.set(Keys.PORTABLE_DOWNED_UNTIL, PersistentDataType.LONG, core.getDownedUntil());
        pdc.set(Keys.PORTABLE_RAID_STARTED, PersistentDataType.LONG, core.getRaidStartedAt());
        pdc.set(Keys.PORTABLE_CRYSTALS, PersistentDataType.INTEGER, crystalCount);
        byte[] fuelBytes = serializeItems(core.getFuelContents());
        if (fuelBytes != null) {
            pdc.set(Keys.PORTABLE_FUEL, PersistentDataType.BYTE_ARRAY, fuelBytes);
        }
        item.setItemMeta(meta);
        return item;
    }

    public boolean isPortableCoreItem(ItemStack item) {
        return readKind(item).filter("core"::equals).isPresent()
                && readId(item).filter("portable_core"::equals).isPresent();
    }

    public boolean isBlankCoreItem(ItemStack item) {
        return readKind(item).filter("core"::equals).isPresent()
                && readId(item).filter("castle_core"::equals).isPresent();
    }

    public Optional<PortableCoreData> readPortableCore(ItemStack item) {
        if (!isPortableCoreItem(item) || !item.hasItemMeta()) {
            return Optional.empty();
        }
        PersistentDataContainer pdc = item.getItemMeta().getPersistentDataContainer();
        try {
            UUID coreId = UUID.fromString(pdc.get(Keys.PORTABLE_CORE_ID, PersistentDataType.STRING));
            UUID leader = UUID.fromString(pdc.get(Keys.PORTABLE_LEADER, PersistentDataType.STRING));
            LinkedHashSet<UUID> members = new LinkedHashSet<>();
            String rawMembers = pdc.getOrDefault(Keys.PORTABLE_MEMBERS, PersistentDataType.STRING, "");
            if (!rawMembers.isBlank()) {
                for (String part : rawMembers.split(",")) {
                    if (!part.isBlank()) {
                        members.add(UUID.fromString(part.trim()));
                    }
                }
            }
            CoreTier tier = CoreTier.valueOf(pdc.getOrDefault(Keys.PORTABLE_TIER, PersistentDataType.STRING, CoreTier.TIER1.name()));
            CoreState state = CoreState.valueOf(pdc.getOrDefault(Keys.PORTABLE_STATE, PersistentDataType.STRING, CoreState.ONLINE.name()));
            long lastDamage = pdc.getOrDefault(Keys.PORTABLE_LAST_DAMAGE, PersistentDataType.LONG, 0L);
            long lastConsume = pdc.getOrDefault(Keys.PORTABLE_LAST_CONSUME, PersistentDataType.LONG, 0L);
            long offlineBuffer = pdc.getOrDefault(Keys.PORTABLE_OFFLINE_BUFFER, PersistentDataType.LONG, 0L);
            long downedUntil = pdc.getOrDefault(Keys.PORTABLE_DOWNED_UNTIL, PersistentDataType.LONG, 0L);
            long raidStarted = pdc.getOrDefault(Keys.PORTABLE_RAID_STARTED, PersistentDataType.LONG, 0L);
            List<ItemStack> fuel = deserializeItems(pdc.get(Keys.PORTABLE_FUEL, PersistentDataType.BYTE_ARRAY));
            if (fuel.isEmpty()) {
                int crystals = pdc.getOrDefault(Keys.PORTABLE_CRYSTALS, PersistentDataType.INTEGER, 0);
                if (crystals > 0) {
                    fuel.addAll(createManaCrystalItems(crystals));
                }
            }
            return Optional.of(new PortableCoreData(
                    coreId, leader, members, tier, state, lastDamage, lastConsume, offlineBuffer,
                    downedUntil, raidStarted, fuel
            ));
        } catch (Exception ex) {
            plugin.getLogger().warning("Invalid portable castle core item: " + ex.getMessage());
            return Optional.empty();
        }
    }

    public ItemStack createGuideBook() {
        ItemStack item = new ItemStack(Material.KNOWLEDGE_BOOK);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.GOLD + "Siege Guide Book");
            meta.setLore(List.of(
                    ChatColor.GRAY + "Binding Station, reinforce, defense, tools",
                    ChatColor.YELLOW + "Right-click" + ChatColor.GRAY + " to open"
            ));
            meta.setCustomModelData(5113);
            tag(meta.getPersistentDataContainer(), "guide", "siege_guide");
            item.setItemMeta(meta);
        }
        return item;
    }

    public boolean isGuideBook(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return false;
        }
        // Accept both knowledge book and legacy book tags.
        return readKind(item).filter("guide"::equals).isPresent()
                && readId(item).filter("siege_guide"::equals).isPresent();
    }

    public ItemStack createManaCrystal(int amount) {
        ItemStack item = new ItemStack(config.getCrystalMaterial(), Math.max(1, amount));
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(config.getCrystalDisplayName());
            meta.setLore(List.of(
                    ChatColor.GRAY + "Castle upkeep: " + ChatColor.WHITE + config.getMinutesPerCrystal() + " min",
                    ChatColor.GRAY + "Wand recharge: " + ChatColor.WHITE + "+" + config.getCrystalWandCharge(),
                    ChatColor.GRAY + "Core upgrade 1→2: " + ChatColor.WHITE
                            + config.upgradeCostTo(CoreTier.TIER2).amount() + " seals",
                    ChatColor.GRAY + "Consumed: " + ChatColor.WHITE + "1 per bind / craft",
                    ChatColor.DARK_AQUA + "Ritual: " + ChatColor.WHITE + "1 amethyst + 1 lapis + 1 iron nugget",
                    ChatColor.AQUA + "Next: " + ChatColor.WHITE + "bind into Rune Seal"
            ));
            if (config.getCrystalModelData() > 0) {
                meta.setCustomModelData(config.getCrystalModelData());
            }
            tag(meta.getPersistentDataContainer(), "crystal", "rune_shard");
            item.setItemMeta(meta);
        }
        return item;
    }

    public List<ItemStack> createManaCrystalItems(int amount) {
        return List.of(createManaCrystal(amount));
    }

    public ItemStack createManaGem(int amount) {
        ItemStack item = new ItemStack(config.getGemMaterial(), Math.max(1, amount));
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(config.getGemDisplayName());
            meta.setLore(List.of(
                    ChatColor.GRAY + "Wand recharge: " + ChatColor.WHITE + "+" + config.getGemWandCharge(),
                    ChatColor.GRAY + "Core upgrade 2→3: " + ChatColor.WHITE
                            + config.upgradeCostTo(CoreTier.TIER3).amount() + " glyphs",
                    ChatColor.GRAY + "Consumed: " + ChatColor.WHITE + "1 per bind / craft",
                    ChatColor.DARK_AQUA + "Ritual: " + ChatColor.WHITE + "3 gold + 1× shard + paper",
                    ChatColor.AQUA + "Next: " + ChatColor.WHITE + "carve into Rune Glyph"
            ));
            if (config.getGemModelData() > 0) {
                meta.setCustomModelData(config.getGemModelData());
            }
            tag(meta.getPersistentDataContainer(), "crystal", "rune_seal");
            item.setItemMeta(meta);
        }
        return item;
    }

    /** Hire Token — place in own claim to spawn a Castle Guard (Citizens soft-depend). */
    public ItemStack createHireToken(int amount) {
        ItemStack item = new ItemStack(config.getHireTokenMaterial(), Math.max(1, amount));
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(config.getHireTokenDisplayName());
            meta.setLore(List.of(
                    ChatColor.GRAY + "Hire a claim-bound Castle Guard",
                    ChatColor.YELLOW + "Place: " + ChatColor.WHITE + "Right-click in your claim",
                    ChatColor.DARK_GRAY + "Requires Citizens · defend-only",
                    ChatColor.DARK_AQUA + "Craft: " + ChatColor.WHITE
                            + "3 iron + 2 emerald + 1× seal + paper"
            ));
            if (config.getHireTokenModelData() > 0) {
                meta.setCustomModelData(config.getHireTokenModelData());
            }
            tag(meta.getPersistentDataContainer(), "token", "hire_token");
            item.setItemMeta(meta);
        }
        return item;
    }

    public boolean isHireToken(ItemStack item) {
        return readKind(item).filter("token"::equals).isPresent()
                && readId(item).filter("hire_token"::equals).isPresent();
    }

    public List<ItemStack> createManaGemItems(int amount) {
        return List.of(createManaGem(amount));
    }

    /** @deprecated use {@link #createManaGem(int)} */
    @Deprecated
    public ItemStack createManaOrb(int amount) {
        return createManaGem(amount);
    }

    public ItemStack createManaStone(int amount) {
        ItemStack item = new ItemStack(config.getStoneMaterial(), Math.max(1, amount));
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(config.getStoneDisplayName());
            meta.setLore(List.of(
                    ChatColor.GRAY + "Wand recharge: " + ChatColor.WHITE + "+" + config.getStoneWandCharge(),
                    ChatColor.GRAY + "Core upgrade 3→4: " + ChatColor.WHITE
                            + config.upgradeCostTo(CoreTier.TIER4).amount() + " elders",
                    ChatColor.GRAY + "Consumed: " + ChatColor.WHITE + "1 per bind / craft",
                    ChatColor.DARK_AQUA + "Ritual: " + ChatColor.WHITE + "1 diamond + 2 obs + 1× seal + 1 echo",
                    ChatColor.AQUA + "Next: " + ChatColor.WHITE + "ascend to Elder Rune"
            ));
            if (config.getStoneModelData() > 0) {
                meta.setCustomModelData(config.getStoneModelData());
            }
            tag(meta.getPersistentDataContainer(), "crystal", "rune_glyph");
            item.setItemMeta(meta);
        }
        return item;
    }

    public List<ItemStack> createManaStoneItems(int amount) {
        return List.of(createManaStone(amount));
    }

    public ItemStack createManaRune(int amount) {
        ItemStack item = new ItemStack(config.getRuneMaterial(), Math.max(1, amount));
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(config.getRuneDisplayName());
            meta.setLore(List.of(
                    ChatColor.GRAY + "Wand recharge: " + ChatColor.WHITE + "+" + config.getRuneWandCharge(),
                    ChatColor.GRAY + "Core upgrade 4→5: " + ChatColor.WHITE
                            + config.upgradeCostTo(CoreTier.TIER5).amount() + " elder",
                    ChatColor.GRAY + "Consumed: " + ChatColor.WHITE + "1 per bind / craft",
                    ChatColor.DARK_AQUA + "Ritual: " + ChatColor.WHITE
                            + "1 echo + 2 scrap + 1× glyph + 1 diamond"
            ));
            if (config.getRuneModelData() > 0) {
                meta.setCustomModelData(config.getRuneModelData());
            }
            tag(meta.getPersistentDataContainer(), "crystal", "elder_rune");
            item.setItemMeta(meta);
        }
        return item;
    }

    public List<ItemStack> createManaRuneItems(int amount) {
        return List.of(createManaRune(amount));
    }

    /**
     * Castle Gate item. {@code hp < 0} = fresh (no stored HP → full on plant).
     * Otherwise stores HP (+ optional brace break cooldown) for replant.
     */
    public ItemStack createCastleGateItem(long hp, long braceBrokenUntilMs) {
        SiegeToolDefinition def = config.tool(SiegeToolType.CASTLE_GATE);
        if (def == null) {
            return new ItemStack(Material.AIR);
        }
        ItemStack item = new ItemStack(def.material());
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }
        meta.setDisplayName(def.displayName());
        if (def.customModelData() > 0) {
            meta.setCustomModelData(def.customModelData());
        }
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        tag(pdc, "tool", "castle_gate");
        List<String> lore = new ArrayList<>();
        lore.add(ChatColor.GRAY + "Claim double door · framed opening "
                + config.getCastleGateMinWidth() + "×"
                + config.getCastleGateMinHeight()
                + "–"
                + config.getCastleGateMaxWidth() + "×"
                + config.getCastleGateMaxHeight());
        if (hp >= 0L) {
            pdc.set(Keys.GATE_HP, PersistentDataType.LONG, Math.max(0L, hp));
            lore.add(ChatColor.GREEN + "HP: " + ChatColor.WHITE + hp);
        }
        long now = System.currentTimeMillis();
        if (braceBrokenUntilMs > now) {
            pdc.set(Keys.GATE_BRACE_BROKEN_UNTIL, PersistentDataType.LONG, braceBrokenUntilMs);
            long leftSec = (braceBrokenUntilMs - now + 999L) / 1000L;
            lore.add(ChatColor.GOLD + "Brace CD: " + ChatColor.YELLOW + leftSec + "s");
        }
        lore.add(ChatColor.YELLOW + "Place: " + ChatColor.WHITE + "Right-click opening (fills the hole)");
        lore.add(ChatColor.YELLOW + "Open/Close: " + ChatColor.WHITE + "Press F while looking (members)");
        lore.add(ChatColor.YELLOW + "Retrieve: " + ChatColor.WHITE + "Sneak + Left-click"
                + ChatColor.DARK_GRAY + " (members · not during siege)");
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    /** Stored HP on a retrieved gate item; empty if fresh / full. */
    public Optional<Long> readCastleGateHp(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return Optional.empty();
        }
        if (readToolType(item).filter(t -> t == SiegeToolType.CASTLE_GATE).isEmpty()) {
            return Optional.empty();
        }
        PersistentDataContainer pdc = item.getItemMeta().getPersistentDataContainer();
        if (!pdc.has(Keys.GATE_HP, PersistentDataType.LONG)) {
            return Optional.empty();
        }
        return Optional.of(Math.max(0L, pdc.getOrDefault(Keys.GATE_HP, PersistentDataType.LONG, 0L)));
    }

    /** Absolute millis when brace re-install unlocks; empty if none. */
    public Optional<Long> readCastleGateBraceBrokenUntil(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return Optional.empty();
        }
        if (readToolType(item).filter(t -> t == SiegeToolType.CASTLE_GATE).isEmpty()) {
            return Optional.empty();
        }
        PersistentDataContainer pdc = item.getItemMeta().getPersistentDataContainer();
        if (!pdc.has(Keys.GATE_BRACE_BROKEN_UNTIL, PersistentDataType.LONG)) {
            return Optional.empty();
        }
        long until = pdc.getOrDefault(Keys.GATE_BRACE_BROKEN_UNTIL, PersistentDataType.LONG, 0L);
        return until > 0L ? Optional.of(until) : Optional.empty();
    }

    public ItemStack createCastleGateLeaf(boolean left) {
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.GOLD + (left ? "Castle Gate (Left)" : "Castle Gate (Right)"));
            meta.setCustomModelData(left ? SiegeCastleGateService.CMD_LEFT : SiegeCastleGateService.CMD_RIGHT);
            meta.setLore(List.of(
                    ChatColor.GRAY + "Preview model only",
                    ChatColor.YELLOW + "Real gate: " + ChatColor.WHITE + "framed opening "
                            + config.getCastleGateMinWidth() + "×" + config.getCastleGateMinHeight()
                            + "–" + config.getCastleGateMaxWidth() + "×" + config.getCastleGateMaxHeight()
                            + " in a claim"
            ));
            tag(meta.getPersistentDataContainer(), "tool", left ? "castle_gate_left" : "castle_gate_right");
            item.setItemMeta(meta);
        }
        return item;
    }

    public ItemStack createToolItem(SiegeToolType type) {
        if (type == SiegeToolType.REPAIR_WAND) {
            return createRepairWand(1);
        }
        if (type == SiegeToolType.CASTLE_GATE) {
            return createCastleGateItem(-1L, 0L);
        }
        if (type == SiegeToolType.SIEGE_LADDER) {
            return createSiegeLadder(config.getSiegeLadderDefaultTier());
        }
        SiegeToolDefinition def = config.tool(type);
        if (def == null) {
            return new ItemStack(Material.AIR);
        }
        ItemStack item = new ItemStack(def.material());
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(def.displayName());
            if (type == SiegeToolType.EXPLOSIVE) {
                meta.setLore(List.of(
                        ChatColor.GRAY + "AoE siege charge · radius " + ChatColor.WHITE + config.getExplosiveRadius(),
                        ChatColor.YELLOW + "Plant: " + ChatColor.WHITE + "Right-click floor",
                        ChatColor.YELLOW + "Light: " + ChatColor.WHITE + "Flint and Steel",
                        ChatColor.YELLOW + "Retrieve: " + ChatColor.WHITE + "Sneak + Left-click"
                ));
            } else if (type == SiegeToolType.BOOMSTICK) {
                meta.setLore(List.of(
                        ChatColor.GRAY + "Thrown charge · sticks, then blasts "
                                + ChatColor.WHITE + config.getBoomstickDamagePerBlast() + " HP",
                        ChatColor.YELLOW + "Throw: " + ChatColor.WHITE + "Right-click",
                        ChatColor.YELLOW + "Retrieve: " + ChatColor.WHITE + "Sneak + Left-click"
                ));
            } else if (type == SiegeToolType.BATTERING_RAM) {
                int max = config.getSiegeChargeMax();
                writeSiegeCharges(meta.getPersistentDataContainer(), max);
                meta.setLore(batteringRamLore(max, max));
            } else if (type == SiegeToolType.LARGE_BATTERING_RAM) {
                meta.setLore(List.of(
                        ChatColor.GRAY + "Twin-chain fantasy siege ram · "
                                + config.getLargeRamWidth() + "×" + config.getLargeRamLength()
                                + " · " + ChatColor.WHITE + config.getLargeRamDamage() + " HP"
                                + ChatColor.GRAY + " radius-" + config.getLargeRamImpactRadius() + " impact",
                        ChatColor.YELLOW + "Plant: " + ChatColor.WHITE + "Right-click wall, ground, or closed castle gate",
                        ChatColor.YELLOW + "Swing: " + ChatColor.WHITE + "Press F to strike",
                        ChatColor.YELLOW + "Retrieve: " + ChatColor.WHITE + "Sneak + Left-click"
                ));
            } else if (type == SiegeToolType.FLAME_DRILL) {
                int max = config.getSiegeChargeMax();
                writeSiegeCharges(meta.getPersistentDataContainer(), max);
                meta.setLore(flameDrillLore(max, max));
            } else if (type == SiegeToolType.SAPPER_CHARGE) {
                meta.setLore(List.of(
                        ChatColor.GRAY + "Digs " + config.getSapperDigSeconds() + "s under a wall, then blasts "
                                + ChatColor.WHITE + config.getSapperDamagePerBlast() + " HP",
                        ChatColor.YELLOW + "Plant: " + ChatColor.WHITE + "Right-click floor beside a wall",
                        ChatColor.DARK_GRAY + "One active dig at a time"
                ));
            } else if (type == SiegeToolType.GATE_BRACE) {
                int pct = (int) Math.round(config.getCastleGateBraceHpPercent() * 100.0);
                meta.setLore(List.of(
                        ChatColor.GRAY + "Temporary gate brace · "
                                + ChatColor.WHITE + pct + "%"
                                + ChatColor.GRAY + " of gate max HP",
                        ChatColor.YELLOW + "Install: " + ChatColor.WHITE
                                + "Sneak + hold right-click 4s"
                                + ChatColor.DARK_GRAY + " (inside · consumes item)",
                        ChatColor.YELLOW + "Retrieve: " + ChatColor.WHITE
                                + "Sneak + hold right-click 4s"
                                + ChatColor.DARK_GRAY + " (empty hand OK)",
                        ChatColor.DARK_GRAY + "Locks open/close · 60s cooldown after shatter"
                ));
            } else if (type == SiegeToolType.BOILING_OIL) {
                int holdSec = Math.max(1, (int) Math.ceil(config.getBoilingOilHoldMillis() / 1000.0));
                int cdSec = Math.max(0, (int) Math.ceil(config.getBoilingOilCooldownMillis() / 1000.0));
                meta.setLore(List.of(
                        ChatColor.GRAY + "Placeable cauldron — tips to dump oil on attackers",
                        ChatColor.YELLOW + "Plant: " + ChatColor.WHITE + "Right-click floor"
                                + ChatColor.DARK_GRAY + " (claim · faces N/E/S/W)",
                        ChatColor.YELLOW + "Pour: " + ChatColor.WHITE + "Hold RMB " + holdSec + "s"
                                + ChatColor.DARK_GRAY + " on cauldron → tip → pour → return",
                        ChatColor.YELLOW + "Retrieve: " + ChatColor.WHITE + "Sneak + left-click",
                        ChatColor.DARK_GRAY + "Cooldown " + cdSec + "s · does not damage walls"
                ));
            } else if (type == SiegeToolType.BINDING_TABLE) {
                meta.setLore(List.of(
                        ChatColor.GRAY + "Bind reinforce walls with a mason's mark",
                        ChatColor.YELLOW + "Plant: " + ChatColor.WHITE + "Right-click floor"
                                + ChatColor.DARK_GRAY + " (claim members)",
                        ChatColor.YELLOW + "Open: " + ChatColor.WHITE + "Right-click station",
                        ChatColor.YELLOW + "Retrieve: " + ChatColor.WHITE + "Sneak + left-click",
                        ChatColor.DARK_GRAY + "Mark + 8× base ring + heart"
                ));
            } else if (type == SiegeToolType.CATAPULT) {
                meta.setLore(List.of(
                        ChatColor.GRAY + "Lobs Catapult Explosives · one at a time",
                        ChatColor.YELLOW + "Plant: " + ChatColor.WHITE + "Right-click floor",
                        ChatColor.YELLOW + "Fire: " + ChatColor.WHITE + "Load ammo, hold F, release",
                        ChatColor.YELLOW + "Retrieve: " + ChatColor.WHITE + "Sneak + Left-click"
                ));
            } else if (type == SiegeToolType.CORE_BREAKER) {
                meta.setLore(List.of(
                        ChatColor.GRAY + "Siege pickaxe — digs Castle Cores",
                        ChatColor.DARK_GRAY + "Use /csi siege give breaker <1-5>"
                ));
            } else {
                meta.setLore(List.of(
                        ChatColor.GRAY + "Siege weapon — damages Protected blocks",
                        ChatColor.YELLOW + "Strike: " + ChatColor.WHITE + "Left-click block"
                ));
            }
            if (def.customModelData() > 0) {
                meta.setCustomModelData(def.customModelData());
            }
            tag(meta.getPersistentDataContainer(), "tool", type.name().toLowerCase(Locale.ROOT));
            item.setItemMeta(meta);
        }
        return item;
    }

    /** World display for a planted siege ladder of the given climb height (3–10). */
    public ItemStack createSiegeLadderDisplay(int height) {
        int h = Math.max(3, Math.min(10, height));
        ItemStack item = createToolItem(SiegeToolType.SIEGE_LADDER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            // CMD 5023..5030 → siege_ladder_3..10 (inventory / preview icons)
            meta.setCustomModelData(5020 + h);
            item.setItemMeta(meta);
        }
        return item;
    }

    /** One-block ladder segment for stacked in-world displays (correct proportions). */
    public ItemStack createSiegeLadderSegment() {
        ItemStack item = createToolItem(SiegeToolType.SIEGE_LADDER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setCustomModelData(5031);
            item.setItemMeta(meta);
        }
        return item;
    }

    public ItemStack createSiegeLadder(String tierId) {
        SiegeLadderTierDefinition tier = config.requireSiegeLadderTier(tierId);
        SiegeToolDefinition def = config.tool(SiegeToolType.SIEGE_LADDER);
        Material mat = def != null ? def.material() : Material.PAPER;
        if (mat == null || mat.isAir()) {
            mat = Material.PAPER;
        }
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }
        meta.setDisplayName(tier.displayName());
        int cmd = tier.customModelData() > 0
                ? tier.customModelData()
                : (def != null ? def.customModelData() : 5022);
        if (cmd > 0) {
            meta.setCustomModelData(cmd);
        }
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        tag(pdc, "tool", "siege_ladder");
        pdc.set(Keys.LADDER_TIER, PersistentDataType.STRING, tier.id());
        meta.setLore(List.of(
                ChatColor.GRAY + "Tier: " + ChatColor.WHITE + tier.id()
                        + ChatColor.GRAY + " · HP " + ChatColor.WHITE + tier.hp()
                        + ChatColor.GRAY + " · " + ChatColor.WHITE + tier.durationSeconds() + "s",
                ChatColor.GRAY + "Climbable · " + config.getSiegeLadderHeight() + " tall · max "
                        + config.getSiegeLadderMaxPerPlayer() + " out",
                ChatColor.YELLOW + "Place: " + ChatColor.WHITE + "Right-click wall or floor",
                ChatColor.YELLOW + "Retrieve: " + ChatColor.WHITE + "Sneak + Left-click"
                        + ChatColor.DARK_GRAY + " (planter only)",
                ChatColor.DARK_GRAY + "Defenders: damage HP · members kick at tip (hold RMB 5s)"
        ));
        item.setItemMeta(meta);
        return item;
    }

    public Optional<String> readLadderTier(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return Optional.empty();
        }
        if (readToolType(item).filter(t -> t == SiegeToolType.SIEGE_LADDER).isEmpty()) {
            return Optional.empty();
        }
        PersistentDataContainer pdc = item.getItemMeta().getPersistentDataContainer();
        String tier = pdc.get(Keys.LADDER_TIER, PersistentDataType.STRING);
        if (tier == null || tier.isBlank()) {
            return Optional.of(config.getSiegeLadderDefaultTier());
        }
        return Optional.of(tier.trim().toLowerCase(Locale.ROOT));
    }

    /** Catapult Explosive ammo (tier 1–5). */
    public ItemStack createCatapultExplosive(int tier) {
        int t = Math.max(1, Math.min(5, tier));
        Optional<CatapultExplosiveDefinition> defOpt = config.catapultExplosive(t);
        if (defOpt.isEmpty()) {
            return new ItemStack(Material.AIR);
        }
        CatapultExplosiveDefinition def = defOpt.get();
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(def.displayName());
            meta.setLore(List.of(
                    ChatColor.GRAY + "Catapult ammo · Tier " + t,
                    ChatColor.GRAY + "Damage: " + ChatColor.WHITE + def.damage() + " HP"
                            + ChatColor.GRAY + " · radius " + ChatColor.WHITE + def.radius(),
                    ChatColor.YELLOW + "Load: " + ChatColor.WHITE + "Right-click a planted Catapult",
                    ChatColor.DARK_GRAY + "Cannot be planted by hand"
            ));
            if (def.customModelData() > 0) {
                meta.setCustomModelData(def.customModelData());
            }
            PersistentDataContainer pdc = meta.getPersistentDataContainer();
            tag(pdc, "catapult_explosive", String.valueOf(t));
            pdc.set(Keys.CATAPULT_EXPLOSIVE_TIER, PersistentDataType.INTEGER, t);
            item.setItemMeta(meta);
        }
        return item;
    }

    public boolean isCatapultExplosive(ItemStack item) {
        return readCatapultExplosiveTier(item).isPresent();
    }

    public Optional<Integer> readCatapultExplosiveTier(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return Optional.empty();
        }
        PersistentDataContainer pdc = item.getItemMeta().getPersistentDataContainer();
        Integer tier = pdc.get(Keys.CATAPULT_EXPLOSIVE_TIER, PersistentDataType.INTEGER);
        if (tier != null && tier >= 1 && tier <= 5) {
            return Optional.of(tier);
        }
        String kind = pdc.get(Keys.SIEGE_ITEM_KIND, PersistentDataType.STRING);
        String id = pdc.get(Keys.SIEGE_ITEM_ID, PersistentDataType.STRING);
        if ("catapult_explosive".equals(kind) && id != null) {
            try {
                int parsed = Integer.parseInt(id);
                if (parsed >= 1 && parsed <= 5) {
                    return Optional.of(parsed);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return Optional.empty();
    }

    /** Smash count remaining (shared charges ÷ ram cost). */
    public int getBatteringRamUsesLeft(ItemStack item) {
        int cost = Math.max(1, config.getRamChargeCostPerSmash());
        return getSiegeCharges(item) / cost;
    }

    /** Fresh or recovered ram with the given smash count remaining. */
    public ItemStack createBatteringRamWithUses(int usesLeft) {
        int cost = Math.max(1, config.getRamChargeCostPerSmash());
        return createSiegeEngineWithCharges(SiegeToolType.BATTERING_RAM, usesLeft * cost);
    }

    public ItemStack createBatteringRamWithCharges(int charges) {
        return createSiegeEngineWithCharges(SiegeToolType.BATTERING_RAM, charges);
    }

    private List<String> batteringRamLore(int chargesLeft, int maxCharges) {
        int cost = Math.max(1, config.getRamChargeCostPerSmash());
        int smashes = chargesLeft / cost;
        int maxSmashes = maxCharges / cost;
        return List.of(
                ChatColor.GRAY + "Smashes a "
                        + config.getBatteringRamPlaneSize() + "x"
                        + config.getBatteringRamPlaneSize() + "x"
                        + config.getBatteringRamPlaneDepth() + " area for "
                        + ChatColor.WHITE + config.getBatteringRamDamage() + " HP"
                        + ChatColor.GRAY + "/block",
                ChatColor.YELLOW + "Plant: " + ChatColor.WHITE + "Right-click wall, floor, or closed castle gate",
                ChatColor.AQUA + "Charges: " + ChatColor.WHITE + chargesLeft + "/" + maxCharges
                        + ChatColor.GRAY + " · Smashes: " + ChatColor.WHITE + smashes + "/" + maxSmashes
        );
    }

    private List<String> flameDrillLore(int chargesLeft, int maxCharges) {
        return List.of(
                ChatColor.GRAY + "Bores a 1x1 tunnel · "
                        + ChatColor.WHITE + config.getFlameDrillDamage() + " HP"
                        + ChatColor.GRAY + "/tick",
                ChatColor.YELLOW + "Plant: " + ChatColor.WHITE + "Right-click a wall",
                ChatColor.AQUA + "Charges: " + ChatColor.WHITE + chargesLeft + "/" + maxCharges
        );
    }

    public int getFlameDrillDamageLeft(ItemStack item) {
        return getSiegeCharges(item);
    }

    public ItemStack createFlameDrillWithDamage(int damageLeft) {
        return createSiegeEngineWithCharges(SiegeToolType.FLAME_DRILL, damageLeft);
    }

    public boolean isSiegeEngine(ItemStack item) {
        Optional<SiegeToolType> type = readToolType(item);
        return type.isPresent()
                && (type.get() == SiegeToolType.BATTERING_RAM || type.get() == SiegeToolType.FLAME_DRILL);
    }

    /** Shared charge pool on ram or drill items. */
    public int getSiegeCharges(ItemStack item) {
        if (item == null || !item.hasItemMeta() || !isSiegeEngine(item)) {
            return 0;
        }
        int max = config.getSiegeChargeMax();
        PersistentDataContainer pdc = item.getItemMeta().getPersistentDataContainer();
        int raw = pdc.getOrDefault(Keys.TOOL_USES_LEFT, PersistentDataType.INTEGER, max);
        Optional<SiegeToolType> type = readToolType(item);
        // Legacy battering rams stored smash count (1..maxUses) without the v2 flag.
        if (type.isPresent() && type.get() == SiegeToolType.BATTERING_RAM
                && !pdc.has(Keys.SIEGE_CHARGE_V2, PersistentDataType.BYTE)) {
            int maxUses = Math.max(1, config.getBatteringRamMaxUses());
            if (raw >= 0 && raw <= maxUses) {
                raw = raw * Math.max(1, config.getRamChargeCostPerSmash());
            }
        }
        return Math.max(0, Math.min(max, raw));
    }

    public ItemStack createSiegeEngineWithCharges(SiegeToolType type, int charges) {
        if (type != SiegeToolType.BATTERING_RAM && type != SiegeToolType.FLAME_DRILL) {
            return new ItemStack(Material.AIR);
        }
        ItemStack item = createToolItem(type);
        if (item.getType().isAir() || !item.hasItemMeta()) {
            return item;
        }
        int max = config.getSiegeChargeMax();
        int left = Math.max(0, Math.min(max, charges));
        ItemMeta meta = item.getItemMeta();
        writeSiegeCharges(meta.getPersistentDataContainer(), left);
        meta.setLore(type == SiegeToolType.BATTERING_RAM
                ? batteringRamLore(left, max)
                : flameDrillLore(left, max));
        item.setItemMeta(meta);
        return item;
    }

    /**
     * Always drop leftover charges on the ground (split into max-sized tools if needed).
     * Pickup merges into existing ram/drill — see {@link #absorbSiegeEnginePickup}.
     */
    public void dropSiegeCharges(
            org.bukkit.Location dropAt,
            SiegeToolType preferredType,
            int amount
    ) {
        if (amount <= 0 || dropAt == null || dropAt.getWorld() == null) {
            return;
        }
        SiegeToolType type = preferredType == null ? SiegeToolType.BATTERING_RAM : preferredType;
        int max = config.getSiegeChargeMax();
        int left = amount;
        while (left > 0) {
            int chunk = Math.min(left, max);
            dropAt.getWorld().dropItemNaturally(dropAt, createSiegeEngineWithCharges(type, chunk));
            left -= chunk;
        }
    }

    /**
     * @deprecated use {@link #dropSiegeCharges} — leftovers always drop now
     */
    public int refundSiegeCharges(
            org.bukkit.entity.Player player,
            int amount,
            SiegeToolType preferredType,
            org.bukkit.Location dropAt
    ) {
        dropSiegeCharges(dropAt != null ? dropAt
                        : (player != null ? player.getLocation() : null),
                preferredType, amount);
        return 0;
    }

    /**
     * On pickup: stack onto identical charge tools first; otherwise place as new item(s),
     * then consolidate (stack same charges / pool mixed partials).
     */
    public boolean absorbSiegeEnginePickup(org.bukkit.entity.Player player, ItemStack picked) {
        if (player == null || !player.isOnline() || picked == null || !isSiegeEngine(picked)) {
            return false;
        }
        Optional<SiegeToolType> typeOpt = readToolType(picked);
        if (typeOpt.isEmpty()) {
            return false;
        }
        SiegeToolType type = typeOpt.get();
        int chargeEach = getSiegeCharges(picked);
        int leftCount = Math.max(1, picked.getAmount());
        if (chargeEach < 0) {
            return false;
        }

        // 1) Stack onto existing tools with the exact same charge.
        leftCount = stackIdenticalEngines(player, type, chargeEach, leftCount);
        // 2) Remaining units become new stacks (same charge each).
        while (leftCount > 0) {
            int give = Math.min(leftCount, 64);
            ItemStack neu = createSiegeEngineWithCharges(type, chargeEach);
            neu.setAmount(give);
            java.util.Map<Integer, ItemStack> overflow = player.getInventory().addItem(neu);
            if (!overflow.isEmpty()) {
                for (ItemStack stack : overflow.values()) {
                    player.getWorld().dropItemNaturally(player.getLocation(), stack);
                }
            }
            leftCount -= give;
        }

        if (consolidateSiegeEngines(player)) {
            SiegeFeedback.success(player, SiegeFeedback.line(SiegeFeedback.SUCCESS, SiegeFeedback.label("Siege tools"), SiegeFeedback.plain(" stacked / combined", SiegeFeedback.SUCCESS)));
        }
        return true;
    }

    /**
     * Stack identical-charge tools; pool only when partials have mixed charge values.
     * Full (max) tools only stack with other full tools — never mixed into partial pools.
     */
    public boolean consolidateSiegeEngines(org.bukkit.entity.Player player) {
        if (player == null || !player.isOnline()) {
            return false;
        }
        boolean changed = false;
        changed |= consolidateType(player, SiegeToolType.BATTERING_RAM);
        changed |= consolidateType(player, SiegeToolType.FLAME_DRILL);
        return changed;
    }

    /** No-op: runes are stackable single-consume items (no partial-use durability). */
    public boolean consolidateRunes(org.bukkit.entity.Player player) {
        return false;
    }

    private boolean consolidateType(org.bukkit.entity.Player player, SiegeToolType type) {
        ItemStack[] contents = player.getInventory().getContents();
        int max = config.getSiegeChargeMax();
        java.util.List<Integer> slots = new java.util.ArrayList<>();
        int fullCount = 0;
        java.util.Map<Integer, Integer> partialByCharge = new java.util.TreeMap<>();

        for (int i = 0; i < contents.length; i++) {
            ItemStack stack = contents[i];
            if (stack == null || !isSiegeEngine(stack)) {
                continue;
            }
            Optional<SiegeToolType> t = readToolType(stack);
            if (t.isEmpty() || t.get() != type) {
                continue;
            }
            int charges = getSiegeCharges(stack);
            int amount = Math.max(1, stack.getAmount());
            slots.add(i);
            if (charges >= max) {
                fullCount += amount;
            } else {
                partialByCharge.merge(charges, amount, Integer::sum);
            }
        }
        if (slots.isEmpty()) {
            return false;
        }

        java.util.Map<Integer, Integer> leftoverPartials = new java.util.TreeMap<>();
        if (partialByCharge.size() <= 1) {
            // Same leftover charge: stack when under one full; pack into fulls when total >= max
            // so new fulls join the existing full stack (ram & drill).
            for (java.util.Map.Entry<Integer, Integer> e : partialByCharge.entrySet()) {
                int charge = e.getKey();
                int count = e.getValue();
                long total = (long) charge * count;
                if (count > 1 && total >= max) {
                    while (total >= max) {
                        fullCount++;
                        total -= max;
                    }
                    if (total > 0) {
                        leftoverPartials.merge((int) total, 1, Integer::sum);
                    }
                } else {
                    leftoverPartials.merge(charge, count, Integer::sum);
                }
            }
        } else {
            // Mixed leftovers → pool. Any new max tools join fullCount (one stack).
            long total = 0L;
            for (java.util.Map.Entry<Integer, Integer> e : partialByCharge.entrySet()) {
                total += (long) e.getKey() * e.getValue();
            }
            while (total > 0) {
                int chunk = (int) Math.min(total, max);
                if (chunk >= max) {
                    fullCount++;
                } else {
                    leftoverPartials.merge(chunk, 1, Integer::sum);
                }
                total -= chunk;
            }
        }

        java.util.List<ItemStack> rebuilt = new java.util.ArrayList<>();
        appendStacks(rebuilt, type, max, fullCount);
        for (java.util.Map.Entry<Integer, Integer> e : leftoverPartials.entrySet()) {
            appendStacks(rebuilt, type, e.getKey(), e.getValue());
        }

        if (inventoryMatchesRebuilt(contents, slots, rebuilt)) {
            return false;
        }

        for (int slot : slots) {
            contents[slot] = null;
        }
        int ri = 0;
        for (int slot : slots) {
            if (ri < rebuilt.size()) {
                contents[slot] = rebuilt.get(ri++);
            }
        }
        player.getInventory().setContents(contents);
        while (ri < rebuilt.size()) {
            java.util.Map<Integer, ItemStack> overflow = player.getInventory().addItem(rebuilt.get(ri++));
            for (ItemStack stack : overflow.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), stack);
            }
        }
        return true;
    }

    private void appendStacks(java.util.List<ItemStack> out, SiegeToolType type, int charges, int count) {
        int left = count;
        while (left > 0) {
            int give = Math.min(64, left);
            ItemStack stack = createSiegeEngineWithCharges(type, charges);
            stack.setAmount(give);
            out.add(stack);
            left -= give;
        }
    }

    private boolean inventoryMatchesRebuilt(
            ItemStack[] contents, java.util.List<Integer> slots, java.util.List<ItemStack> rebuilt
    ) {
        java.util.List<ItemStack> current = new java.util.ArrayList<>();
        for (int slot : slots) {
            ItemStack s = contents[slot];
            if (s != null && !s.getType().isAir()) {
                current.add(s.clone());
            }
        }
        if (current.size() != rebuilt.size()) {
            return false;
        }
        // Compare multiset of (charges, amount)
        java.util.Map<String, Integer> a = new java.util.HashMap<>();
        java.util.Map<String, Integer> b = new java.util.HashMap<>();
        for (ItemStack s : current) {
            a.merge(getSiegeCharges(s) + ":" + s.getAmount(), 1, Integer::sum);
        }
        for (ItemStack s : rebuilt) {
            b.merge(getSiegeCharges(s) + ":" + s.getAmount(), 1, Integer::sum);
        }
        return a.equals(b);
    }

    /** Add {@code count} items of this charge onto existing stacks. Returns leftover count. */
    private int stackIdenticalEngines(
            org.bukkit.entity.Player player, SiegeToolType type, int charges, int count
    ) {
        int left = count;
        ItemStack[] contents = player.getInventory().getContents();
        for (int i = 0; i < contents.length && left > 0; i++) {
            ItemStack stack = contents[i];
            if (stack == null || !isSiegeEngine(stack)) {
                continue;
            }
            Optional<SiegeToolType> t = readToolType(stack);
            if (t.isEmpty() || t.get() != type) {
                continue;
            }
            if (getSiegeCharges(stack) != charges) {
                continue;
            }
            int maxStack = Math.max(1, stack.getMaxStackSize());
            int room = maxStack - stack.getAmount();
            if (room <= 0) {
                continue;
            }
            int add = Math.min(room, left);
            stack.setAmount(stack.getAmount() + add);
            contents[i] = stack;
            left -= add;
        }
        player.getInventory().setContents(contents);
        return left;
    }

    private static void writeSiegeCharges(PersistentDataContainer pdc, int charges) {
        pdc.set(Keys.TOOL_USES_LEFT, PersistentDataType.INTEGER, Math.max(0, charges));
        pdc.set(Keys.SIEGE_CHARGE_V2, PersistentDataType.BYTE, (byte) 1);
    }

    public int getRepairWandCharges(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return 0;
        }
        Optional<SiegeToolType> type = readToolType(item);
        if (type.isEmpty() || type.get() != SiegeToolType.REPAIR_WAND) {
            return 0;
        }
        int max = getRepairWandMaxCharges(item);
        return Math.max(0, Math.min(max, item.getItemMeta().getPersistentDataContainer()
                .getOrDefault(Keys.TOOL_USES_LEFT, PersistentDataType.INTEGER, max)));
    }

    public int getRepairWandTier(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return 1;
        }
        Optional<SiegeToolType> type = readToolType(item);
        if (type.isEmpty() || type.get() != SiegeToolType.REPAIR_WAND) {
            return 1;
        }
        return Math.max(1, Math.min(5, item.getItemMeta().getPersistentDataContainer()
                .getOrDefault(Keys.REPAIR_WAND_TIER, PersistentDataType.INTEGER, 1)));
    }

    public int getRepairWandMaxCharges(ItemStack item) {
        return config.getRepairWandMaxCharges(getRepairWandTier(item));
    }

    public void setRepairWandCharges(ItemStack item, int charges) {
        if (item == null || !item.hasItemMeta()) {
            return;
        }
        Optional<SiegeToolType> type = readToolType(item);
        if (type.isEmpty() || type.get() != SiegeToolType.REPAIR_WAND) {
            return;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }
        int tier = getRepairWandTier(item);
        int max = config.getRepairWandMaxCharges(tier);
        int left = Math.max(0, Math.min(max, charges));
        meta.getPersistentDataContainer().set(Keys.TOOL_USES_LEFT, PersistentDataType.INTEGER, left);
        meta.setLore(repairWandLore(tier, left, max));
        item.setItemMeta(meta);
    }

    public ItemStack createRepairWand(int tier) {
        int t = Math.max(1, Math.min(5, tier));
        Optional<RepairWandDefinition> defOpt = config.repairWand(t);
        if (defOpt.isEmpty()) {
            return new ItemStack(Material.AIR);
        }
        RepairWandDefinition def = defOpt.get();
        ItemStack item = new ItemStack(def.material());
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(def.displayName());
            int max = def.maxCharges();
            meta.getPersistentDataContainer().set(Keys.TOOL_USES_LEFT, PersistentDataType.INTEGER, max);
            meta.getPersistentDataContainer().set(Keys.REPAIR_WAND_TIER, PersistentDataType.INTEGER, t);
            meta.setLore(repairWandLore(t, max, max));
            if (def.customModelData() > 0) {
                meta.setCustomModelData(def.customModelData());
            }
            tag(meta.getPersistentDataContainer(), "tool", "repair_wand");
            item.setItemMeta(meta);
        }
        return item;
    }

    private List<String> repairWandLore(int tier, int charges, int maxCharges) {
        return List.of(
                ChatColor.GRAY + "Restores claim wall HP · Tier " + ChatColor.WHITE + tier + "/5",
                ChatColor.YELLOW + "Use: " + ChatColor.WHITE + "Right-click damaged block",
                ChatColor.GRAY + "Heals sphere r=" + config.getRepairWandRadius()
                        + " · 1 charge per HP",
                ChatColor.AQUA + "Charges: " + ChatColor.WHITE + charges + "/" + maxCharges,
                ChatColor.YELLOW + "Recharge: " + ChatColor.WHITE + "Sneak + Right-click"
                        + ChatColor.GRAY + " with runic fuel"
        );
    }

    public ItemStack createCoreBreaker(int tier) {
        int t = Math.max(1, Math.min(5, tier));
        Optional<CoreBreakerDefinition> defOpt = config.coreBreaker(t);
        if (defOpt.isEmpty()) {
            return new ItemStack(Material.AIR);
        }
        CoreBreakerDefinition def = defOpt.get();
        ItemStack item = new ItemStack(def.material());
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(def.displayName());
            int speed = def.speedPercent();
            meta.setLore(List.of(
                    ChatColor.GRAY + "Digs Castle Cores · Tier " + ChatColor.WHITE + t + "/5",
                    ChatColor.GRAY + "Dig speed: " + ChatColor.WHITE + speed + "%",
                    ChatColor.YELLOW + "Use: " + ChatColor.WHITE + "Hold dig on a core"
            ));
            if (def.customModelData() > 0) {
                meta.setCustomModelData(def.customModelData());
            }
            PersistentDataContainer pdc = meta.getPersistentDataContainer();
            tag(pdc, "tool", "core_breaker");
            pdc.set(Keys.CORE_BREAKER_TIER, PersistentDataType.INTEGER, t);
            item.setItemMeta(meta);
        }
        return item;
    }

    /** Red war banner with cross + skull — optional cosmetic; any banner works for raid flags. */
    public ItemStack createRaidWarBanner() {
        ItemStack item = new ItemStack(Material.RED_BANNER);
        ItemMeta meta = item.getItemMeta();
        if (meta instanceof BannerMeta banner) {
            banner.setPatterns(List.of(
                    new Pattern(DyeColor.BLACK, PatternType.CROSS),
                    new Pattern(DyeColor.WHITE, PatternType.SKULL)
            ));
            banner.setDisplayName(ChatColor.DARK_RED + "Raid War Banner");
            banner.setLore(List.of(
                    ChatColor.GRAY + "Crimson field · black cross · white skull",
                    ChatColor.DARK_AQUA + "Craft: " + ChatColor.WHITE + "white banner + red dye + black dye + bone",
                    ChatColor.YELLOW + "Use: " + ChatColor.WHITE + "Optional — patterned war banner for roleplay"
            ));
            banner.getPersistentDataContainer().set(Keys.RAID_WAR_BANNER, PersistentDataType.BYTE, (byte) 1);
            item.setItemMeta(banner);
        }
        return item;
    }

    public boolean isRaidWarBanner(ItemStack item) {
        if (item == null || !item.getType().name().endsWith("_BANNER") || !item.hasItemMeta()) {
            return false;
        }
        Byte tagged = item.getItemMeta().getPersistentDataContainer()
                .get(Keys.RAID_WAR_BANNER, PersistentDataType.BYTE);
        if (tagged != null && tagged == (byte) 1) {
            return true;
        }
        if (!(item.getItemMeta() instanceof BannerMeta banner)) {
            return false;
        }
        return banner.getPatterns().equals(List.of(
                new Pattern(DyeColor.BLACK, PatternType.CROSS),
                new Pattern(DyeColor.WHITE, PatternType.SKULL)
        )) && item.getType() == Material.RED_BANNER;
    }

    public ItemStack createRaidFlag(int tier) {
        int t = Math.max(1, Math.min(5, tier));
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            SiegeConfig.RaidFlagTier definition = config.raidFlagTier(t).orElseThrow();
            meta.setDisplayName(ChatColor.DARK_RED + "Raid Flag T" + t);
            meta.setCustomModelData(raidFlagHandCmd(t));
            meta.setLore(List.of(
                    ChatColor.GRAY + "Foreign claim: declares war",
                    ChatColor.GRAY + "Own claim / wilderness: decorative only",
                    ChatColor.YELLOW + "Plant: " + ChatColor.WHITE + "Right-click open ground",
                    ChatColor.YELLOW + "Retrieve: " + ChatColor.WHITE + "Sneak + left-click",
                    ChatColor.DARK_AQUA + "Craft: " + ChatColor.WHITE + "stick + banner + rune",
                    ChatColor.GRAY + "Base HP: " + ChatColor.WHITE + definition.hp(),
                    ChatColor.DARK_GRAY + "Warmup before Protected blocks can be breached"
            ));
            PersistentDataContainer pdc = meta.getPersistentDataContainer();
            tag(pdc, "tool", "raid_flag");
            pdc.set(Keys.RAID_FLAG_TIER, PersistentDataType.INTEGER, t);
            item.setItemMeta(meta);
        }
        return item;
    }

    /** In-hand raid flag paper CMD (5060–5064). */
    public static int raidFlagHandCmd(int tier) {
        return 5059 + Math.max(1, Math.min(5, tier));
    }

    /** Planted world ItemDisplay CMD (5070–5074). */
    public static int raidFlagPlantedCmd(int tier) {
        return 5069 + Math.max(1, Math.min(5, tier));
    }

    public ItemStack createPlantedRaidFlagVisual(int tier) {
        int t = Math.max(1, Math.min(5, tier));
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setCustomModelData(raidFlagPlantedCmd(t));
            item.setItemMeta(meta);
        }
        return item;
    }

    public Optional<Integer> readRaidFlagTier(ItemStack item) {
        Optional<SiegeToolType> type = readToolType(item);
        if (type.isEmpty() || type.get() != SiegeToolType.RAID_FLAG || !item.hasItemMeta()) {
            return Optional.empty();
        }
        Integer tier = item.getItemMeta().getPersistentDataContainer()
                .get(Keys.RAID_FLAG_TIER, PersistentDataType.INTEGER);
        return Optional.of(Math.max(1, Math.min(5, tier == null ? 1 : tier)));
    }

    public Optional<Integer> readCoreBreakerTier(ItemStack item) {
        Optional<SiegeToolType> type = readToolType(item);
        if (type.isEmpty() || type.get() != SiegeToolType.CORE_BREAKER || !item.hasItemMeta()) {
            return Optional.empty();
        }
        Integer tier = item.getItemMeta().getPersistentDataContainer()
                .get(Keys.CORE_BREAKER_TIER, PersistentDataType.INTEGER);
        if (tier == null) {
            return Optional.of(1);
        }
        return Optional.of(Math.max(1, Math.min(5, tier)));
    }

    public boolean isManaCrystal(ItemStack item) {
        return config.isManaCrystal(item);
    }

    public boolean isManaGem(ItemStack item) {
        return config.isManaGem(item);
    }

    /** @deprecated use {@link #isManaGem(ItemStack)} */
    @Deprecated
    public boolean isManaOrb(ItemStack item) {
        return isManaGem(item);
    }

    public boolean isManaStone(ItemStack item) {
        return config.isManaStone(item);
    }

    public boolean isManaRune(ItemStack item) {
        return config.isManaRune(item);
    }

    /** Runes are single-consume; any non-air stack is valid for upgrades. */
    public boolean isFullCraftUses(ItemStack item) {
        return item != null && !item.getType().isAir();
    }

    /** Each rune item counts as one craft/bind use. */
    public int getCraftUsesRemaining(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return 0;
        }
        return 1;
    }

    /** Recipe ingredient that matches the rune base material (listeners validate PDC). */
    public RecipeChoice runeMaterialChoice() {
        return new RecipeChoice.MaterialChoice(config.getCrystalMaterial());
    }

    /** Spend one rune from the stack (Binding Station / crafts). */
    public void consumeCraftUse(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return;
        }
        item.setAmount(Math.max(0, item.getAmount() - 1));
    }

    /** Preferred fuel charge for wand recharge (rune > stone > gem > crystal). 0 if not a fuel. */
    public int manaFuelWandCharge(ItemStack item) {
        if (item == null) {
            return 0;
        }
        if (isManaRune(item)) {
            return config.getRuneWandCharge();
        }
        if (isManaStone(item)) {
            return config.getStoneWandCharge();
        }
        if (isManaGem(item)) {
            return config.getGemWandCharge();
        }
        if (isManaCrystal(item)) {
            return config.getCrystalWandCharge();
        }
        return 0;
    }

    public boolean matchesUpgradeFuel(ItemStack item, CoreUpgradeCost cost) {
        if (item == null || cost == null) {
            return false;
        }
        if (cost.isRune()) {
            return isManaRune(item);
        }
        if (cost.isStone()) {
            return isManaStone(item);
        }
        if (cost.isGem()) {
            return isManaGem(item);
        }
        return isManaCrystal(item);
    }

    public ItemStack createUpgradeFuelSample(CoreUpgradeCost cost, int amount) {
        if (cost == null) {
            return createManaCrystal(amount);
        }
        if (cost.isRune()) {
            return createManaRune(amount);
        }
        if (cost.isStone()) {
            return createManaStone(amount);
        }
        if (cost.isGem()) {
            return createManaGem(amount);
        }
        return createManaCrystal(amount);
    }

    /** Like {@link #createUpgradeFuelSample} but respects unstackable damageable runes. */
    public List<ItemStack> createUpgradeFuelSamples(CoreUpgradeCost cost, int amount) {
        if (cost == null) {
            return createManaCrystalItems(amount);
        }
        if (cost.isRune()) {
            return createManaRuneItems(amount);
        }
        if (cost.isStone()) {
            return createManaStoneItems(amount);
        }
        if (cost.isGem()) {
            return createManaGemItems(amount);
        }
        return createManaCrystalItems(amount);
    }

    public boolean isManaFuel(ItemStack item) {
        return manaFuelWandCharge(item) > 0;
    }

    public Optional<String> readKind(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return Optional.empty();
        }
        return Optional.ofNullable(item.getItemMeta().getPersistentDataContainer()
                .get(Keys.SIEGE_ITEM_KIND, PersistentDataType.STRING));
    }

    public Optional<String> readId(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return Optional.empty();
        }
        return Optional.ofNullable(item.getItemMeta().getPersistentDataContainer()
                .get(Keys.SIEGE_ITEM_ID, PersistentDataType.STRING));
    }

    public boolean isCoreItem(ItemStack item) {
        return readKind(item).filter("core"::equals).isPresent();
    }

    public Optional<SiegeToolType> readToolType(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return Optional.empty();
        }
        Optional<String> kind = readKind(item);
        if (kind.isEmpty() || !kind.get().equals("tool")) {
            return Optional.empty();
        }
        return readId(item).flatMap(id -> {
            String key = id.toUpperCase(Locale.ROOT);
            if (key.equals("FIREBRAND") || key.equals("BOOM_STICK")) {
                return Optional.of(SiegeToolType.BOOMSTICK);
            }
            if (key.equals("CORE_BREAKER") || key.startsWith("CORE_BREAKER_")) {
                return Optional.of(SiegeToolType.CORE_BREAKER);
            }
            try {
                return Optional.of(SiegeToolType.valueOf(key));
            } catch (IllegalArgumentException ex) {
                return Optional.empty();
            }
        });
    }

    public NoteBlock createCoreBlockData() {
        return createCoreBlockData(CoreState.ONLINE);
    }

    public NoteBlock createCoreBlockData(CoreState state) {
        return createCoreBlockData(state, CoreTier.TIER1);
    }

    public NoteBlock createCoreBlockData(CoreState state, CoreTier tier) {
        NoteBlock data = (NoteBlock) Material.NOTE_BLOCK.createBlockData();
        data.setInstrument(config.getCoreInstrument());
        data.setNote(new Note(config.getCoreNoteFor(tier, state)));
        data.setPowered(false);
        return data;
    }

    public boolean isCoreBlock(org.bukkit.block.Block block) {
        if (block.getType() != Material.NOTE_BLOCK || !(block.getBlockData() instanceof NoteBlock noteBlock)) {
            return false;
        }
        return noteBlock.getInstrument() == config.getCoreInstrument()
                && CoreTier.isCoreNote(noteBlock.getNote().getId());
    }

    public CoreTier readCoreTier(org.bukkit.block.Block block) {
        if (!isCoreBlock(block)) {
            return CoreTier.TIER1;
        }
        NoteBlock noteBlock = (NoteBlock) block.getBlockData();
        return CoreTier.fromBlockNote(noteBlock.getNote().getId());
    }

    private static void tag(PersistentDataContainer pdc, String kind, String id) {
        pdc.set(Keys.SIEGE_ITEM_KIND, PersistentDataType.STRING, kind);
        pdc.set(Keys.SIEGE_ITEM_ID, PersistentDataType.STRING, id);
    }

    private static byte[] serializeItems(List<ItemStack> contents) {
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            BukkitObjectOutputStream data = new BukkitObjectOutputStream(output);
            ItemStack[] array = contents.toArray(ItemStack[]::new);
            data.writeInt(array.length);
            for (ItemStack stack : array) {
                data.writeObject(stack);
            }
            data.close();
            return output.toByteArray();
        } catch (Exception ex) {
            return null;
        }
    }

    private static List<ItemStack> deserializeItems(byte[] bytes) {
        List<ItemStack> contents = new ArrayList<>();
        if (bytes == null || bytes.length == 0) {
            return contents;
        }
        try {
            BukkitObjectInputStream data = new BukkitObjectInputStream(new ByteArrayInputStream(bytes));
            int size = data.readInt();
            for (int i = 0; i < size; i++) {
                Object value = data.readObject();
                contents.add(value instanceof ItemStack stack ? stack : null);
            }
            data.close();
        } catch (Exception ignored) {
            return List.of();
        }
        return contents;
    }
}
