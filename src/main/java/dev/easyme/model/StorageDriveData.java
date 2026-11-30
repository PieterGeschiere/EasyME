package dev.easyme.model;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public final class StorageDriveData {
    private final String driveUuid;
    private DriveTier tier;
    private int capacity;
    private String networkId;
    private Integer slotIndex;
    private final Map<String, StoredItemEntry> items = new LinkedHashMap<>();
    private final Set<String> dirtyHashes = new HashSet<>();
    private final Set<String> deletedHashes = new HashSet<>();
    private long totalStored;
    private boolean metaDirty;

    public StorageDriveData(String driveUuid, DriveTier tier, int capacity, String networkId, Integer slotIndex) {
        this.driveUuid = driveUuid;
        this.tier = tier;
        this.capacity = capacity;
        this.networkId = networkId;
        this.slotIndex = slotIndex;
    }

    public String driveUuid() {
        return driveUuid;
    }

    public DriveTier tier() {
        return tier;
    }

    public int capacity() {
        return capacity;
    }

    public void upgradeTier(DriveTier newTier) {
        this.tier = newTier;
        this.capacity = newTier.capacity();
        this.metaDirty = true;
    }

    public String networkId() {
        return networkId;
    }

    public Integer slotIndex() {
        return slotIndex;
    }

    public void attach(String networkId, int slotIndex) {
        this.networkId = networkId;
        this.slotIndex = slotIndex;
        this.metaDirty = true;
    }

    public void detach() {
        this.networkId = null;
        this.slotIndex = null;
        this.metaDirty = true;
    }

    public long totalStored() {
        return totalStored;
    }

    public long freeSpace() {
        return Math.max(0L, capacity - totalStored);
    }

    public boolean containsHash(String itemHash) {
        return items.containsKey(itemHash);
    }

    public StoredItemEntry getItem(String itemHash) {
        return items.get(itemHash);
    }

    public Map<String, StoredItemEntry> itemsView() {
        return Collections.unmodifiableMap(items);
    }

    /**
     * Loads an item from the database without marking the drive dirty.
     */
    public void loadItem(StoredItemEntry entry) {
        if (entry.amount() <= 0) {
            return;
        }
        items.put(entry.itemHash(), entry);
        totalStored += entry.amount();
    }

    /**
     * Deposits up to {@code amount} of an item into this drive.
     *
     * @return the number of items actually accepted into this drive
     */
    public long deposit(String itemHash, byte[] itemData, org.bukkit.inventory.ItemStack prototype, long amount) {
        if (amount <= 0) {
            return 0;
        }
        long space = freeSpace();
        if (space <= 0) {
            return 0;
        }
        long accepted = Math.min(space, amount);
        StoredItemEntry existing = items.get(itemHash);
        if (existing != null) {
            existing.addAmount(accepted);
        } else {
            items.put(itemHash, new StoredItemEntry(itemHash, itemData, prototype, accepted));
        }
        totalStored += accepted;
        deletedHashes.remove(itemHash);
        dirtyHashes.add(itemHash);
        return accepted;
    }

    /**
     * Withdraws up to {@code amount} of an item from this drive.
     *
     * @return the number of items actually withdrawn from this drive
     */
    public long withdraw(String itemHash, long amount) {
        if (amount <= 0) {
            return 0;
        }
        StoredItemEntry existing = items.get(itemHash);
        if (existing == null || existing.amount() <= 0) {
            return 0;
        }
        long taken = Math.min(existing.amount(), amount);
        long remaining = existing.amount() - taken;
        totalStored = Math.max(0L, totalStored - taken);
        if (remaining <= 0) {
            items.remove(itemHash);
            dirtyHashes.remove(itemHash);
            deletedHashes.add(itemHash);
        } else {
            existing.setAmount(remaining);
            dirtyHashes.add(itemHash);
        }
        return taken;
    }

    public boolean isDirty() {
        return metaDirty || !dirtyHashes.isEmpty() || !deletedHashes.isEmpty();
    }

    /**
     * Takes a thread-safe snapshot of all pending mutations and clears dirty flags.
     * Must be called on the main thread.
     */
    public DriveFlushSnapshot drainDirtySnapshot() {
        boolean saveMeta = this.metaDirty;
        Map<String, ItemSnapshot> upserts = new HashMap<>();
        for (String hash : dirtyHashes) {
            StoredItemEntry entry = items.get(hash);
            if (entry != null && entry.amount() > 0) {
                upserts.put(hash, new ItemSnapshot(hash, entry.itemData(), entry.amount()));
            }
        }
        Set<String> deletes = new HashSet<>(deletedHashes);

        this.metaDirty = false;
        this.dirtyHashes.clear();
        this.deletedHashes.clear();

        return new DriveFlushSnapshot(driveUuid, tier, capacity, networkId, slotIndex, saveMeta, upserts, deletes);
    }

    public record ItemSnapshot(String itemHash, byte[] itemData, long amount) {
    }

    public record DriveFlushSnapshot(
            String driveUuid,
            DriveTier tier,
            int capacity,
            String networkId,
            Integer slotIndex,
            boolean saveMeta,
            Map<String, ItemSnapshot> upserts,
            Set<String> deletes
    ) {
        public boolean hasChanges() {
            return saveMeta || !upserts.isEmpty() || !deletes.isEmpty();
        }
    }
}
