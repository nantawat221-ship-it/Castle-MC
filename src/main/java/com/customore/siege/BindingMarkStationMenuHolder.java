package com.customore.siege;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

/** Binding Mark Station GUI holder (top-level to avoid Paper remapped nested-class loss). */
public final class BindingMarkStationMenuHolder implements InventoryHolder {
    final BindingMarkStationService.DeployedStation station;
    Inventory inventory;
    org.bukkit.inventory.ItemStack previewResult;

    BindingMarkStationMenuHolder(BindingMarkStationService.DeployedStation station) {
        this.station = station;
    }

    void attach(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
