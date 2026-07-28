package com.customore.siege;

import com.customore.recipe.ReinforceBindMatcher;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Binding Mark Station — custom {@code binding_station} overlay on a double chest.
 * Texture art: mark (left) + 3×3 bind + arrow + out (right).
 */
public final class BindingMarkStationMenu {

    public static final int SIZE = 54;
    public static final int SLOT_MARK = 28;
    public static final int[] CRAFT_SLOTS = {21, 22, 23, 30, 31, 32, 39, 40, 41};
    public static final int SLOT_ARROW = 33;
    public static final int SLOT_RESULT = 34;

    public static final int CMD_WALL = 5116;
    public static final int CMD_CRAFT = 5117;
    public static final int CMD_MARK_SLOT = 5118;

    private static final Key GUI_FONT = Key.key("customore", "binding_station");
    /** −8px + glyph; ascent 14 (calibrated). */
    private static final String GUI_TITLE = "\uE112\uE100";

    private final SiegeService siegeService;

    public BindingMarkStationMenu(SiegeService siegeService) {
        this.siegeService = siegeService;
    }

    public boolean isMenuInventory(Inventory inventory) {
        return inventory != null && inventory.getHolder() instanceof BindingMarkStationMenuHolder;
    }

    private static Component guiTitle() {
        // Overlay glyph (white) — readable name is painted into the texture title bar.
        return Component.text(GUI_TITLE, Style.style(TextColor.color(0xFFFFFF)).font(GUI_FONT));
    }

    public void open(Player player, BindingMarkStationService.DeployedStation station) {
        BindingMarkStationMenuHolder holder = new BindingMarkStationMenuHolder(station);
        Inventory inv;
        try {
            inv = Bukkit.createInventory(holder, SIZE, guiTitle());
        } catch (Exception ex) {
            inv = Bukkit.createInventory(holder, SIZE, Component.text("Binding Mark Station"));
        }
        holder.attach(inv);
        render(holder);
        player.openInventory(inv);
    }

    public void render(BindingMarkStationMenuHolder holder) {
        Inventory inv = holder.inventory;
        if (inv == null) {
            return;
        }
        ItemStack mark = cloneOrNull(inv.getItem(SLOT_MARK));
        ItemStack[] grid = readGrid(inv);

        fillChrome(inv);

        if (mark != null && !SiegeGuiIcons.isFiller(mark) && mark.getType() != Material.AIR) {
            inv.setItem(SLOT_MARK, mark);
        }
        for (int i = 0; i < CRAFT_SLOTS.length; i++) {
            ItemStack cell = grid[i];
            if (cell != null && !SiegeGuiIcons.isFiller(cell) && cell.getType() != Material.AIR) {
                inv.setItem(CRAFT_SLOTS[i], cell);
            }
        }

        refreshResult(holder);
    }

    private void fillChrome(Inventory inv) {
        // No filler items — empty air so the custom GUI texture shows through.
        for (int i = 0; i < SIZE; i++) {
            inv.setItem(i, null);
        }
    }

    public void refreshResult(BindingMarkStationMenuHolder holder) {
        Inventory inv = holder.inventory;
        if (inv == null) {
            return;
        }
        ItemStack mark = liveMark(inv);
        ItemStack[] grid = liveGrid(inv);
        ItemStack result = ReinforceBindMatcher.matchAny(siegeService, mark, grid);
        holder.previewResult = result;
        if (result != null) {
            ItemStack show = result.clone();
            ItemMeta meta = show.getItemMeta();
            if (meta != null) {
                List<String> lore = meta.hasLore() && meta.getLore() != null
                        ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
                lore.add(ChatColor.GREEN + "Click to bind");
                meta.setLore(lore);
                show.setItemMeta(meta);
            }
            inv.setItem(SLOT_RESULT, show);
        } else {
            inv.setItem(SLOT_RESULT, null);
        }
    }

    public void handleClick(Player player, InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof BindingMarkStationMenuHolder holder)) {
            return;
        }
        int raw = event.getRawSlot();
        boolean topClick = raw < top.getSize();

        if (topClick && raw == SLOT_RESULT) {
            event.setCancelled(true);
            tryTakeResult(player, holder);
            return;
        }

        if (topClick && (raw == SLOT_ARROW || isChromeSlot(raw))) {
            event.setCancelled(true);
            return;
        }

        if (topClick && (raw == SLOT_MARK || isCraftSlot(raw))) {
            event.setCancelled(true);
            handleCraftSlotClick(player, holder, top, raw, event);
            return;
        }

        if (topClick) {
            event.setCancelled(true);
            return;
        }

        if (!topClick && event.isShiftClick()) {
            event.setCancelled(true);
            tryShiftIntoStation(player, holder, event.getCurrentItem());
        }
    }

    private void handleCraftSlotClick(Player player, BindingMarkStationMenuHolder holder, Inventory top, int raw,
                                      InventoryClickEvent event) {
        ItemStack cursor = event.getCursor();
        ItemStack slotItem = top.getItem(raw);
        boolean slotEmpty = isEmpty(slotItem);

        if (event.isShiftClick()) {
            if (!slotEmpty) {
                ItemStack take = slotItem.clone();
                top.setItem(raw, placeholderFor(raw));
                Map<Integer, ItemStack> overflow = player.getInventory().addItem(take);
                overflow.values().forEach(left -> player.getWorld().dropItemNaturally(player.getLocation(), left));
            }
            refreshResult(holder);
            return;
        }

        if (slotEmpty) {
            if (cursor != null && !cursor.getType().isAir()) {
                ItemStack place = cursor.clone();
                place.setAmount(1);
                top.setItem(raw, place);
                if (cursor.getAmount() <= 1) {
                    event.getView().setCursor(null);
                } else {
                    cursor.setAmount(cursor.getAmount() - 1);
                    event.getView().setCursor(cursor);
                }
            }
        } else {
            ItemStack take = slotItem.clone();
            if (cursor == null || cursor.getType().isAir()) {
                top.setItem(raw, placeholderFor(raw));
                event.getView().setCursor(take);
            } else if (cursor.isSimilar(take)) {
                int can = Math.min(cursor.getMaxStackSize() - cursor.getAmount(), take.getAmount());
                if (can > 0) {
                    cursor.setAmount(cursor.getAmount() + can);
                    event.getView().setCursor(cursor);
                    int left = take.getAmount() - can;
                    if (left <= 0) {
                        top.setItem(raw, placeholderFor(raw));
                    } else {
                        take.setAmount(left);
                        top.setItem(raw, take);
                    }
                }
            } else {
                ItemStack place = cursor.clone();
                place.setAmount(1);
                top.setItem(raw, place);
                if (cursor.getAmount() <= 1) {
                    event.getView().setCursor(take);
                } else {
                    cursor.setAmount(cursor.getAmount() - 1);
                    event.getView().setCursor(cursor);
                    Map<Integer, ItemStack> overflow = player.getInventory().addItem(take);
                    overflow.values().forEach(left ->
                            player.getWorld().dropItemNaturally(player.getLocation(), left));
                }
            }
        }
        refreshResult(holder);
    }

    private void tryShiftIntoStation(Player player, BindingMarkStationMenuHolder holder, ItemStack stack) {
        if (stack == null || stack.getType().isAir()) {
            return;
        }
        Inventory top = holder.inventory;
        if (siegeService.getItems().isManaCrystal(stack)
                || siegeService.getItems().isManaGem(stack)
                || siegeService.getItems().isManaStone(stack)
                || siegeService.getItems().isManaRune(stack)) {
            if (isEmpty(top.getItem(SLOT_MARK))) {
                ItemStack one = stack.clone();
                one.setAmount(1);
                top.setItem(SLOT_MARK, one);
                stack.setAmount(stack.getAmount() - 1);
                refreshResult(holder);
                return;
            }
        }
        for (int s : CRAFT_SLOTS) {
            if (isEmpty(top.getItem(s))) {
                ItemStack one = stack.clone();
                one.setAmount(1);
                top.setItem(s, one);
                stack.setAmount(stack.getAmount() - 1);
                refreshResult(holder);
                return;
            }
        }
    }

    private ItemStack placeholderFor(int raw) {
        return null;
    }

    public void handleDrag(Player player, InventoryDragEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof BindingMarkStationMenuHolder holder)) {
            return;
        }
        for (int slot : event.getRawSlots()) {
            if (slot < top.getSize() && slot != SLOT_MARK && !isCraftSlot(slot)) {
                event.setCancelled(true);
                return;
            }
        }
        Bukkit.getScheduler().runTask(siegeService.getPlugin(), () -> refreshResult(holder));
    }

    public void handleClose(Player player, Inventory inventory) {
        if (!(inventory.getHolder() instanceof BindingMarkStationMenuHolder)) {
            return;
        }
        returnSlot(player, inventory, SLOT_MARK);
        for (int s : CRAFT_SLOTS) {
            returnSlot(player, inventory, s);
        }
    }

    private void tryTakeResult(Player player, BindingMarkStationMenuHolder holder) {
        Inventory inv = holder.inventory;
        ItemStack mark = liveMark(inv);
        ItemStack[] grid = liveGrid(inv);
        ProtectionTier matched = ReinforceBindMatcher.matchAnyTier(siegeService, mark, grid);
        ItemStack result = matched == null ? null : ReinforceBindMatcher.match(siegeService, matched, mark, grid);
        if (matched == null || result == null) {
            player.sendMessage(ChatColor.RED + "No matching bind recipe.");
            refreshResult(holder);
            return;
        }
        ItemStack markLive = inv.getItem(SLOT_MARK);
        if (isMarkPlaceholder(markLive) || SiegeGuiIcons.isFiller(markLive)) {
            markLive = null;
        }
        ItemStack[] live = new ItemStack[9];
        for (int i = 0; i < 9; i++) {
            ItemStack cell = inv.getItem(CRAFT_SLOTS[i]);
            live[i] = SiegeGuiIcons.isFiller(cell) ? null : cell;
        }
        ReinforceBindMatcher.consumeInputs(siegeService, matched, markLive, live);
        if (markLive == null || markLive.getAmount() <= 0 || markLive.getType().isAir()) {
            inv.setItem(SLOT_MARK, null);
        }
        for (int i = 0; i < 9; i++) {
            ItemStack cell = live[i];
            if (cell == null || cell.getAmount() <= 0 || cell.getType().isAir()) {
                inv.setItem(CRAFT_SLOTS[i], null);
            } else {
                inv.setItem(CRAFT_SLOTS[i], cell);
            }
        }
        Map<Integer, ItemStack> overflow = player.getInventory().addItem(result);
        overflow.values().forEach(left -> player.getWorld().dropItemNaturally(player.getLocation(), left));
        player.playSound(player.getLocation(), org.bukkit.Sound.BLOCK_ANVIL_USE, 0.5f, 1.4f);
        refreshResult(holder);
    }

    private void returnSlot(Player player, Inventory inv, int slot) {
        ItemStack item = inv.getItem(slot);
        if (item == null || item.getType().isAir() || SiegeGuiIcons.isFiller(item) || isMarkPlaceholder(item)) {
            inv.setItem(slot, null);
            return;
        }
        Map<Integer, ItemStack> overflow = player.getInventory().addItem(item.clone());
        overflow.values().forEach(left -> player.getWorld().dropItemNaturally(player.getLocation(), left));
        inv.setItem(slot, null);
    }

    private static boolean isChromeSlot(int slot) {
        if (slot == SLOT_MARK || isCraftSlot(slot) || slot == SLOT_RESULT) {
            return false;
        }
        return slot >= 0 && slot < SIZE;
    }

    private static boolean isCraftSlot(int slot) {
        for (int s : CRAFT_SLOTS) {
            if (s == slot) {
                return true;
            }
        }
        return false;
    }

    private ItemStack liveMark(Inventory inv) {
        ItemStack mark = inv.getItem(SLOT_MARK);
        if (mark == null || SiegeGuiIcons.isFiller(mark) || isMarkPlaceholder(mark)) {
            return null;
        }
        return mark;
    }

    private ItemStack[] liveGrid(Inventory inv) {
        ItemStack[] grid = new ItemStack[9];
        for (int i = 0; i < 9; i++) {
            ItemStack cell = inv.getItem(CRAFT_SLOTS[i]);
            grid[i] = (cell == null || SiegeGuiIcons.isFiller(cell)) ? null : cell;
        }
        return grid;
    }

    private ItemStack[] readGrid(Inventory inv) {
        return liveGrid(inv);
    }

    private static boolean isMarkPlaceholder(ItemStack item) {
        if (item == null || item.getType() != Material.PAPER || !item.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.hasCustomModelData() && meta.getCustomModelData() == CMD_MARK_SLOT;
    }

    private static boolean isEmpty(ItemStack item) {
        return item == null || item.getType().isAir()
                || SiegeGuiIcons.isFiller(item) || isMarkPlaceholder(item);
    }

    private static ItemStack cloneOrNull(ItemStack item) {
        return item == null ? null : item.clone();
    }

    private static ItemStack paper(int cmd, String name, List<String> lore) {
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            meta.setCustomModelData(cmd);
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

}
