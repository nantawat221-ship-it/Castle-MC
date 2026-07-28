package com.customore.siege;

import com.customore.CustomOrePlugin;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.util.Transformation;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Placeable Binding Mark Station — claim furniture for reinforce binding.
 */
public final class BindingMarkStationService implements Listener {

    public static final class DeployedStation {
        final UUID id;
        final UUID ownerId;
        final UUID claimId;
        final Location baseLoc;
        final float facingYaw;
        UUID displayId;
        UUID hitboxId;

        DeployedStation(UUID id, UUID ownerId, UUID claimId, Location baseLoc, float facingYaw) {
            this.id = id;
            this.ownerId = ownerId;
            this.claimId = claimId;
            this.baseLoc = baseLoc;
            this.facingYaw = facingYaw;
        }
    }

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final BindingMarkStationMenu menu;
    private final Map<UUID, DeployedStation> byDisplay = new ConcurrentHashMap<>();
    private final Map<UUID, DeployedStation> byHitbox = new ConcurrentHashMap<>();
    private final List<DeployedStation> deployed = new ArrayList<>();
    private final Map<UUID, Long> plantCooldown = new ConcurrentHashMap<>();
    private final File dataFile;

    public BindingMarkStationService(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
        this.menu = new BindingMarkStationMenu(siegeService);
        this.dataFile = new File(plugin.getDataFolder(), "binding-stations.yml");
    }

    public BindingMarkStationMenu getMenu() {
        return menu;
    }

    public void start() {
        load();
    }

    public void shutdown() {
        save();
        clearEntitiesOnly();
        plantCooldown.clear();
    }

    public Optional<String> plantDenyReason(Player player, Block floor) {
        if (!siegeService.getConfig().isBindingTableEnabled()) {
            return Optional.of("Binding Mark Station is disabled.");
        }
        if (player == null || floor == null) {
            return Optional.of("Invalid plant.");
        }
        long now = System.currentTimeMillis();
        Long cd = plantCooldown.get(player.getUniqueId());
        if (cd != null && cd > now) {
            return Optional.of("Station plant cooldown · " + ((cd - now + 999) / 1000) + "s");
        }
        Optional<SiegeCore> claimOpt = siegeService.findClaimAt(floor);
        if (claimOpt.isEmpty()) {
            return Optional.of("Plant Binding Mark Station only inside your claim.");
        }
        SiegeCore core = claimOpt.get();
        if (!siegeService.isMember(core, player.getUniqueId())) {
            return Optional.of("Only claim members can plant a Binding Mark Station.");
        }
        if (core.getState() == CoreState.DECAYED) {
            return Optional.of("This claim has decayed.");
        }
        if (siegeService.findCoreBlock(floor).isPresent()) {
            return Optional.of("Cannot plant on the Castle Core.");
        }
        if (!floor.getType().isSolid() || floor.getRelative(0, 1, 0).getType().isSolid()) {
            return Optional.of("Plant on open floor.");
        }
        int max = siegeService.getConfig().getBindingTableMaxPerClaim();
        int count = 0;
        for (DeployedStation s : deployed) {
            if (s.claimId.equals(core.getId())) {
                count++;
            }
        }
        if (count >= max) {
            return Optional.of("Max " + max + " Binding Mark Stations in this claim.");
        }
        Location at = floor.getLocation().add(0.5, 1.0, 0.5);
        for (DeployedStation s : deployed) {
            if (s.baseLoc.getWorld() != null
                    && s.baseLoc.getWorld().equals(at.getWorld())
                    && s.baseLoc.distanceSquared(at) < 1.1) {
                return Optional.of("Too close to another station.");
            }
        }
        return Optional.empty();
    }

    public boolean tryPlant(Player player, Block floor, ItemStack item, EquipmentSlot hand) {
        Optional<String> deny = plantDenyReason(player, floor);
        if (deny.isPresent()) {
            player.sendMessage(ChatColor.RED + deny.get());
            return false;
        }
        if (!siegeService.consumeSupplyForPlant(player, "binding_table")) {
            return false;
        }
        SiegeCore core = siegeService.findClaimAt(floor).orElseThrow();
        float yaw = snapYaw(player.getLocation().getYaw());
        World world = floor.getWorld();
        Location base = floor.getLocation().add(0.5, 1.0, 0.5);
        base.setYaw(yaw);
        base.setPitch(0f);

        ItemStack visual = plantedVisual();
        ItemDisplay display = world.spawn(base, ItemDisplay.class, d -> {
            d.setItemStack(visual);
            d.setBillboard(Display.Billboard.FIXED);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setPersistent(true);
            d.setBrightness(new Display.Brightness(12, 12));
            d.setTransformation(idleTransform(yaw));
        });
        Interaction hitbox = world.spawn(base.clone().add(0, 0.05, 0), Interaction.class, i -> {
            i.setPersistent(true);
            i.setInteractionWidth(1.6f);
            i.setInteractionHeight(1.75f);
            i.setResponsive(true);
        });
        DeployedStation station = new DeployedStation(
                UUID.randomUUID(), player.getUniqueId(), core.getId(), base.clone(), yaw);
        station.displayId = display.getUniqueId();
        station.hitboxId = hitbox.getUniqueId();
        deployed.add(station);
        byDisplay.put(display.getUniqueId(), station);
        byHitbox.put(hitbox.getUniqueId(), station);

        if (siegeService.getConfig().isBindingTableConsumeOnPlace()) {
            consumeOne(player, item, hand);
        }
        int plantCd = siegeService.getConfig().getBindingTablePlantCooldownMillis();
        if (plantCd > 0) {
            plantCooldown.put(player.getUniqueId(), System.currentTimeMillis() + plantCd);
        }
        player.sendMessage(ChatColor.GREEN + "Binding Mark Station planted.");
        save();
        return true;
    }

    public boolean tryOpen(Player player, DeployedStation station) {
        Optional<SiegeCore> claim = siegeService.getCore(station.claimId);
        if (claim.isEmpty()) {
            player.sendMessage(ChatColor.RED + "Claim missing — retrieve the station.");
            return false;
        }
        if (!siegeService.isMember(claim.get(), player.getUniqueId())
                && !player.hasPermission("customore.admin")) {
            player.sendMessage(ChatColor.RED + "Only claim members can use this station.");
            return false;
        }
        menu.open(player, station);
        return true;
    }

    public boolean tryRetrieve(Player player, DeployedStation station) {
        Optional<SiegeCore> claim = siegeService.getCore(station.claimId);
        if (claim.isPresent()
                && !siegeService.isMember(claim.get(), player.getUniqueId())
                && !player.hasPermission("customore.admin")) {
            player.sendMessage(ChatColor.RED + "Only claim members can retrieve this station.");
            return false;
        }
        removeStation(station, player);
        save();
        player.sendMessage(ChatColor.YELLOW + "Binding Mark Station retrieved.");
        return true;
    }

    private void removeStation(DeployedStation station, Player returnTo) {
        Entity display = Bukkit.getEntity(station.displayId);
        if (display != null) {
            display.remove();
        }
        Entity hitbox = Bukkit.getEntity(station.hitboxId);
        if (hitbox != null) {
            hitbox.remove();
        }
        byDisplay.remove(station.displayId);
        byHitbox.remove(station.hitboxId);
        deployed.remove(station);
        if (returnTo != null) {
            ItemStack item = siegeService.getItems().createToolItem(SiegeToolType.BINDING_TABLE);
            Map<Integer, ItemStack> overflow = returnTo.getInventory().addItem(item);
            overflow.values().forEach(left ->
                    returnTo.getWorld().dropItemNaturally(returnTo.getLocation(), left));
            siegeService.refundSupplyForPickup(returnTo, "binding_table");
        }
    }

    private void clearEntitiesOnly() {
        for (DeployedStation s : List.copyOf(deployed)) {
            Entity display = Bukkit.getEntity(s.displayId);
            if (display != null) {
                display.remove();
            }
            Entity hitbox = Bukkit.getEntity(s.hitboxId);
            if (hitbox != null) {
                hitbox.remove();
            }
        }
        byDisplay.clear();
        byHitbox.clear();
        deployed.clear();
    }

    private ItemStack plantedVisual() {
        ItemStack item = new ItemStack(org.bukkit.Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setCustomModelData(siegeService.getConfig().getBindingTablePlantedCmd());
            item.setItemMeta(meta);
        }
        return item;
    }

    private static Transformation idleTransform(float yawDeg) {
        float yaw = (float) Math.toRadians(-yawDeg);
        Quaternionf rot = new Quaternionf().rotateY(yaw);
        // Raise planted model 10/16 block so feet clear the floor.
        return new Transformation(
                new Vector3f(0f, 10f / 16f, 0f),
                rot,
                new Vector3f(1f, 1f, 1f),
                new Quaternionf()
        );
    }

    private static float snapYaw(float yaw) {
        float y = yaw % 360f;
        if (y < 0) {
            y += 360f;
        }
        int cardinal = Math.round(y / 90f) % 4;
        return cardinal * 90f;
    }

    private void consumeOne(Player player, ItemStack item, EquipmentSlot hand) {
        if (item == null) {
            return;
        }
        int amt = item.getAmount() - 1;
        if (amt <= 0) {
            player.getInventory().setItem(hand, null);
        } else {
            item.setAmount(amt);
        }
    }

    private Optional<SiegeToolType> readToolType(ItemStack item) {
        return siegeService.getItems().readToolType(item);
    }

    // —— Persistence ——

    public void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        List<Map<String, Object>> list = new ArrayList<>();
        for (DeployedStation s : deployed) {
            if (s.baseLoc.getWorld() == null) {
                continue;
            }
            java.util.LinkedHashMap<String, Object> row = new java.util.LinkedHashMap<>();
            row.put("id", s.id.toString());
            row.put("owner", s.ownerId.toString());
            row.put("claim", s.claimId.toString());
            row.put("world", s.baseLoc.getWorld().getName());
            row.put("x", s.baseLoc.getX());
            row.put("y", s.baseLoc.getY());
            row.put("z", s.baseLoc.getZ());
            row.put("yaw", s.facingYaw);
            list.add(row);
        }
        yaml.set("stations", list);
        try {
            if (!dataFile.getParentFile().exists()) {
                //noinspection ResultOfMethodCallIgnored
                dataFile.getParentFile().mkdirs();
            }
            yaml.save(dataFile);
        } catch (IOException ex) {
            plugin.getLogger().warning("Failed to save binding-stations.yml: " + ex.getMessage());
        }
    }

    public void load() {
        clearEntitiesOnly();
        if (!dataFile.exists()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(dataFile);
        List<?> raw = yaml.getList("stations");
        if (raw == null) {
            return;
        }
        for (Object entry : raw) {
            if (!(entry instanceof Map<?, ?> map)) {
                continue;
            }
            try {
                UUID id = UUID.fromString(String.valueOf(map.get("id")));
                UUID owner = UUID.fromString(String.valueOf(map.get("owner")));
                UUID claim = UUID.fromString(String.valueOf(map.get("claim")));
                World world = Bukkit.getWorld(String.valueOf(map.get("world")));
                if (world == null) {
                    continue;
                }
                double x = ((Number) map.get("x")).doubleValue();
                double y = ((Number) map.get("y")).doubleValue();
                double z = ((Number) map.get("z")).doubleValue();
                float yaw = ((Number) map.get("yaw")).floatValue();
                Location base = new Location(world, x, y, z, yaw, 0f);
                respawn(id, owner, claim, base, yaw);
            } catch (Exception ex) {
                plugin.getLogger().warning("Skipped bad binding station entry: " + ex.getMessage());
            }
        }
        plugin.getLogger().info("Loaded " + deployed.size() + " Binding Mark Station(s).");
    }

    private void respawn(UUID id, UUID owner, UUID claim, Location base, float yaw) {
        World world = base.getWorld();
        if (world == null) {
            return;
        }
        ItemStack visual = plantedVisual();
        ItemDisplay display = world.spawn(base, ItemDisplay.class, d -> {
            d.setItemStack(visual);
            d.setBillboard(Display.Billboard.FIXED);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setPersistent(true);
            d.setBrightness(new Display.Brightness(12, 12));
            d.setTransformation(idleTransform(yaw));
        });
        Interaction hitbox = world.spawn(base.clone().add(0, 0.05, 0), Interaction.class, i -> {
            i.setPersistent(true);
            i.setInteractionWidth(1.6f);
            i.setInteractionHeight(1.75f);
            i.setResponsive(true);
        });
        DeployedStation station = new DeployedStation(id, owner, claim, base.clone(), yaw);
        station.displayId = display.getUniqueId();
        station.hitboxId = hitbox.getUniqueId();
        deployed.add(station);
        byDisplay.put(display.getUniqueId(), station);
        byHitbox.put(hitbox.getUniqueId(), station);
    }

    // —— Events ——

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Player player = event.getPlayer();
        Action action = event.getAction();
        ItemStack item = player.getInventory().getItemInMainHand();
        Optional<SiegeToolType> tool = readToolType(item);

        // Sneak + left-click retrieve (look-at fallback)
        if (action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK) {
            if (player.isSneaking()) {
                findLookedStation(player, 5.5).ifPresent(s -> {
                    event.setCancelled(true);
                    tryRetrieve(player, s);
                });
            }
            return;
        }

        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        // Ray / look-at open — works when clicking the ItemDisplay visual or from range.
        Optional<DeployedStation> looked = resolveRayTarget(player);
        if (looked.isEmpty()) {
            looked = findLookedStation(player, 5.5);
        }
        if (looked.isPresent()) {
            event.setCancelled(true);
            event.setUseInteractedBlock(Event.Result.DENY);
            event.setUseItemInHand(Event.Result.DENY);
            if (!player.isSneaking()) {
                tryOpen(player, looked.get());
            }
            return;
        }

        // Holding the item = plant on floor, not open.
        if (tool.isPresent() && tool.get() == SiegeToolType.BINDING_TABLE) {
            if (action == Action.RIGHT_CLICK_BLOCK && event.getClickedBlock() != null) {
                event.setCancelled(true);
                event.setUseInteractedBlock(Event.Result.DENY);
                event.setUseItemInHand(Event.Result.DENY);
                Block floor = event.getClickedBlock();
                if (event.getBlockFace() == BlockFace.UP) {
                    tryPlant(player, floor, item, EquipmentSlot.HAND);
                } else {
                    player.sendMessage(ChatColor.RED + "Right-click the top of a floor block.");
                }
            } else if (action == Action.RIGHT_CLICK_AIR) {
                event.setCancelled(true);
                player.sendMessage(ChatColor.YELLOW + "Right-click a claim floor to plant.");
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onHitboxInteractEntity(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        DeployedStation station = resolveEntity(event.getRightClicked());
        if (station == null) {
            return;
        }
        event.setCancelled(true);
        Player player = event.getPlayer();
        if (player.isSneaking()) {
            return;
        }
        tryOpen(player, station);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onHitboxInteract(PlayerInteractAtEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        DeployedStation station = resolveEntity(event.getRightClicked());
        if (station == null) {
            return;
        }
        event.setCancelled(true);
        Player player = event.getPlayer();
        if (player.isSneaking()) {
            return;
        }
        tryOpen(player, station);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHitboxAttack(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player player)) {
            return;
        }
        DeployedStation station = resolveEntity(event.getEntity());
        if (station == null) {
            return;
        }
        event.setCancelled(true);
        if (player.isSneaking()) {
            tryRetrieve(player, station);
        } else {
            player.sendMessage(ChatColor.YELLOW + "Sneak + left-click to retrieve. Right-click to open.");
        }
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (!menu.isMenuInventory(event.getView().getTopInventory())) {
            return;
        }
        menu.handleClick(player, event);
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (!menu.isMenuInventory(event.getView().getTopInventory())) {
            return;
        }
        menu.handleDrag(player, event);
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        if (!menu.isMenuInventory(event.getInventory())) {
            return;
        }
        menu.handleClose(player, event.getInventory());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plantCooldown.remove(event.getPlayer().getUniqueId());
    }

    private DeployedStation resolveEntity(Entity entity) {
        if (entity == null) {
            return null;
        }
        DeployedStation s = byHitbox.get(entity.getUniqueId());
        if (s != null) {
            return s;
        }
        return byDisplay.get(entity.getUniqueId());
    }

    private Optional<DeployedStation> resolveRayTarget(Player player) {
        RayTraceResult trace = player.rayTraceEntities(6, true);
        if (trace == null || trace.getHitEntity() == null) {
            return Optional.empty();
        }
        DeployedStation station = resolveEntity(trace.getHitEntity());
        return Optional.ofNullable(station);
    }

    private Optional<DeployedStation> findLookedStation(Player player, double range) {
        Location eye = player.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        DeployedStation best = null;
        double bestDot = 0.82;
        double rangeSq = range * range;
        for (DeployedStation s : deployed) {
            if (s.baseLoc.getWorld() == null || !s.baseLoc.getWorld().equals(player.getWorld())) {
                continue;
            }
            if (s.baseLoc.distanceSquared(eye) > rangeSq) {
                continue;
            }
            Vector to = s.baseLoc.clone().add(0, 0.55, 0).toVector().subtract(eye.toVector());
            double dist = to.length();
            if (dist < 0.01) {
                continue;
            }
            double dot = to.normalize().dot(dir);
            if (dot > bestDot) {
                bestDot = dot;
                best = s;
            }
        }
        return Optional.ofNullable(best);
    }
}
