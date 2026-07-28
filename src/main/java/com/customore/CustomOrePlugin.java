package com.customore;

import com.customore.command.OreCommand;
import com.customore.listener.DigPacketListener;
import com.customore.listener.OreListener;
import com.customore.ore.HostBlockSync;
import com.customore.ore.OreLightService;
import com.customore.ore.OreManager;
import com.customore.ore.OreMiningService;
import com.customore.ore.OreTracker;
import com.customore.ore.RunestoneDisplayService;
import com.customore.pack.PackListener;
import com.customore.pack.ResourcePackService;
import com.customore.recipe.CustomRecipeService;
import com.customore.siege.CoreMiningService;
import com.customore.siege.SiegeRaidFlagService;
import com.customore.siege.SiegeBoomstickService;
import com.customore.siege.SiegeCatapultExplosiveService;
import com.customore.siege.SiegeConfig;
import com.customore.siege.SiegeItems;
import com.customore.siege.SiegeListener;
import com.customore.siege.SiegeAliasCommand;
import com.customore.siege.SiegeLocale;
import com.customore.siege.SiegeService;
import com.customore.siege.SiegeStorage;
import com.customore.siege.SiegeSupplyService;
import com.customore.siege.guard.CastleGuardService;
import com.customore.siege.guard.GuardListener;
import com.customore.siege.guard.HireTokenListener;
import com.customore.world.OreGenerator;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

public final class CustomOrePlugin extends JavaPlugin {

    private OreManager oreManager;
    private ResourcePackService resourcePackService;
    private OreMiningService miningService;
    private OreGenerator oreGenerator;
    private HostBlockSync hostBlockSync;
    private OreLightService lightService;
    private RunestoneDisplayService runestoneDisplayService;
    private SiegeConfig siegeConfig;
    private SiegeItems siegeItems;
    private SiegeStorage siegeStorage;
    private SiegeService siegeService;
    private SiegeSupplyService siegeSupplyService;
    private SiegeListener siegeListener;
    private CustomRecipeService customRecipeService;
    private CoreMiningService coreMiningService;
    private SiegeRaidFlagService siegeRaidFlagService;
    private SiegeLocale siegeLocale;
    private CastleGuardService castleGuardService;

    @Override
    public void onEnable() {
        getLogger().info("CustomOre Siege 0.1.0-alpha");
        saveDefaultConfig();
        saveResourceIfAbsent("blocks.yml");
        saveResourceIfAbsent("siege.yml");
        saveResourceIfAbsent("recipes.yml");
        OreTracker.init(this);

        this.oreManager = new OreManager(this);
        this.oreManager.load();

        this.resourcePackService = new ResourcePackService(this);
        this.resourcePackService.start();

        this.miningService = new OreMiningService(this);
        this.miningService.start();

        this.hostBlockSync = new HostBlockSync(this);
        this.hostBlockSync.start();

        this.lightService = new OreLightService(this);
        this.runestoneDisplayService = new RunestoneDisplayService(this);
        this.runestoneDisplayService.start();
        this.siegeConfig = new SiegeConfig(this);
        this.siegeLocale = new SiegeLocale(this);
        this.siegeItems = new SiegeItems(this, siegeConfig);
        this.siegeStorage = new SiegeStorage(this);
        this.siegeService = new SiegeService(this, siegeConfig, siegeStorage, siegeItems);
        this.siegeRaidFlagService = new SiegeRaidFlagService(this, siegeService);
        this.siegeService.setRaidFlagService(siegeRaidFlagService);
        this.siegeSupplyService = new SiegeSupplyService(this, siegeConfig, siegeItems);
        this.siegeSupplyService.start();
        this.siegeService.start();
        this.siegeRaidFlagService.start();
        this.coreMiningService = new CoreMiningService(this);
        this.coreMiningService.start();

        PacketEvents.getAPI().getEventManager().registerListener(
                new DigPacketListener(this),
                PacketListenerPriority.HIGH
        );

        Bukkit.getWorlds().forEach(world -> {
            for (org.bukkit.Chunk chunk : world.getLoadedChunks()) {
                OreTracker.loadChunk(chunk);
                runestoneDisplayService.ensureChunkVisuals(chunk);
            }
        });

        this.oreGenerator = new OreGenerator(this);

        this.siegeListener = new SiegeListener(this, siegeService);
        Bukkit.getPluginManager().registerEvents(siegeListener, this);
        Bukkit.getPluginManager().registerEvents(siegeRaidFlagService, this);
        Bukkit.getPluginManager().registerEvents(siegeListener.getPlacementPreviewService(), this);
        SiegeBoomstickService boomstick = new SiegeBoomstickService(
                this, siegeService, siegeListener.getStuckExplosiveFuse());
        boomstick.setCastleGateService(siegeListener.getCastleGateService());
        siegeListener.getCastleGateService().setBoomstickService(boomstick);
        siegeListener.getCatapultExplosiveService().setCastleGateService(siegeListener.getCastleGateService());
        siegeListener.getCastleGateService().setCatapultExplosiveService(
                siegeListener.getCatapultExplosiveService());
        siegeListener.getSapperChargeService().setCastleGateService(siegeListener.getCastleGateService());
        Bukkit.getPluginManager().registerEvents(boomstick, this);
        Bukkit.getPluginManager().registerEvents(siegeListener.getCatapultExplosiveService(), this);
        Bukkit.getPluginManager().registerEvents(siegeListener.getCatapultService(), this);
        Bukkit.getPluginManager().registerEvents(siegeListener.getLargeBatteringRamService(), this);
        Bukkit.getPluginManager().registerEvents(new OreListener(this), this);
        Bukkit.getPluginManager().registerEvents(oreGenerator, this);
        Bukkit.getPluginManager().registerEvents(new PackListener(this), this);

        this.customRecipeService = new CustomRecipeService(this, siegeService);
        this.customRecipeService.start();

        Bukkit.getPluginManager().registerEvents(new HireTokenListener(this), this);
        tryHookCitizens();

        tryHookWorldEdit();

        OreCommand command = new OreCommand(this);
        getCommand("csi").setExecutor(command);
        getCommand("csi").setTabCompleter(command);
        SiegeAliasCommand aliases = new SiegeAliasCommand(this);
        for (String commandName : new String[]{"siege", "ally", "join", "leavekeep", "supply", "alphakit", "raidinfo", "lang"}) {
            getCommand(commandName).setExecutor(aliases);
            getCommand(commandName).setTabCompleter(aliases);
        }

        getLogger().info("CustomOrePlugin enabled with "
                + oreManager.getOres().size() + " ore(s) and "
                + oreManager.getBlocks().size() + " block(s).");
    }

    @Override
    public void onDisable() {
        try {
            Class.forName("com.customore.worldedit.WorldEditIntegration")
                    .getMethod("unregister")
                    .invoke(null);
        } catch (Throwable ignored) {
            // WorldEdit not present / never hooked.
        }
        if (customRecipeService != null) {
            customRecipeService.stop();
        }
        if (coreMiningService != null) {
            coreMiningService.stop();
        }
        if (hostBlockSync != null) {
            hostBlockSync.stop();
        }
        if (miningService != null) {
            miningService.stop();
        }
        if (resourcePackService != null) {
            resourcePackService.stop();
        }
        if (siegeListener != null) {
            siegeListener.getPlacementPreviewService().stop();
            siegeListener.clearDeployedRams();
            siegeListener.getCastleGateService().shutdown();
            siegeListener.getBoilingOilService().shutdown();
            siegeListener.getBindingTableService().shutdown();
        }
        if (siegeService != null) {
            siegeService.stop();
        }
        if (siegeRaidFlagService != null) {
            siegeRaidFlagService.stop();
        }
        if (siegeSupplyService != null) {
            siegeSupplyService.stop();
        }
        if (castleGuardService != null) {
            castleGuardService.stop();
        }
        getLogger().info("CustomOrePlugin disabled.");
    }

    /**
     * Soft-depend: Castle Guards only load when Citizens is installed.
     */
    private void tryHookCitizens() {
        if (getServer().getPluginManager().getPlugin("Citizens") == null) {
            getLogger().info("Citizens not found — Castle Guards hire/spawn disabled.");
            return;
        }
        try {
            this.castleGuardService = new CastleGuardService(this, siegeService);
            this.castleGuardService.start();
            siegeService.setCastleGuardService(castleGuardService);
            Bukkit.getPluginManager().registerEvents(new GuardListener(this, castleGuardService), this);
        } catch (Throwable t) {
            this.castleGuardService = null;
            getLogger().warning("Citizens detected but Castle Guards failed to enable: " + t.getMessage());
        }
    }

    /**
     * Soft-depend: only loads WorldEdit classes when WE/FAWE is installed.
     */
    private void tryHookWorldEdit() {
        if (getServer().getPluginManager().getPlugin("WorldEdit") == null
                && getServer().getPluginManager().getPlugin("FastAsyncWorldEdit") == null) {
            return;
        }
        try {
            Class.forName("com.sk89q.worldedit.WorldEdit");
            Class.forName("com.customore.worldedit.WorldEditIntegration")
                    .getMethod("register", CustomOrePlugin.class)
                    .invoke(null, this);
        } catch (Throwable t) {
            getLogger().warning("WorldEdit detected but custom-block hook failed: " + t.getMessage());
        }
    }

    public void reload() {
        reloadConfig();
        oreManager.load();
        if (oreGenerator != null) {
            oreGenerator.refreshOreList();
        }
        if (siegeConfig != null) {
            siegeConfig.reload();
        }
        if (customRecipeService != null) {
            customRecipeService.reload();
        }
        if (lightService != null) {
            lightService.refreshGlowFlag();
        }
        if (resourcePackService != null) {
            resourcePackService.stop();
            resourcePackService.start();
        }
        if (siegeService != null) {
            siegeService.load();
        }
        if (castleGuardService != null) {
            castleGuardService.stop();
            castleGuardService.start();
        }
    }

    public OreManager getOreManager() {
        return oreManager;
    }

    public ResourcePackService getResourcePackService() {
        return resourcePackService;
    }

    public OreMiningService getMiningService() {
        return miningService;
    }

    public OreGenerator getOreGenerator() {
        return oreGenerator;
    }

    public HostBlockSync getHostBlockSync() {
        return hostBlockSync;
    }

    public OreLightService getLightService() {
        return lightService;
    }

    public RunestoneDisplayService getRunestoneDisplayService() {
        return runestoneDisplayService;
    }

    public SiegeService getSiegeService() {
        return siegeService;
    }

    public SiegeRaidFlagService getSiegeRaidFlagService() {
        return siegeRaidFlagService;
    }

    public SiegeSupplyService getSiegeSupplyService() {
        return siegeSupplyService;
    }

    public SiegeListener getSiegeListener() {
        return siegeListener;
    }

    public SiegeItems getSiegeItems() {
        return siegeItems;
    }

    public SiegeConfig getSiegeConfig() {
        return siegeConfig;
    }

    public SiegeLocale getSiegeLocale() {
        return siegeLocale;
    }

    public CustomRecipeService getCustomRecipeService() {
        return customRecipeService;
    }

    public CoreMiningService getCoreMiningService() {
        return coreMiningService;
    }

    public CastleGuardService getCastleGuardService() {
        return castleGuardService;
    }

    public java.io.File getPluginJarFile() {
        return getFile();
    }

    /**
     * Copies a jar resource into the plugin data folder only when missing.
     * Avoids Bukkit's noisy WARN from {@link #saveResource(String, boolean)} when the file exists.
     */
    public void saveResourceIfAbsent(String path) {
        java.io.File out = new java.io.File(getDataFolder(), path);
        if (out.exists()) {
            return;
        }
        saveResource(path, false);
    }

    /** @deprecated use {@link #getHostBlockSync()} */
    @Deprecated
    public HostBlockSync getNoteBlockSync() {
        return hostBlockSync;
    }
}
