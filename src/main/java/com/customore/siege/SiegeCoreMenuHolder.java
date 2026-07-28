package com.customore.siege;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.UUID;

/** Castle Core GUI holder (top-level to avoid Paper remapped nested-class loss). */
public final class SiegeCoreMenuHolder implements InventoryHolder {
    private final UUID coreId;
    private final SiegeCoreMenuType type;
    private Inventory inventory;

    public SiegeCoreMenuHolder(UUID coreId, SiegeCoreMenuType type) {
        this.coreId = coreId;
        this.type = type;
    }

    public void attach(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public UUID getCoreId() {
        return coreId;
    }

    public SiegeCoreMenuType getType() {
        return type;
    }
}
