package com.customore.siege;

import com.customore.CustomOrePlugin;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

public final class SiegeCommand {

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;

    public SiegeCommand(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
    }

    public boolean handle(CommandSender sender, String label, String[] args) {
        if (args.length < 2) {
            sendHelp(sender, label);
            return true;
        }
        String sub = args[1].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "give" -> handleGive(sender, args);
            case "invite" -> handleInvite(sender, args);
            case "accept" -> handleAccept(sender);
            case "leave" -> handleLeave(sender);
            case "status" -> handleStatus(sender);
            case "supply" -> handleSupply(sender, args);
            case "alphakit" -> handleAlphaKit(sender, args);
            case "raidinfo" -> handleRaidInfo(sender);
            case "lang" -> handleLanguage(sender, args);
            case "crystals", "fuel" -> handleCrystals(sender);
            case "deconstruct" -> handleDeconstruct(sender);
            case "move" -> handleMove(sender);
            case "transfer" -> handleTransfer(sender, args);
            case "upgrade" -> handleUpgrade(sender);
            case "settier" -> handleSetTier(sender, args);
            case "undown", "resetdowned", "recover", "admin" -> handleAdminReset(sender);
            case "guide", "book", "help" -> handleGuide(sender);
            default -> sendHelp(sender, label);
        }
        return true;
    }

    public List<String> tabComplete(CommandSender sender, String[] args) {
        if (args.length == 2) {
            List<String> options = new ArrayList<>(List.of(
                    "give", "invite", "accept", "leave", "status", "crystals",
                    "supply", "raidinfo", "lang", "deconstruct", "move", "transfer", "upgrade", "settier", "guide"
            ));
            if (sender.hasPermission("customore.admin")) {
                options.add("undown");
                options.add("resetdowned");
                options.add("admin");
            }
            return filter(options, args[1]);
        }
        if (args.length == 3 && args[1].equalsIgnoreCase("give")) {
            return filter(List.of(
                    "core", "boomstick", "firebrand", "sledge", "acid", "explosive",
                    "battering_ram", "ram",
                    "large_battering_ram", "large_ram", "largeram", "lram",
                    "flame_drill", "flamedrill", "drill",
                    "sapper_charge", "sapper",
                    "siege_ladder", "ladder",
                    "wood", "iron", "steel", "netherite",
                    "ladder_wood", "ladder_iron", "ladder_steel", "ladder_netherite",
                    "ladder1", "ladder2", "ladder3", "ladder4",
                    "catapult", "cata",
                    "cata_exp", "cata_exp1", "cata_exp2", "cata_exp3", "cata_exp4", "cata_exp5",
                    "repair_wand", "wand", "repair",
                    "wand1", "wand2", "wand3", "wand4", "wand5",
                    "breaker", "breaker1", "breaker2", "breaker3", "breaker4", "breaker5",
                    "raid_flag", "flag", "raidflag", "flag1", "flag2", "flag3", "flag4", "flag5",
                    "raid_war_banner", "war_banner", "warbanner",
                    "mana", "mana_crystal", "crystal", "rune_shard", "shard",
                    "mana_gem", "gem", "rune_seal", "seal",
                    "mana_stone", "rune_glyph", "glyph",
                    "mana_rune", "elder_rune", "elder",
                    "reinforce", "protection", "reinforce_slab", "reinforce_stairs",
                    "reinforce1_slab", "reinforce1_stairs", "guide",
                    "castle_gate", "gate", "gate_brace", "brace", "castle_gate_left", "castle_gate_right",
                    "boiling_oil", "oil",
                    "binding_table", "binding", "binding_mark_station", "bind_station",
                    "hire_token", "hiretoken", "hire", "guard_token"
            ), args[2]);
        }
        if (args.length == 4 && args[1].equalsIgnoreCase("give")
                && (args[2].equalsIgnoreCase("breaker")
                || args[2].equalsIgnoreCase("cata_exp")
                || args[2].equalsIgnoreCase("catapult_explosive")
                || args[2].equalsIgnoreCase("cataexp")
                || args[2].equalsIgnoreCase("reinforce")
                || args[2].equalsIgnoreCase("protection")
                || args[2].equalsIgnoreCase("reinforce_slab")
                || args[2].equalsIgnoreCase("reinforce_stairs")
                || args[2].equalsIgnoreCase("reinforce_stair")
                || args[2].equalsIgnoreCase("ladder")
                || args[2].equalsIgnoreCase("siege_ladder")
                || args[2].equalsIgnoreCase("siegeladder")
                || args[2].equalsIgnoreCase("flag")
                || args[2].equalsIgnoreCase("raid_flag"))) {
            if (args[2].equalsIgnoreCase("reinforce") || args[2].equalsIgnoreCase("protection")) {
                return filter(List.of("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12",
                        "slab", "stairs"), args[3]);
            }
            if (args[2].equalsIgnoreCase("reinforce_slab") || args[2].equalsIgnoreCase("reinforce_stairs")
                    || args[2].equalsIgnoreCase("reinforce_stair")) {
                return filter(List.of("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12"), args[3]);
            }
            if (args[2].equalsIgnoreCase("ladder") || args[2].equalsIgnoreCase("siege_ladder")
                    || args[2].equalsIgnoreCase("siegeladder")) {
                return filter(List.of("wood", "iron", "steel", "netherite"), args[3]);
            }
            return filter(List.of("1", "2", "3", "4", "5"), args[3]);
        }
        if (args.length == 3 && (args[1].equalsIgnoreCase("invite") || args[1].equalsIgnoreCase("transfer"))) {
            return filter(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[2]);
        }
        if (args.length == 3 && (args[1].equalsIgnoreCase("supply") || args[1].equalsIgnoreCase("alphakit"))) {
            return filter(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[2]);
        }
        if (args.length == 4 && args[1].equalsIgnoreCase("supply")) {
            return filter(List.of("0", "25", "50", "100"), args[3]);
        }
        if (args.length == 3 && args[1].equalsIgnoreCase("settier")) {
            return filter(List.of("1", "2", "3", "4", "5"), args[2]);
        }
        if (args.length == 3 && args[1].equalsIgnoreCase("lang")) {
            return filter(List.of("en", "th"), args[2]);
        }
        return List.of();
    }

    private void handleGive(CommandSender sender, String[] args) {
        if (!sender.hasPermission("customore.admin")) {
            sender.sendMessage(ChatColor.RED + "You need customore.admin.");
            return;
        }
        if (args.length < 3) {
            sender.sendMessage(ChatColor.RED + "Usage: /csi siege give <core|boomstick|...|elder_rune|reinforce|guide> [player] [amount]");
            return;
        }

        String itemKey = args[2].toLowerCase(Locale.ROOT);
        int breakerTier = 1;
        int raidFlagTier = 1;
        int wandTier = 1;
        int reinforceTier = 1;
        int index = 3;
        String ladderTierId = null;
        // /csi siege give ladder <wood|iron|steel|netherite> [player] [amount]
        if ((itemKey.equals("ladder") || itemKey.equals("siege_ladder") || itemKey.equals("siegeladder"))
                && args.length >= 4) {
            String maybeTier = args[3].toLowerCase(Locale.ROOT);
            if (siegeService.getConfig().siegeLadderTier(maybeTier).isPresent()
                    || maybeTier.equals("nether")) {
                ladderTierId = maybeTier.equals("nether") ? "netherite" : maybeTier;
                itemKey = "siege_ladder";
                index = 4;
            }
        } else if (itemKey.startsWith("ladder_") || itemKey.startsWith("siege_ladder_")) {
            String tierPart = itemKey.substring(itemKey.lastIndexOf('_') + 1);
            if (tierPart.equals("nether")) {
                tierPart = "netherite";
            }
            if (siegeService.getConfig().siegeLadderTier(tierPart).isPresent()) {
                ladderTierId = tierPart;
                itemKey = "siege_ladder";
            }
        } else if (itemKey.matches("ladder[1-4]")) {
            ladderTierId = switch (itemKey.charAt(itemKey.length() - 1)) {
                case '2' -> "iron";
                case '3' -> "steel";
                case '4' -> "netherite";
                default -> "wood";
            };
            itemKey = "siege_ladder";
        } else if (siegeService.getConfig().siegeLadderTier(itemKey).isPresent()) {
            // bare tier id: wood / iron / steel / netherite
            ladderTierId = itemKey;
            itemKey = "siege_ladder";
        }
        String reinforceOreGiveId = null;
        if (itemKey.matches("breaker[1-5]")) {
            breakerTier = itemKey.charAt(itemKey.length() - 1) - '0';
            itemKey = "breaker";
        } else if (itemKey.equals("breaker") || itemKey.equals("corebreaker") || itemKey.equals("core_breaker")) {
            itemKey = "breaker";
            if (args.length >= 4) {
                try {
                    int maybeTier = Integer.parseInt(args[3]);
                    if (maybeTier >= 1 && maybeTier <= 5) {
                        breakerTier = maybeTier;
                        index = 4;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        } else if (itemKey.matches("(raid_)?flag[1-5]")) {
            raidFlagTier = itemKey.charAt(itemKey.length() - 1) - '0';
            itemKey = "raid_flag";
        } else if (itemKey.equals("raid_flag") || itemKey.equals("raidflag") || itemKey.equals("flag")) {
            itemKey = "raid_flag";
            if (args.length >= 4) {
                try {
                    int maybeTier = Integer.parseInt(args[3]);
                    if (maybeTier >= 1 && maybeTier <= 5) {
                        raidFlagTier = maybeTier;
                        index = 4;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        } else if (itemKey.equals("reinforce_slab") || itemKey.equals("protection_slab")
                || itemKey.equals("reinforce_stairs") || itemKey.equals("protection_stairs")
                || itemKey.equals("reinforce_stair") || itemKey.equals("protection_stair")) {
            String shape = itemKey.contains("slab") ? "_slab" : "_stairs";
            if (args.length >= 4) {
                try {
                    int maybeTier = Integer.parseInt(args[3]);
                    if (maybeTier >= 1 && maybeTier <= 12) {
                        reinforceTier = maybeTier;
                        index = 4;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
            reinforceOreGiveId = "reinforce" + reinforceTier + shape;
            itemKey = "reinforce_ore";
        } else if (itemKey.matches("reinforce[0-9]+(_slab|_stairs(?:_[nesw])?)?")
                || itemKey.matches("protection[0-9]+(_slab|_stairs(?:_[nesw])?)?")) {
            // reinforce3 / reinforce3_slab / reinforce3_stairs
            if (itemKey.contains("_slab") || itemKey.contains("_stairs")) {
                reinforceOreGiveId = itemKey.replace("protection", "reinforce");
                itemKey = "reinforce_ore";
            } else {
                String digits = itemKey.replaceAll("\\D+", "");
                reinforceTier = Math.max(1, Math.min(12, Integer.parseInt(digits)));
                itemKey = "reinforce";
            }
        } else if (itemKey.equals("reinforce") || itemKey.equals("protection")) {
            itemKey = "reinforce";
            if (args.length >= 4) {
                String shapeArg = args[3].toLowerCase(Locale.ROOT);
                if (shapeArg.equals("slab") || shapeArg.equals("stairs") || shapeArg.equals("stair")) {
                    String shape = shapeArg.startsWith("slab") ? "_slab" : "_stairs";
                    int tier = 1;
                    index = 4;
                    if (args.length >= 5) {
                        try {
                            int maybeTier = Integer.parseInt(args[4]);
                            if (maybeTier >= 1 && maybeTier <= 12) {
                                tier = maybeTier;
                                index = 5;
                            }
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    reinforceOreGiveId = "reinforce" + tier + shape;
                    itemKey = "reinforce_ore";
                } else {
                    try {
                        int maybeTier = Integer.parseInt(args[3]);
                        if (maybeTier >= 1 && maybeTier <= 12) {
                            reinforceTier = maybeTier;
                            index = 4;
                        }
                    } catch (NumberFormatException ignored) {
                    }
                    // /csi siege give reinforce 3 slab
                    if (args.length > index) {
                        String maybeShape = args[index].toLowerCase(Locale.ROOT);
                        if (maybeShape.equals("slab") || maybeShape.equals("stairs") || maybeShape.equals("stair")) {
                            String shape = maybeShape.startsWith("slab") ? "_slab" : "_stairs";
                            reinforceOreGiveId = "reinforce" + reinforceTier + shape;
                            itemKey = "reinforce_ore";
                            index++;
                        }
                    }
                }
            }
        } else if ((itemKey.startsWith("reinforce_") || itemKey.startsWith("protection_"))
                && plugin.getOreManager().resolveGiveId(itemKey).isPresent()) {
            reinforceOreGiveId = itemKey;
            itemKey = "reinforce_ore";
        } else if (itemKey.matches("repair_wand[1-5]|wand[1-5]|repair[1-5]")) {
            wandTier = itemKey.charAt(itemKey.length() - 1) - '0';
            itemKey = "repair_wand";
        } else if (itemKey.equals("repair_wand") || itemKey.equals("wand")
                || itemKey.equals("repair") || itemKey.equals("repairwand")) {
            itemKey = "repair_wand";
            if (args.length >= 4) {
                try {
                    int maybeTier = Integer.parseInt(args[3]);
                    if (maybeTier >= 1 && maybeTier <= 5) {
                        wandTier = maybeTier;
                        index = 4;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        } else if (itemKey.matches("cata_exp[1-5]|cataexp[1-5]|catapult_explosive[1-5]")) {
            breakerTier = itemKey.charAt(itemKey.length() - 1) - '0';
            itemKey = "cata_exp";
        } else if (itemKey.equals("cata_exp") || itemKey.equals("catapult_explosive")
                || itemKey.equals("explosive_cata") || itemKey.equals("cataexp")) {
            itemKey = "cata_exp";
            if (args.length >= 4) {
                try {
                    int maybeTier = Integer.parseInt(args[3]);
                    if (maybeTier >= 1 && maybeTier <= 5) {
                        breakerTier = maybeTier;
                        index = 4;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }

        Player target;
        if (args.length > index && Bukkit.getPlayerExact(args[index]) != null) {
            target = Bukkit.getPlayerExact(args[index]);
            index++;
        } else if (sender instanceof Player player) {
            target = player;
        } else {
            sender.sendMessage(ChatColor.RED + "Console must specify a player.");
            return;
        }
        int amount = 1;
        if (args.length > index) {
            try {
                amount = Math.max(1, Integer.parseInt(args[index]));
            } catch (NumberFormatException ignored) {
            }
        }
        final int giveReinforceTier = reinforceTier;
        final String giveReinforceOreId = reinforceOreGiveId;
        final int giveAmount = amount;

        List<ItemStack> runeStacks = switch (itemKey) {
            case "mana", "mana_crystal", "crystal", "rune_shard", "shard" ->
                    siegeService.getItems().createManaCrystalItems(giveAmount);
            case "mana_gem", "gem", "mana_orb", "orb", "rune_seal", "seal" ->
                    siegeService.getItems().createManaGemItems(giveAmount);
            case "mana_stone", "stone", "manastone", "rune_glyph", "glyph" ->
                    siegeService.getItems().createManaStoneItems(giveAmount);
            case "mana_rune", "rune", "manarune", "elder_rune", "elder" ->
                    siegeService.getItems().createManaRuneItems(giveAmount);
            default -> null;
        };
        if (runeStacks != null) {
            for (ItemStack stack : runeStacks) {
                target.getInventory().addItem(stack).values()
                        .forEach(leftover -> target.getWorld().dropItemNaturally(target.getLocation(), leftover));
            }
            sender.sendMessage(ChatColor.GREEN + "Gave siege item to " + target.getName() + ".");
            return;
        }

        ItemStack item = switch (itemKey) {
            case "core" -> siegeService.getItems().createCoreItem();
            case "boomstick", "firebrand" -> siegeService.getItems().createToolItem(SiegeToolType.BOOMSTICK);
            case "sledge" -> siegeService.getItems().createToolItem(SiegeToolType.SLEDGE);
            case "acid" -> siegeService.getItems().createToolItem(SiegeToolType.ACID);
            case "explosive" -> siegeService.getItems().createToolItem(SiegeToolType.EXPLOSIVE);
            case "battering_ram", "ram", "batterram", "batteringram" ->
                    siegeService.getItems().createToolItem(SiegeToolType.BATTERING_RAM);
            case "large_battering_ram", "large_ram", "largeram", "lram", "largebatteringram" ->
                    siegeService.getItems().createToolItem(SiegeToolType.LARGE_BATTERING_RAM);
            case "flame_drill", "flamedrill", "drill", "flame" ->
                    siegeService.getItems().createToolItem(SiegeToolType.FLAME_DRILL);
            case "sapper_charge", "sapper", "sappercharge" ->
                    siegeService.getItems().createToolItem(SiegeToolType.SAPPER_CHARGE);
            case "siege_ladder", "ladder", "siegeladder" ->
                    siegeService.getItems().createSiegeLadder(
                            ladderTierId != null
                                    ? ladderTierId
                                    : siegeService.getConfig().getSiegeLadderDefaultTier());
            case "castle_gate", "gate", "castlegate" ->
                    siegeService.getItems().createToolItem(SiegeToolType.CASTLE_GATE);
            case "gate_brace", "brace", "gatebrace" ->
                    siegeService.getItems().createToolItem(SiegeToolType.GATE_BRACE);
            case "boiling_oil", "oil", "boilingoil" ->
                    siegeService.getItems().createToolItem(SiegeToolType.BOILING_OIL);
            case "binding_table", "binding", "binding_mark_station", "bind_station", "bindingtable" ->
                    siegeService.getItems().createToolItem(SiegeToolType.BINDING_TABLE);
            case "catapult", "cata", "siege_catapult" ->
                    siegeService.getItems().createToolItem(SiegeToolType.CATAPULT);
            case "cata_exp", "catapult_explosive", "explosive_cata", "cataexp" ->
                    siegeService.getItems().createCatapultExplosive(breakerTier);
            case "repair_wand", "wand", "repair", "repairwand" ->
                    siegeService.getItems().createRepairWand(wandTier);
            case "breaker" -> siegeService.getItems().createCoreBreaker(breakerTier);
            case "raid_flag" -> siegeService.getItems().createRaidFlag(raidFlagTier);
            case "raid_war_banner", "war_banner", "warbanner" ->
                    siegeService.getItems().createRaidWarBanner();
            case "guide", "book" -> siegeService.getItems().createGuideBook();
            case "hire_token", "hiretoken", "hire", "guard_token", "guardtoken" ->
                    siegeService.getItems().createHireToken(1);
            case "castle_gate_left", "gate_left" -> siegeService.getItems().createCastleGateLeaf(true);
            case "castle_gate_right", "gate_right" -> siegeService.getItems().createCastleGateLeaf(false);
            case "reinforce", "protection" -> {
                Optional<ProtectionTier> pt = siegeService.getConfig().protectionTier(giveReinforceTier);
                if (pt.isEmpty()) {
                    yield null;
                }
                yield plugin.getOreManager().getDefinition(pt.get().blockId())
                        .map(o -> o.createOreBlockItem(giveAmount))
                        .orElse(null);
            }
            case "reinforce_ore" -> plugin.getOreManager().resolveGiveId(giveReinforceOreId)
                    .map(o -> o.createOreBlockItem(giveAmount))
                    .orElse(null);
            default -> null;
        };
        if (item == null || item.getType().isAir()) {
            sender.sendMessage(ChatColor.RED + "Unknown siege item '" + args[2] + "'.");
            sender.sendMessage(ChatColor.GRAY + "Ladders: ladder, ladder wood|iron|steel|netherite, ladder1-4");
            sender.sendMessage(ChatColor.GRAY + "Reinforce: reinforce [tier], reinforce slab|stairs [tier], reinforce1_slab, reinforce_plank_stairs");
            return;
        }
        if (!itemKey.equals("reinforce") && !itemKey.equals("protection")
                && !itemKey.equals("reinforce_ore")) {
            item.setAmount(amount);
        }
        target.getInventory().addItem(item).values()
                .forEach(leftover -> target.getWorld().dropItemNaturally(target.getLocation(), leftover));
        sender.sendMessage(ChatColor.GREEN + "Gave siege item to " + target.getName() + ".");
    }

    private void handleInvite(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Only players can invite.");
            return;
        }
        if (args.length < 3) {
            sender.sendMessage(ChatColor.RED + "Usage: /csi siege invite <player>");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[2]);
        if (target == null) {
            sender.sendMessage(ChatColor.RED + "Player not found.");
            return;
        }
        if (!siegeService.invite(player, target)) {
            sender.sendMessage(ChatColor.RED + "Invite failed. You must be the leader, the target must be unattuned, and the core must have space.");
            return;
        }
        sender.sendMessage(ChatColor.GREEN + "Invite sent to " + target.getName() + ".");
        target.sendMessage(ChatColor.GOLD + player.getName() + " invited you to join their Castle Core. Use /csi siege accept");
    }

    private void handleAccept(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Only players can accept invites.");
            return;
        }
        if (siegeService.acceptInvite(player).isEmpty()) {
            sender.sendMessage(ChatColor.RED + "No valid invite found.");
            return;
        }
        sender.sendMessage(ChatColor.GREEN + "You are now attuned to the Castle Core.");
    }

    private void handleLeave(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Only players can leave.");
            return;
        }
        if (!siegeService.leave(player)) {
            sender.sendMessage(ChatColor.RED + "You are not a member, or you are the leader.");
            return;
        }
        sender.sendMessage(ChatColor.YELLOW + "You are no longer attuned.");
    }

    private void handleStatus(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Only players can view status.");
            return;
        }
        Optional<SiegeCore> coreOpt = siegeService.getAttunedCore(player.getUniqueId());
        if (coreOpt.isEmpty()) {
            sender.sendMessage(ChatColor.YELLOW + "You are not attuned to a Castle Core.");
            return;
        }
        SiegeCore core = coreOpt.get();
        sender.sendMessage(ChatColor.GOLD + "Castle Core Status");
        sender.sendMessage(ChatColor.GRAY + "Tier: " + ChatColor.WHITE + core.getTier().displayName()
                + " (" + core.getTier().toNumber() + "/5)");
        sender.sendMessage(ChatColor.GRAY + "State: " + ChatColor.WHITE + core.getState().name());
        sender.sendMessage(ChatColor.GRAY + "Claim: " + ChatColor.WHITE + siegeService.radius(core) + " block square");
        sender.sendMessage(ChatColor.GRAY + "Attuned: " + ChatColor.WHITE + core.getAttunedCount() + "/" + siegeService.getConfig().getMaxMembers());
        sender.sendMessage(ChatColor.GRAY + "Crystals: " + ChatColor.WHITE + siegeService.formatCrystalStock(core));
    }

    private void handleCrystals(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Only players can manage crystals.");
            return;
        }
        Optional<SiegeCore> coreOpt = siegeService.getAttunedCore(player.getUniqueId());
        if (coreOpt.isEmpty()) {
            sender.sendMessage(ChatColor.YELLOW + "You are not attuned.");
            return;
        }
        SiegeCore core = coreOpt.get();
        if (!siegeService.isMember(core, player.getUniqueId())) {
            sender.sendMessage(ChatColor.RED + "You are not attuned.");
            return;
        }
        siegeService.openCrystalStorage(player, core);
    }

    private void handleSupply(CommandSender sender, String[] args) {
        if (args.length >= 4) {
            if (!sender.hasPermission("customore.admin")) {
                sender.sendMessage(ChatColor.RED + "You need customore.admin.");
                return;
            }
            Player target = Bukkit.getPlayerExact(args[2]);
            if (target == null) {
                sender.sendMessage(ChatColor.RED + "Player not found.");
                return;
            }
            try {
                int amount = Integer.parseInt(args[3]);
                plugin.getSiegeSupplyService().set(target, amount);
                sender.sendMessage(ChatColor.GREEN + "Set " + target.getName() + "'s Siege Supply to "
                        + plugin.getSiegeSupplyService().get(target) + ".");
            } catch (NumberFormatException ex) {
                sender.sendMessage(ChatColor.RED + "Usage: /csi siege supply <player> <amount>");
            }
            return;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Console usage: /csi siege supply <player> <amount>");
            return;
        }
        int current = plugin.getSiegeSupplyService().get(player);
        plugin.getSiegeSupplyService().updateScoreboard(player);
        plugin.getSiegeLocale().msg(player, "supply", "current", Integer.toString(current),
                "max", Integer.toString(siegeService.getConfig().getSupplyMax()));
    }

    private void handleAlphaKit(CommandSender sender, String[] args) {
        if (!sender.hasPermission("customore.admin")) {
            sender.sendMessage(ChatColor.RED + "You need customore.admin.");
            return;
        }
        Player target = args.length >= 3 ? Bukkit.getPlayerExact(args[2])
                : sender instanceof Player player ? player : null;
        if (target == null) {
            sender.sendMessage(ChatColor.RED + "Usage: /csi siege alphakit <player>");
            return;
        }
        List<ItemStack> kit = List.of(
                siegeService.getItems().createManaCrystal(16),
                siegeService.getItems().createManaGem(4),
                siegeService.getItems().createSiegeLadder("wood"),
                siegeService.getItems().createToolItem(SiegeToolType.BATTERING_RAM),
                siegeService.getItems().createToolItem(SiegeToolType.SLEDGE),
                siegeService.getItems().createCoreBreaker(1),
                siegeService.getItems().createRaidFlag(1),
                siegeService.getItems().createToolItem(SiegeToolType.BINDING_TABLE),
                siegeService.getItems().createGuideBook()
        );
        for (ItemStack item : kit) {
            target.getInventory().addItem(item).values()
                    .forEach(leftover -> target.getWorld().dropItemNaturally(target.getLocation(), leftover));
        }
        sender.sendMessage(ChatColor.GREEN + "Gave the CustomOre Siege alpha kit to " + target.getName() + ".");
    }

    private void handleRaidInfo(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Only players can inspect raid state.");
            return;
        }
        Optional<SiegeCore> core = siegeService.findClaimAt(player.getLocation().getBlock());
        if (core.isEmpty()) {
            sender.sendMessage(ChatColor.YELLOW + "No Castle Core claim at your feet.");
            return;
        }
        SiegeCore value = core.get();
        SiegeRaidFlagService.RaidSession session = plugin.getSiegeRaidFlagService().sessionFor(value).orElse(null);
        String state = session == null ? value.getState().name() : "DECLARED " + session.state().name();
        plugin.getSiegeLocale().msg(player, "raid-info", "state", state);
        if (session != null) {
            sender.sendMessage(ChatColor.GRAY + "Flag HP: " + ChatColor.WHITE + session.hp() + "/" + session.maxHp());
        } else if (siegeService.isRaidActive(value)) {
            sender.sendMessage(ChatColor.GRAY + "Raid idle timeout: " + ChatColor.WHITE
                    + SiegeHologramService.formatDuration(siegeService.raidIdleRemainingMillis(value)));
        }
    }

    private void handleLanguage(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Only players can set a language.");
            return;
        }
        if (args.length < 3 || !plugin.getSiegeLocale().setLocale(player, args[2])) {
            sender.sendMessage(ChatColor.RED + "Usage: /lang <en|th>");
            return;
        }
        plugin.getSiegeLocale().msg(player, "language-set");
    }

    private void handleDeconstruct(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Only players can deconstruct.");
            return;
        }
        Optional<SiegeCore> coreOpt = siegeService.getAttunedCore(player.getUniqueId());
        if (coreOpt.isEmpty()) {
            sender.sendMessage(ChatColor.YELLOW + "You are not attuned.");
            return;
        }
        SiegeCore core = coreOpt.get();
        if (!core.getLeader().equals(player.getUniqueId())) {
            sender.sendMessage(ChatColor.RED + "Only the leader can deconstruct the core.");
            return;
        }
        if (!siegeService.canDeconstruct(core)) {
            sender.sendMessage(ChatColor.RED + "Deconstruct locked for "
                    + SiegeHologramService.formatDuration(siegeService.moveLockRemainingMillis(core))
                    + " after raid damage.");
            return;
        }
        siegeService.removeCore(core, true);
        player.sendMessage(ChatColor.YELLOW + "Castle Core deconstructed.");
    }

    private void handleMove(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Only players can move a core.");
            return;
        }
        Optional<SiegeCore> coreOpt = siegeService.getAttunedCore(player.getUniqueId());
        if (coreOpt.isEmpty()) {
            sender.sendMessage(ChatColor.YELLOW + "You are not attuned.");
            return;
        }
        SiegeCore core = coreOpt.get();
        SiegeService.MovePickupResult result = siegeService.pickupCoreForMove(player, core);
        if (result == SiegeService.MovePickupResult.SUCCESS) {
            sender.sendMessage(ChatColor.AQUA + "Castle Core packed into a portable item.");
            sender.sendMessage(ChatColor.GRAY + "Place it elsewhere to relocate your claim.");
        } else if (result == SiegeService.MovePickupResult.NOT_LEADER) {
            sender.sendMessage(ChatColor.RED + "Only the leader can move the core.");
        } else if (result == SiegeService.MovePickupResult.DECAYED) {
            sender.sendMessage(ChatColor.RED + "Restore rune shards before moving.");
        } else if (result == SiegeService.MovePickupResult.DAMAGED_RECENTLY) {
            sender.sendMessage(ChatColor.RED + "Move locked for "
                    + SiegeHologramService.formatDuration(siegeService.moveLockRemainingMillis(core))
                    + " after raid damage.");
        } else if (result == SiegeService.MovePickupResult.INVENTORY_FULL) {
            sender.sendMessage(ChatColor.RED + "Clear inventory space for the Portable Castle Core.");
        }
    }

    private void handleTransfer(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Only players can transfer leadership.");
            return;
        }
        if (args.length < 3) {
            sender.sendMessage(ChatColor.RED + "Usage: /csi siege transfer <member>");
            return;
        }
        Optional<SiegeCore> coreOpt = siegeService.getAttunedCore(player.getUniqueId());
        if (coreOpt.isEmpty()) {
            sender.sendMessage(ChatColor.YELLOW + "You are not attuned.");
            return;
        }
        SiegeCore core = coreOpt.get();
        if (!core.getLeader().equals(player.getUniqueId())) {
            sender.sendMessage(ChatColor.RED + "Only the leader can transfer leadership.");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[2]);
        UUID targetId = null;
        if (target != null) {
            targetId = target.getUniqueId();
        } else {
            for (UUID memberId : core.getMembers()) {
                OfflinePlayer offline = Bukkit.getOfflinePlayer(memberId);
                if (offline.getName() != null && offline.getName().equalsIgnoreCase(args[2])) {
                    targetId = memberId;
                    break;
                }
            }
        }
        if (targetId == null || !core.getMembers().contains(targetId)) {
            sender.sendMessage(ChatColor.RED + "That player is not a member of your castle.");
            return;
        }
        String name = Bukkit.getOfflinePlayer(targetId).getName();
        if (name == null) {
            name = args[2];
        }
        if (!siegeService.transferLeadership(player, targetId)) {
            sender.sendMessage(ChatColor.RED + "Failed to transfer leadership.");
            return;
        }
        sender.sendMessage(ChatColor.GOLD + "Leadership transferred to " + ChatColor.WHITE + name + ChatColor.GOLD + ".");
        Player online = Bukkit.getPlayer(targetId);
        if (online != null) {
            online.sendMessage(ChatColor.GOLD + "You are now the leader of the Castle Core.");
        }
    }

    private void handleUpgrade(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Only players can upgrade a core.");
            return;
        }
        Optional<SiegeCore> coreOpt = siegeService.getAttunedCore(player.getUniqueId());
        if (coreOpt.isEmpty()) {
            sender.sendMessage(ChatColor.YELLOW + "You are not attuned.");
            return;
        }
        SiegeCore core = coreOpt.get();
        CoreTier next = core.getTier().next();
        SiegeService.UpgradeResult result = siegeService.upgradeCore(player, core);
        if (result == SiegeService.UpgradeResult.SUCCESS) {
            sender.sendMessage(ChatColor.GOLD + "Upgraded to " + core.getTier().displayName()
                    + " (Tier " + core.getTier().toNumber() + ").");
            sender.sendMessage(ChatColor.GRAY + "Claim radius: " + siegeService.radius(core) + " blocks.");
        } else if (result == SiegeService.UpgradeResult.MAX_TIER) {
            sender.sendMessage(ChatColor.YELLOW + "Already at maximum tier.");
        } else if (result == SiegeService.UpgradeResult.DECAYED) {
            sender.sendMessage(ChatColor.RED + "Restore rune shards before upgrading.");
        } else if (result == SiegeService.UpgradeResult.NOT_ENOUGH_CRYSTALS) {
            CoreUpgradeCost cost = next == null
                    ? new CoreUpgradeCost(CoreUpgradeCost.RUNE_SHARD, 0)
                    : siegeService.getConfig().upgradeCostTo(next);
            sender.sendMessage(ChatColor.RED + "Need " + cost.amount() + " "
                    + "full " + cost.displayName() + "(s) in your inventory.");
        } else if (result == SiegeService.UpgradeResult.OVERLAP) {
            sender.sendMessage(ChatColor.RED + "Expanded claim would overlap another core.");
        } else if (result == SiegeService.UpgradeResult.NOT_LEADER) {
            sender.sendMessage(ChatColor.RED + "Only the leader can upgrade.");
        }
    }

    private void handleSetTier(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Only players can change core tier.");
            return;
        }
        if (!sender.hasPermission("customore.admin")) {
            sender.sendMessage(ChatColor.RED + "You need customore.admin.");
            return;
        }
        Optional<SiegeCore> coreOpt = siegeService.getAttunedCore(player.getUniqueId());
        if (coreOpt.isEmpty()) {
            sender.sendMessage(ChatColor.YELLOW + "You are not attuned.");
            return;
        }
        int tier = 1;
        if (args.length >= 3) {
            try {
                tier = Integer.parseInt(args[2]);
            } catch (NumberFormatException ignored) {
            }
        }
        CoreTier target = CoreTier.fromNumber(tier);
        if (!siegeService.setTier(coreOpt.get(), target)) {
            sender.sendMessage(ChatColor.RED + "Cannot set tier " + target.toNumber()
                    + ": expanded claim would overlap another core.");
            return;
        }
        sender.sendMessage(ChatColor.GREEN + "Tier set to " + coreOpt.get().getTier().displayName()
                + " (" + coreOpt.get().getTier().toNumber() + ").");
    }

    private void handleAdminReset(CommandSender sender) {
        if (!sender.hasPermission("customore.admin")) {
            sender.sendMessage(ChatColor.RED + "You need customore.admin.");
            return;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Only players can open the admin reset GUI.");
            return;
        }

        Optional<SiegeCore> coreOpt = Optional.empty();
        var target = player.getTargetBlockExact(6);
        if (target != null) {
            coreOpt = siegeService.findCoreBlock(target);
        }
        if (coreOpt.isEmpty()) {
            coreOpt = siegeService.getAttunedCore(player.getUniqueId());
        }
        if (coreOpt.isEmpty()) {
            sender.sendMessage(ChatColor.YELLOW + "Look at a Castle Core, or be attuned to one.");
            return;
        }
        siegeService.getCoreMenu().openAdminReset(player, coreOpt.get());
    }

    private void handleGuide(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Only players can open the siege guide.");
            return;
        }
        siegeService.openGuide(player);
    }

    private void sendHelp(CommandSender sender, String label) {
        sender.sendMessage(ChatColor.GOLD + "Siege commands:");
        sender.sendMessage(ChatColor.GRAY + "/" + label + " siege guide");
        sender.sendMessage(ChatColor.GRAY + "/" + label + " siege status");
        sender.sendMessage(ChatColor.GRAY + "/" + label + " siege supply");
        sender.sendMessage(ChatColor.GRAY + "/" + label + " siege raidinfo");
        sender.sendMessage(ChatColor.GRAY + "/" + label + " siege crystals");
        sender.sendMessage(ChatColor.GRAY + "/" + label + " siege invite <player>");
        sender.sendMessage(ChatColor.GRAY + "/" + label + " siege accept");
        sender.sendMessage(ChatColor.GRAY + "/" + label + " siege leave");
        sender.sendMessage(ChatColor.GRAY + "/" + label + " siege upgrade");
        sender.sendMessage(ChatColor.GRAY + "/" + label + " siege move");
        sender.sendMessage(ChatColor.GRAY + "/" + label + " siege transfer <member>");
        sender.sendMessage(ChatColor.GRAY + "/" + label + " siege deconstruct");
        if (sender.hasPermission("customore.admin")) {
            sender.sendMessage(ChatColor.GRAY + "/" + label + " siege give <core|...|elder_rune|reinforce|guide> [player] [amount]");
            sender.sendMessage(ChatColor.GRAY + "/" + label + " siege settier <1|2|3|4|5>");
            sender.sendMessage(ChatColor.GRAY + "/" + label + " siege alphakit [player]");
            sender.sendMessage(ChatColor.GRAY + "/" + label + " siege supply <player> <amount>");
            sender.sendMessage(ChatColor.GRAY + "/" + label + " siege admin  "
                    + ChatColor.DARK_GRAY + "(GUI: reset raid / DOWNED / lockout)");
        }
    }

    private List<String> filter(List<String> options, String input) {
        String lower = input.toLowerCase(Locale.ROOT);
        List<String> matches = new ArrayList<>();
        for (String option : options) {
            if (option.toLowerCase(Locale.ROOT).startsWith(lower)) {
                matches.add(option);
            }
        }
        matches.sort(String::compareToIgnoreCase);
        return matches;
    }
}
