package com.customore.siege.guard;

import org.bukkit.Location;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Claim-bound defense NPC data. Combat HP is tracked here (not Entity health alone)
 * so regen / raid rules stay under plugin control.
 */
public final class CastleGuard {

    private final UUID id;
    private final UUID coreId;
    private String name;
    private GuardMode mode;
    private Location home;
    private final List<Location> patrolPoints = new ArrayList<>();
    /** Snapshot: helmet, chest, legs, boots, mainhand, offhand. */
    private ItemStack[] equipment = new ItemStack[6];
    private double maxHp;
    private double currentHp;
    private int npcId = -1;
    private long respawnAt;
    private UUID recentDamager;
    private long recentDamagerAt;
    private int stuckTicks;
    private int patrolIndex;
    private long lastAttackAt;

    public CastleGuard(UUID id, UUID coreId, String name, GuardMode mode, Location home, double maxHp) {
        this.id = id;
        this.coreId = coreId;
        this.name = name == null || name.isBlank() ? "Castle Guard" : name;
        this.mode = mode == null ? GuardMode.MELEE : mode;
        this.home = home;
        this.maxHp = Math.max(1.0, maxHp);
        this.currentHp = this.maxHp;
    }

    public UUID getId() {
        return id;
    }

    public UUID getCoreId() {
        return coreId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        if (name != null && !name.isBlank()) {
            this.name = name;
        }
    }

    public GuardMode getMode() {
        return mode;
    }

    public void setMode(GuardMode mode) {
        this.mode = mode == null ? GuardMode.MELEE : mode;
    }

    public Location getHome() {
        return home;
    }

    public void setHome(Location home) {
        this.home = home;
    }

    public List<Location> getPatrolPoints() {
        return patrolPoints;
    }

    public ItemStack[] getEquipment() {
        return equipment;
    }

    public void setEquipment(ItemStack[] equipment) {
        this.equipment = equipment == null ? new ItemStack[6] : equipment;
    }

    public ItemStack getEquipSlot(int index) {
        if (index < 0 || index >= equipment.length) {
            return null;
        }
        return equipment[index];
    }

    public void setEquipSlot(int index, ItemStack stack) {
        if (index < 0 || index >= equipment.length) {
            return;
        }
        equipment[index] = stack == null || stack.getType().isAir() ? null : stack.clone();
    }

    public double getMaxHp() {
        return maxHp;
    }

    public void setMaxHp(double maxHp) {
        this.maxHp = Math.max(1.0, maxHp);
        if (currentHp > this.maxHp) {
            currentHp = this.maxHp;
        }
    }

    public double getCurrentHp() {
        return currentHp;
    }

    public void setCurrentHp(double currentHp) {
        this.currentHp = Math.max(0.0, Math.min(maxHp, currentHp));
    }

    public boolean isDead() {
        return currentHp <= 0.0 || respawnAt > 0L;
    }

    public int getNpcId() {
        return npcId;
    }

    public void setNpcId(int npcId) {
        this.npcId = npcId;
    }

    public long getRespawnAt() {
        return respawnAt;
    }

    public void setRespawnAt(long respawnAt) {
        this.respawnAt = Math.max(0L, respawnAt);
    }

    public UUID getRecentDamager() {
        return recentDamager;
    }

    public long getRecentDamagerAt() {
        return recentDamagerAt;
    }

    public void recordDamager(UUID damagerId) {
        if (damagerId == null) {
            return;
        }
        this.recentDamager = damagerId;
        this.recentDamagerAt = System.currentTimeMillis();
    }

    public void clearRecentDamager() {
        this.recentDamager = null;
        this.recentDamagerAt = 0L;
    }

    public int getStuckTicks() {
        return stuckTicks;
    }

    public void setStuckTicks(int stuckTicks) {
        this.stuckTicks = Math.max(0, stuckTicks);
    }

    public int getPatrolIndex() {
        return patrolIndex;
    }

    public void setPatrolIndex(int patrolIndex) {
        this.patrolIndex = Math.max(0, patrolIndex);
    }

    public long getLastAttackAt() {
        return lastAttackAt;
    }

    public void setLastAttackAt(long lastAttackAt) {
        this.lastAttackAt = lastAttackAt;
    }
}
