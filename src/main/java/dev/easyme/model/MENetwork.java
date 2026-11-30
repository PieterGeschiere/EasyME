package dev.easyme.model;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;

import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

public final class MENetwork {
    public static final int DRIVE_SLOTS = 9;

    private final UUID networkId;
    private final UUID ownerUuid;
    private final String worldName;
    private final int x;
    private final int y;
    private final int z;
    private final Set<UUID> trustedPlayers = new HashSet<>();
    private final Map<Integer, StorageDriveData> drives = new TreeMap<>();
    private int rangeBoosters;
    private boolean dimensionalCard;

    public MENetwork(UUID networkId, UUID ownerUuid, String worldName, int x, int y, int z) {
        this.networkId = networkId;
        this.ownerUuid = ownerUuid;
        this.worldName = worldName;
        this.x = x;
        this.y = y;
        this.z = z;
    }

    public UUID networkId() {
        return networkId;
    }

    public String shortId() {
        return networkId.toString().substring(0, 8);
    }

    public UUID ownerUuid() {
        return ownerUuid;
    }

    public String worldName() {
        return worldName;
    }

    public int x() {
        return x;
    }

    public int y() {
        return y;
    }

    public int z() {
        return z;
    }

    public Location location() {
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            return null;
        }
        return new Location(world, x, y, z);
    }

    public boolean isOwner(UUID playerUuid) {
        return ownerUuid.equals(playerUuid);
    }

    public boolean canAccess(UUID playerUuid) {
        return ownerUuid.equals(playerUuid) || trustedPlayers.contains(playerUuid);
    }

    public Set<UUID> trustedPlayers() {
        return Collections.unmodifiableSet(trustedPlayers);
    }

    public void addTrusted(UUID playerUuid) {
        trustedPlayers.add(playerUuid);
    }

    public boolean removeTrusted(UUID playerUuid) {
        return trustedPlayers.remove(playerUuid);
    }

    public Map<Integer, StorageDriveData> drives() {
        return Collections.unmodifiableMap(drives);
    }

    public StorageDriveData getDrive(int slotIndex) {
        return drives.get(slotIndex);
    }

    public void setDrive(int slotIndex, StorageDriveData drive) {
        if (slotIndex < 0 || slotIndex >= DRIVE_SLOTS) {
            throw new IllegalArgumentException("Drive slot out of range: " + slotIndex);
        }
        if (drive == null) {
            drives.remove(slotIndex);
        } else {
            drives.put(slotIndex, drive);
        }
    }

    public StorageDriveData removeDrive(int slotIndex) {
        return drives.remove(slotIndex);
    }

    public long totalStored() {
        long sum = 0L;
        for (StorageDriveData drive : drives.values()) {
            sum += drive.totalStored();
        }
        return sum;
    }

    public long totalCapacity() {
        long sum = 0L;
        for (StorageDriveData drive : drives.values()) {
            sum += drive.capacity();
        }
        return sum;
    }

    public int driveCount() {
        return drives.size();
    }

    public int rangeBoosters() {
        return rangeBoosters;
    }

    public void setRangeBoosters(int rangeBoosters) {
        this.rangeBoosters = Math.max(0, rangeBoosters);
    }

    public boolean hasDimensionalCard() {
        return dimensionalCard;
    }

    public void setDimensionalCard(boolean dimensionalCard) {
        this.dimensionalCard = dimensionalCard;
    }

    public boolean containsItemHash(String itemHash) {
        for (StorageDriveData drive : drives.values()) {
            if (drive.containsHash(itemHash)) {
                return true;
            }
        }
        return false;
    }

    public boolean isWithinRange(Location other, int maxRange, boolean allowCrossDimension) {
        if (other == null || other.getWorld() == null) {
            return false;
        }
        boolean sameWorld = other.getWorld().getName().equals(worldName);
        if (!sameWorld) {
            return allowCrossDimension;
        }
        if (maxRange < 0) {
            return true;
        }
        double dx = (other.getX() - (x + 0.5));
        double dy = (other.getY() - (y + 0.5));
        double dz = (other.getZ() - (z + 0.5));
        return (dx * dx + dy * dy + dz * dz) <= ((double) maxRange * (double) maxRange);
    }
}
