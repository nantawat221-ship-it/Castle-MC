package com.customore.siege;

import com.customore.CustomOrePlugin;
import org.bukkit.ChatColor;
import org.bukkit.Color;
import org.bukkit.Instrument;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public final class SiegeConfig {

    public record RaidFlagTier(String minRune, int minCoreTier, long hp) {
    }

    public record DefenseTierEntry(
            String category,
            int tier,
            SiegeToolType requiredTool,
            long onlineHits,
            long offlineHits,
            List<Material> materials,
            List<String> blockIds,
            int group
    ) {
        public DefenseTierEntry(
                String category,
                int tier,
                SiegeToolType requiredTool,
                long onlineHits,
                long offlineHits,
                List<Material> materials
        ) {
            this(category, tier, requiredTool, onlineHits, offlineHits, materials, List.of(), 0);
        }

        public String displayLabel() {
            if ("protection".equals(category) && group > 0) {
                String g = switch (group) {
                    case 2 -> "II";
                    case 3 -> "III";
                    case 4 -> "IV";
                    default -> "I";
                };
                return "Protection " + g + " T" + tier;
            }
            return category + " T" + tier;
        }
    }

    private final CustomOrePlugin plugin;
    private FileConfiguration config;
    private int maxMembers;
    private long offlineBufferMillis;
    private long deconstructSafeMillis;
    private long raidIdleMillis;
    private long crystalConsumeMillis;
    private long perimeterDisplayTicks;
    private int coreMineMillis;
    private final Map<Integer, Integer> coreMineMillisByTier = new HashMap<>();
    private long coreDownedMillis;
    private int storageInventorySize;
    private int minutesPerCrystal;
    private Instrument coreInstrument;
    private int coreNote;
    private int coreLightLevel;
    private boolean coreOpenSkyRequired;
    private int coreOpenSkyRadius;
    private boolean coreBeaconEnabled;
    private boolean coreDisplayBeam;
    private boolean coreClientBeacon;
    private float coreDisplaySpinDegrees;
    private float coreDisplayScaleXZ;
    private float coreDisplayScaleY;
    private boolean coreDisplayToMaxHeight;
    private long coreBeamPeriodTicks;
    private int coreBeamHeight;
    private double coreBeamStep;
    private float coreBeamParticleSize;
    private Color coreBeamDownedColor;
    private final Map<CoreTier, Color> coreBeamColorByTier = new EnumMap<>(CoreTier.class);
    private Material coreItemMaterial;
    private int coreItemModelData;
    private String coreItemName;
    private Material crystalMaterial;
    private int crystalModelData;
    private String crystalDisplayName;
    private int crystalWandCharge;
    private int crystalCraftUses;
    private Material gemMaterial;
    private int gemModelData;
    private String gemDisplayName;
    private int gemWandCharge;
    private int gemCraftUses;
    private Material stoneMaterial;
    private int stoneModelData;
    private String stoneDisplayName;
    private int stoneWandCharge;
    private int stoneCraftUses;
    private Material runeMaterial;
    private int runeModelData;
    private String runeDisplayName;
    private int runeWandCharge;
    private int runeCraftUses;
    private final Map<CoreTier, int[]> radiusByTier = new EnumMap<>(CoreTier.class);
    private final Map<Integer, CoreUpgradeCost> upgradeCosts = new HashMap<>();
    private boolean progressionEnabled;
    private String progressionDefaultLocale;
    private final Map<String, SiegeProgression.Gate> progressionGates = new LinkedHashMap<>();
    private final Map<Integer, CoreUpgradeCost> downedLoot = new HashMap<>();
    private int supplyMax;
    private int supplyRegenPerSecond;
    private int supplyPickupRefundPercent;
    private final Map<String, Integer> supplyCosts = new LinkedHashMap<>();
    private long raidDeclareWarmupMillis;
    private long raidMaxOnlineMillis;
    private long raidMaxOfflineMillis;
    private long raidIdleOnlineMillis;
    private long raidIdleOfflineMillis;
    private double raidOfflineHpMultiplier;
    private long raidRebuildCooldownMillis;
    private final Map<Integer, Long> raidDownedMillisByTier = new HashMap<>();
    private double raidFlagOperateRange;
    private int raidFlagVanillaFistDamage;
    private final Map<String, Integer> raidFlagVanillaDamageByBand = new LinkedHashMap<>();
    private double raidFlagHpPerOnlineDefender;
    private int raidFlagMaxDefenders;
    private boolean raidFlagHpRecountOnActive;
    private final Map<Integer, RaidFlagTier> raidFlagTiers = new HashMap<>();
    private final Map<SiegeToolType, SiegeToolDefinition> toolDefinitions = new EnumMap<>(SiegeToolType.class);
    // Castle Guards (Citizens soft-depend)
    private boolean guardsEnabled = true;
    private double guardMaxHp = 40;
    private double guardAggroRange = 16;
    private double guardMeleeDamage = 4.0;
    private double guardRangedDamage = 3.0;
    private int guardAttackCooldownTicks = 20;
    private double guardRegenPerSecond = 1.0;
    private int guardRespawnSeconds = 60;
    private int guardRaidRespawnSeconds = 120;
    private int guardStuckTicks = 60;
    private final Map<Integer, Integer> guardCapsByTier = new HashMap<>();
    private Material hireTokenMaterial = Material.PAPER;
    private int hireTokenModelData = 5200;
    private String hireTokenDisplayName = ChatColor.YELLOW + "Hire Token";
    private final Map<Integer, CoreBreakerDefinition> coreBreakers = new HashMap<>();
    private final Map<Material, DefenseRule> defenseByMaterial = new EnumMap<>(Material.class);
    private final Map<String, DefenseRule> protectionByBlockId = new HashMap<>();
    private final Map<Integer, ProtectionTier> protectionByTier = new LinkedHashMap<>();
    private final Map<String, List<DefenseTierEntry>> defenseCatalog = new LinkedHashMap<>();
    private DefenseRule softDefaultRule;
    private int explosiveRadius;
    private boolean explosiveConsume;
    private int explosiveDamagePerBlast;
    private int boomstickFuseTicks;
    private int boomstickRadius;
    private int boomstickDamagePerBlast;
    private double boomstickThrowSpeed;
    private boolean boomstickConsume;
    private int boomstickCooldownMillis;
    private int batteringRamDamage;
    private int batteringRamCooldownMillis;
    private int batteringRamPlaneSize;
    private int batteringRamPlaneDepth;
    private int batteringRamMaxUses;
    private boolean largeRamConsumeOnPlace;
    private int largeRamWidth;
    private int largeRamLength;
    private int largeRamHeight;
    private double largeRamOperateRange;
    private int largeRamDamage;
    private int largeRamImpactRadius;
    private int largeRamQteCompleteMillis;
    private int largeRamQteIdleMillis;
    private int largeRamQtePressProgressMillis;
    private int largeRamPostSlamCooldownMillis;
    private int largeRamAbandonDespawnMillis;
    private int largeRamPlantCooldownMillis;
    private int castleGateMinWidth;
    private int castleGateMinHeight;
    private int castleGateMaxWidth;
    private int castleGateMaxHeight;
    private boolean castleGateRequireOddWidth;
    private int castleGateOpenTicks;
    private float castleGateOpenOvershootDegrees;
    private int castleGateOpenSettleTicks;
    private boolean castleGateRequireClaim;
    private long castleGateFallbackHp;
    private long castleGateFallbackOfflineHp;
    private double castleGateRamDamageMultiplier;
    private double castleGateBraceHpPercent;
    private double castleGateBraceRamDamageMultiplier;
    private boolean castleGateBraceConsumeOnApply;
    private int castleGateBraceHoldMillis;
    private int castleGateBraceBreakCooldownMillis;
    private int castleGateBraceHoldTimeoutMillis;
    private int castleGatePlantedWidth;
    private int castleGatePlantedHeight;
    private boolean castleGateConsumeOnPlace;
    private boolean castleGateAllowArchedTop;
    private int castleGatePlantCooldownMillis;
    private int flameDrillDamage;
    private int flameDrillIntervalMillis;
    private int flameDrillMaxDamage;
    private boolean flameDrillConsumeOnPlace;
    private int sapperDigSeconds;
    private int sapperRadius;
    private int sapperDamagePerBlast;
    private boolean sapperConsumeOnPlace;
    private int sapperCooldownMillis;
    private int sapperWallSeekRange;
    private int siegeLadderHeight;
    private int siegeLadderDurationSeconds;
    private boolean siegeLadderConsumeOnPlace;
    private int siegeLadderCooldownMillis;
    private int siegeLadderMaxPerPlayer;
    private int siegeLadderKickChannelMillis;
    private String siegeLadderDefaultTier;
    private final Map<String, SiegeLadderTierDefinition> siegeLadderTiers = new LinkedHashMap<>();
    private long softHpMin;
    private long softHpMax;
    private double softHardnessScale;
    private boolean catapultConsumeOnPlace;
    private int catapultThrowTicks;
    private int catapultReloadMillis;
    private int catapultAimMinTicks;
    private int catapultAimMaxTicks;
    private double catapultPitchPowerWeight;
    private double catapultOperateRange;
    private int catapultAbandonDespawnMillis;
    private double catapultThrowSpeedMin;
    private double catapultThrowSpeedMax;
    private double catapultArcBoost;
    private int catapultMaxRangeBlocks;
    private int catapultPreviewDots;
    private int catapultCooldownMillis;
    private int catapultExplosiveFuseTicks;
    private int catapultExplosiveThrowCooldownMillis;
    private double catapultExplosiveThrowSpeed;
    private boolean catapultExplosiveThrowConsume;
    private final Map<Integer, CatapultExplosiveDefinition> catapultExplosives = new HashMap<>();
    private int siegeChargeMax;
    private int ramChargeCostPerSmash;
    private int repairWandChargePerCrystal;
    private int repairWandRadius;
    private int repairWandCooldownMillis;
    private final Map<Integer, RepairWandDefinition> repairWands = new HashMap<>();
    private int boilingOilHoldMillis;
    private int boilingOilHoldTimeoutMillis;
    private int boilingOilCooldownMillis;
    private double boilingOilRadius;
    private double boilingOilRangeDown;
    private int boilingOilPulseCount;
    private int boilingOilPulseIntervalTicks;
    private double boilingOilDamagePerPulse;
    private int boilingOilFireTicks;
    private int boilingOilSlowAmplifier;
    private int boilingOilSlowTicks;
    private float boilingOilMinPitch;
    private boolean boilingOilConsumeOnUse;
    private int boilingOilPlantCooldownMillis;
    private boolean boilingOilConsumeOnPlace;
    private int boilingOilMaxPerPlayer;
    private int boilingOilPlantedCmd;
    private int boilingOilTipTicks;
    private int boilingOilPourTicks;
    private int boilingOilReturnTicks;
    private float boilingOilTipAngleDegrees;
    private boolean bindingTableEnabled;
    private boolean bindingTableConsumeOnPlace;
    private int bindingTableMaxPerClaim;
    private int bindingTablePlantCooldownMillis;
    private int bindingTablePlantedCmd;

    public SiegeConfig(CustomOrePlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        File file = new File(plugin.getDataFolder(), "siege.yml");
        if (!file.exists()) {
            plugin.saveResourceIfAbsent("siege.yml");
        }
        config = YamlConfiguration.loadConfiguration(file);
        maxMembers = Math.max(1, config.getInt("core.max-members", 4));
        offlineBufferMillis = seconds(config.getLong("core.offline-buffer-seconds", 900));
        deconstructSafeMillis = seconds(config.getLong("core.deconstruct-safe-seconds", 1800));
        raidIdleMillis = seconds(config.getLong("core.raid-idle-seconds", 300));
        crystalConsumeMillis = seconds(config.getLong("core.crystal-consume-seconds", 900));
        perimeterDisplayTicks = Math.max(20L, config.getLong("core.perimeter-display-seconds", 10L) * 20L);
        coreMineMillis = Math.max(1000, config.getInt("core.mine-seconds", 10) * 1000);
        coreDownedMillis = seconds(config.getLong("core.downed-seconds", 600));
        storageInventorySize = Math.max(9, config.getInt("core.storage.inventory-size",
                config.getInt("core.fuel.inventory-size", 9)));
        coreInstrument = Instrument.valueOf(config.getString("core.block.instrument", "CUSTOM_HEAD")
                .toUpperCase(Locale.ROOT));
        coreNote = Math.max(0, Math.min(24, config.getInt("core.block.note", 12)));
        coreLightLevel = Math.max(0, Math.min(15, config.getInt("core.light-level", 4)));
        coreOpenSkyRequired = config.getBoolean("core.open-sky.required", true);
        coreOpenSkyRadius = Math.max(0, Math.min(8, config.getInt("core.open-sky.radius", 1)));
        coreBeaconEnabled = config.getBoolean("core.beacon.enabled", true);
        // display = BlockDisplay glow-stick; particles = dust; client = legacy fake beacon
        String beamStyle = config.getString("core.beacon.style", "display");
        String style = beamStyle == null ? "display" : beamStyle.trim().toLowerCase();
        coreDisplayBeam = style.isEmpty()
                || style.equals("display")
                || style.equals("glow")
                || style.equals("stick")
                || style.equals("column")
                || style.equals("tower")
                || style.equals("tube")
                || style.equals("model");
        coreClientBeacon = style.equals("client")
                || style.equals("beacon")
                || style.equals("vanilla")
                || style.equals("real");
        // If both somehow match, prefer display.
        if (coreDisplayBeam) {
            coreClientBeacon = false;
        }
        coreDisplaySpinDegrees = (float) Math.max(0.0, Math.min(30.0,
                config.getDouble("core.beacon.display-spin-degrees",
                        config.getDouble("core.beacon.tower-spin-degrees", 1.5))));
        coreDisplayScaleXZ = (float) Math.max(0.04, Math.min(2.0,
                config.getDouble("core.beacon.display-scale-xz",
                        config.getDouble("core.beacon.tower-scale-xz", 0.12))));
        coreDisplayScaleY = (float) Math.max(1.0, Math.min(512.0,
                config.getDouble("core.beacon.display-scale-y",
                        config.getDouble("core.beacon.tower-scale-y", 128.0))));
        coreDisplayToMaxHeight = config.getBoolean("core.beacon.display-to-max-height", true);
        long defaultPeriod = coreDisplayBeam ? 2L : 15L;
        coreBeamPeriodTicks = Math.max(1L, config.getLong("core.beacon.period-ticks", defaultPeriod));
        coreBeamHeight = Math.max(8, Math.min(256, config.getInt("core.beacon.height", 64)));
        coreBeamStep = Math.max(0.2, Math.min(2.0, config.getDouble("core.beacon.step", 0.45)));
        coreBeamParticleSize = (float) Math.max(0.4, Math.min(2.5, config.getDouble("core.beacon.particle-size", 1.15)));
        coreBeamDownedColor = rgb(config.getString("core.beacon.downed-color", "FF3030"), Color.fromRGB(255, 48, 48));
        coreBeamColorByTier.clear();
        coreBeamColorByTier.put(CoreTier.TIER1, rgb(config.getString("core.beacon.tier-colors.1", "FFFFFF"), Color.WHITE));
        coreBeamColorByTier.put(CoreTier.TIER2, rgb(config.getString("core.beacon.tier-colors.2", "FFD84A"), Color.fromRGB(255, 216, 74)));
        coreBeamColorByTier.put(CoreTier.TIER3, rgb(config.getString("core.beacon.tier-colors.3", "5CFF6A"), Color.fromRGB(92, 255, 106)));
        coreBeamColorByTier.put(CoreTier.TIER4, rgb(config.getString("core.beacon.tier-colors.4", "4AC4FF"), Color.fromRGB(74, 196, 255)));
        coreBeamColorByTier.put(CoreTier.TIER5, rgb(config.getString("core.beacon.tier-colors.5", "E050FF"), Color.fromRGB(224, 80, 255)));
        coreItemMaterial = material(config.getString("core.item.material", "HEART_OF_THE_SEA"), Material.HEART_OF_THE_SEA);
        coreItemModelData = config.getInt("core.item.custom-model-data", 5001);
        coreItemName = color(config.getString("core.item.display-name", "&6Castle Core"));

        ConfigurationSection crystal = firstSection(config,
                "rune-shard", "mana-crystal", "fuel-items.mana_crystal");
        crystalMaterial = material(
                crystal == null ? "AMETHYST_SHARD" : crystal.getString("material", "AMETHYST_SHARD"),
                Material.AMETHYST_SHARD);
        crystalModelData = crystal == null ? 5005 : crystal.getInt("custom-model-data", 5005);
        crystalDisplayName = color(crystal == null ? "&bRune Shard" : crystal.getString("display-name", "&bRune Shard"));
        minutesPerCrystal = Math.max(1, crystal == null ? 15 : crystal.getInt("minutes-per-crystal",
                Math.max(1, crystal.getInt("fuel-value", 15))));
        crystalWandCharge = Math.max(1, crystal == null ? 25 : crystal.getInt("wand-charge",
                Math.max(1, config.getInt("repair_wand.charge-per-crystal", 25))));
        // Legacy craft-uses ignored — runes are single-consume stackables.
        crystalCraftUses = 1;
        gemCraftUses = 1;
        stoneCraftUses = 1;
        runeCraftUses = 1;

        ConfigurationSection gem = firstSection(config, "rune-seal", "mana-gem", "mana-orb");
        gemMaterial = material(gem == null ? "AMETHYST_SHARD" : gem.getString("material", "AMETHYST_SHARD"),
                Material.AMETHYST_SHARD);
        gemModelData = gem == null ? 5009 : gem.getInt("custom-model-data", 5009);
        gemDisplayName = color(gem == null ? "&bRune Seal" : gem.getString("display-name", "&bRune Seal"));
        gemWandCharge = Math.max(1, gem == null ? 250 : gem.getInt("wand-charge", 250));

        ConfigurationSection stone = firstSection(config, "rune-glyph", "mana-stone");
        stoneMaterial = material(stone == null ? "AMETHYST_SHARD" : stone.getString("material", "AMETHYST_SHARD"),
                Material.AMETHYST_SHARD);
        stoneModelData = stone == null ? 5010 : stone.getInt("custom-model-data", 5010);
        stoneDisplayName = color(stone == null ? "&3Rune Glyph" : stone.getString("display-name", "&3Rune Glyph"));
        stoneWandCharge = Math.max(1, stone == null ? 2500 : stone.getInt("wand-charge", 2500));

        ConfigurationSection rune = firstSection(config, "elder-rune", "mana-rune");
        runeMaterial = material(rune == null ? "AMETHYST_SHARD" : rune.getString("material", "AMETHYST_SHARD"),
                Material.AMETHYST_SHARD);
        runeModelData = rune == null ? 5011 : rune.getInt("custom-model-data", 5011);
        runeDisplayName = color(rune == null ? "&9Elder Rune" : rune.getString("display-name", "&9Elder Rune"));
        runeWandCharge = Math.max(1, rune == null ? 12500 : rune.getInt("wand-charge", 12500));

        radiusByTier.clear();
        for (CoreTier tier : CoreTier.values()) {
            int[] values = new int[Math.max(maxMembers, 4) + 1];
            String path = "radius.tier" + tier.toNumber();
            for (int members = 1; members < values.length; members++) {
                values[members] = Math.max(1, config.getInt(path + "." + members, tier.toNumber() * 10 * members));
            }
            radiusByTier.put(tier, values);
        }

        upgradeCosts.clear();
        ConfigurationSection upgradesRoot = config.getConfigurationSection("upgrades");
        String[] defaultItems = {
                null, null,
                CoreUpgradeCost.RUNE_SEAL,
                CoreUpgradeCost.RUNE_GLYPH,
                CoreUpgradeCost.ELDER_RUNE,
                CoreUpgradeCost.ELDER_RUNE
        };
        int[] defaultAmounts = {0, 0, 8, 4, 2, 1};
        for (int targetTier = 2; targetTier <= 5; targetTier++) {
            ConfigurationSection entry = upgradesRoot == null
                    ? null
                    : upgradesRoot.getConfigurationSection(String.valueOf(targetTier));
            if (entry != null) {
                String item = entry.getString("item", defaultItems[targetTier]);
                int amount = Math.max(1, entry.getInt("amount", defaultAmounts[targetTier]));
                upgradeCosts.put(targetTier, new CoreUpgradeCost(item, amount));
                continue;
            }
            upgradeCosts.put(targetTier,
                    new CoreUpgradeCost(defaultItems[targetTier], defaultAmounts[targetTier]));
        }

        ConfigurationSection progression = config.getConfigurationSection("progression");
        progressionEnabled = progression == null || progression.getBoolean("enabled", true);
        progressionDefaultLocale = progression == null
                ? "en"
                : progression.getString("default-locale", "en").trim().toLowerCase(Locale.ROOT);
        if (progressionDefaultLocale.isBlank()) {
            progressionDefaultLocale = "en";
        }
        progressionGates.clear();
        ConfigurationSection gates = progression == null ? null : progression.getConfigurationSection("gates");
        if (gates != null) {
            for (String id : gates.getKeys(false)) {
                ConfigurationSection gate = gates.getConfigurationSection(id);
                if (gate == null) {
                    continue;
                }
                progressionGates.put(id.toLowerCase(Locale.ROOT), new SiegeProgression.Gate(
                        gate.getString("min-rune", CoreUpgradeCost.RUNE_SHARD),
                        Math.max(1, Math.min(5, gate.getInt("min-core-tier", 1)))
                ));
            }
        }
        downedLoot.clear();
        ConfigurationSection loot = progression == null ? null : progression.getConfigurationSection("loot.downed");
        if (loot != null) {
            for (String key : loot.getKeys(false)) {
                try {
                    int tier = Integer.parseInt(key);
                    ConfigurationSection entry = loot.getConfigurationSection(key);
                    if (entry != null) {
                        downedLoot.put(tier, new CoreUpgradeCost(
                                entry.getString("item", CoreUpgradeCost.RUNE_SHARD),
                                Math.max(1, entry.getInt("amount", 1))
                        ));
                    }
                } catch (NumberFormatException ignored) {
                    // Ignore malformed tier keys so older configurations still load.
                }
            }
        }
        ConfigurationSection supply = progression == null ? null : progression.getConfigurationSection("supply");
        supplyMax = Math.max(1, supply == null ? 100 : supply.getInt("max", 100));
        supplyRegenPerSecond = Math.max(0, supply == null ? 1 : supply.getInt("regen-per-second", 1));
        supplyPickupRefundPercent = Math.max(0, Math.min(100,
                supply == null ? 50 : supply.getInt("pickup-refund-percent", 50)));
        supplyCosts.clear();
        ConfigurationSection costs = supply == null ? null : supply.getConfigurationSection("costs");
        if (costs != null) {
            for (String id : costs.getKeys(false)) {
                supplyCosts.put(id.toLowerCase(Locale.ROOT), Math.max(0, costs.getInt(id, 0)));
            }
        }
        ConfigurationSection raid = progression == null ? null : progression.getConfigurationSection("raid");
        raidDeclareWarmupMillis = seconds(raid == null ? 900 : raid.getLong("declare-warmup-seconds", 900));
        raidMaxOnlineMillis = seconds(raid == null ? 2700 : raid.getLong("max-seconds-online", 2700));
        raidMaxOfflineMillis = seconds(raid == null ? 900 : raid.getLong("max-seconds-offline", 900));
        raidIdleOnlineMillis = seconds(raid == null ? 300 : raid.getLong("idle-seconds-online", 300));
        raidIdleOfflineMillis = seconds(raid == null ? 120 : raid.getLong("idle-seconds-offline", 120));
        raidOfflineHpMultiplier = Math.max(1.0, raid == null ? 3.0 : raid.getDouble("offline-hp-multiplier", 3.0));
        raidRebuildCooldownMillis = seconds(raid == null ? 7200 : raid.getLong("rebuild-cooldown-seconds", 7200));
        raidDownedMillisByTier.clear();
        ConfigurationSection downed = raid == null ? null : raid.getConfigurationSection("downed-seconds-by-tier");
        for (int tier = 1; tier <= 5; tier++) {
            long fallback = 120L * (tier + 1);
            raidDownedMillisByTier.put(tier, seconds(downed == null ? fallback : downed.getLong(String.valueOf(tier), fallback)));
        }
        ConfigurationSection flag = raid == null ? null : raid.getConfigurationSection("flag");
        raidFlagOperateRange = Math.max(1.0, flag == null ? 6.0 : flag.getDouble("operate-range", 6.0));
        raidFlagVanillaFistDamage = Math.max(1, flag == null ? 1 : flag.getInt("vanilla-fist-damage", 1));
        raidFlagVanillaDamageByBand.clear();
        ConfigurationSection vanillaDamage = flag == null ? null : flag.getConfigurationSection("vanilla-damage-by-band");
        for (String band : List.of("early", "mid", "late", "end")) {
            int fallback = switch (band) {
                case "mid" -> 2;
                case "late" -> 4;
                case "end" -> 6;
                default -> 1;
            };
            raidFlagVanillaDamageByBand.put(band, Math.max(1,
                    vanillaDamage == null ? fallback : vanillaDamage.getInt(band, fallback)));
        }
        raidFlagHpPerOnlineDefender = Math.max(0.0,
                flag == null ? 0.25 : flag.getDouble("hp-per-online-defender", 0.25));
        raidFlagMaxDefenders = Math.max(0, flag == null ? 4 : flag.getInt("max-defenders", 4));
        raidFlagHpRecountOnActive = flag != null && flag.getBoolean("hp-recount-on-active", false);
        raidFlagTiers.clear();
        for (int tier = 1; tier <= 5; tier++) {
            ConfigurationSection entry = flag == null ? null : flag.getConfigurationSection(String.valueOf(tier));
            String runeId = switch (tier) {
                case 2 -> CoreUpgradeCost.RUNE_SEAL;
                case 3 -> CoreUpgradeCost.RUNE_GLYPH;
                case 4, 5 -> CoreUpgradeCost.ELDER_RUNE;
                default -> CoreUpgradeCost.RUNE_SHARD;
            };
            long hp = switch (tier) {
                case 2 -> 500L;
                case 3 -> 1200L;
                case 4 -> 2500L;
                case 5 -> 5000L;
                default -> 200L;
            };
            int coreTier = Math.min(4, tier);
            raidFlagTiers.put(tier, new RaidFlagTier(
                    entry == null ? runeId : entry.getString("min-rune", runeId),
                    Math.max(1, Math.min(5, entry == null ? coreTier : entry.getInt("min-core-tier", coreTier))),
                    Math.max(1L, entry == null ? hp : entry.getLong("hp", hp))
            ));
        }

        toolDefinitions.clear();
        ConfigurationSection tools = config.getConfigurationSection("siege-items");
        if (tools != null) {
            // boomstick (legacy key: firebrand)
            if (tools.getConfigurationSection("boomstick") != null) {
                registerTool(tools, "boomstick", SiegeToolType.BOOMSTICK, Material.PAPER, 5002, "&cBoomstick");
            } else {
                registerTool(tools, "firebrand", SiegeToolType.BOOMSTICK, Material.PAPER, 5002, "&cBoomstick");
            }
            registerTool(tools, "sledge", SiegeToolType.SLEDGE, Material.IRON_AXE, 5003, "&7Iron Sledge Mallet");
            registerTool(tools, "acid", SiegeToolType.ACID, Material.HONEY_BOTTLE, 5004, "&aAlchemical Acid Vial");
            registerTool(tools, "explosive", SiegeToolType.EXPLOSIVE, Material.FIRE_CHARGE, 5006, "&6Siege Blast Charge");
            registerTool(tools, "battering_ram", SiegeToolType.BATTERING_RAM, Material.PAPER, 5007, "&6Battering Ram");
            registerTool(tools, "large_battering_ram", SiegeToolType.LARGE_BATTERING_RAM, Material.PAPER, 5032, "&6Large Battering Ram");
            registerTool(tools, "flame_drill", SiegeToolType.FLAME_DRILL, Material.PAPER, 5012, "&6Flame Drill");
            registerTool(tools, "sapper_charge", SiegeToolType.SAPPER_CHARGE, Material.PAPER, 5013, "&6Sapper Charge");
            registerTool(tools, "catapult", SiegeToolType.CATAPULT, Material.PAPER, 5014, "&6Siege Catapult");
            registerTool(tools, "siege_ladder", SiegeToolType.SIEGE_LADDER, Material.PAPER, 5022, "&6Siege Ladder");
            registerTool(tools, "castle_gate", SiegeToolType.CASTLE_GATE, Material.PAPER, 5036, "&6Castle Gate");
            registerTool(tools, "gate_brace", SiegeToolType.GATE_BRACE, Material.PAPER, 5048, "&eGate Brace");
            registerTool(tools, "boiling_oil", SiegeToolType.BOILING_OIL, Material.PAPER, 5053, "&6Boiling Oil");
            registerTool(tools, "binding_table", SiegeToolType.BINDING_TABLE, Material.PAPER, 5054, "&bBinding Mark Station");
            registerTool(tools, "repair_wand", SiegeToolType.REPAIR_WAND, Material.PAPER, 5008, "&bRepair Magic Wand");
        }

        coreBreakers.clear();
        coreMineMillisByTier.clear();
        ConfigurationSection breakerRoot = config.getConfigurationSection("core-breaker");
        // Core dig times: T1=10s … T5=20s
        double[] defaultCoreSec = {0, 10, 12.5, 15, 17.5, 20};
        ConfigurationSection coreTimes = breakerRoot == null ? null : breakerRoot.getConfigurationSection("core-mine-seconds");
        for (int tier = 1; tier <= 5; tier++) {
            double sec = coreTimes == null
                    ? defaultCoreSec[tier]
                    : coreTimes.getDouble(String.valueOf(tier), defaultCoreSec[tier]);
            coreMineMillisByTier.put(tier, Math.max(1000, (int) Math.round(sec * 1000.0)));
        }
        coreMineMillis = coreMineMillisByTier.getOrDefault(1, 10_000);

        int[] defaultCmd = {0, 5121, 5122, 5123, 5124, 5125};
        int[] defaultSpeed = {0, 100, 125, 150, 175, 200};
        String[] defaultNames = {
                "",
                "&7Core Breaker I",
                "&fCore Breaker II",
                "&bCore Breaker III",
                "&dCore Breaker IV",
                "&6Core Breaker V"
        };
        ConfigurationSection breakerTiers = breakerRoot == null ? null : breakerRoot.getConfigurationSection("tiers");
        for (int tier = 1; tier <= 5; tier++) {
            ConfigurationSection section = breakerTiers == null ? null : breakerTiers.getConfigurationSection(String.valueOf(tier));
            int speed = section == null
                    ? defaultSpeed[tier]
                    : Math.max(50, Math.min(500, section.getInt("speed-percent",
                    section.getInt("speed-bonus-percent", defaultSpeed[tier]))));
            // Legacy: speed-bonus-percent was a reduction; if someone still has 0-60, map roughly
            if (section != null && section.contains("speed-bonus-percent") && !section.contains("speed-percent")) {
                speed = 100 + Math.max(0, Math.min(100, section.getInt("speed-bonus-percent")));
            }
            coreBreakers.put(tier, new CoreBreakerDefinition(
                    tier,
                    material(section == null ? "PAPER" : section.getString("material", "PAPER"), Material.PAPER),
                    section == null ? defaultCmd[tier] : section.getInt("custom-model-data", defaultCmd[tier]),
                    color(section == null ? defaultNames[tier] : section.getString("display-name", defaultNames[tier])),
                    speed
            ));
        }
        // legacy base-mine-seconds fallback already covered by core-mine-seconds T1
        if (breakerRoot != null && breakerRoot.contains("base-mine-seconds") && coreTimes == null) {
            int base = Math.max(1000, breakerRoot.getInt("base-mine-seconds", 10) * 1000);
            for (int tier = 1; tier <= 5; tier++) {
                // linear 10s→20s scaled from base as T1
                int ms = (int) Math.round(base * (1.0 + (tier - 1) * 0.25));
                coreMineMillisByTier.put(tier, Math.max(1000, ms));
            }
            coreMineMillis = coreMineMillisByTier.get(1);
        }

        ConfigurationSection explosives = config.getConfigurationSection("explosives");
        explosiveRadius = Math.max(0, explosives == null ? 1 : explosives.getInt("radius", 1));
        explosiveConsume = explosives == null || explosives.getBoolean("consume", true);
        explosiveDamagePerBlast = Math.max(1, explosives == null ? 1 : explosives.getInt("damage-per-blast", 1));

        ConfigurationSection boom = config.getConfigurationSection("boomstick");
        boomstickFuseTicks = Math.max(1, boom == null ? 20 : boom.getInt("fuse-ticks", 20));
        boomstickRadius = Math.max(0, boom == null ? 2 : boom.getInt("radius", 2));
        boomstickDamagePerBlast = Math.max(1, boom == null ? 1 : boom.getInt("damage-per-blast", 1));
        boomstickThrowSpeed = Math.max(0.2, boom == null ? 0.55 : boom.getDouble("throw-speed", 0.55));
        boomstickConsume = boom == null || boom.getBoolean("consume", true);
        boomstickCooldownMillis = Math.max(0, boom == null ? 400 : boom.getInt("cooldown-millis", 400));

        ConfigurationSection ram = config.getConfigurationSection("battering_ram");
        // Prefer new "damage"; fall back to legacy opening-damage.
        int ramDamage = ram == null ? 25 : ram.getInt("damage", ram.getInt("opening-damage", 25));
        batteringRamDamage = Math.max(1, ramDamage);
        batteringRamCooldownMillis = Math.max(0, ram == null ? 1500 : ram.getInt("cooldown-millis", 1500));
        batteringRamPlaneSize = Math.max(1, ram == null ? 3 : ram.getInt("plane-size", 3));
        if (batteringRamPlaneSize % 2 == 0) {
            batteringRamPlaneSize += 1; // keep odd so the hit block is the center
        }
        batteringRamPlaneDepth = Math.max(1, ram == null ? 1 : ram.getInt("plane-depth", 1));
        batteringRamMaxUses = Math.max(1, ram == null ? 5 : ram.getInt("max-uses", 5));

        ConfigurationSection largeRam = config.getConfigurationSection("large_battering_ram");
        largeRamConsumeOnPlace = largeRam == null || largeRam.getBoolean("consume-on-place", true);
        largeRamWidth = Math.max(1, largeRam == null ? 3 : largeRam.getInt("width", 3));
        if (largeRamWidth % 2 == 0) {
            largeRamWidth += 1;
        }
        largeRamLength = Math.max(1, largeRam == null ? 5 : largeRam.getInt("length", 5));
        if (largeRamLength % 2 == 0) {
            largeRamLength += 1;
        }
        largeRamHeight = Math.max(1, largeRam == null ? 3 : largeRam.getInt("height", 3));
        largeRamOperateRange = Math.max(1.0, largeRam == null ? 4.0 : largeRam.getDouble("operate-range", 4.0));
        largeRamDamage = Math.max(1, largeRam == null ? 100 : largeRam.getInt("damage", 100));
        largeRamImpactRadius = Math.max(1, largeRam == null ? 3 : largeRam.getInt("impact-radius", 3));
        largeRamQteCompleteMillis = Math.max(200, largeRam == null ? 2000 : largeRam.getInt("qte-complete-millis", 2000));
        largeRamQteIdleMillis = Math.max(50, largeRam == null ? 400 : largeRam.getInt("qte-idle-millis", 400));
        largeRamQtePressProgressMillis = Math.max(50,
                largeRam == null ? 200 : largeRam.getInt("qte-press-progress-millis", 200));
        largeRamPostSlamCooldownMillis = Math.max(0,
                largeRam == null ? 800 : largeRam.getInt("post-slam-cooldown-millis", 800));
        largeRamAbandonDespawnMillis = Math.max(0,
                largeRam == null ? 300_000 : largeRam.getInt("abandon-despawn-millis", 300_000));
        largeRamPlantCooldownMillis = Math.max(0,
                largeRam == null ? 1000 : largeRam.getInt("plant-cooldown-millis", 1000));

        ConfigurationSection castleGate = config.getConfigurationSection("castle_gate");
        castleGateMinWidth = Math.max(1, castleGate == null ? 3 : castleGate.getInt("min-width", 3));
        castleGateMinHeight = Math.max(1, castleGate == null ? 4 : castleGate.getInt("min-height", 4));
        castleGateMaxWidth = Math.max(castleGateMinWidth,
                castleGate == null ? 7 : castleGate.getInt("max-width", 7));
        castleGateMaxHeight = Math.max(castleGateMinHeight,
                castleGate == null ? 8 : castleGate.getInt("max-height", 8));
        castleGateRequireOddWidth = castleGate == null || castleGate.getBoolean("require-odd-width", true);
        castleGateOpenTicks = Math.max(1, castleGate == null ? 8 : castleGate.getInt("open-ticks", 8));
        castleGateOpenOvershootDegrees = (float) Math.max(0.0,
                castleGate == null ? 6.0 : castleGate.getDouble("open-overshoot-degrees", 6.0));
        castleGateOpenSettleTicks = Math.max(0,
                castleGate == null ? 4 : castleGate.getInt("open-settle-ticks", 4));
        castleGateRequireClaim = castleGate == null || castleGate.getBoolean("require-claim", true);
        castleGateFallbackHp = Math.max(1L,
                castleGate == null ? 25L : castleGate.getLong("fallback-hp", 25L));
        castleGateFallbackOfflineHp = Math.max(castleGateFallbackHp,
                castleGate == null ? 50L : castleGate.getLong("fallback-offline-hp", 50L));
        castleGateRamDamageMultiplier = Math.max(0.01,
                castleGate == null ? 1.15 : castleGate.getDouble("ram-damage-multiplier", 1.15));
        ConfigurationSection brace = castleGate == null ? null : castleGate.getConfigurationSection("brace");
        double bracePct = brace == null ? 0.20 : brace.getDouble("hp-percent",
                brace.contains("hp") ? -1.0 : 0.20);
        if (bracePct < 0) {
            // Legacy fixed hp: treat as unused; keep default percent.
            bracePct = 0.20;
        }
        castleGateBraceHpPercent = Math.max(0.01, Math.min(1.0, bracePct));
        castleGateBraceRamDamageMultiplier = Math.max(0.01,
                brace == null ? 1.0 : brace.getDouble("ram-damage-multiplier", 1.0));
        castleGateBraceConsumeOnApply = brace == null || brace.getBoolean("consume-on-apply", true);
        castleGateBraceHoldMillis = Math.max(500,
                brace == null ? 4000 : brace.getInt("hold-millis", 4000));
        castleGateBraceBreakCooldownMillis = Math.max(0,
                brace == null ? 60_000 : brace.getInt("break-cooldown-millis",
                        brace.getInt("cooldown-millis", 60_000)));
        castleGateBraceHoldTimeoutMillis = Math.max(100,
                brace == null ? 1000 : brace.getInt("hold-timeout-millis", 1000));
        int plantedW = castleGate == null ? 3 : castleGate.getInt("planted-width", castleGateMinWidth);
        plantedW = Math.max(castleGateMinWidth, Math.min(castleGateMaxWidth, plantedW));
        if (castleGateRequireOddWidth && plantedW % 2 == 0) {
            plantedW = Math.max(castleGateMinWidth, plantedW - 1);
        }
        castleGatePlantedWidth = plantedW;
        castleGatePlantedHeight = Math.max(castleGateMinHeight, Math.min(castleGateMaxHeight,
                castleGate == null ? 4 : castleGate.getInt("planted-height", castleGateMinHeight)));
        castleGateConsumeOnPlace = castleGate == null || castleGate.getBoolean("consume-on-place", true);
        castleGateAllowArchedTop = castleGate == null || castleGate.getBoolean("allow-arched-top", true);
        castleGatePlantCooldownMillis = Math.max(0,
                castleGate == null ? 1000 : castleGate.getInt("plant-cooldown-millis", 1000));

        ConfigurationSection boilingOil = config.getConfigurationSection("boiling_oil");
        boilingOilHoldMillis = Math.max(500, boilingOil == null ? 1500 : boilingOil.getInt("hold-millis", 1500));
        boilingOilHoldTimeoutMillis = Math.max(100,
                boilingOil == null ? 900 : boilingOil.getInt("hold-timeout-millis", 900));
        boilingOilCooldownMillis = Math.max(0,
                boilingOil == null ? 12_000 : boilingOil.getInt("cooldown-millis", 12_000));
        boilingOilRadius = Math.max(0.5, boilingOil == null ? 3.0 : boilingOil.getDouble("radius", 3.0));
        boilingOilRangeDown = Math.max(1.0, boilingOil == null ? 6.0 : boilingOil.getDouble("range-down", 6.0));
        boilingOilPulseCount = Math.max(1, boilingOil == null ? 5 : boilingOil.getInt("pulse-count", 5));
        boilingOilPulseIntervalTicks = Math.max(1,
                boilingOil == null ? 8 : boilingOil.getInt("pulse-interval-ticks", 8));
        boilingOilDamagePerPulse = Math.max(0.5,
                boilingOil == null ? 3.0 : boilingOil.getDouble("damage-per-pulse", 3.0));
        boilingOilFireTicks = Math.max(0, boilingOil == null ? 40 : boilingOil.getInt("fire-ticks", 40));
        boilingOilSlowAmplifier = Math.max(0,
                boilingOil == null ? 1 : boilingOil.getInt("slow-amplifier", 1));
        boilingOilSlowTicks = Math.max(0, boilingOil == null ? 40 : boilingOil.getInt("slow-ticks", 40));
        boilingOilMinPitch = (float) Math.max(0.0,
                boilingOil == null ? 0.0 : boilingOil.getDouble("min-pitch", 0.0));
        boilingOilConsumeOnUse = boilingOil != null && boilingOil.getBoolean("consume-on-use", false);
        boilingOilPlantCooldownMillis = Math.max(0,
                boilingOil == null ? 1000 : boilingOil.getInt("plant-cooldown-millis", 1000));
        boilingOilConsumeOnPlace = boilingOil == null || boilingOil.getBoolean("consume-on-place", true);
        boilingOilMaxPerPlayer = Math.max(1, boilingOil == null ? 2 : boilingOil.getInt("max-per-player", 2));
        boilingOilPlantedCmd = Math.max(1,
                boilingOil == null ? 5053 : boilingOil.getInt("planted-custom-model-data", 5053));
        boilingOilTipTicks = Math.max(1, boilingOil == null ? 12 : boilingOil.getInt("tip-ticks", 12));
        boilingOilPourTicks = Math.max(1, boilingOil == null ? 40 : boilingOil.getInt("pour-ticks", 40));
        boilingOilReturnTicks = Math.max(1, boilingOil == null ? 14 : boilingOil.getInt("return-ticks", 14));
        boilingOilTipAngleDegrees = (float) Math.max(10.0,
                boilingOil == null ? 72.0 : boilingOil.getDouble("tip-angle-degrees", 72.0));

        ConfigurationSection bindingTable = config.getConfigurationSection("binding_table");
        bindingTableEnabled = bindingTable == null || bindingTable.getBoolean("enabled", true);
        bindingTableConsumeOnPlace = bindingTable == null || bindingTable.getBoolean("consume-on-place", true);
        bindingTableMaxPerClaim = Math.max(1, bindingTable == null ? 3 : bindingTable.getInt("max-per-claim", 3));
        bindingTablePlantCooldownMillis = Math.max(0,
                bindingTable == null ? 500 : bindingTable.getInt("plant-cooldown-millis", 500));
        bindingTablePlantedCmd = Math.max(1,
                bindingTable == null ? 5054 : bindingTable.getInt("planted-custom-model-data", 5054));

        ConfigurationSection flame = config.getConfigurationSection("flame_drill");
        flameDrillDamage = Math.max(1, flame == null ? 2 : flame.getInt("damage", 2));
        flameDrillIntervalMillis = Math.max(50, flame == null ? 100 : flame.getInt("interval-millis", 100));
        flameDrillMaxDamage = Math.max(flameDrillDamage, flame == null ? 200 : flame.getInt("max-damage", 200));
        flameDrillConsumeOnPlace = flame == null || flame.getBoolean("consume-on-place", true);

        ConfigurationSection sapper = config.getConfigurationSection("sapper_charge");
        sapperDigSeconds = Math.max(1, sapper == null ? 5 : sapper.getInt("dig-seconds", 5));
        sapperRadius = Math.max(0, sapper == null ? 3 : sapper.getInt("radius", 3));
        sapperDamagePerBlast = Math.max(1, sapper == null ? 100 : sapper.getInt("damage-per-blast", 100));
        sapperConsumeOnPlace = sapper == null || sapper.getBoolean("consume-on-place", true);
        sapperCooldownMillis = Math.max(0, sapper == null ? 1000 : sapper.getInt("cooldown-millis", 1000));
        sapperWallSeekRange = Math.max(1, sapper == null ? 4 : sapper.getInt("wall-seek-range", 4));

        ConfigurationSection ladder = config.getConfigurationSection("siege_ladder");
        siegeLadderHeight = Math.max(2, ladder == null ? 10 : ladder.getInt("height", 10));
        siegeLadderDurationSeconds = Math.max(5, ladder == null ? 90 : ladder.getInt("duration-seconds", 90));
        siegeLadderConsumeOnPlace = ladder == null || ladder.getBoolean("consume-on-place", true);
        siegeLadderCooldownMillis = Math.max(0, ladder == null ? 1000 : ladder.getInt("cooldown-millis", 1000));
        siegeLadderMaxPerPlayer = Math.max(1, ladder == null ? 3 : ladder.getInt("max-per-player", 3));
        siegeLadderKickChannelMillis = Math.max(500,
                ladder == null ? 5000 : ladder.getInt("kick-channel-millis", 5000));
        siegeLadderDefaultTier = (ladder == null ? "wood" : ladder.getString("default-tier", "wood"))
                .trim().toLowerCase(Locale.ROOT);
        siegeLadderTiers.clear();
        ConfigurationSection ladderTiers = ladder == null ? null : ladder.getConfigurationSection("tiers");
        if (ladderTiers != null) {
            for (String id : ladderTiers.getKeys(false)) {
                ConfigurationSection t = ladderTiers.getConfigurationSection(id);
                if (t == null) {
                    continue;
                }
                String key = id.trim().toLowerCase(Locale.ROOT);
                int hp = Math.max(1, t.getInt("hp", 40));
                int dur = Math.max(5, t.getInt("duration-seconds", siegeLadderDurationSeconds));
                int cmd = Math.max(0, t.getInt("custom-model-data", 5022));
                String name = color(t.getString("display-name", "&6Siege Ladder (" + key + ")"));
                org.bukkit.Color glow = rgb(t.getString("glow", "B48C46"), org.bukkit.Color.fromRGB(180, 140, 70));
                siegeLadderTiers.put(key, new SiegeLadderTierDefinition(key, name, cmd, hp, dur, glow));
            }
        }
        if (siegeLadderTiers.isEmpty()) {
            siegeLadderTiers.put("wood", new SiegeLadderTierDefinition(
                    "wood", color("&6Wooden Siege Ladder"), 5022, 40, 60,
                    org.bukkit.Color.fromRGB(180, 140, 70)));
            siegeLadderTiers.put("iron", new SiegeLadderTierDefinition(
                    "iron", color("&fIron Siege Ladder"), 5022, 120, 90,
                    org.bukkit.Color.fromRGB(160, 160, 170)));
            siegeLadderTiers.put("steel", new SiegeLadderTierDefinition(
                    "steel", color("&bSteel Siege Ladder"), 5022, 280, 120,
                    org.bukkit.Color.fromRGB(100, 150, 200)));
            siegeLadderTiers.put("netherite", new SiegeLadderTierDefinition(
                    "netherite", color("&8Netherite Siege Ladder"), 5022, 600, 150,
                    org.bukkit.Color.fromRGB(60, 40, 40)));
        }
        if (!siegeLadderTiers.containsKey(siegeLadderDefaultTier)) {
            siegeLadderDefaultTier = siegeLadderTiers.keySet().iterator().next();
        }

        ConfigurationSection wilderness = config.getConfigurationSection("wilderness");
        softHpMin = Math.max(1L, wilderness == null ? 5L : wilderness.getLong("min-hp", 5L));
        softHpMax = Math.max(softHpMin, wilderness == null ? 100L : wilderness.getLong("max-hp", 100L));
        softHardnessScale = Math.max(0.1, wilderness == null ? 10.0 : wilderness.getDouble("hardness-scale", 10.0));

        catapultExplosives.clear();
        ConfigurationSection cata = config.getConfigurationSection("catapult");
        catapultConsumeOnPlace = cata == null || cata.getBoolean("consume-on-place", true);
        catapultThrowTicks = Math.max(1, cata == null ? 8 : cata.getInt("throw-ticks", 8));
        catapultReloadMillis = Math.max(0, cata == null ? 3000 : cata.getInt("reload-millis", 3000));
        catapultAimMinTicks = Math.max(1, cata == null ? 5 : cata.getInt("aim-min-ticks", 5));
        catapultAimMaxTicks = Math.max(catapultAimMinTicks, cata == null ? 40 : cata.getInt("aim-max-ticks", 40));
        catapultPitchPowerWeight = Math.max(0.0, Math.min(1.0,
                cata == null ? 0.35 : cata.getDouble("pitch-power-weight", 0.35)));
        catapultOperateRange = Math.max(1.0, cata == null ? 6.0 : cata.getDouble("operate-range", 6.0));
        catapultAbandonDespawnMillis = Math.max(0,
                cata == null ? 300_000 : cata.getInt("abandon-despawn-millis", 300_000));
        catapultThrowSpeedMin = Math.max(0.1, cata == null ? 0.55 : cata.getDouble("throw-speed-min", 0.55));
        catapultThrowSpeedMax = Math.max(catapultThrowSpeedMin,
                cata == null ? 1.35 : cata.getDouble("throw-speed-max", 1.35));
        catapultArcBoost = Math.max(0.0, cata == null ? 0.28 : cata.getDouble("arc-boost", 0.28));
        catapultMaxRangeBlocks = Math.max(8, cata == null ? 56 : cata.getInt("max-range-blocks", 56));
        catapultPreviewDots = Math.max(4, cata == null ? 24 : cata.getInt("preview-dots", 24));
        catapultCooldownMillis = Math.max(0, cata == null ? 500 : cata.getInt("cooldown-millis", 500));
        ConfigurationSection throwCfg = cata == null ? null : cata.getConfigurationSection("explosive-throw");
        catapultExplosiveFuseTicks = Math.max(1, throwCfg == null ? 20 : throwCfg.getInt("fuse-ticks", 20));
        catapultExplosiveThrowCooldownMillis = Math.max(0,
                throwCfg == null ? 2000 : throwCfg.getInt("cooldown-millis", 2000));
        catapultExplosiveThrowSpeed = Math.max(0.2,
                throwCfg == null ? 0.38 : throwCfg.getDouble("throw-speed", 0.38));
        catapultExplosiveThrowConsume = throwCfg == null || throwCfg.getBoolean("consume", true);
        ConfigurationSection expRoot = cata == null ? null : cata.getConfigurationSection("explosives");
        int[] defDmg = {25, 45, 80, 140, 250};
        int[] defRad = {1, 2, 2, 3, 3};
        int[] defCmd = {5015, 5016, 5017, 5018, 5019};
        String[] defNames = {
                "&7Catapult Explosive I", "&fCatapult Explosive II", "&bCatapult Explosive III",
                "&dCatapult Explosive IV", "&6Catapult Explosive V"
        };
        for (int tier = 1; tier <= 5; tier++) {
            ConfigurationSection exp = expRoot == null ? null : expRoot.getConfigurationSection(String.valueOf(tier));
            int idx = tier - 1;
            catapultExplosives.put(tier, new CatapultExplosiveDefinition(
                    tier,
                    Math.max(1, exp == null ? defDmg[idx] : exp.getInt("damage", defDmg[idx])),
                    Math.max(1, exp == null ? defRad[idx] : exp.getInt("radius", defRad[idx])),
                    Math.max(0, exp == null ? defCmd[idx] : exp.getInt("custom-model-data", defCmd[idx])),
                    color(exp == null ? defNames[idx] : exp.getString("display-name", defNames[idx]))
            ));
        }

        // Shared charge pool for Battering Ram + Flame Drill (stops inventory clutter).
        ConfigurationSection charges = config.getConfigurationSection("siege_charges");
        siegeChargeMax = Math.max(flameDrillDamage, charges == null
                ? flameDrillMaxDamage
                : charges.getInt("max", flameDrillMaxDamage));
        flameDrillMaxDamage = siegeChargeMax;
        int defaultRamCost = Math.max(1, siegeChargeMax / batteringRamMaxUses);
        ramChargeCostPerSmash = Math.max(1, charges == null
                ? defaultRamCost
                : charges.getInt("ram-cost-per-smash", defaultRamCost));
        batteringRamMaxUses = Math.max(1, siegeChargeMax / ramChargeCostPerSmash);

        ConfigurationSection wand = config.getConfigurationSection("repair_wand");
        repairWandChargePerCrystal = Math.max(1, wand == null
                ? crystalWandCharge
                : wand.getInt("charge-per-crystal", crystalWandCharge));
        repairWandRadius = Math.max(0, wand == null ? 2 : wand.getInt("radius", 2));
        repairWandCooldownMillis = Math.max(0, wand == null ? 400 : wand.getInt("cooldown-millis", 400));
        repairWands.clear();
        int[] defaultMax = {0, 1000, 2500, 5000, 10000, 20000};
        String[] defaultWandNames = {
                "",
                "&bRepair Wand I",
                "&3Repair Wand II",
                "&9Repair Wand III",
                "&dRepair Wand IV",
                "&6Repair Wand V"
        };
        ConfigurationSection wandTiers = wand == null ? null : wand.getConfigurationSection("tiers");
        for (int tier = 1; tier <= 5; tier++) {
            ConfigurationSection section = wandTiers == null ? null : wandTiers.getConfigurationSection(String.valueOf(tier));
            // Legacy flat max-charges applies only to tier 1 if tiers section missing.
            int legacyMax = wand == null ? defaultMax[tier] : wand.getInt("max-charges", defaultMax[tier]);
            int maxCharges = section == null
                    ? (wandTiers == null && tier == 1 ? legacyMax : defaultMax[tier])
                    : Math.max(1, section.getInt("max-charges", defaultMax[tier]));
            repairWands.put(tier, new RepairWandDefinition(
                    tier,
                    material(section == null ? "PAPER" : section.getString("material", "PAPER"), Material.PAPER),
                    section == null ? 5008 : section.getInt("custom-model-data", 5008),
                    color(section == null ? defaultWandNames[tier] : section.getString("display-name", defaultWandNames[tier])),
                    maxCharges
            ));
        }

        defenseByMaterial.clear();
        protectionByBlockId.clear();
        protectionByTier.clear();
        defenseCatalog.clear();
        softDefaultRule = null;
        ConfigurationSection defense = config.getConfigurationSection("defense");
        if (defense != null) {
            ConfigurationSection protection = defense.getConfigurationSection("protection");
            if (protection != null) {
                loadProtection(protection);
            }
            ConfigurationSection soft = defense.getConfigurationSection("soft");
            if (soft != null) {
                loadSoft(soft);
            }
            for (String id : defense.getKeys(false)) {
                String category = id.toLowerCase(Locale.ROOT);
                if (category.equals("protection") || category.equals("soft") || category.equals("openings")) {
                    continue;
                }
                ConfigurationSection section = defense.getConfigurationSection(id);
                if (section == null) {
                    continue;
                }
                SiegeToolType type = parseToolType(
                        section.getString("required-tool", "SLEDGE"),
                        SiegeToolType.SLEDGE
                );
                ConfigurationSection tiers = section.getConfigurationSection("tiers");
                if (tiers != null) {
                    loadMaterialTiers(category, type, tiers);
                }
            }
        }
        if (softDefaultRule == null) {
            softDefaultRule = new DefenseRule(
                    "soft",
                    1,
                    SiegeToolType.EXPLOSIVE,
                    10,
                    20,
                    EnumSet.noneOf(Material.class)
            );
            ensureSoftDefaultCatalog("soft", SiegeToolType.EXPLOSIVE, softDefaultRule);
        }
        registerOpeningsAndTransparent(defense == null ? null : defense.getConfigurationSection("openings"));

        // Castle Guards
        ConfigurationSection guards = firstSection(config, "guards");
        guardsEnabled = guards == null || guards.getBoolean("enabled", true);
        guardMaxHp = Math.max(1.0, guards == null ? 40.0 : guards.getDouble("max-hp", 40.0));
        guardAggroRange = Math.max(1.0, guards == null ? 16.0 : guards.getDouble("aggro-range", 16.0));
        guardMeleeDamage = Math.max(0.1, guards == null ? 4.0 : guards.getDouble("melee-damage", 4.0));
        guardRangedDamage = Math.max(0.1, guards == null ? 3.0 : guards.getDouble("ranged-damage", 3.0));
        guardAttackCooldownTicks = Math.max(1, guards == null ? 20 : guards.getInt("attack-cooldown-ticks", 20));
        guardRegenPerSecond = Math.max(0.0, guards == null ? 1.0 : guards.getDouble("regen-per-second", 1.0));
        guardRespawnSeconds = Math.max(1, guards == null ? 60 : guards.getInt("respawn-seconds", 60));
        guardRaidRespawnSeconds = Math.max(1, guards == null ? 120 : guards.getInt("raid-respawn-seconds", 120));
        guardStuckTicks = Math.max(10, guards == null ? 60 : guards.getInt("stuck-ticks", 60));
        guardCapsByTier.clear();
        ConfigurationSection caps = guards == null ? null : guards.getConfigurationSection("caps-by-tier");
        int[] defaultCaps = {0, 1, 2, 3, 4, 5};
        for (int tier = 1; tier <= 5; tier++) {
            int cap = caps == null ? defaultCaps[tier] : caps.getInt(String.valueOf(tier), defaultCaps[tier]);
            guardCapsByTier.put(tier, Math.max(0, cap));
        }
        ConfigurationSection hireToken = firstSection(config, "guards.hire-token", "siege-items.hire_token");
        hireTokenMaterial = material(
                hireToken == null ? "PAPER" : hireToken.getString("material", "PAPER"),
                Material.PAPER);
        hireTokenModelData = hireToken == null ? 5200 : hireToken.getInt("custom-model-data", 5200);
        hireTokenDisplayName = color(hireToken == null
                ? "&eHire Token"
                : hireToken.getString("display-name", "&eHire Token"));
    }

    private void loadProtection(ConfigurationSection protection) {
        SiegeToolType type = parseToolType(protection.getString("required-tool", "SLEDGE"), SiegeToolType.SLEDGE);
        ConfigurationSection tiers = protection.getConfigurationSection("tiers");
        if (tiers == null) {
            return;
        }
        for (String key : tiers.getKeys(false)) {
            ConfigurationSection tierSection = tiers.getConfigurationSection(key);
            if (tierSection == null) {
                continue;
            }
            if (!tierSection.getBoolean("enabled", true)) {
                continue;
            }
            int tier;
            try {
                tier = Math.max(1, Math.min(12, Integer.parseInt(key)));
            } catch (NumberFormatException ex) {
                continue;
            }
            String blockId = tierSection.getString("block-id", "reinforce_tier_" + tier).toLowerCase(Locale.ROOT);
            int group = Math.max(1, Math.min(4, tierSection.getInt("group", ((tier - 1) / 3) + 1)));
            String display = color(tierSection.getString("display-name", "Reinforce T" + tier));
            long online = Math.max(1L, tierSection.getLong("hp", tierSection.getLong("online-hits", 10)));
            long offline = Math.max(1L, tierSection.getLong("offline-hp", tierSection.getLong("offline-hits", online * 2)));
            String craftBase = tierSection.getString("craft-base", "STONE");
            String craftSecondary = tierSection.getString("craft-secondary", "");
            if (craftSecondary != null && craftSecondary.isBlank()) {
                craftSecondary = null;
            }
            String craftMana = tierSection.getString("craft-mana", "rune_shard");
            ProtectionTier pt = new ProtectionTier(
                    tier, group, blockId, display, online, offline, craftBase, craftSecondary, craftMana);
            protectionByTier.put(tier, pt);
            DefenseRule rule = pt.toRule(type);
            protectionByBlockId.put(blockId, rule);
            // Deco slab / stairs share the same protection HP as the full cube.
            protectionByBlockId.put(blockId + "_slab", rule);
            protectionByBlockId.put(blockId + "_stairs", rule);
            for (String facing : List.of("n", "e", "s", "w")) {
                protectionByBlockId.put(blockId + "_stairs_" + facing, rule);
            }
            addCatalogEntry("protection", tier, type, online, offline, List.of(), List.of(blockId), group);
        }
    }

    private void loadSoft(ConfigurationSection soft) {
        SiegeToolType type = parseToolType(soft.getString("required-tool", "EXPLOSIVE"), SiegeToolType.EXPLOSIVE);
        ConfigurationSection tiers = soft.getConfigurationSection("tiers");
        if (tiers == null) {
            return;
        }
        loadMaterialTiers("soft", type, tiers);
        int defaultTier = Math.max(1, Math.min(12, soft.getInt("default-tier", 1)));
        softDefaultRule = softTierRule("soft", type, tiers, defaultTier);
        ensureSoftDefaultCatalog("soft", type, softDefaultRule);
    }

    private void registerOpeningsAndTransparent(ConfigurationSection openings) {
        long woodOn = openings == null ? 5 : openings.getLong("wood.hp", 5);
        long woodOff = openings == null ? 10 : openings.getLong("wood.offline-hp", 10);
        long copperOn = openings == null ? 15 : openings.getLong("copper.hp", 15);
        long copperOff = openings == null ? 30 : openings.getLong("copper.offline-hp", 30);
        long ironOn = openings == null ? 25 : openings.getLong("iron.hp", 25);
        long ironOff = openings == null ? 50 : openings.getLong("iron.offline-hp", 50);
        long pistonOn = openings == null ? 15 : openings.getLong("piston.hp", 15);
        long pistonOff = openings == null ? 30 : openings.getLong("piston.offline-hp", 30);
        long stickyOn = openings == null ? 25 : openings.getLong("sticky_piston.hp", 25);
        long stickyOff = openings == null ? 50 : openings.getLong("sticky_piston.offline-hp", 50);

        DefenseRule woodRule = openingRule("openings", 1, woodOn, woodOff);
        DefenseRule copperRule = openingRule("openings", 2, copperOn, copperOff);
        DefenseRule ironRule = openingRule("openings", 3, ironOn, ironOff);
        DefenseRule pistonRule = openingRule("openings", 2, pistonOn, pistonOff);
        DefenseRule stickyRule = openingRule("openings", 3, stickyOn, stickyOff);

        for (Material material : Tag.WOODEN_DOORS.getValues()) {
            registerDefenseMaterial(material, woodRule);
        }
        for (Material material : Tag.WOODEN_TRAPDOORS.getValues()) {
            registerDefenseMaterial(material, woodRule);
        }
        for (Material material : Tag.FENCE_GATES.getValues()) {
            registerDefenseMaterial(material, woodRule);
        }
        for (Material material : Tag.DOORS.getValues()) {
            if (Tag.WOODEN_DOORS.isTagged(material)) {
                continue;
            }
            registerDefenseMaterial(material, isCopperFamily(material) ? copperRule : ironRule);
        }
        for (Material material : Tag.TRAPDOORS.getValues()) {
            if (Tag.WOODEN_TRAPDOORS.isTagged(material)) {
                continue;
            }
            registerDefenseMaterial(material, isCopperFamily(material) ? copperRule : ironRule);
        }
        registerDefenseMaterial(Material.PISTON, pistonRule);
        registerDefenseMaterial(Material.STICKY_PISTON, stickyRule);

        addCatalogEntry("openings", 1, SiegeToolType.BOOMSTICK, woodOn, woodOff,
                List.copyOf(Tag.WOODEN_DOORS.getValues()), List.of(), 0);
        addCatalogEntry("openings", 2, SiegeToolType.SLEDGE, copperOn, copperOff,
                List.of(Material.COPPER_DOOR, Material.PISTON), List.of(), 0);
        addCatalogEntry("openings", 3, SiegeToolType.SLEDGE, ironOn, ironOff,
                List.of(Material.IRON_DOOR, Material.STICKY_PISTON), List.of(), 0);

        registerSeeThroughBlocks();
        DefenseRule glassTier = defenseByMaterial.getOrDefault(Material.GLASS, softDefaultRule);
        if (glassTier != null) {
            addCatalogEntry("transparent", 1, glassTier.requiredTool(), glassTier.onlineHits(), glassTier.offlineHits(),
                    List.of(Material.GLASS, Material.IRON_BARS), List.of(), 0);
        }
    }

    private static DefenseRule openingRule(String category, int tier, long online, long offline) {
        return new DefenseRule(
                category,
                tier,
                SiegeToolType.SLEDGE,
                Math.max(1L, online),
                Math.max(1L, offline),
                EnumSet.noneOf(Material.class)
        );
    }

    private void registerSeeThroughBlocks() {
        DefenseRule glassSource = defenseByMaterial.get(Material.GLASS);
        if (glassSource == null) {
            glassSource = softDefaultRule;
        }
        if (glassSource == null) {
            return;
        }
        // Transparent keep configured HP in claims (not hardness soft formula).
        DefenseRule transparentRule = new DefenseRule(
                "transparent",
                glassSource.tier(),
                glassSource.requiredTool(),
                glassSource.onlineHits(),
                glassSource.offlineHits(),
                EnumSet.noneOf(Material.class)
        );
        for (Material material : Material.values()) {
            if (!material.isBlock() || material.isLegacy()) {
                continue;
            }
            if (!SiegeService.isSeeThroughDefenseBlock(material)) {
                continue;
            }
            registerDefenseMaterial(material, transparentRule);
        }
    }

    private static boolean isCopperFamily(Material material) {
        return material.name().contains("COPPER");
    }

    private void registerDefenseMaterial(Material material, DefenseRule template) {
        if (material == null || template == null || !material.isBlock()) {
            return;
        }
        defenseByMaterial.put(material, template);
        if (!"openings".equals(template.category())) {
            addCatalogEntry(
                    template.category(),
                    template.tier(),
                    template.requiredTool(),
                    template.onlineHits(),
                    template.offlineHits(),
                    List.of(material),
                    List.of(),
                    0
            );
        }
    }

    private void loadMaterialTiers(String category, SiegeToolType type, ConfigurationSection tiers) {
        for (String key : tiers.getKeys(false)) {
            ConfigurationSection tierSection = tiers.getConfigurationSection(key);
            if (tierSection == null) {
                continue;
            }
            int tier;
            try {
                tier = Math.max(1, Math.min(12, Integer.parseInt(key)));
            } catch (NumberFormatException ex) {
                continue;
            }
            List<Material> ordered = readMaterialsOrdered(tierSection);
            Set<Material> materials = EnumSet.noneOf(Material.class);
            materials.addAll(ordered);
            DefenseRule rule = new DefenseRule(
                    category,
                    tier,
                    type,
                    Math.max(1L, tierSection.getLong("hp", tierSection.getLong("online-hits", tier * 2L))),
                    Math.max(1L, tierSection.getLong("offline-hp", tierSection.getLong("offline-hits", tier * 4L))),
                    materials
            );
            for (Material material : materials) {
                defenseByMaterial.put(material, rule);
            }
            addCatalogEntry(category, tier, type, rule.onlineHits(), rule.offlineHits(), ordered, List.of(), 0);
        }
    }

    private void ensureSoftDefaultCatalog(String category, SiegeToolType type, DefenseRule softDefault) {
        List<DefenseTierEntry> entries = defenseCatalog.computeIfAbsent(category, k -> new ArrayList<>());
        boolean hasDefaultTier = entries.stream()
                .anyMatch(e -> e.tier() == softDefault.tier() && e.materials().isEmpty() && e.blockIds().isEmpty());
        if (!hasDefaultTier) {
            boolean hasTierWithMats = entries.stream().anyMatch(e -> e.tier() == softDefault.tier());
            if (!hasTierWithMats) {
                entries.add(new DefenseTierEntry(
                        category,
                        softDefault.tier(),
                        type,
                        softDefault.onlineHits(),
                        softDefault.offlineHits(),
                        List.of()
                ));
                entries.sort((a, b) -> Integer.compare(a.tier(), b.tier()));
            }
        }
    }

    private void addCatalogEntry(
            String category,
            int tier,
            SiegeToolType type,
            long onlineHits,
            long offlineHits,
            List<Material> materials
    ) {
        addCatalogEntry(category, tier, type, onlineHits, offlineHits, materials, List.of(), 0);
    }

    private void addCatalogEntry(
            String category,
            int tier,
            SiegeToolType type,
            long onlineHits,
            long offlineHits,
            List<Material> materials,
            List<String> blockIds,
            int group
    ) {
        List<DefenseTierEntry> entries = defenseCatalog.computeIfAbsent(category, k -> new ArrayList<>());
        entries.removeIf(e -> e.tier() == tier && e.materials().isEmpty() && e.blockIds().isEmpty()
                && (!materials.isEmpty() || !blockIds.isEmpty()));
        entries.removeIf(e -> e.tier() == tier && (!e.materials().isEmpty() || !e.blockIds().isEmpty())
                && materials.isEmpty() && blockIds.isEmpty());
        Optional<DefenseTierEntry> existing = entries.stream().filter(e -> e.tier() == tier).findFirst();
        if (existing.isPresent() && (!materials.isEmpty() || !blockIds.isEmpty())) {
            LinkedHashSet<Material> merged = new LinkedHashSet<>(existing.get().materials());
            merged.addAll(materials);
            LinkedHashSet<String> mergedIds = new LinkedHashSet<>(existing.get().blockIds());
            mergedIds.addAll(blockIds);
            int g = group > 0 ? group : existing.get().group();
            entries.removeIf(e -> e.tier() == tier);
            entries.add(new DefenseTierEntry(category, tier, type, onlineHits, offlineHits,
                    List.copyOf(merged), List.copyOf(mergedIds), g));
        } else if (existing.isEmpty()) {
            entries.add(new DefenseTierEntry(category, tier, type, onlineHits, offlineHits,
                    List.copyOf(materials), List.copyOf(blockIds), group));
        }
        entries.sort((a, b) -> Integer.compare(a.tier(), b.tier()));
    }

    private static DefenseRule softTierRule(
            String category,
            SiegeToolType type,
            ConfigurationSection tiers,
            int defaultTier
    ) {
        ConfigurationSection tierSection = tiers.getConfigurationSection(String.valueOf(defaultTier));
        if (tierSection == null) {
            return new DefenseRule(category, defaultTier, type, 10, 20, EnumSet.noneOf(Material.class));
        }
        return new DefenseRule(
                category,
                defaultTier,
                type,
                Math.max(1L, tierSection.getLong("hp", tierSection.getLong("online-hits", 10))),
                Math.max(1L, tierSection.getLong("offline-hp", tierSection.getLong("offline-hits", 20))),
                EnumSet.noneOf(Material.class)
        );
    }

    private static SiegeToolType parseToolType(String raw, SiegeToolType fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String key = raw.trim().toUpperCase(Locale.ROOT);
        if (key.equals(SiegeToolType.LEGACY_FIREBRAND) || key.equals("BOOM_STICK")) {
            return SiegeToolType.BOOMSTICK;
        }
        try {
            return SiegeToolType.valueOf(key);
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }

    public int getBoomstickFuseTicks() {
        return boomstickFuseTicks;
    }

    public int getBoomstickRadius() {
        return boomstickRadius;
    }

    public int getBoomstickDamagePerBlast() {
        return boomstickDamagePerBlast;
    }

    public double getBoomstickThrowSpeed() {
        return boomstickThrowSpeed;
    }

    public boolean isBoomstickConsume() {
        return boomstickConsume;
    }

    public int getBoomstickCooldownMillis() {
        return boomstickCooldownMillis;
    }

    public int getBatteringRamDamage() {
        return batteringRamDamage;
    }

    public int getBatteringRamCooldownMillis() {
        return batteringRamCooldownMillis;
    }

    public int getBatteringRamPlaneSize() {
        return batteringRamPlaneSize;
    }

    public int getBatteringRamPlaneDepth() {
        return batteringRamPlaneDepth;
    }

    public int getBatteringRamMaxUses() {
        return batteringRamMaxUses;
    }

    public boolean isLargeRamConsumeOnPlace() {
        return largeRamConsumeOnPlace;
    }

    public int getLargeRamWidth() {
        return largeRamWidth;
    }

    public int getLargeRamLength() {
        return largeRamLength;
    }

    public int getLargeRamHeight() {
        return largeRamHeight;
    }

    public double getLargeRamOperateRange() {
        return largeRamOperateRange;
    }

    public int getLargeRamDamage() {
        return largeRamDamage;
    }

    public int getLargeRamImpactRadius() {
        return largeRamImpactRadius;
    }

    public int getLargeRamQteCompleteMillis() {
        return largeRamQteCompleteMillis;
    }

    public int getLargeRamQteIdleMillis() {
        return largeRamQteIdleMillis;
    }

    public int getLargeRamQtePressProgressMillis() {
        return largeRamQtePressProgressMillis;
    }

    public int getLargeRamPostSlamCooldownMillis() {
        return largeRamPostSlamCooldownMillis;
    }

    public int getLargeRamAbandonDespawnMillis() {
        return largeRamAbandonDespawnMillis;
    }

    public int getLargeRamPlantCooldownMillis() {
        return largeRamPlantCooldownMillis;
    }

    public int getCastleGateMinWidth() {
        return castleGateMinWidth;
    }

    public int getCastleGateMinHeight() {
        return castleGateMinHeight;
    }

    public int getCastleGateMaxWidth() {
        return castleGateMaxWidth;
    }

    public int getCastleGateMaxHeight() {
        return castleGateMaxHeight;
    }

    public boolean isCastleGateRequireOddWidth() {
        return castleGateRequireOddWidth;
    }

    public int getCastleGateOpenTicks() {
        return castleGateOpenTicks;
    }

    public float getCastleGateOpenOvershootDegrees() {
        return castleGateOpenOvershootDegrees;
    }

    public int getCastleGateOpenSettleTicks() {
        return castleGateOpenSettleTicks;
    }

    public boolean isCastleGateRequireClaim() {
        return castleGateRequireClaim;
    }

    public long getCastleGateFallbackHp() {
        return castleGateFallbackHp;
    }

    public long getCastleGateFallbackOfflineHp() {
        return castleGateFallbackOfflineHp;
    }

    public double getCastleGateRamDamageMultiplier() {
        return castleGateRamDamageMultiplier;
    }

    public double getCastleGateBraceHpPercent() {
        return castleGateBraceHpPercent;
    }

    public double getCastleGateBraceRamDamageMultiplier() {
        return castleGateBraceRamDamageMultiplier;
    }

    public boolean isCastleGateBraceConsumeOnApply() {
        return castleGateBraceConsumeOnApply;
    }

    public int getCastleGateBraceHoldMillis() {
        return castleGateBraceHoldMillis;
    }

    public int getCastleGateBraceBreakCooldownMillis() {
        return castleGateBraceBreakCooldownMillis;
    }

    public int getCastleGateBraceHoldTimeoutMillis() {
        return castleGateBraceHoldTimeoutMillis;
    }

    public int getBoilingOilHoldMillis() {
        return boilingOilHoldMillis;
    }

    public int getBoilingOilHoldTimeoutMillis() {
        return boilingOilHoldTimeoutMillis;
    }

    public int getBoilingOilCooldownMillis() {
        return boilingOilCooldownMillis;
    }

    public double getBoilingOilRadius() {
        return boilingOilRadius;
    }

    public double getBoilingOilRangeDown() {
        return boilingOilRangeDown;
    }

    public int getBoilingOilPulseCount() {
        return boilingOilPulseCount;
    }

    public int getBoilingOilPulseIntervalTicks() {
        return boilingOilPulseIntervalTicks;
    }

    public double getBoilingOilDamagePerPulse() {
        return boilingOilDamagePerPulse;
    }

    public int getBoilingOilFireTicks() {
        return boilingOilFireTicks;
    }

    public int getBoilingOilSlowAmplifier() {
        return boilingOilSlowAmplifier;
    }

    public int getBoilingOilSlowTicks() {
        return boilingOilSlowTicks;
    }

    public float getBoilingOilMinPitch() {
        return boilingOilMinPitch;
    }

    public boolean isBoilingOilConsumeOnUse() {
        return boilingOilConsumeOnUse;
    }

    public int getBoilingOilPlantCooldownMillis() {
        return boilingOilPlantCooldownMillis;
    }

    public boolean isBoilingOilConsumeOnPlace() {
        return boilingOilConsumeOnPlace;
    }

    public int getBoilingOilMaxPerPlayer() {
        return boilingOilMaxPerPlayer;
    }

    public int getBoilingOilPlantedCmd() {
        return boilingOilPlantedCmd;
    }

    public int getBoilingOilTipTicks() {
        return boilingOilTipTicks;
    }

    public int getBoilingOilPourTicks() {
        return boilingOilPourTicks;
    }

    public int getBoilingOilReturnTicks() {
        return boilingOilReturnTicks;
    }

    public float getBoilingOilTipAngleDegrees() {
        return boilingOilTipAngleDegrees;
    }

    public boolean isBindingTableEnabled() {
        return bindingTableEnabled;
    }

    public boolean isBindingTableConsumeOnPlace() {
        return bindingTableConsumeOnPlace;
    }

    public int getBindingTableMaxPerClaim() {
        return bindingTableMaxPerClaim;
    }

    public int getBindingTablePlantCooldownMillis() {
        return bindingTablePlantCooldownMillis;
    }

    public int getBindingTablePlantedCmd() {
        return bindingTablePlantedCmd;
    }

    public int getCastleGatePlantedWidth() {
        return castleGatePlantedWidth;
    }

    public int getCastleGatePlantedHeight() {
        return castleGatePlantedHeight;
    }

    public boolean isCastleGateConsumeOnPlace() {
        return castleGateConsumeOnPlace;
    }

    public boolean isCastleGateAllowArchedTop() {
        return castleGateAllowArchedTop;
    }

    public int getCastleGatePlantCooldownMillis() {
        return castleGatePlantCooldownMillis;
    }

    /** Shared charge pool max for Battering Ram and Flame Drill. */
    public int getSiegeChargeMax() {
        return siegeChargeMax;
    }

    /** Shared charges spent per successful battering-ram smash. */
    public int getRamChargeCostPerSmash() {
        return ramChargeCostPerSmash;
    }

    public int getFlameDrillDamage() {
        return flameDrillDamage;
    }

    public int getFlameDrillIntervalMillis() {
        return flameDrillIntervalMillis;
    }

    public int getFlameDrillMaxDamage() {
        return flameDrillMaxDamage;
    }

    public boolean isFlameDrillConsumeOnPlace() {
        return flameDrillConsumeOnPlace;
    }

    public int getSapperDigSeconds() {
        return sapperDigSeconds;
    }

    public int getSapperRadius() {
        return sapperRadius;
    }

    public int getSapperDamagePerBlast() {
        return sapperDamagePerBlast;
    }

    public boolean isSapperConsumeOnPlace() {
        return sapperConsumeOnPlace;
    }

    public int getSapperCooldownMillis() {
        return sapperCooldownMillis;
    }

    public int getSapperWallSeekRange() {
        return sapperWallSeekRange;
    }

    public int getSiegeLadderHeight() {
        return siegeLadderHeight;
    }

    public int getSiegeLadderDurationSeconds() {
        return siegeLadderDurationSeconds;
    }

    public boolean isSiegeLadderConsumeOnPlace() {
        return siegeLadderConsumeOnPlace;
    }

    public int getSiegeLadderCooldownMillis() {
        return siegeLadderCooldownMillis;
    }

    public int getSiegeLadderMaxPerPlayer() {
        return siegeLadderMaxPerPlayer;
    }

    public int getSiegeLadderKickChannelMillis() {
        return siegeLadderKickChannelMillis;
    }

    public String getSiegeLadderDefaultTier() {
        return siegeLadderDefaultTier;
    }

    public Optional<SiegeLadderTierDefinition> siegeLadderTier(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(siegeLadderTiers.get(id.trim().toLowerCase(Locale.ROOT)));
    }

    public SiegeLadderTierDefinition requireSiegeLadderTier(String id) {
        return siegeLadderTier(id).orElseGet(() -> siegeLadderTiers.get(siegeLadderDefaultTier));
    }

    public Map<String, SiegeLadderTierDefinition> siegeLadderTiers() {
        return Collections.unmodifiableMap(siegeLadderTiers);
    }

    /** Soft online HP from hardness: min(maxHp, max(minHp, round(hardness * scale))). */
    public long hpFromHardnessValue(double hardness) {
        if (hardness < 0) {
            return 0L;
        }
        long hp = Math.max(softHpMin, Math.round(hardness * softHardnessScale));
        return Math.min(softHpMax, hp);
    }

    public long getSoftHpMin() {
        return softHpMin;
    }

    public long getSoftHpMax() {
        return softHpMax;
    }

    public double getSoftHardnessScale() {
        return softHardnessScale;
    }

    /** @deprecated Prefer {@link #hpFromHardnessValue(double)} / per-block soft HP. */
    @Deprecated
    public long getWildernessBlockHp() {
        return softHpMin;
    }

    public boolean isCatapultConsumeOnPlace() {
        return catapultConsumeOnPlace;
    }

    public int getCatapultThrowTicks() {
        return catapultThrowTicks;
    }

    public int getCatapultReloadMillis() {
        return catapultReloadMillis;
    }

    public int getCatapultAimMinTicks() {
        return catapultAimMinTicks;
    }

    public int getCatapultAimMaxTicks() {
        return catapultAimMaxTicks;
    }

    public double getCatapultPitchPowerWeight() {
        return catapultPitchPowerWeight;
    }

    public double getCatapultOperateRange() {
        return catapultOperateRange;
    }

    /** 0 = never auto-despawn when abandoned. */
    public int getCatapultAbandonDespawnMillis() {
        return catapultAbandonDespawnMillis;
    }

    public double getCatapultThrowSpeedMin() {
        return catapultThrowSpeedMin;
    }

    public double getCatapultThrowSpeedMax() {
        return catapultThrowSpeedMax;
    }

    public double getCatapultArcBoost() {
        return catapultArcBoost;
    }

    public int getCatapultMaxRangeBlocks() {
        return catapultMaxRangeBlocks;
    }

    public int getCatapultPreviewDots() {
        return catapultPreviewDots;
    }

    public int getCatapultCooldownMillis() {
        return catapultCooldownMillis;
    }

    public int getCatapultExplosiveFuseTicks() {
        return catapultExplosiveFuseTicks;
    }

    public int getCatapultExplosiveThrowCooldownMillis() {
        return catapultExplosiveThrowCooldownMillis;
    }

    public double getCatapultExplosiveThrowSpeed() {
        return catapultExplosiveThrowSpeed;
    }

    public boolean isCatapultExplosiveThrowConsume() {
        return catapultExplosiveThrowConsume;
    }

    public Optional<CatapultExplosiveDefinition> catapultExplosive(int tier) {
        return Optional.ofNullable(catapultExplosives.get(Math.max(1, Math.min(5, tier))));
    }

    public Map<Integer, CatapultExplosiveDefinition> catapultExplosives() {
        return Collections.unmodifiableMap(catapultExplosives);
    }

    public int getRepairWandChargePerCrystal() {
        return repairWandChargePerCrystal;
    }

    public int getRepairWandRadius() {
        return repairWandRadius;
    }

    public int getRepairWandCooldownMillis() {
        return repairWandCooldownMillis;
    }

    public Optional<RepairWandDefinition> repairWand(int tier) {
        return Optional.ofNullable(repairWands.get(Math.max(1, Math.min(5, tier))));
    }

    public int getRepairWandMaxCharges(int tier) {
        return repairWand(tier).map(RepairWandDefinition::maxCharges).orElse(1000);
    }

    /** @deprecated use {@link #getRepairWandMaxCharges(int)} */
    @Deprecated
    public int getRepairWandMaxCharges() {
        return getRepairWandMaxCharges(1);
    }

    private static Set<Material> readMaterials(ConfigurationSection section) {
        Set<Material> materials = EnumSet.noneOf(Material.class);
        materials.addAll(readMaterialsOrdered(section));
        return materials;
    }

    private static List<Material> readMaterialsOrdered(ConfigurationSection section) {
        LinkedHashSet<Material> materials = new LinkedHashSet<>();
        for (String raw : section.getStringList("materials")) {
            Material material = Material.matchMaterial(raw);
            if (material != null && material.isBlock()) {
                materials.add(material);
            }
        }
        return new ArrayList<>(materials);
    }

    /** Ordered category -> tier entries for the siege guide book. */
    public Map<String, List<DefenseTierEntry>> defenseCatalog() {
        return Collections.unmodifiableMap(defenseCatalog);
    }

    public List<DefenseTierEntry> defenseTiers(String category) {
        return defenseCatalog.getOrDefault(category.toLowerCase(Locale.ROOT), List.of());
    }

    public Optional<DefenseTierEntry> defenseTier(String category, int tier) {
        return defenseTiers(category).stream().filter(e -> e.tier() == tier).findFirst();
    }

    public int radiusFor(CoreTier tier, int members) {
        int[] values = radiusByTier.getOrDefault(tier, new int[]{0, 10, 12, 14, 16});
        int index = Math.max(1, Math.min(members, values.length - 1));
        return values[index];
    }

    /** Crystals/gems/stones/runes required in storage to upgrade TO the given tier. */
    public CoreUpgradeCost upgradeCostTo(CoreTier targetTier) {
        return upgradeCosts.getOrDefault(targetTier.toNumber(),
                new CoreUpgradeCost(CoreUpgradeCost.RUNE_SHARD, Integer.MAX_VALUE));
    }

    public boolean isProgressionEnabled() {
        return progressionEnabled;
    }

    public String getProgressionDefaultLocale() {
        return progressionDefaultLocale;
    }

    public Optional<SiegeProgression.Gate> progressionGate(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(progressionGates.get(id.trim().toLowerCase(Locale.ROOT)));
    }

    public Map<String, SiegeProgression.Gate> progressionGates() {
        return Collections.unmodifiableMap(progressionGates);
    }

    public Optional<CoreUpgradeCost> downedLoot(int tier) {
        return Optional.ofNullable(downedLoot.get(Math.max(1, Math.min(5, tier))));
    }

    public Map<Integer, CoreUpgradeCost> downedLoot() {
        return Collections.unmodifiableMap(downedLoot);
    }

    public int getSupplyMax() {
        return supplyMax;
    }

    public int getSupplyRegenPerSecond() {
        return supplyRegenPerSecond;
    }

    public int getSupplyPickupRefundPercent() {
        return supplyPickupRefundPercent;
    }

    public int supplyCost(String id) {
        if (id == null || id.isBlank()) {
            return 0;
        }
        return supplyCosts.getOrDefault(id.trim().toLowerCase(Locale.ROOT), 0);
    }

    public Map<String, Integer> supplyCosts() {
        return Collections.unmodifiableMap(supplyCosts);
    }

    public long getRaidDeclareWarmupMillis() {
        return raidDeclareWarmupMillis;
    }

    public long getRaidMaxOnlineMillis() {
        return raidMaxOnlineMillis;
    }

    public long getRaidMaxOfflineMillis() {
        return raidMaxOfflineMillis;
    }

    public long getRaidIdleOnlineMillis() {
        return raidIdleOnlineMillis;
    }

    public long getRaidIdleOfflineMillis() {
        return raidIdleOfflineMillis;
    }

    public double getRaidOfflineHpMultiplier() {
        return raidOfflineHpMultiplier;
    }

    public long getRaidRebuildCooldownMillis() {
        return raidRebuildCooldownMillis;
    }

    public long getRaidDownedMillis(int tier) {
        return raidDownedMillisByTier.getOrDefault(Math.max(1, Math.min(5, tier)), 240_000L);
    }

    public double getRaidFlagOperateRange() {
        return raidFlagOperateRange;
    }

    public int getRaidFlagVanillaFistDamage() {
        return raidFlagVanillaFistDamage;
    }

    public int getRaidFlagVanillaDamage(String band) {
        if (band == null || band.isBlank()) {
            return raidFlagVanillaFistDamage;
        }
        return raidFlagVanillaDamageByBand.getOrDefault(band.trim().toLowerCase(Locale.ROOT),
                raidFlagVanillaFistDamage);
    }

    public double getRaidFlagHpPerOnlineDefender() {
        return raidFlagHpPerOnlineDefender;
    }

    public int getRaidFlagMaxDefenders() {
        return raidFlagMaxDefenders;
    }

    public boolean isRaidFlagHpRecountOnActive() {
        return raidFlagHpRecountOnActive;
    }

    public Optional<RaidFlagTier> raidFlagTier(int tier) {
        return Optional.ofNullable(raidFlagTiers.get(Math.max(1, Math.min(5, tier))));
    }

    public Map<Integer, RaidFlagTier> raidFlagTiers() {
        return Collections.unmodifiableMap(raidFlagTiers);
    }

    /** @deprecated use {@link #upgradeCostTo(CoreTier)} */
    @Deprecated
    public int getUpgradeCrystalCost(CoreTier targetTier) {
        CoreUpgradeCost cost = upgradeCostTo(targetTier);
        return cost.isCrystal() ? cost.amount() : cost.amount();
    }

    public boolean isManaCrystal(ItemStack item) {
        return matchesManaItem(item, crystalMaterial, crystalModelData, "rune_shard", "mana_crystal");
    }

    public boolean isManaGem(ItemStack item) {
        return matchesManaItem(item, gemMaterial, gemModelData, "rune_seal", "mana_gem", "mana_orb");
    }

    /** @deprecated use {@link #isManaGem(ItemStack)} */
    @Deprecated
    public boolean isManaOrb(ItemStack item) {
        return isManaGem(item);
    }

    public boolean isManaStone(ItemStack item) {
        return matchesManaItem(item, stoneMaterial, stoneModelData, "rune_glyph", "mana_stone");
    }

    public boolean isManaRune(ItemStack item) {
        return matchesManaItem(item, runeMaterial, runeModelData, "elder_rune", "mana_rune");
    }

    private boolean matchesManaItem(ItemStack item, Material material, int modelData, String... ids) {
        if (item == null || item.getType().isAir() || item.getType() != material || !item.hasItemMeta()) {
            return false;
        }
        var meta = item.getItemMeta();
        if (meta == null) {
            return false;
        }
        String kind = meta.getPersistentDataContainer().get(
                SiegeItems.Keys.SIEGE_ITEM_KIND, org.bukkit.persistence.PersistentDataType.STRING);
        String itemId = meta.getPersistentDataContainer().get(
                SiegeItems.Keys.SIEGE_ITEM_ID, org.bukkit.persistence.PersistentDataType.STRING);
        if ("crystal".equals(kind) && itemId != null) {
            for (String id : ids) {
                if (id.equals(itemId)) {
                    return true;
                }
            }
        }
        if (modelData <= 0) {
            return false;
        }
        return meta.hasCustomModelData() && meta.getCustomModelData() == modelData;
    }

    public int getCrystalWandCharge() {
        return crystalWandCharge;
    }

    public int getCrystalCraftUses() {
        return crystalCraftUses;
    }

    public Material getGemMaterial() {
        return gemMaterial;
    }

    public int getGemModelData() {
        return gemModelData;
    }

    public String getGemDisplayName() {
        return gemDisplayName;
    }

    public int getGemWandCharge() {
        return gemWandCharge;
    }

    public int getGemCraftUses() {
        return gemCraftUses;
    }

    /** @deprecated use {@link #getGemMaterial()} */
    @Deprecated
    public Material getOrbMaterial() {
        return gemMaterial;
    }

    /** @deprecated use {@link #getGemModelData()} */
    @Deprecated
    public int getOrbModelData() {
        return gemModelData;
    }

    /** @deprecated use {@link #getGemDisplayName()} */
    @Deprecated
    public String getOrbDisplayName() {
        return gemDisplayName;
    }

    /** @deprecated use {@link #getGemWandCharge()} */
    @Deprecated
    public int getOrbWandCharge() {
        return gemWandCharge;
    }

    public Material getStoneMaterial() {
        return stoneMaterial;
    }

    public int getStoneModelData() {
        return stoneModelData;
    }

    public String getStoneDisplayName() {
        return stoneDisplayName;
    }

    public int getStoneWandCharge() {
        return stoneWandCharge;
    }

    public int getStoneCraftUses() {
        return stoneCraftUses;
    }

    public Material getRuneMaterial() {
        return runeMaterial;
    }

    public int getRuneModelData() {
        return runeModelData;
    }

    public String getRuneDisplayName() {
        return runeDisplayName;
    }

    public int getRuneWandCharge() {
        return runeWandCharge;
    }

    public int getRuneCraftUses() {
        return runeCraftUses;
    }

    public Optional<DefenseRule> defenseRule(Material material) {
        if (material == null || material.isAir() || !material.isBlock()) {
            return Optional.empty();
        }
        // Beds in claims are sealed for outsiders (no HP pool — cannot be siege-broken).
        if (Tag.BEDS.isTagged(material)) {
            return Optional.empty();
        }
        // Bedrock / barrier / portals never enter the soft-HP pool.
        if (isWorldIndestructible(material)) {
            return Optional.empty();
        }
        DefenseRule specific = defenseByMaterial.get(material);
        if (specific != null) {
            return Optional.of(specific);
        }
        return Optional.ofNullable(softDefaultRule);
    }

    /**
     * Blocks that siege weapons must never damage or break (bedrock, barriers, portals, fluids, etc.).
     * Obsidian / crying obsidian are breakable soft blocks (hardness-based HP).
     */
    public boolean isWorldIndestructible(Material material) {
        if (material == null) {
            return true;
        }
        if (material == Material.BEDROCK
                || material == Material.BARRIER
                || material == Material.COMMAND_BLOCK
                || material == Material.CHAIN_COMMAND_BLOCK
                || material == Material.REPEATING_COMMAND_BLOCK
                || material == Material.STRUCTURE_BLOCK
                || material == Material.STRUCTURE_VOID
                || material == Material.END_PORTAL
                || material == Material.END_PORTAL_FRAME
                || material == Material.NETHER_PORTAL
                || material == Material.LIGHT) {
            return true;
        }
        // Fluids — water / lava / bubble columns must never be smashed by siege tools.
        if (material == Material.WATER
                || material == Material.LAVA
                || material == Material.BUBBLE_COLUMN) {
            return true;
        }
        // Any other non-solid fluid-like block (safety net for future fluid materials).
        if (material.isBlock() && !material.isSolid() && isFluidLike(material)) {
            return true;
        }
        try {
            return material.getHardness() < 0f;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static boolean isFluidLike(Material material) {
        String name = material.name();
        return name.contains("WATER")
                || name.contains("LAVA")
                || name.equals("BUBBLE_COLUMN");
    }

    public Optional<DefenseRule> protectionRule(String blockId) {
        if (blockId == null || blockId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(protectionByBlockId.get(blockId.toLowerCase(Locale.ROOT)));
    }

    public Optional<ProtectionTier> protectionTier(int tier) {
        return Optional.ofNullable(protectionByTier.get(tier));
    }

    public Optional<ProtectionTier> protectionTierByBlockId(String blockId) {
        if (blockId == null) {
            return Optional.empty();
        }
        String id = decoParentBlockId(blockId.toLowerCase(Locale.ROOT));
        return protectionByTier.values().stream().filter(p -> p.blockId().equals(id)).findFirst();
    }

    /**
     * Map deco shapes ({@code _slab}, {@code _stairs_n}) back to the full reinforce id
     * used in {@code siege.yml} protection tiers.
     */
    public static String decoParentBlockId(String blockId) {
        if (blockId == null || blockId.isBlank()) {
            return blockId;
        }
        String id = blockId.toLowerCase(Locale.ROOT);
        if (id.endsWith("_slab")) {
            return id.substring(0, id.length() - 5);
        }
        if (id.length() > 9 && id.matches(".*_stairs_[nesw]")) {
            return id.substring(0, id.length() - 9);
        }
        if (id.endsWith("_stairs")) {
            return id.substring(0, id.length() - 7);
        }
        return id;
    }

    public Map<Integer, ProtectionTier> protectionTiers() {
        return Collections.unmodifiableMap(protectionByTier);
    }

    public List<ProtectionTier> protectionTiersInGroup(int group) {
        return protectionByTier.values().stream().filter(p -> p.group() == group).toList();
    }

    public boolean isProtectionBlockId(String blockId) {
        return blockId != null && protectionByBlockId.containsKey(blockId.toLowerCase(Locale.ROOT));
    }

    /** True for claim blocks outsiders cannot break at all (beds). */
    public boolean isMemberOnlyUnbreakable(Material material) {
        return material != null && Tag.BEDS.isTagged(material);
    }

    /** Soft/default rule used for Protected blocks with no explicit defense entry. */
    public DefenseRule softDefaultRule() {
        return softDefaultRule;
    }

    public boolean isExplicitDefense(Material material) {
        return defenseByMaterial.containsKey(material)
                && !"soft".equals(defenseByMaterial.get(material).category())
                && !"openings".equals(defenseByMaterial.get(material).category());
    }

    public SiegeToolDefinition tool(SiegeToolType type) {
        return toolDefinitions.get(type);
    }

    public boolean isGuardsEnabled() {
        return guardsEnabled;
    }

    public double getGuardMaxHp() {
        return guardMaxHp;
    }

    public double getGuardAggroRange() {
        return guardAggroRange;
    }

    public double getGuardMeleeDamage() {
        return guardMeleeDamage;
    }

    public double getGuardRangedDamage() {
        return guardRangedDamage;
    }

    public int getGuardAttackCooldownTicks() {
        return guardAttackCooldownTicks;
    }

    public double getGuardRegenPerSecond() {
        return guardRegenPerSecond;
    }

    public int getGuardRespawnSeconds() {
        return guardRespawnSeconds;
    }

    public int getGuardRaidRespawnSeconds() {
        return guardRaidRespawnSeconds;
    }

    public int getGuardStuckTicks() {
        return guardStuckTicks;
    }

    public int getGuardCap(int tier) {
        return guardCapsByTier.getOrDefault(Math.max(1, Math.min(5, tier)), 1);
    }

    public Material getHireTokenMaterial() {
        return hireTokenMaterial;
    }

    public int getHireTokenModelData() {
        return hireTokenModelData;
    }

    public String getHireTokenDisplayName() {
        return hireTokenDisplayName;
    }

    public int getExplosiveRadius() {
        return explosiveRadius;
    }

    public boolean isExplosiveConsume() {
        return explosiveConsume;
    }

    public int getExplosiveDamagePerBlast() {
        return explosiveDamagePerBlast;
    }

    public int getMaxMembers() {
        return maxMembers;
    }

    public long getOfflineBufferMillis() {
        return offlineBufferMillis;
    }

    public long getDeconstructSafeMillis() {
        return deconstructSafeMillis;
    }

    /** Raid ends if no Protected-block / core damage for this long (while not DOWNED). */
    public long getRaidIdleMillis() {
        return raidIdleMillis;
    }

    public long getCrystalConsumeMillis() {
        return crystalConsumeMillis;
    }

    public int getCoreMineMillis() {
        return coreMineMillis;
    }

    /**
     * Dig time in ms: {@code coreSeconds[coreTier] / (speedPercent / 100)}.
     * Cores T1→T5 = 10s→20s. Breakers T1→T5 = 100%→200% speed.
     */
    public int getCoreMineMillis(int breakerTier, int coreTier) {
        int core = Math.max(1, Math.min(5, coreTier));
        int baseMs = coreMineMillisByTier.getOrDefault(core, coreMineMillis * core);
        int speed = coreBreaker(breakerTier).map(CoreBreakerDefinition::speedPercent).orElse(100);
        speed = Math.max(50, Math.min(500, speed));
        long ms = Math.round(baseMs * 100.0 / speed);
        return (int) Math.max(1000L, ms);
    }

    public int getCoreBaseMineMillis(int coreTier) {
        int core = Math.max(1, Math.min(5, coreTier));
        return coreMineMillisByTier.getOrDefault(core, coreMineMillis * core);
    }

    public Optional<CoreBreakerDefinition> coreBreaker(int tier) {
        return Optional.ofNullable(coreBreakers.get(Math.max(1, Math.min(5, tier))));
    }

    public Map<Integer, CoreBreakerDefinition> coreBreakers() {
        return Collections.unmodifiableMap(coreBreakers);
    }

    public long getCoreDownedMillis() {
        return coreDownedMillis;
    }

    public long getPerimeterDisplayTicks() {
        return perimeterDisplayTicks;
    }

    public int getStorageInventorySize() {
        return storageInventorySize;
    }

    public int getMinutesPerCrystal() {
        return minutesPerCrystal;
    }

    public Instrument getCoreInstrument() {
        return coreInstrument;
    }

    public int getCoreNote() {
        return coreNote;
    }

    public int getCoreNoteForTier(CoreTier tier) {
        int configured = config.getInt("core.block.tier-notes." + tier.toNumber(), tier.blockNote());
        return Math.max(0, Math.min(24, configured));
    }

    public int getCoreNoteFor(CoreTier tier, CoreState state) {
        if (state == CoreState.DECAYED || state == CoreState.DOWNED) {
            int decayNote = config.getInt(
                    "core.block.decayed-tier-notes." + tier.toNumber(),
                    getCoreNoteForTier(tier) + 5
            );
            return Math.max(0, Math.min(24, decayNote));
        }
        return getCoreNoteForTier(tier);
    }

    public int getCoreLightLevel() {
        return coreLightLevel;
    }

    /** When true, Castle Cores need a clear vertical shaft to the sky. */
    public boolean isCoreOpenSkyRequired() {
        return coreOpenSkyRequired;
    }

    /** Chebyshev radius around the core for the sky shaft (1 = 3×3). */
    public int getCoreOpenSkyRadius() {
        return coreOpenSkyRadius;
    }

    /** Footprint edge length of the open-sky shaft (radius 1 → 3). */
    public int getCoreOpenSkySize() {
        return coreOpenSkyRadius * 2 + 1;
    }

    public boolean isCoreBeaconEnabled() {
        return coreBeaconEnabled;
    }

    /** Tall BlockDisplay glass/light column (glow-stick). */
    public boolean isCoreDisplayBeam() {
        return coreDisplayBeam;
    }

    /** Legacy fake beacon packets. */
    public boolean isCoreClientBeacon() {
        return coreClientBeacon && !coreDisplayBeam;
    }

    /** @deprecated use {@link #isCoreDisplayBeam()} */
    public boolean isCoreTowerBeam() {
        return coreDisplayBeam;
    }

    /** @deprecated use {@link #isCoreDisplayBeam()} */
    public boolean isCoreVanillaBeam() {
        return coreDisplayBeam || coreClientBeacon;
    }

    public float getCoreDisplaySpinDegrees() {
        return coreDisplaySpinDegrees;
    }

    public float getCoreDisplayScaleXZ() {
        return coreDisplayScaleXZ;
    }

    public float getCoreDisplayScaleY() {
        return coreDisplayScaleY;
    }

    public boolean isCoreDisplayToMaxHeight() {
        return coreDisplayToMaxHeight;
    }

    public float getCoreTowerSpinDegrees() {
        return coreDisplaySpinDegrees;
    }

    public float getCoreTowerScaleXZ() {
        return coreDisplayScaleXZ;
    }

    public float getCoreTowerScaleY() {
        return coreDisplayScaleY;
    }

    public long getCoreBeamPeriodTicks() {
        return coreBeamPeriodTicks;
    }

    public int getCoreBeamHeight() {
        return coreBeamHeight;
    }

    public double getCoreBeamStep() {
        return coreBeamStep;
    }

    public float getCoreBeamParticleSize() {
        return coreBeamParticleSize;
    }

    public Color getCoreBeamColor(CoreTier tier) {
        CoreTier key = tier == null ? CoreTier.TIER1 : tier;
        return coreBeamColorByTier.getOrDefault(key, Color.WHITE);
    }

    public Color getCoreBeamDownedColor() {
        return coreBeamDownedColor;
    }

    public Material getCoreItemMaterial() {
        return coreItemMaterial;
    }

    public int getCoreItemModelData() {
        return coreItemModelData;
    }

    public String getCoreItemName() {
        return coreItemName;
    }

    public Material getCrystalMaterial() {
        return crystalMaterial;
    }

    public int getCrystalModelData() {
        return crystalModelData;
    }

    public String getCrystalDisplayName() {
        return crystalDisplayName;
    }

    private void registerTool(
            ConfigurationSection root,
            String key,
            SiegeToolType type,
            Material defaultMaterial,
            int defaultModelData,
            String defaultName
    ) {
        ConfigurationSection section = root.getConfigurationSection(key);
        // Missing keys (old live siege.yml) still register with built-in defaults.
        toolDefinitions.put(type, new SiegeToolDefinition(
                type,
                material(section == null ? defaultMaterial.name() : section.getString("material", defaultMaterial.name()),
                        defaultMaterial),
                section == null ? defaultModelData : section.getInt("custom-model-data", defaultModelData),
                color(section == null ? defaultName : section.getString("display-name", defaultName))
        ));
    }

    private static long seconds(long value) {
        return Math.max(1L, value) * 1000L;
    }

    private static String color(String input) {
        return ChatColor.translateAlternateColorCodes('&', input == null ? "" : input);
    }

    private static ConfigurationSection firstSection(FileConfiguration config, String... paths) {
        if (config == null || paths == null) {
            return null;
        }
        for (String path : paths) {
            if (path == null || path.isBlank()) {
                continue;
            }
            ConfigurationSection section = config.getConfigurationSection(path);
            if (section != null) {
                return section;
            }
        }
        return null;
    }

    private static Material material(String raw, Material fallback) {
        Material material = Material.matchMaterial(raw);
        return material == null ? fallback : material;
    }

    /** Parses {@code RRGGBB} or {@code #RRGGBB}. */
    private static Color rgb(String raw, Color fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String token = raw.trim();
        if (token.startsWith("#")) {
            token = token.substring(1);
        }
        if (token.length() != 6) {
            return fallback;
        }
        try {
            int value = Integer.parseInt(token, 16);
            return Color.fromRGB((value >> 16) & 0xFF, (value >> 8) & 0xFF, value & 0xFF);
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
