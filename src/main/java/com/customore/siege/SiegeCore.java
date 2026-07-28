package com.customore.siege;

import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class SiegeCore {

    private final UUID id;
    private String worldName;
    /** Stable world identity — used to drop claims when a world folder is recreated. */
    private UUID worldUid;
    private int x;
    private int y;
    private int z;
    private UUID leader;
    private final Set<UUID> members;
    private CoreTier tier;
    private CoreState state;
    private long lastDamageAt;
    private long lastFuelConsumeAt;
    private long offlineBufferStartedAt;
    private long downedUntil;
    private long raidStartedAt;
    /** Absolute millis when a new Raid Flag may be planted. */
    private long rebuildCooldownUntil;
    /** 0 = full HP, 1 = broken (during active raid dig). Runtime only. */
    private float raidDigDamage;
    private List<ItemStack> fuelContents;

    public SiegeCore(
            UUID id,
            String worldName,
            UUID worldUid,
            int x,
            int y,
            int z,
            UUID leader,
            Set<UUID> members,
            CoreTier tier,
            CoreState state,
            long lastDamageAt,
            long lastFuelConsumeAt,
            long offlineBufferStartedAt,
            long downedUntil,
            long raidStartedAt,
            List<ItemStack> fuelContents
    ) {
        this(id, worldName, worldUid, x, y, z, leader, members, tier, state, lastDamageAt,
                lastFuelConsumeAt, offlineBufferStartedAt, downedUntil, raidStartedAt, 0L, fuelContents);
    }

    public SiegeCore(
            UUID id,
            String worldName,
            UUID worldUid,
            int x,
            int y,
            int z,
            UUID leader,
            Set<UUID> members,
            CoreTier tier,
            CoreState state,
            long lastDamageAt,
            long lastFuelConsumeAt,
            long offlineBufferStartedAt,
            long downedUntil,
            long raidStartedAt,
            long rebuildCooldownUntil,
            List<ItemStack> fuelContents
    ) {
        this.id = id;
        this.worldName = worldName;
        this.worldUid = worldUid;
        this.x = x;
        this.y = y;
        this.z = z;
        this.leader = leader;
        this.members = new LinkedHashSet<>(members);
        this.tier = tier;
        this.state = state;
        this.lastDamageAt = lastDamageAt;
        this.lastFuelConsumeAt = lastFuelConsumeAt;
        this.offlineBufferStartedAt = offlineBufferStartedAt;
        this.downedUntil = downedUntil;
        this.raidStartedAt = raidStartedAt;
        this.rebuildCooldownUntil = rebuildCooldownUntil;
        this.fuelContents = copyContents(fuelContents);
    }

    public boolean isAttuned(UUID playerId) {
        return leader.equals(playerId) || members.contains(playerId);
    }

    public Set<UUID> getAllAttuned() {
        LinkedHashSet<UUID> all = new LinkedHashSet<>();
        all.add(leader);
        all.addAll(members);
        return all;
    }

    public int getAttunedCount() {
        return getAllAttuned().size();
    }

    public List<ItemStack> getFuelContents() {
        return copyContents(fuelContents);
    }

    public void setFuelContents(List<ItemStack> fuelContents) {
        this.fuelContents = copyContents(fuelContents);
    }

    public UUID getId() {
        return id;
    }

    public String getWorldName() {
        return worldName;
    }

    public UUID getWorldUid() {
        return worldUid;
    }

    public void setWorldUid(UUID worldUid) {
        this.worldUid = worldUid;
    }

    public int getX() {
        return x;
    }

    public int getY() {
        return y;
    }

    public int getZ() {
        return z;
    }

    public void relocate(String worldName, UUID worldUid, int x, int y, int z) {
        this.worldName = worldName;
        this.worldUid = worldUid;
        this.x = x;
        this.y = y;
        this.z = z;
    }

    public UUID getLeader() {
        return leader;
    }

    public void setLeader(UUID leader) {
        this.leader = leader;
    }

    public Set<UUID> getMembers() {
        return members;
    }

    public CoreTier getTier() {
        return tier;
    }

    public void setTier(CoreTier tier) {
        this.tier = tier;
    }

    public CoreState getState() {
        return state;
    }

    public void setState(CoreState state) {
        this.state = state;
    }

    public long getLastDamageAt() {
        return lastDamageAt;
    }

    public void setLastDamageAt(long lastDamageAt) {
        this.lastDamageAt = lastDamageAt;
    }

    public long getLastFuelConsumeAt() {
        return lastFuelConsumeAt;
    }

    public void setLastFuelConsumeAt(long lastFuelConsumeAt) {
        this.lastFuelConsumeAt = lastFuelConsumeAt;
    }

    public long getOfflineBufferStartedAt() {
        return offlineBufferStartedAt;
    }

    public void setOfflineBufferStartedAt(long offlineBufferStartedAt) {
        this.offlineBufferStartedAt = offlineBufferStartedAt;
    }

    public long getDownedUntil() {
        return downedUntil;
    }

    public void setDownedUntil(long downedUntil) {
        this.downedUntil = downedUntil;
    }

    public long getRaidStartedAt() {
        return raidStartedAt;
    }

    public long getRebuildCooldownUntil() {
        return rebuildCooldownUntil;
    }

    public void setRebuildCooldownUntil(long rebuildCooldownUntil) {
        this.rebuildCooldownUntil = Math.max(0L, rebuildCooldownUntil);
    }

    public void setRaidStartedAt(long raidStartedAt) {
        this.raidStartedAt = raidStartedAt;
    }

    public float getRaidDigDamage() {
        return raidDigDamage;
    }

    public void setRaidDigDamage(float raidDigDamage) {
        this.raidDigDamage = Math.max(0f, Math.min(1f, raidDigDamage));
    }

    public boolean isDowned() {
        return state == CoreState.DOWNED && downedUntil > System.currentTimeMillis();
    }

    private static List<ItemStack> copyContents(List<ItemStack> fuelContents) {
        List<ItemStack> copy = new ArrayList<>();
        if (fuelContents == null) {
            return copy;
        }
        for (ItemStack item : fuelContents) {
            copy.add(item == null ? null : item.clone());
        }
        return copy;
    }
}
