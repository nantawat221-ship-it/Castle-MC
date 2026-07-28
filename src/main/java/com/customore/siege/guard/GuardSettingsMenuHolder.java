package com.customore.siege.guard;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.UUID;

/** Guard settings / equipment GUI holder (top-level for Paper remapped nested-class safety). */
public final class GuardSettingsMenuHolder implements InventoryHolder {

    public enum Type {
        MAIN,
        EQUIP,
        PATROL
    }

    private final UUID guardId;
    private final Type type;
    private Inventory inventory;
    /** When true, next block click sets home / adds a patrol point. */
    private boolean awaitingLocation;

    public GuardSettingsMenuHolder(UUID guardId, Type type) {
        this.guardId = guardId;
        this.type = type;
    }

    public void attach(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public UUID getGuardId() {
        return guardId;
    }

    public Type getType() {
        return type;
    }

    public boolean isAwaitingLocation() {
        return awaitingLocation;
    }

    public void setAwaitingLocation(boolean awaitingLocation) {
        this.awaitingLocation = awaitingLocation;
    }
}
