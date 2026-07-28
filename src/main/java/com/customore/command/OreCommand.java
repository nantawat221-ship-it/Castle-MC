package com.customore.command;

import com.customore.CustomOrePlugin;
import com.customore.ore.OreDefinition;
import com.customore.siege.SiegeCommand;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

public final class OreCommand implements CommandExecutor, TabCompleter {

    private final CustomOrePlugin plugin;
    private final SiegeCommand siegeCommand;

    public OreCommand(CustomOrePlugin plugin) {
        this.plugin = plugin;
        this.siegeCommand = new SiegeCommand(plugin, plugin.getSiegeService());
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args
    ) {
        if (args.length == 0) {
            if (!sender.hasPermission("customore.give") && !sender.hasPermission("customore.admin")) {
                sender.sendMessage(ChatColor.RED + "No permission. Ask an admin for /op or customore.give");
                return true;
            }
            sendHelp(sender, label);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "reload" -> {
                if (!sender.hasPermission("customore.admin")) {
                    sender.sendMessage(ChatColor.RED + "You need customore.admin (usually /op).");
                    return true;
                }
                plugin.reload();
                sender.sendMessage(ChatColor.GREEN + "CustomOre config reloaded.");
            }
            case "pack" -> {
                if (!sender.hasPermission("customore.give") && !sender.hasPermission("customore.admin")) {
                    sender.sendMessage(ChatColor.RED + "No permission.");
                    return true;
                }
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(ChatColor.RED + "Only players can request the resource pack.");
                    return true;
                }
                sender.sendMessage(ChatColor.YELLOW + "Rebuilding resource pack in the background...");
                boolean started = plugin.getResourcePackService().rebuildPackZipAsync(
                        ignored -> {
                            if (!player.isOnline()) {
                                return;
                            }
                            plugin.getResourcePackService().sendTo(player);
                            player.sendMessage(ChatColor.GREEN + "Resource pack rebuilt and request sent.");
                        },
                        ex -> {
                            if (player.isOnline()) {
                                player.sendMessage(ChatColor.RED
                                        + "Failed to rebuild resource pack: " + ex.getMessage());
                            }
                            plugin.getLogger().warning("Resource pack rebuild failed: " + ex.getMessage());
                            ex.printStackTrace();
                        }
                );
                if (!started) {
                    sender.sendMessage(ChatColor.RED + "A resource pack rebuild is already running.");
                }
            }
            case "list" -> {
                if (!sender.hasPermission("customore.give") && !sender.hasPermission("customore.admin")) {
                    sender.sendMessage(ChatColor.RED + "No permission.");
                    return true;
                }
                sender.sendMessage(ChatColor.AQUA + "Custom ores:");
                for (OreDefinition ore : plugin.getOreManager().getOres().values()) {
                    sender.sendMessage(ChatColor.GRAY + " - " + ChatColor.WHITE + ore.getId()
                            + ChatColor.DARK_GRAY + " [" + ore.stateKey() + "]");
                }
                sender.sendMessage(ChatColor.AQUA + "Custom blocks:");
                for (OreDefinition block : plugin.getOreManager().getBlocks().values()) {
                    sender.sendMessage(ChatColor.GRAY + " - " + ChatColor.WHITE + block.getId()
                            + ChatColor.DARK_GRAY + " [" + block.stateKey() + "]");
                }
            }
            case "give" -> {
                if (!sender.hasPermission("customore.give") && !sender.hasPermission("customore.admin")) {
                    sender.sendMessage(ChatColor.RED + "No permission. Try: /op YourName in the server console");
                    return true;
                }
                handleGive(sender, args);
            }
            case "siege" -> {
                return siegeCommand.handle(sender, label, args);
            }
            case "testworld" -> {
                if (!sender.hasPermission("customore.admin")) {
                    sender.sendMessage(ChatColor.RED + "You need customore.admin (usually /op).");
                    return true;
                }
                handleTestWorld(sender, args);
            }
            case "generate", "gen" -> {
                if (!sender.hasPermission("customore.admin")) {
                    sender.sendMessage(ChatColor.RED + "You need customore.admin (usually /op).");
                    return true;
                }
                handleGenerate(sender, args);
            }
            case "scan" -> {
                if (!sender.hasPermission("customore.admin")) {
                    sender.sendMessage(ChatColor.RED + "You need customore.admin (usually /op).");
                    return true;
                }
                handleScan(sender, args);
            }
            case "find" -> {
                if (!sender.hasPermission("customore.admin")) {
                    sender.sendMessage(ChatColor.RED + "You need customore.admin (usually /op).");
                    return true;
                }
                handleFind(sender, args);
            }
            case "fix" -> {
                if (!sender.hasPermission("customore.admin")) {
                    sender.sendMessage(ChatColor.RED + "You need customore.admin (usually /op).");
                    return true;
                }
                handleFix(sender, args);
            }
            default -> sendHelp(sender, label);
        }
        return true;
    }

    private void handleGive(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(ChatColor.RED + "Usage: /csi give <id> [player] [amount] [drop|block]");
            return;
        }

        String giveId = args[1].toLowerCase(Locale.ROOT);
        Optional<OreDefinition> oreOpt = plugin.getOreManager().resolveGiveId(giveId);
        if (oreOpt.isEmpty()) {
            sender.sendMessage(ChatColor.RED + "Unknown id '" + args[1] + "'. Use /csi list");
            return;
        }
        OreDefinition ore = oreOpt.get();

        Player target;
        int amount = 1;
        String type = ore.isDecorativeBlock() ? "block" : "drop";
        int index = 2;

        if (args.length > index && Bukkit.getPlayerExact(args[index]) != null) {
            if (!sender.hasPermission("customore.admin") && sender instanceof Player self
                    && !self.getName().equalsIgnoreCase(args[index])) {
                sender.sendMessage(ChatColor.RED + "You can only give items to yourself.");
                return;
            }
            target = Bukkit.getPlayerExact(args[index]);
            index++;
        } else if (sender instanceof Player player) {
            target = player;
        } else {
            sender.sendMessage(ChatColor.RED + "Console must specify a player.");
            return;
        }

        if (args.length > index) {
            try {
                amount = Math.max(1, Integer.parseInt(args[index]));
                index++;
            } catch (NumberFormatException ignored) {
                // next arg may be type
            }
        }

        if (args.length > index) {
            type = args[index].toLowerCase(Locale.ROOT);
        }

        ItemStack item = type.equals("block")
                ? ore.createOreBlockItem(amount)
                : plugin.getOreManager().createDropItem(ore, amount);

        target.getInventory().addItem(item).values()
                .forEach(leftover -> target.getWorld().dropItemNaturally(target.getLocation(), leftover));

        sender.sendMessage(ChatColor.GREEN + "Gave " + amount + "x " + ore.getId() + " (" + type + ") to "
                + target.getName());
    }

    private void handleTestWorld(CommandSender sender, String[] args) {
        String worldName = args.length >= 2 ? args[1] : "ore_test";
        if (!worldName.matches("[A-Za-z0-9_\\-]+")) {
            sender.sendMessage(ChatColor.RED + "World name may only contain letters, numbers, _ and -.");
            return;
        }

        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            sender.sendMessage(ChatColor.YELLOW + "Creating normal world '" + worldName + "'...");
            world = Bukkit.createWorld(new WorldCreator(worldName).environment(World.Environment.NORMAL));
        }
        if (world == null) {
            sender.sendMessage(ChatColor.RED + "Failed to create world '" + worldName + "'.");
            return;
        }

        List<String> worlds = new ArrayList<>(plugin.getConfig().getStringList("worlds"));
        if (!worlds.contains(worldName)) {
            worlds.add(worldName);
            plugin.getConfig().set("worlds", worlds);
            plugin.saveConfig();
            plugin.reload();
            sender.sendMessage(ChatColor.GREEN + "Added '" + worldName + "' to ore generation worlds.");
        }

        if (sender instanceof Player player) {
            player.teleport(world.getSpawnLocation());
            sender.sendMessage(ChatColor.GREEN + "Teleported to '" + worldName + "'.");
            sender.sendMessage(ChatColor.GRAY + "Tip: /csi generate 2  - force ores nearby (fast test)");
        } else {
            sender.sendMessage(ChatColor.GREEN + "World '" + worldName + "' is ready.");
        }
    }

    private void handleGenerate(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Only players can use generate (needs a location).");
            return;
        }

        int radius = 2;
        OreDefinition onlyOre = null;
        int index = 1;

        if (args.length > index) {
            try {
                radius = Integer.parseInt(args[index]);
                index++;
            } catch (NumberFormatException ignored) {
                // maybe ore id first
            }
        }
        radius = Math.max(0, Math.min(radius, 8));

        if (args.length > index) {
            String id = args[index].toLowerCase(Locale.ROOT);
            if (!id.equals("all")) {
                Optional<OreDefinition> oreOpt = plugin.getOreManager().getDefinition(id);
                if (oreOpt.isEmpty() || oreOpt.get().isDecorativeBlock()) {
                    sender.sendMessage(ChatColor.RED + "Unknown ore '" + id + "'. Use /csi list");
                    return;
                }
                onlyOre = oreOpt.get();
            }
        }

        sender.sendMessage(ChatColor.YELLOW + "Force-generating ores in " + radius + " chunk radius"
                + (onlyOre != null ? " (" + onlyOre.getId() + ")" : "") + "...");
        var result = plugin.getOreGenerator().forceGenerateAround(player.getLocation(), radius, onlyOre);
        sender.sendMessage(ChatColor.GREEN + "Done: " + result.placedAttempts() + " blocks placed/fixed across "
                + result.chunks() + " chunk(s).");
        if (result.totalsByOre().isEmpty()) {
            sender.sendMessage(ChatColor.GRAY + "No tracked ores in scan range - try stone/deepslate areas, or dig down.");
        } else {
            result.totalsByOre().forEach((id, count) ->
                    sender.sendMessage(ChatColor.GRAY + " - " + id + ": " + ChatColor.WHITE + count));
        }
        sender.sendMessage(ChatColor.DARK_GRAY + "(All biomes. /csi pack if textures look wrong.)");
    }

    private void handleScan(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Only players can scan.");
            return;
        }

        int radius = 32;
        if (args.length >= 2) {
            try {
                radius = Math.max(1, Math.min(Integer.parseInt(args[1]), 128));
            } catch (NumberFormatException e) {
                sender.sendMessage(ChatColor.RED + "Usage: /csi scan [blockRadius]");
                return;
            }
        }

        var counts = plugin.getOreGenerator().scanAround(player.getLocation(), radius);
        if (counts.isEmpty()) {
            sender.sendMessage(ChatColor.YELLOW + "No custom ores within " + radius + " blocks.");
            return;
        }
        sender.sendMessage(ChatColor.AQUA + "Custom ores within " + radius + " blocks:");
        counts.forEach((id, count) ->
                sender.sendMessage(ChatColor.GRAY + " - " + id + ": " + ChatColor.WHITE + count));
    }

    private void handleFind(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Only players can find ores.");
            return;
        }

        String oreId = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : null;
        int radius = 48;
        if (args.length >= 3) {
            try {
                radius = Math.max(1, Math.min(Integer.parseInt(args[2]), 128));
            } catch (NumberFormatException e) {
                sender.sendMessage(ChatColor.RED + "Usage: /csi find [oreId] [blockRadius]");
                return;
            }
        }

        if (oreId != null && plugin.getOreManager().getDefinition(oreId).isEmpty()) {
            sender.sendMessage(ChatColor.RED + "Unknown id '" + oreId + "'.");
            return;
        }

        var found = plugin.getOreGenerator().findNearest(player.getLocation(), oreId, radius, 5);
        if (found.isEmpty()) {
            sender.sendMessage(ChatColor.YELLOW + "None found within " + radius + " blocks.");
            return;
        }
        sender.sendMessage(ChatColor.AQUA + "Nearest " + found.size() + ":");
        for (var loc : found) {
            Block block = loc.getBlock();
            Optional<String> id = com.customore.ore.OreTracker.getOreId(block);
            String state = block.getType().name();
            if (block.getBlockData() instanceof org.bukkit.block.data.type.NoteBlock note) {
                state = "NOTE_BLOCK instrument=" + note.getInstrument().name()
                        + " note=" + note.getNote().getId();
            }
            sender.sendMessage(ChatColor.GRAY + " - " + id.orElse("?")
                    + " @ " + loc.getBlockX() + " " + loc.getBlockY() + " " + loc.getBlockZ()
                    + ChatColor.DARK_GRAY + " [" + state + "]");
        }
    }

    private void handleFix(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Only players can fix nearby ores.");
            return;
        }
        int radius = 48;
        if (args.length >= 2) {
            try {
                radius = Math.max(1, Math.min(Integer.parseInt(args[1]), 128));
            } catch (NumberFormatException e) {
                sender.sendMessage(ChatColor.RED + "Usage: /csi fix [blockRadius]");
                return;
            }
        }
        int fixed = plugin.getOreGenerator().refreshTrackedAround(player.getLocation(), radius, null);
        sender.sendMessage(ChatColor.GREEN + "Fixed " + fixed + " ore host(s) within " + radius + " blocks.");
        sender.sendMessage(ChatColor.GRAY + "Hosts are NOTE_BLOCK. Needs Paper disable-noteblock-updates. /csi pack for textures.");
    }

    private void sendHelp(CommandSender sender, String label) {
        sender.sendMessage(ChatColor.AQUA + "CSI commands:");
        sender.sendMessage(ChatColor.GRAY + "/" + label + " list");
        sender.sendMessage(ChatColor.GRAY + "/" + label + " give <id> [amount] [drop|block]");
        sender.sendMessage(ChatColor.GRAY + "/" + label + " siege ...");
        sender.sendMessage(ChatColor.GRAY + "/" + label + " pack");
        if (sender.hasPermission("customore.admin")) {
            sender.sendMessage(ChatColor.GRAY + "/" + label + " testworld [name]");
            sender.sendMessage(ChatColor.GRAY + "/" + label + " generate [chunkRadius] [ore|all]");
            sender.sendMessage(ChatColor.GRAY + "/" + label + " scan [blockRadius]");
            sender.sendMessage(ChatColor.GRAY + "/" + label + " find [oreId] [blockRadius]");
            sender.sendMessage(ChatColor.GRAY + "/" + label + " fix [blockRadius]");
            sender.sendMessage(ChatColor.GRAY + "/" + label + " reload");
        }
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String alias,
            @NotNull String[] args
    ) {
        if (!sender.hasPermission("customore.give") && !sender.hasPermission("customore.admin")) {
            return List.of();
        }

        if (args.length == 1) {
            List<String> options = new ArrayList<>(List.of("give", "list", "pack"));
            options.add("siege");
            if (sender.hasPermission("customore.admin")) {
                options.add("testworld");
                options.add("generate");
                options.add("scan");
                options.add("find");
                options.add("fix");
                options.add("reload");
            }
            return filter(options, args[0]);
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("give")) {
            List<String> ids = new ArrayList<>(plugin.getOreManager().getAll().keySet());
            for (int t = 1; t <= 12; t++) {
                ids.add("reinforce" + t);
                ids.add("reinforce" + t + "_slab");
                ids.add("reinforce" + t + "_stairs");
            }
            return filter(ids, args[1]);
        }

        if (args.length >= 2 && args[0].equalsIgnoreCase("siege")) {
            return siegeCommand.tabComplete(sender, args);
        }

        if (args.length == 2 && (args[0].equalsIgnoreCase("generate") || args[0].equalsIgnoreCase("gen"))) {
            return filter(List.of("1", "2", "3", "4"), args[1]);
        }

        if (args.length == 3 && (args[0].equalsIgnoreCase("generate") || args[0].equalsIgnoreCase("gen"))) {
            List<String> ids = new ArrayList<>(plugin.getOreManager().getOres().keySet());
            ids.add("all");
            return filter(ids, args[2]);
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("find")) {
            return filter(new ArrayList<>(plugin.getOreManager().getOres().keySet()), args[1]);
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("scan")) {
            return filter(List.of("16", "32", "48", "64"), args[1]);
        }

        if (args.length == 3 && args[0].equalsIgnoreCase("give")) {
            return filter(Arrays.asList("1", "16", "64", "drop", "block"), args[2]);
        }

        if (args.length == 4 && args[0].equalsIgnoreCase("give")) {
            return filter(Arrays.asList("drop", "block"), args[3]);
        }

        return List.of();
    }

    private List<String> filter(List<String> options, String input) {
        String lower = input.toLowerCase(Locale.ROOT);
        return options.stream()
                .filter(option -> option.toLowerCase(Locale.ROOT).startsWith(lower))
                .sorted()
                .collect(Collectors.toList());
    }
}
