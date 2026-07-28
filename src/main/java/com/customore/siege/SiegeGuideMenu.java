package com.customore.siege;

import com.customore.ore.OreDefinition;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.CookingRecipe;
import org.bukkit.inventory.StonecuttingRecipe;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Interactive siege guide: Binding Mark Station, protection bind recipes,
 * soft/openings/transparent defense, tools, and vanilla craft lookups.
 */
public final class SiegeGuideMenu {

    public static final class Holder implements InventoryHolder {
        private final SiegeGuidePage page;
        private final String category;
        private final int tier;
        private final Material material;
        private final int listPage;
        private final int protectionGroup;
        private final String blockId;
        private final String stationView;
        private Inventory inventory;

        public Holder(SiegeGuidePage page, String category, int tier, Material material, int listPage,
                      int protectionGroup, String blockId, String stationView) {
            this.page = page;
            this.category = category;
            this.tier = tier;
            this.material = material;
            this.listPage = listPage;
            this.protectionGroup = protectionGroup;
            this.blockId = blockId;
            this.stationView = stationView;
        }

        public void attach(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }

        public SiegeGuidePage getPage() {
            return page;
        }

        public String getCategory() {
            return category;
        }

        public int getTier() {
            return tier;
        }

        public Material getMaterial() {
            return material;
        }

        public int getListPage() {
            return listPage;
        }

        public int getProtectionGroup() {
            return protectionGroup;
        }

        public String getBlockId() {
            return blockId;
        }

        public String getStationView() {
            return stationView;
        }
    }

    private static final int SIZE = 54;
    private static final int SLOT_BACK = 45;
    private static final int SLOT_INFO = 4;
    private static final int SLOT_PREV = 48;
    private static final int SLOT_NEXT = 50;
    private static final int[] CONTENT_SLOTS = {
            10, 11, 12, 13, 14, 15, 16,
            19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34,
            37, 38, 39, 40, 41, 42, 43
    };
    private static final int[] CRAFT_SLOTS = {11, 12, 13, 20, 21, 22, 29, 30, 31};
    private static final int SLOT_RESULT = 24;
    private static final int SLOT_ARROW = 23;
    /** Mark slot shown left of the bind grid on recipe pages. */
    private static final int SLOT_MARK = 19;
    private static final int[] PROTECTION_GROUP_SLOTS = {20, 21, 22, 23};

    private final SiegeService siegeService;

    public SiegeGuideMenu(SiegeService siegeService) {
        this.siegeService = siegeService;
    }

    public boolean isGuideInventory(Inventory inventory) {
        return inventory != null && inventory.getHolder() instanceof Holder;
    }

    private Inventory createGuide(Holder holder, Component title) {
        Inventory inv = Bukkit.createInventory(holder, SIZE, title);
        holder.attach(inv);
        return inv;
    }

    private static Holder homeHolder() {
        return new Holder(SiegeGuidePage.HOME, null, 0, null, 0, 0, null, null);
    }

    private static Holder holder(SiegeGuidePage page, String category, int tier, Material material, int listPage,
                                 int protectionGroup, String blockId) {
        return new Holder(page, category, tier, material, listPage, protectionGroup, blockId, null);
    }

    private static Holder stationHolder(String view) {
        return new Holder(SiegeGuidePage.STATION, "binding", 0, null, 0, 0, null, view);
    }

    public void openHome(Player player) {
        Inventory inv = createGuide(homeHolder(), Component.text("Siege Guide", NamedTextColor.GOLD));
        fill(inv);
        inv.setItem(SLOT_INFO, named(Material.BOOK,
                ChatColor.GOLD + "Siege Defense Guide",
                List.of(
                        ChatColor.GRAY + "Claims, reinforce binding, and siege tools",
                        ChatColor.DARK_GRAY + "Click a category to browse",
                        ChatColor.DARK_GRAY + "Protection crafts need Binding Mark Station"
                )));

        inv.setItem(10, named(Material.WRITTEN_BOOK,
                ChatColor.GREEN + "Getting Started",
                List.of(
                        ChatColor.GRAY + "A quick 10-page alpha guide",
                        ChatColor.GRAY + "Keep, runes, raiding, and commands",
                        "",
                        ChatColor.YELLOW + "Click to start"
                )));
        inv.setItem(19, named(Material.OBSIDIAN,
                ChatColor.DARK_PURPLE + "Protection",
                List.of(
                        ChatColor.GRAY + "Reinforce tiers · Groups I–IV",
                        ChatColor.GRAY + "Blocks: " + ChatColor.WHITE
                                + siegeService.getConfig().protectionTiers().size(),
                        ChatColor.AQUA + "Bind at Binding Mark Station",
                        "",
                        ChatColor.YELLOW + "Click to open"
                )));
        inv.setItem(21, categoryIcon("soft", Material.FIRE_CHARGE,
                ChatColor.YELLOW + "Soft", "Default / unlisted HP"));
        inv.setItem(23, categoryIcon("openings", Material.OAK_DOOR,
                ChatColor.GOLD + "Openings",
                "Doors, pistons, placeable castle gates"));
        inv.setItem(25, categoryIcon("transparent", Material.GLASS,
                ChatColor.AQUA + "Transparent", "Glass and panes"));

        ItemStack station = siegeService.getItems().createToolItem(SiegeToolType.BINDING_TABLE);
        ItemMeta stationMeta = station.getItemMeta();
        if (stationMeta != null) {
            stationMeta.setDisplayName(ChatColor.AQUA + "Binding Mark Station");
            stationMeta.setLore(List.of(
                    ChatColor.GRAY + "Craft + plant claim furniture",
                    ChatColor.GRAY + "Mark + 8× base ring + heart",
                    ChatColor.GRAY + "Max per claim: " + ChatColor.WHITE
                            + siegeService.getConfig().getBindingTableMaxPerClaim(),
                    "",
                    ChatColor.YELLOW + "Click to open"
            ));
            station.setItemMeta(stationMeta);
        }
        inv.setItem(28, station);

        inv.setItem(37, howItWorks());
        inv.setItem(40, toolSummary());
        player.openInventory(inv);
    }

    public void openGettingStarted(Player player, int requestedPage) {
        List<GuideStep> steps = gettingStartedSteps();
        int page = Math.max(0, Math.min(requestedPage, steps.size() - 1));
        GuideStep step = steps.get(page);
        Inventory inv = createGuide(
                new Holder(SiegeGuidePage.GETTING_STARTED, null, 0, null, page, 0, null, null),
                Component.text("Getting Started " + (page + 1) + "/" + steps.size(), NamedTextColor.GREEN)
        );
        fill(inv);
        inv.setItem(SLOT_BACK, backButton(page == 0 ? "Home" : "Previous page"));
        inv.setItem(SLOT_INFO, named(step.icon(), ChatColor.GREEN + step.title(), step.lines()));
        inv.setItem(22, named(Material.KNOWLEDGE_BOOK, ChatColor.GOLD + "CustomOre Siege Alpha",
                List.of(ChatColor.GRAY + "Page " + (page + 1) + " of " + steps.size())));
        if (page > 0) {
            inv.setItem(SLOT_PREV, named(Material.ARROW, ChatColor.YELLOW + "Previous",
                    List.of(ChatColor.GRAY + "Page " + page + " of " + steps.size())));
        }
        if (page < steps.size() - 1) {
            inv.setItem(SLOT_NEXT, named(Material.ARROW, ChatColor.YELLOW + "Next",
                    List.of(ChatColor.GRAY + "Page " + (page + 2) + " of " + steps.size())));
        }
        player.openInventory(inv);
    }

    public void openStationHub(Player player) {
        Inventory inv = createGuide(stationHolder("hub"),
                Component.text("Binding Mark Station", NamedTextColor.AQUA));
        fill(inv);
        inv.setItem(SLOT_BACK, backButton("Home"));
        inv.setItem(SLOT_INFO, named(Material.CRAFTING_TABLE,
                ChatColor.AQUA + "Binding Mark Station",
                List.of(
                        ChatColor.GRAY + "Claim furniture for reinforce binds",
                        ChatColor.DARK_GRAY + "Pick a topic below"
                )));

        inv.setItem(20, named(Material.CRAFTING_TABLE,
                ChatColor.YELLOW + "Craft the station",
                List.of(
                        ChatColor.GRAY + "Iron + Rune Shard + Crafting Table",
                        ChatColor.DARK_GRAY + "Vanilla crafting table recipe",
                        "",
                        ChatColor.YELLOW + "Click to view"
                )));
        inv.setItem(22, named(Material.LODESTONE,
                ChatColor.GREEN + "Plant & use",
                List.of(
                        ChatColor.GRAY + "How to place, open, retrieve",
                        ChatColor.GRAY + "Mark slot · BBB / BHB / BBB",
                        "",
                        ChatColor.YELLOW + "Click to view"
                )));
        inv.setItem(24, named(Material.OBSIDIAN,
                ChatColor.DARK_PURPLE + "Reinforce binds",
                List.of(
                        ChatColor.GRAY + "Browse Protection groups",
                        ChatColor.GRAY + "Each tier shows its bind recipe",
                        "",
                        ChatColor.YELLOW + "Click to open"
                )));
        player.openInventory(inv);
    }

    public void openStationCraft(Player player) {
        Inventory inv = createGuide(stationHolder("craft"),
                Component.text("Craft Station", NamedTextColor.YELLOW));
        fillDark(inv);
        inv.setItem(SLOT_BACK, backButton("Binding Station"));
        inv.setItem(SLOT_INFO, named(Material.CRAFTING_TABLE,
                ChatColor.YELLOW + "Craft Binding Mark Station",
                List.of(
                        ChatColor.GRAY + "Shaped recipe on a crafting table",
                        ChatColor.DARK_GRAY + "I = Iron Ingot · S = Rune Shard · C = Crafting Table"
                )));
        inv.setItem(SLOT_ARROW, named(Material.ARROW, ChatColor.YELLOW + "Craft",
                List.of(ChatColor.DARK_GRAY + "Vanilla crafting table")));

        ItemStack result = siegeService.getItems().createToolItem(SiegeToolType.BINDING_TABLE);
        ItemMeta resultMeta = result.getItemMeta();
        if (resultMeta != null) {
            resultMeta.setDisplayName(ChatColor.AQUA + "Result");
            resultMeta.setLore(List.of(ChatColor.GRAY + "Binding Mark Station"));
            result.setItemMeta(resultMeta);
        }
        inv.setItem(SLOT_RESULT, result);

        ItemStack iron = new ItemStack(Material.IRON_INGOT);
        ItemStack shard = siegeService.getItems().createManaCrystal(1);
        ItemStack table = new ItemStack(Material.CRAFTING_TABLE);
        // shape " I " / "ISI" / " C "
        ItemStack[] grid = {
                null, iron, null,
                iron, shard, iron,
                null, table, null
        };
        for (int i = 0; i < CRAFT_SLOTS.length; i++) {
            ItemStack cell = grid[i];
            inv.setItem(CRAFT_SLOTS[i], cell != null ? cell.clone() : SiegeGuiIcons.slot());
        }

        inv.setItem(40, named(Material.KNOWLEDGE_BOOK, ChatColor.AQUA + "After crafting", List.of(
                ChatColor.GRAY + "1. Stand in your claim as a member",
                ChatColor.GRAY + "2. Right-click a floor block to plant",
                ChatColor.GRAY + "3. Right-click the station to open",
                ChatColor.GRAY + "4. Sneak + left-click to retrieve",
                ChatColor.DARK_GRAY + "Max " + siegeService.getConfig().getBindingTableMaxPerClaim()
                        + " stations per claim"
        )));
        player.openInventory(inv);
    }

    public void openStationUse(Player player) {
        Inventory inv = createGuide(stationHolder("use"),
                Component.text("Station Layout", NamedTextColor.GREEN));
        fillDark(inv);
        inv.setItem(SLOT_BACK, backButton("Binding Station"));
        inv.setItem(SLOT_INFO, named(Material.LODESTONE,
                ChatColor.GREEN + "How binding works",
                List.of(
                        ChatColor.GRAY + "Mark + 8× base ring + 1× heart",
                        ChatColor.DARK_GRAY + "Pattern BBB / BHB / BBB"
                )));

        ItemStack markHint = siegeService.getItems().createManaCrystal(1);
        ItemMeta markMeta = markHint.getItemMeta();
        if (markMeta != null) {
            markMeta.setDisplayName(ChatColor.AQUA + "Mark slot");
            markMeta.setLore(List.of(
                    ChatColor.GRAY + "Required rune for the tier",
                    ChatColor.DARK_GRAY + "Shard / Seal / Glyph / Elder",
                    ChatColor.YELLOW + "Goes in the left mark slot"
            ));
            markHint.setItemMeta(markMeta);
        }
        inv.setItem(SLOT_MARK, markHint);

        ItemStack base = new ItemStack(Material.OAK_PLANKS);
        ItemStack heart = new ItemStack(Material.OAK_LOG);
        for (int i = 0; i < CRAFT_SLOTS.length; i++) {
            ItemStack ingredient = (i == 4) ? heart : base;
            ItemStack shown = ingredient.clone();
            ItemMeta meta = shown.getItemMeta();
            if (meta != null) {
                if (i == 4) {
                    meta.setDisplayName(ChatColor.GOLD + "Heart (center)");
                    meta.setLore(List.of(ChatColor.GRAY + "1× craft-secondary block"));
                } else {
                    meta.setDisplayName(ChatColor.WHITE + "Base ring");
                    meta.setLore(List.of(ChatColor.GRAY + "8× craft-base material"));
                }
                shown.setItemMeta(meta);
            }
            inv.setItem(CRAFT_SLOTS[i], shown);
        }

        inv.setItem(SLOT_ARROW, named(Material.ARROW, ChatColor.YELLOW + "Bind",
                List.of(ChatColor.DARK_GRAY + "Click result when valid")));
        inv.setItem(SLOT_RESULT, named(Material.OBSIDIAN, ChatColor.GREEN + "Reinforce result",
                List.of(ChatColor.GRAY + "Protection block for that tier")));

        inv.setItem(40, named(Material.KNOWLEDGE_BOOK, ChatColor.AQUA + "Rules", List.of(
                ChatColor.GRAY + "· Members only · claim floor plant",
                ChatColor.GRAY + "· Pattern: BBB / BHB / BBB + mark",
                ChatColor.GRAY + "· Mark uses durability (8/12/16/20)",
                ChatColor.GRAY + "· Not craftable on a normal table",
                ChatColor.DARK_GRAY + "Open Protection for each tier's mats"
        )));
        inv.setItem(42, named(Material.OBSIDIAN, ChatColor.LIGHT_PURPLE + "Browse Protection",
                List.of(ChatColor.YELLOW + "Click to open groups")));
        player.openInventory(inv);
    }

    public void openProtectionGroups(Player player) {
        Inventory inv = createGuide(
                holder(SiegeGuidePage.CATEGORY, "protection", 0, null, 0, 0, null),
                Component.text("Protection Groups", NamedTextColor.DARK_PURPLE)
        );
        fill(inv);
        inv.setItem(SLOT_INFO, named(Material.OBSIDIAN,
                ChatColor.DARK_PURPLE + "Protection",
                List.of(
                        ChatColor.GRAY + "Reinforce blocks by group",
                        ChatColor.AQUA + "Bind only at Binding Mark Station",
                        ChatColor.DARK_GRAY + "Click a group to browse blocks"
                )));
        inv.setItem(SLOT_BACK, backButton("Home"));

        for (int group = 1; group <= 4; group++) {
            List<ProtectionTier> tiers = siegeService.getConfig().protectionTiersInGroup(group);
            String label = groupLabel(group);
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "Tiers in group: " + ChatColor.WHITE + tiers.size());
            for (ProtectionTier pt : tiers) {
                lore.add(ChatColor.DARK_GRAY + "· T" + pt.tier() + " " + ChatColor.WHITE + pt.displayName());
            }
            lore.add("");
            lore.add(ChatColor.YELLOW + "Click to browse");
            inv.setItem(PROTECTION_GROUP_SLOTS[group - 1], named(groupMaterial(group),
                    ChatColor.LIGHT_PURPLE + "Group " + label,
                    lore));
        }
        player.openInventory(inv);
    }

    public void openProtectionGroup(Player player, int group) {
        List<ProtectionTier> tiers = siegeService.getConfig().protectionTiersInGroup(group);
        if (tiers.isEmpty()) {
            openProtectionGroups(player);
            return;
        }
        String label = groupLabel(group);
        Inventory inv = createGuide(
                holder(SiegeGuidePage.TIER, "protection", 0, null, 0, group, null),
                Component.text("Protection " + label, NamedTextColor.LIGHT_PURPLE)
        );
        fill(inv);
        inv.setItem(SLOT_BACK, backButton("Protection"));
        inv.setItem(SLOT_INFO, named(groupMaterial(group),
                ChatColor.LIGHT_PURPLE + "Protection · Group " + label,
                List.of(
                        ChatColor.GRAY + "Blocks in this group",
                        ChatColor.DARK_GRAY + "Click a block to view bind recipe"
                )));

        for (int i = 0; i < tiers.size() && i < CONTENT_SLOTS.length; i++) {
            ProtectionTier pt = tiers.get(i);
            inv.setItem(CONTENT_SLOTS[i], protectionBlockIcon(pt));
        }
        player.openInventory(inv);
    }

    public void openProtectionRecipe(Player player, String blockId) {
        Optional<ProtectionTier> tierOpt = siegeService.getConfig().protectionTierByBlockId(blockId);
        if (tierOpt.isEmpty()) {
            openProtectionGroups(player);
            return;
        }
        ProtectionTier pt = tierOpt.get();
        ItemStack result = protectionItem(pt.blockId());
        if (result == null || result.getType().isAir()) {
            result = named(Material.BARRIER, ChatColor.RED + pt.displayName(),
                    List.of(ChatColor.DARK_GRAY + "Missing ore definition: " + pt.blockId()));
        }

        Inventory inv = createGuide(
                holder(SiegeGuidePage.RECIPE, "protection", pt.tier(), null, 0, pt.group(), pt.blockId()),
                Component.text(pt.displayName(), NamedTextColor.GREEN)
        );
        fillDark(inv);
        inv.setItem(SLOT_BACK, backButton("Protection " + pt.groupLabel()));

        List<String> lore = new ArrayList<>();
        lore.add(ChatColor.GRAY + "Defense: " + ChatColor.WHITE + "Protection T" + pt.tier()
                + " · Group " + pt.groupLabel());
        lore.add(ChatColor.GRAY + "Online HP: " + ChatColor.WHITE + formatHp(pt.onlineHits()));
        lore.add(ChatColor.GRAY + "Offline HP: " + ChatColor.WHITE + formatHp(pt.offlineHits()));
        lore.add(ChatColor.AQUA + "Binding Mark Station only");
        ItemStack info = result.clone();
        ItemMeta infoMeta = info.getItemMeta();
        if (infoMeta != null) {
            infoMeta.setDisplayName(ChatColor.GREEN + pt.displayName());
            infoMeta.setLore(lore);
            info.setItemMeta(infoMeta);
        }
        inv.setItem(SLOT_INFO, info);

        inv.setItem(SLOT_ARROW, named(Material.LODESTONE, ChatColor.YELLOW + "Station bind",
                List.of(ChatColor.DARK_GRAY + "8× base ring + 1× heart + mark",
                        ChatColor.DARK_GRAY + "Pattern BBB / BHB / BBB")));
        ItemStack resultSlot = result.clone();
        ItemMeta resultMeta = resultSlot.getItemMeta();
        if (resultMeta != null) {
            resultMeta.setDisplayName(ChatColor.GREEN + "Result");
            resultMeta.setLore(List.of(ChatColor.GRAY + pt.displayName()));
            resultSlot.setItemMeta(resultMeta);
        }
        inv.setItem(SLOT_RESULT, resultSlot);

        ItemStack base = siegeService.craftBaseItem(pt.craftBase(), 1);
        ItemStack mana = siegeService.craftManaItem(pt.craftMana(), 1);
        ItemStack secondary = pt.hasCraftSecondary()
                ? siegeService.craftBaseItem(pt.craftSecondary(), 1)
                : null;
        for (int i = 0; i < CRAFT_SLOTS.length; i++) {
            ItemStack ingredient = (i == 4 && secondary != null) ? secondary : base;
            if (ingredient != null && !ingredient.getType().isAir()) {
                ItemStack shown = ingredient.clone();
                if (i == 4) {
                    ItemMeta meta = shown.getItemMeta();
                    if (meta != null) {
                        meta.setDisplayName(ChatColor.GOLD + "Heart");
                        meta.setLore(List.of(ChatColor.GRAY + prettyId(pt.craftSecondary())));
                        shown.setItemMeta(meta);
                    }
                }
                inv.setItem(CRAFT_SLOTS[i], shown);
            } else {
                inv.setItem(CRAFT_SLOTS[i], SiegeGuiIcons.slot());
            }
        }

        if (mana != null && !mana.getType().isAir()) {
            ItemStack mark = mana.clone();
            ItemMeta meta = mark.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(ChatColor.AQUA + "Mark slot");
                meta.setLore(List.of(
                        ChatColor.GRAY + prettyId(pt.craftMana()),
                        ChatColor.DARK_GRAY + "Left slot on the station"
                ));
                mark.setItemMeta(meta);
            }
            inv.setItem(SLOT_MARK, mark);
        } else {
            inv.setItem(SLOT_MARK, SiegeGuiIcons.slot());
        }

        List<String> craftLore = new ArrayList<>();
        craftLore.add(ChatColor.GRAY + "Binding Mark Station only");
        craftLore.add(ChatColor.GRAY + "8× base around 1× heart + mark");
        craftLore.add(ChatColor.DARK_GRAY + "Base: " + ChatColor.WHITE + prettyId(pt.craftBase()));
        if (pt.hasCraftSecondary()) {
            craftLore.add(ChatColor.DARK_GRAY + "Heart: " + ChatColor.WHITE + prettyId(pt.craftSecondary()));
        }
        craftLore.add(ChatColor.DARK_GRAY + "Mark: " + ChatColor.WHITE + prettyId(pt.craftMana()));
        inv.setItem(40, named(Material.KNOWLEDGE_BOOK, ChatColor.AQUA + "Station binding", craftLore));
        inv.setItem(42, stationShortcut());

        player.openInventory(inv);
    }

    public void openCategory(Player player, String category) {
        String key = category.toLowerCase(Locale.ROOT);
        Inventory inv = createGuide(
                holder(SiegeGuidePage.CATEGORY, key, 0, null, 0, 0, null),
                Component.text(titleCase(key) + " Defense", NamedTextColor.GOLD)
        );
        fill(inv);
        inv.setItem(SLOT_INFO, named(iconMaterial(key),
                ChatColor.GOLD + titleCase(key),
                List.of(
                        ChatColor.GRAY + "Any siege weapon can damage these",
                        ChatColor.GRAY + "Each block has its own HP",
                        ChatColor.DARK_GRAY + "Click a tier to list blocks"
                )));
        inv.setItem(SLOT_BACK, backButton("Home"));

        int[] tierSlots = {20, 21, 22, 23, 24};
        for (int t = 1; t <= 5; t++) {
            int slot = tierSlots[t - 1];
            Optional<SiegeConfig.DefenseTierEntry> entry = siegeService.getConfig().defenseTier(key, t);
            if (entry.isEmpty()) {
                inv.setItem(slot, named(Material.GRAY_DYE,
                        ChatColor.DARK_GRAY + "Tier " + t,
                        List.of(ChatColor.DARK_GRAY + "Not configured")));
                continue;
            }
            SiegeConfig.DefenseTierEntry e = entry.get();
            int count = e.materials().isEmpty() && "soft".equals(key)
                    ? -1
                    : e.materials().size();
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "Online HP: " + ChatColor.WHITE + formatHp(e.onlineHits()));
            lore.add(ChatColor.GRAY + "Offline HP: " + ChatColor.WHITE + formatHp(e.offlineHits()));
            lore.add(ChatColor.GRAY + "Weapons: " + ChatColor.WHITE + "any siege tool");
            if (count < 0) {
                lore.add(ChatColor.YELLOW + "Default for unlisted Protected blocks");
            } else {
                lore.add(ChatColor.GRAY + "Blocks: " + ChatColor.WHITE + count);
            }
            lore.add("");
            lore.add(ChatColor.YELLOW + "Click to browse");
            inv.setItem(slot, named(tierMaterial(t),
                    ChatColor.AQUA + "Tier " + t,
                    lore));
        }
        player.openInventory(inv);
    }

    public void openTier(Player player, String category, int tier, int listPage) {
        String key = category.toLowerCase(Locale.ROOT);
        Optional<SiegeConfig.DefenseTierEntry> entryOpt = siegeService.getConfig().defenseTier(key, tier);
        if (entryOpt.isEmpty()) {
            openCategory(player, key);
            return;
        }
        SiegeConfig.DefenseTierEntry entry = entryOpt.get();
        List<Material> materials = new ArrayList<>(entry.materials());
        boolean softDefault = materials.isEmpty() && "soft".equals(key);

        Inventory inv = createGuide(
                holder(SiegeGuidePage.TIER, key, tier, null, listPage, 0, null),
                Component.text(titleCase(key) + " T" + tier, NamedTextColor.AQUA)
        );
        fill(inv);
        inv.setItem(SLOT_BACK, backButton(titleCase(key)));
        List<String> infoLore = new ArrayList<>();
        infoLore.add(ChatColor.GRAY + "Online HP: " + ChatColor.WHITE + formatHp(entry.onlineHits())
                + ChatColor.GRAY + "  Offline HP: " + ChatColor.WHITE + formatHp(entry.offlineHits()));
        infoLore.add(ChatColor.GRAY + "Breach with: " + ChatColor.WHITE + "any siege weapon");
        if (softDefault) {
            infoLore.add(ChatColor.YELLOW + "Applies to any Protected block not listed elsewhere");
            infoLore.add(ChatColor.DARK_GRAY + "No single craft recipe — pick a listed soft block");
        } else {
            infoLore.add(ChatColor.DARK_GRAY + "Click a block to view craft recipe");
        }
        inv.setItem(SLOT_INFO, named(tierMaterial(tier),
                ChatColor.AQUA + titleCase(key) + " · Tier " + tier,
                infoLore));

        if (softDefault) {
            inv.setItem(22, named(Material.FIRE_CHARGE,
                    ChatColor.YELLOW + "Unlisted soft blocks",
                    List.of(
                            ChatColor.GRAY + "Hits: " + formatHp(entry.onlineHits())
                                    + " / " + formatHp(entry.offlineHits()),
                            ChatColor.GRAY + "Use Siege Blast Charge",
                            ChatColor.DARK_GRAY + "Browse soft T2–T5 for listed blocks"
                    )));
            player.openInventory(inv);
            return;
        }

        int perPage = CONTENT_SLOTS.length;
        int maxPage = Math.max(0, (materials.size() - 1) / perPage);
        int page = Math.max(0, Math.min(listPage, maxPage));
        int start = page * perPage;
        for (int i = 0; i < perPage; i++) {
            int index = start + i;
            if (index >= materials.size()) {
                break;
            }
            Material mat = materials.get(index);
            inv.setItem(CONTENT_SLOTS[i], blockIcon(mat, entry));
        }
        if (page > 0) {
            inv.setItem(SLOT_PREV, named(Material.ARROW, ChatColor.YELLOW + "Previous page",
                    List.of(ChatColor.GRAY + "Page " + page + " / " + (maxPage + 1))));
        }
        if (page < maxPage) {
            inv.setItem(SLOT_NEXT, named(Material.ARROW, ChatColor.YELLOW + "Next page",
                    List.of(ChatColor.GRAY + "Page " + (page + 2) + " / " + (maxPage + 1))));
        }
        player.openInventory(inv);
    }

    public void openRecipe(Player player, String category, int tier, Material material) {
        Optional<SiegeConfig.DefenseTierEntry> entryOpt = siegeService.getConfig().defenseTier(category, tier);
        Inventory inv = createGuide(
                holder(SiegeGuidePage.RECIPE, category, tier, material, 0, 0, null),
                Component.text(pretty(material), NamedTextColor.GREEN)
        );
        fillDark(inv);
        inv.setItem(SLOT_BACK, backButton(titleCase(category) + " T" + tier));

        List<String> lore = new ArrayList<>();
        if (entryOpt.isPresent()) {
            SiegeConfig.DefenseTierEntry e = entryOpt.get();
            lore.add(ChatColor.GRAY + "Defense: " + ChatColor.WHITE + e.displayLabel());
            lore.add(ChatColor.GRAY + "Online HP: " + ChatColor.WHITE + formatHp(e.onlineHits()));
            lore.add(ChatColor.GRAY + "Offline HP: " + ChatColor.WHITE + formatHp(e.offlineHits()));
            lore.add(ChatColor.GRAY + "Weapons: " + ChatColor.WHITE + "any siege tool");
        }
        inv.setItem(SLOT_INFO, named(material, ChatColor.GREEN + pretty(material), lore));

        inv.setItem(SLOT_ARROW, named(Material.CRAFTING_TABLE, ChatColor.YELLOW + "Craft recipe",
                List.of(ChatColor.DARK_GRAY + "Vanilla recipe for this block")));
        inv.setItem(SLOT_RESULT, named(material, ChatColor.GREEN + "Result",
                List.of(ChatColor.GRAY + pretty(material))));

        RecipeDisplay display = findRecipe(material);
        for (int i = 0; i < CRAFT_SLOTS.length; i++) {
            ItemStack ingredient = display.grid[i];
            if (ingredient != null && !ingredient.getType().isAir()) {
                inv.setItem(CRAFT_SLOTS[i], ingredient);
            } else {
                inv.setItem(CRAFT_SLOTS[i], SiegeGuiIcons.slot());
            }
        }

        inv.setItem(40, named(Material.KNOWLEDGE_BOOK,
                ChatColor.AQUA + display.kindLabel,
                display.notes));

        int tipSlot = 42;
        for (ItemStack tip : display.altTips) {
            if (tipSlot > 44) {
                break;
            }
            inv.setItem(tipSlot++, tip);
        }

        player.openInventory(inv);
    }

    public void handleClick(Player player, Inventory inventory, int slot) {
        if (!(inventory.getHolder() instanceof Holder holder)) {
            return;
        }
        ItemStack clicked = inventory.getItem(slot);
        if (SiegeGuiIcons.isFiller(clicked)) {
            return;
        }

        SiegeGuidePage page = holder.getPage();
        if (page == SiegeGuidePage.HOME) {
            if (slot == 10) {
                openGettingStarted(player, 0);
            } else if (slot == 19) {
                openProtectionGroups(player);
            } else if (slot == 21) {
                openCategory(player, "soft");
            } else if (slot == 23) {
                openCategory(player, "openings");
            } else if (slot == 25) {
                openCategory(player, "transparent");
            } else if (slot == 28) {
                openStationHub(player);
            }
        } else if (page == SiegeGuidePage.GETTING_STARTED) {
            if (slot == SLOT_BACK) {
                if (holder.getListPage() == 0) {
                    openHome(player);
                } else {
                    openGettingStarted(player, holder.getListPage() - 1);
                }
            } else if (slot == SLOT_PREV) {
                openGettingStarted(player, holder.getListPage() - 1);
            } else if (slot == SLOT_NEXT) {
                openGettingStarted(player, holder.getListPage() + 1);
            }
        } else if (page == SiegeGuidePage.STATION) {
            if (slot == SLOT_BACK) {
                if ("hub".equals(holder.getStationView())) {
                    openHome(player);
                } else {
                    openStationHub(player);
                }
                return;
            }
            String view = holder.getStationView();
            if ("hub".equals(view)) {
                if (slot == 20) {
                    openStationCraft(player);
                } else if (slot == 22) {
                    openStationUse(player);
                } else if (slot == 24) {
                    openProtectionGroups(player);
                }
            } else if ("use".equals(view) && slot == 42) {
                openProtectionGroups(player);
            }
        } else if (page == SiegeGuidePage.CATEGORY) {
            if (slot == SLOT_BACK) {
                openHome(player);
                return;
            }
            if ("protection".equals(holder.getCategory())) {
                int group = protectionGroupFromSlot(slot);
                if (group > 0) {
                    openProtectionGroup(player, group);
                }
                return;
            }
            int tier = tierFromSlot(slot);
            if (tier > 0) {
                openTier(player, holder.getCategory(), tier, 0);
            }
        } else if (page == SiegeGuidePage.TIER) {
            if (slot == SLOT_BACK) {
                if ("protection".equals(holder.getCategory())) {
                    openProtectionGroups(player);
                } else {
                    openCategory(player, holder.getCategory());
                }
                return;
            }
            if ("protection".equals(holder.getCategory())) {
                if (isContentSlot(slot) && clicked != null) {
                    Optional<String> oreId = siegeService.getPlugin().getOreManager().readOreId(clicked);
                    oreId.ifPresent(id -> openProtectionRecipe(player, id));
                }
                return;
            }
            if (slot == SLOT_PREV) {
                openTier(player, holder.getCategory(), holder.getTier(), holder.getListPage() - 1);
                return;
            }
            if (slot == SLOT_NEXT) {
                openTier(player, holder.getCategory(), holder.getTier(), holder.getListPage() + 1);
                return;
            }
            if (isContentSlot(slot) && clicked.getType().isBlock()) {
                openRecipe(player, holder.getCategory(), holder.getTier(), clicked.getType());
            }
        } else if (page == SiegeGuidePage.RECIPE) {
            if (slot == SLOT_BACK) {
                if (holder.getBlockId() != null) {
                    openProtectionGroup(player, holder.getProtectionGroup());
                } else {
                    openTier(player, holder.getCategory(), holder.getTier(), 0);
                }
                return;
            }
            if (holder.getBlockId() != null && slot == 42) {
                openStationHub(player);
            }
        }
    }

    private ItemStack stationShortcut() {
        ItemStack item = siegeService.getItems().createToolItem(SiegeToolType.BINDING_TABLE);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.AQUA + "Binding Mark Station");
            meta.setLore(List.of(
                    ChatColor.GRAY + "Open station guide",
                    ChatColor.YELLOW + "Click"
            ));
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack categoryIcon(String category, Material icon, String title, String subtitle) {
        List<SiegeConfig.DefenseTierEntry> tiers = siegeService.getConfig().defenseTiers(category);
        int blocks = tiers.stream().mapToInt(t -> t.materials().size()).sum();
        return named(icon, title, List.of(
                ChatColor.GRAY + subtitle,
                ChatColor.GRAY + "Tiers: " + ChatColor.WHITE + tiers.size(),
                ChatColor.GRAY + "Listed blocks: " + ChatColor.WHITE + blocks,
                "",
                ChatColor.YELLOW + "Click to open"
        ));
    }

    private ItemStack protectionBlockIcon(ProtectionTier pt) {
        ItemStack item = protectionItem(pt.blockId());
        if (item == null || item.getType().isAir()) {
            return named(Material.BARRIER, ChatColor.RED + pt.displayName(),
                    List.of(ChatColor.DARK_GRAY + "Missing: " + pt.blockId()));
        }
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.WHITE + pt.displayName());
            meta.setLore(List.of(
                    ChatColor.GRAY + "Protection T" + pt.tier() + " · Group " + pt.groupLabel(),
                    ChatColor.GRAY + "HP: " + ChatColor.WHITE + formatHp(pt.onlineHits())
                            + ChatColor.DARK_GRAY + " / " + formatHp(pt.offlineHits()) + " offline",
                    ChatColor.AQUA + "Bind at Binding Mark Station",
                    "",
                    ChatColor.YELLOW + "Sneak + place higher tier to upgrade",
                    ChatColor.GRAY + "Refunds craft mats by remaining HP%",
                    "",
                    ChatColor.YELLOW + "Click for bind recipe"
            ));
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack protectionItem(String blockId) {
        if (blockId == null) {
            return new ItemStack(Material.AIR);
        }
        Optional<OreDefinition> def = siegeService.getPlugin().getOreManager().getDefinition(blockId);
        return def.map(oreDefinition -> oreDefinition.createOreBlockItem(1)).orElseGet(() -> new ItemStack(Material.AIR));
    }

    private ItemStack howItWorks() {
        return named(Material.WRITABLE_BOOK, ChatColor.GOLD + "How siege works", List.of(
                ChatColor.GRAY + "1. Claim land with a Castle Core",
                ChatColor.GRAY + "2. Craft & plant Binding Mark Station",
                ChatColor.GRAY + "3. Bind reinforce (mark + base + heart)",
                ChatColor.GRAY + "4. Outsiders need siege weapons to breach",
                ChatColor.GRAY + "5. Higher tiers = more HP · cracks show damage",
                ChatColor.DARK_GRAY + "Offline cores use offline HP"
        ));
    }

    private ItemStack toolSummary() {
        return named(Material.IRON_AXE, ChatColor.AQUA + "Siege weapons", List.of(
                ChatColor.RED + "Boomstick " + ChatColor.GRAY + "— throw AoE",
                ChatColor.WHITE + "Sledge " + ChatColor.GRAY + "— melee hits",
                ChatColor.GREEN + "Acid " + ChatColor.GRAY + "— melee hits",
                ChatColor.GOLD + "Blast Charge " + ChatColor.GRAY + "— click AoE",
                ChatColor.GOLD + "Battering Ram " + ChatColor.GRAY + "— 3x3 plane smash",
                ChatColor.GOLD + "Flame Drill " + ChatColor.GRAY + "— 1x1 tunnel (shared charges)",
                ChatColor.GOLD + "Sapper Charge " + ChatColor.GRAY + "— floor dig → under-wall boom",
                ChatColor.GOLD + "Siege Ladder " + ChatColor.GRAY + "— leans on wall to climb",
                ChatColor.GOLD + "Siege Catapult " + ChatColor.GRAY + "— 3x3 plant, aim, lob",
                ChatColor.AQUA + "Repair Wand T1–T5 " + ChatColor.GRAY + "— sphere repair",
                ChatColor.AQUA + "Binding Station " + ChatColor.GRAY + "— reinforce binds",
                ChatColor.YELLOW + "Most weapons hit any Protected block",
                ChatColor.DARK_GRAY + "Ram/Drill share charges · leftovers refill either tool"
        ));
    }

    private ItemStack blockIcon(Material mat, SiegeConfig.DefenseTierEntry entry) {
        return named(mat, ChatColor.WHITE + pretty(mat), List.of(
                ChatColor.GRAY + entry.displayLabel(),
                ChatColor.GRAY + "HP: " + ChatColor.WHITE + formatHp(entry.onlineHits())
                        + ChatColor.DARK_GRAY + " / " + formatHp(entry.offlineHits()) + " offline",
                "",
                ChatColor.YELLOW + "Click for craft recipe"
        ));
    }

    private static RecipeDisplay findRecipe(Material material) {
        ItemStack resultProbe = new ItemStack(material);
        List<Recipe> recipes = Bukkit.getRecipesFor(resultProbe);
        RecipeDisplay best = null;
        List<ItemStack> alts = new ArrayList<>();

        for (Recipe recipe : recipes) {
            if (recipe instanceof ShapedRecipe shaped) {
                RecipeDisplay d = fromShaped(shaped);
                if (best == null || best.kindPriority > d.kindPriority) {
                    best = d;
                }
            } else if (recipe instanceof ShapelessRecipe shapeless) {
                RecipeDisplay d = fromShapeless(shapeless);
                if (best == null || best.kindPriority > d.kindPriority) {
                    best = d;
                }
            } else if (recipe instanceof StonecuttingRecipe stone) {
                alts.add(named(Material.STONECUTTER, ChatColor.AQUA + "Stonecutter",
                        List.of(ChatColor.GRAY + "Input: " + ChatColor.WHITE + choiceName(stone.getInputChoice()),
                                ChatColor.GRAY + "→ " + pretty(material))));
            } else if (recipe instanceof CookingRecipe<?> cooking) {
                alts.add(named(furnaceIcon(cooking), ChatColor.AQUA + cookingLabel(cooking),
                        List.of(ChatColor.GRAY + "Input: " + ChatColor.WHITE + choiceName(cooking.getInputChoice()),
                                ChatColor.GRAY + "→ " + pretty(material),
                                ChatColor.DARK_GRAY + "Cook time: " + (cooking.getCookingTime() / 20) + "s")));
            }
        }

        if (best == null) {
            best = new RecipeDisplay(
                    emptyGrid(),
                    alts.isEmpty() ? "No crafting recipe" : "See alternate recipes",
                    9,
                    alts.isEmpty()
                            ? List.of(ChatColor.GRAY + "This block is not crafted in a 3x3 grid",
                            ChatColor.DARK_GRAY + "It may be mined, traded, or cut")
                            : List.of(ChatColor.GRAY + "Use stonecutter / furnace recipes shown")
            );
        }
        best.altTips.addAll(alts);
        return best;
    }

    private static RecipeDisplay fromShaped(ShapedRecipe shaped) {
        ItemStack[] grid = emptyGrid();
        String[] shape = shaped.getShape();
        Map<Character, RecipeChoice> map = shaped.getChoiceMap();
        for (int row = 0; row < shape.length && row < 3; row++) {
            String line = shape[row];
            for (int col = 0; col < line.length() && col < 3; col++) {
                char key = line.charAt(col);
                if (key == ' ') {
                    continue;
                }
                grid[row * 3 + col] = choiceToItem(map.get(key));
            }
        }
        return new RecipeDisplay(grid, "Shaped crafting", 1,
                List.of(ChatColor.GRAY + "Place ingredients as shown"));
    }

    private static RecipeDisplay fromShapeless(ShapelessRecipe shapeless) {
        ItemStack[] grid = emptyGrid();
        List<RecipeChoice> choices = shapeless.getChoiceList();
        for (int i = 0; i < choices.size() && i < 9; i++) {
            grid[i] = choiceToItem(choices.get(i));
        }
        return new RecipeDisplay(grid, "Shapeless crafting", 2,
                List.of(ChatColor.GRAY + "Ingredients can be in any order"));
    }

    private static ItemStack choiceToItem(RecipeChoice choice) {
        if (choice == null) {
            return new ItemStack(Material.AIR);
        }
        if (choice instanceof RecipeChoice.MaterialChoice mat) {
            List<Material> choices = mat.getChoices();
            if (choices.isEmpty()) {
                return new ItemStack(Material.AIR);
            }
            ItemStack stack = new ItemStack(choices.getFirst());
            ItemMeta meta = stack.getItemMeta();
            if (meta != null && choices.size() > 1) {
                List<String> lore = new ArrayList<>();
                lore.add(ChatColor.DARK_GRAY + "Any of:");
                for (int i = 0; i < Math.min(8, choices.size()); i++) {
                    lore.add(ChatColor.GRAY + "- " + pretty(choices.get(i)));
                }
                if (choices.size() > 8) {
                    lore.add(ChatColor.DARK_GRAY + "... +" + (choices.size() - 8) + " more");
                }
                meta.setLore(lore);
                stack.setItemMeta(meta);
            }
            return stack;
        }
        if (choice instanceof RecipeChoice.ExactChoice exact) {
            List<ItemStack> choices = exact.getChoices();
            return choices.isEmpty() ? new ItemStack(Material.AIR) : choices.getFirst().clone();
        }
        return new ItemStack(Material.AIR);
    }

    private static String choiceName(RecipeChoice choice) {
        ItemStack item = choiceToItem(choice);
        return item.getType().isAir() ? "?" : pretty(item.getType());
    }

    private static Material furnaceIcon(CookingRecipe<?> cooking) {
        String name = cooking.getClass().getSimpleName().toLowerCase(Locale.ROOT);
        if (name.contains("blast")) {
            return Material.BLAST_FURNACE;
        }
        if (name.contains("smok")) {
            return Material.SMOKER;
        }
        if (name.contains("camp")) {
            return Material.CAMPFIRE;
        }
        return Material.FURNACE;
    }

    private static String cookingLabel(CookingRecipe<?> cooking) {
        String name = cooking.getClass().getSimpleName();
        if (name.contains("Blast")) {
            return "Blast furnace";
        }
        if (name.contains("Smok")) {
            return "Smoker";
        }
        if (name.contains("Camp")) {
            return "Campfire";
        }
        return "Furnace";
    }

    private static ItemStack[] emptyGrid() {
        ItemStack[] grid = new ItemStack[9];
        Arrays.fill(grid, new ItemStack(Material.AIR));
        return grid;
    }

    private static int tierFromSlot(int slot) {
        return switch (slot) {
            case 20 -> 1;
            case 21 -> 2;
            case 22 -> 3;
            case 23 -> 4;
            case 24 -> 5;
            default -> -1;
        };
    }

    private static int protectionGroupFromSlot(int slot) {
        for (int i = 0; i < PROTECTION_GROUP_SLOTS.length; i++) {
            if (PROTECTION_GROUP_SLOTS[i] == slot) {
                return i + 1;
            }
        }
        return -1;
    }

    private static boolean isContentSlot(int slot) {
        for (int contentSlot : CONTENT_SLOTS) {
            if (contentSlot == slot) {
                return true;
            }
        }
        return false;
    }

    private static Material iconMaterial(String category) {
        return switch (category) {
            case "protection" -> Material.OBSIDIAN;
            case "soft" -> Material.FIRE_CHARGE;
            case "openings" -> Material.OAK_DOOR;
            case "transparent" -> Material.GLASS;
            default -> Material.BOOK;
        };
    }

    private static Material groupMaterial(int group) {
        return switch (group) {
            case 2 -> Material.GOLD_BLOCK;
            case 3 -> Material.DIAMOND_BLOCK;
            case 4 -> Material.NETHERITE_BLOCK;
            default -> Material.IRON_BLOCK;
        };
    }

    private static String groupLabel(int group) {
        return switch (group) {
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            default -> "I";
        };
    }

    private static Material tierMaterial(int tier) {
        return switch (tier) {
            case 1 -> Material.COAL;
            case 2 -> Material.IRON_INGOT;
            case 3 -> Material.GOLD_INGOT;
            case 4 -> Material.DIAMOND;
            default -> Material.NETHERITE_INGOT;
        };
    }

    private static ItemStack backButton(String where) {
        return named(Material.ARROW, ChatColor.YELLOW + "Back",
                List.of(ChatColor.GRAY + "Return to " + where));
    }

    private static void fill(Inventory inv) {
        ItemStack pane = SiegeGuiIcons.blank();
        for (int i = 0; i < SIZE; i++) {
            inv.setItem(i, pane.clone());
        }
    }

    private static void fillDark(Inventory inv) {
        fill(inv);
    }

    private static ItemStack named(Material material, String name, List<String> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            if (lore != null && !lore.isEmpty()) {
                meta.setLore(lore);
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    private static String pretty(Material material) {
        String raw = material.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return prettyId(raw);
    }

    private static String prettyId(String id) {
        if (id == null || id.isEmpty()) {
            return "";
        }
        String raw = id.toLowerCase(Locale.ROOT).replace('_', ' ').replace('-', ' ');
        StringBuilder out = new StringBuilder();
        for (String part : raw.split(" ")) {
            if (part.isEmpty()) {
                continue;
            }
            if (!out.isEmpty()) {
                out.append(' ');
            }
            out.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return out.toString();
    }

    private static String formatHp(long value) {
        if (value < 1_000L) {
            return Long.toString(value);
        }
        if (value < 1_000_000L) {
            return String.format("%.1fK", value / 1_000.0);
        }
        if (value < 1_000_000_000L) {
            return String.format("%.1fM", value / 1_000_000.0);
        }
        if (value < 1_000_000_000_000L) {
            return String.format("%.1fB", value / 1_000_000_000.0);
        }
        return String.format("%.1fT", value / 1_000_000_000_000.0);
    }

    private static String titleCase(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        return Character.toUpperCase(input.charAt(0)) + input.substring(1).toLowerCase(Locale.ROOT);
    }

    private static List<GuideStep> gettingStartedSteps() {
        return List.of(
                new GuideStep("Welcome", Material.WRITTEN_BOOK, List.of(
                        ChatColor.GRAY + "· Welcome to CustomOre Siege Alpha",
                        ChatColor.GRAY + "· Build a keep, defend it, and raid rivals",
                        ChatColor.YELLOW + "· Start with /siege or this guide book"
                )),
                new GuideStep("Your Keep", Material.BEACON, List.of(
                        ChatColor.GRAY + "· Place a Castle Core to claim land",
                        ChatColor.GRAY + "· Invite allies with /ally <player>",
                        ChatColor.GRAY + "· Check your core with /csi siege status"
                )),
                new GuideStep("Runes", Material.AMETHYST_SHARD, List.of(
                        ChatColor.GRAY + "· Rune Shards fuel progression",
                        ChatColor.GRAY + "· Seals unlock stronger bindings",
                        ChatColor.GRAY + "· Keep materials ready before upgrading"
                )),
                new GuideStep("Binding Station", Material.CRAFTING_TABLE, List.of(
                        ChatColor.GRAY + "· Craft and place a Binding Mark Station",
                        ChatColor.GRAY + "· Bind 8 base blocks + heart + rune mark",
                        ChatColor.GRAY + "· Use it to create reinforced defenses"
                )),
                new GuideStep("Progression", Material.EXPERIENCE_BOTTLE, List.of(
                        ChatColor.GRAY + "· Upgrade the core to expand your claim",
                        ChatColor.GRAY + "· Higher tiers unlock stronger tools",
                        ChatColor.GRAY + "· Damaged and decayed cores need attention"
                )),
                new GuideStep("Siege Tools & Supply", Material.IRON_AXE, List.of(
                        ChatColor.GRAY + "· Ram, sledge, ladder, and breaker breach keeps",
                        ChatColor.GRAY + "· Deployments spend regenerating Siege Supply",
                        ChatColor.YELLOW + "· Use /supply to view and refresh it"
                )),
                new GuideStep("Raiding", Material.RED_BANNER, List.of(
                        ChatColor.GRAY + "· Plant a Raid Flag in a foreign claim",
                        ChatColor.GRAY + "· Defenders can destroy it during warmup",
                        ChatColor.GRAY + "· Use /raidinfo while standing in a claim"
                )),
                new GuideStep("Defense", Material.OBSIDIAN, List.of(
                        ChatColor.GRAY + "· Reinforce key walls at the Binding Station",
                        ChatColor.GRAY + "· Repair defenses and protect raid flags",
                        ChatColor.GRAY + "· Gates, oil, and allies slow attackers"
                )),
                new GuideStep("Commands", Material.COMMAND_BLOCK, List.of(
                        ChatColor.GRAY + "· /siege  /ally  /join  /leavekeep",
                        ChatColor.GRAY + "· /supply  /raidinfo  /lang en|th",
                        ChatColor.GRAY + "· /csi siege guide opens this menu"
                )),
                new GuideStep("Alpha Limits", Material.BARRIER, List.of(
                        ChatColor.GRAY + "· Alpha systems may change between patches",
                        ChatColor.GRAY + "· Report exploits and balance issues to staff",
                        ChatColor.YELLOW + "· Admins can use /alphakit [player]"
                ))
        );
    }

    private record GuideStep(String title, Material icon, List<String> lines) {
    }

    private static final class RecipeDisplay {
        private final ItemStack[] grid;
        private final String kindLabel;
        private final int kindPriority;
        private final List<String> notes;
        private final List<ItemStack> altTips = new ArrayList<>();

        private RecipeDisplay(ItemStack[] grid, String kindLabel, int kindPriority, List<String> notes) {
            this.grid = grid;
            this.kindLabel = kindLabel;
            this.kindPriority = kindPriority;
            this.notes = notes;
        }
    }
}
