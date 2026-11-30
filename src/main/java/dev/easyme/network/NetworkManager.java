package dev.easyme.network;

import dev.easyme.db.DatabaseManager;
import dev.easyme.item.ItemFactory;
import dev.easyme.item.ItemHasher;
import dev.easyme.item.MEKeys;
import dev.easyme.model.DriveTier;
import dev.easyme.model.MENetwork;
import dev.easyme.model.StorageDriveData;
import dev.easyme.model.StoredItemEntry;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

public final class NetworkManager {
    public static final String BLOCK_TYPE_DRIVE_BAY = "DRIVE_BAY";
    public static final String BLOCK_TYPE_TERMINAL = "TERMINAL";

    public record BlockRecord(String type, String networkId) {
        public boolean isDriveBay() {
            return BLOCK_TYPE_DRIVE_BAY.equals(type);
        }

        public boolean isTerminal() {
            return BLOCK_TYPE_TERMINAL.equals(type);
        }
    }

    public record AggregatedItem(String itemHash, ItemStack prototype, dev.easyme.item.SearchIndex searchIndex, long amount) {
    }

    public record WithdrawResult(ItemStack prototype, long amount) {
    }

    private final Plugin plugin;
    private final DatabaseManager db;
    private final MEKeys keys;
    private final ItemFactory itemFactory;

    private final Map<String, MENetwork> networkCache = new HashMap<>();
    private final Map<String, Long> driveCountCache = new ConcurrentHashMap<>();
    private final List<StorageDriveData.DriveFlushSnapshot> pendingDetachedSnapshots = new ArrayList<>();
    private final ExecutorService dbExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "EasyME-DB-Writer");
        t.setDaemon(true);
        return t;
    });

    private BukkitTask flushTask;

    public NetworkManager(Plugin plugin, DatabaseManager db, MEKeys keys, ItemFactory itemFactory) {
        this.plugin = plugin;
        this.db = db;
        this.keys = keys;
        this.itemFactory = itemFactory;
        this.driveCountCache.putAll(db.loadAllDriveItemCounts());
    }

    public void startFlushTask(int intervalSeconds) {
        stopFlushTask();
        long ticks = Math.max(1, intervalSeconds) * 20L;
        this.flushTask = Bukkit.getScheduler().runTaskTimer(plugin, this::flushDirtyAsync, ticks, ticks);
    }

    public void stopFlushTask() {
        if (flushTask != null) {
            flushTask.cancel();
            flushTask = null;
        }
    }

    // -------------------------------------------------------------------------
    // Chunk PDC Block Data
    // -------------------------------------------------------------------------

    public void saveBlockToChunk(Block block, String blockType, String networkId) {
        PersistentDataContainer pdc = block.getChunk().getPersistentDataContainer();
        pdc.set(keys.chunkBlockKey(block.getX(), block.getY(), block.getZ()),
                PersistentDataType.STRING, blockType + ":" + networkId);
    }

    public Optional<BlockRecord> getBlockRecord(Block block) {
        PersistentDataContainer pdc = block.getChunk().getPersistentDataContainer();
        String raw = pdc.get(keys.chunkBlockKey(block.getX(), block.getY(), block.getZ()), PersistentDataType.STRING);
        if (raw == null) {
            // Fallback check in DB for Drive Bays in case chunk PDC was missing
            Optional<String> dbNet = db.findNetworkIdByLocation(
                    block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
            if (dbNet.isPresent()) {
                saveBlockToChunk(block, BLOCK_TYPE_DRIVE_BAY, dbNet.get());
                return Optional.of(new BlockRecord(BLOCK_TYPE_DRIVE_BAY, dbNet.get()));
            }
            return Optional.empty();
        }
        int sep = raw.indexOf(':');
        if (sep <= 0 || sep >= raw.length() - 1) {
            return Optional.empty();
        }
        return Optional.of(new BlockRecord(raw.substring(0, sep), raw.substring(sep + 1)));
    }

    public void removeBlockFromChunk(Block block) {
        PersistentDataContainer pdc = block.getChunk().getPersistentDataContainer();
        pdc.remove(keys.chunkBlockKey(block.getX(), block.getY(), block.getZ()));
    }

    public boolean isMEBlock(Block block) {
        return getBlockRecord(block).isPresent();
    }

    // -------------------------------------------------------------------------
    // Network Lifecycle
    // -------------------------------------------------------------------------

    public MENetwork createNetwork(UUID ownerUuid, Block driveBayBlock) {
        String networkId = UUID.randomUUID().toString();
        Location loc = driveBayBlock.getLocation();
        MENetwork network = new MENetwork(
                networkId,
                ownerUuid,
                loc.getWorld().getName(),
                loc.getBlockX(),
                loc.getBlockY(),
                loc.getBlockZ()
        );
        networkCache.put(networkId, network);
        saveBlockToChunk(driveBayBlock, BLOCK_TYPE_DRIVE_BAY, networkId);
        dbExecutor.submit(() -> db.insertNetwork(network));
        return network;
    }

    public Optional<MENetwork> getNetwork(String networkId) {
        if (networkId == null || networkId.isBlank()) {
            return Optional.empty();
        }
        MENetwork cached = networkCache.get(networkId);
        if (cached != null) {
            return Optional.of(cached);
        }
        Optional<MENetwork> loaded = db.loadNetwork(networkId);
        loaded.ifPresent(net -> {
            networkCache.put(networkId, net);
            for (StorageDriveData drive : net.drives().values()) {
                driveCountCache.put(drive.driveUuid(), drive.totalStored());
            }
        });
        return loaded;
    }

    /**
     * Breaks and deletes a network, detaching all drives and returning their ItemStacks to drop.
     */
    public List<ItemStack> destroyNetwork(String networkId, Block driveBayBlock) {
        removeBlockFromChunk(driveBayBlock);
        Optional<MENetwork> opt = getNetwork(networkId);
        List<ItemStack> driveDrops = new ArrayList<>();
        List<StorageDriveData.DriveFlushSnapshot> snapshots = new ArrayList<>();

        if (opt.isPresent()) {
            MENetwork network = opt.get();
            for (StorageDriveData drive : new ArrayList<>(network.drives().values())) {
                drive.detach();
                driveCountCache.put(drive.driveUuid(), drive.totalStored());
                driveDrops.add(itemFactory.createStorageDrive(drive.tier(), drive.driveUuid(), drive.totalStored()));
                StorageDriveData.DriveFlushSnapshot snap = drive.drainDirtySnapshot();
                if (snap.hasChanges()) {
                    snapshots.add(snap);
                }
            }
            networkCache.remove(networkId);
        }

        dbExecutor.submit(() -> {
            if (!snapshots.isEmpty()) {
                db.flushSnapshots(snapshots);
            }
            db.deleteNetwork(networkId);
        });
        return driveDrops;
    }

    // -------------------------------------------------------------------------
    // Trust Management
    // -------------------------------------------------------------------------

    public void addTrusted(MENetwork network, UUID playerUuid) {
        network.addTrusted(playerUuid);
        String networkId = network.networkId();
        dbExecutor.submit(() -> db.addTrusted(networkId, playerUuid));
    }

    public boolean removeTrusted(MENetwork network, UUID playerUuid) {
        boolean removed = network.removeTrusted(playerUuid);
        if (removed) {
            String networkId = network.networkId();
            dbExecutor.submit(() -> db.removeTrusted(networkId, playerUuid));
        }
        return removed;
    }

    // -------------------------------------------------------------------------
    // Drive Operations
    // -------------------------------------------------------------------------

    public void registerNewDriveAsync(String driveUuid, DriveTier tier) {
        driveCountCache.putIfAbsent(driveUuid, 0L);
        dbExecutor.submit(() -> db.upsertDriveMeta(driveUuid, tier, tier.capacity(), null, null));
    }

    public void upgradeDriveAsync(String driveUuid, DriveTier newTier) {
        // Also update any cached network instance if present
        for (MENetwork net : networkCache.values()) {
            for (StorageDriveData drive : net.drives().values()) {
                if (drive.driveUuid().equals(driveUuid)) {
                    drive.upgradeTier(newTier);
                }
            }
        }
        dbExecutor.submit(() -> db.upgradeDriveTier(driveUuid, newTier));
    }

    public long getCachedDriveStoredCount(String driveUuid) {
        // Prefer live in-memory drive if currently mounted in a cached network
        for (MENetwork net : networkCache.values()) {
            for (StorageDriveData drive : net.drives().values()) {
                if (drive.driveUuid().equals(driveUuid)) {
                    return drive.totalStored();
                }
            }
        }
        return driveCountCache.getOrDefault(driveUuid, 0L);
    }

    public StorageDriveData insertDrive(MENetwork network, int slotIndex, String driveUuid, DriveTier itemTier) {
        // Flush any pending writes first? Since dbExecutor is single-threaded, wait if needed or load directly.
        StorageDriveData drive = db.loadOrCreateDrive(driveUuid, itemTier);
        // Ensure tier matches item PDC if upgraded while detached
        if (drive.tier() != itemTier) {
            drive.upgradeTier(itemTier);
        }
        drive.attach(network.networkId(), slotIndex);
        network.setDrive(slotIndex, drive);
        driveCountCache.put(driveUuid, drive.totalStored());

        StorageDriveData.DriveFlushSnapshot snap = drive.drainDirtySnapshot();
        if (snap.hasChanges()) {
            dbExecutor.submit(() -> db.flushSnapshots(List.of(snap)));
        }
        return drive;
    }

    public StorageDriveData removeDrive(MENetwork network, int slotIndex) {
        StorageDriveData removed = network.removeDrive(slotIndex);
        if (removed == null) {
            return null;
        }
        removed.detach();
        driveCountCache.put(removed.driveUuid(), removed.totalStored());
        StorageDriveData.DriveFlushSnapshot snap = removed.drainDirtySnapshot();
        if (snap.hasChanges()) {
            pendingDetachedSnapshots.add(snap);
            flushDirtyAsync();
        }
        return removed;
    }

    // -------------------------------------------------------------------------
    // Storage Operations (Deposit / Withdraw / Aggregate)
    // -------------------------------------------------------------------------

    /**
     * Deposits up to {@code stack.getAmount()} items into the network.
     * Priority:
     * 1. Drives already containing {@code item_hash} with free space.
     * 2. First drives with available capacity.
     *
     * @return number of items actually accepted into the network
     */
    public int deposit(MENetwork network, ItemStack stack) {
        if (stack == null || stack.getType().isAir() || stack.getAmount() <= 0) {
            return 0;
        }
        ItemHasher.SerializedItem serialized = ItemHasher.serialize(stack);
        long remaining = stack.getAmount();

        // Pass 1: drives already containing this item_hash
        for (StorageDriveData drive : network.drives().values()) {
            if (remaining <= 0) {
                break;
            }
            if (drive.containsHash(serialized.hash()) && drive.freeSpace() > 0) {
                long accepted = drive.deposit(serialized.hash(), serialized.bytes(), serialized.singleCopy(), remaining);
                remaining -= accepted;
                if (accepted > 0) {
                    driveCountCache.put(drive.driveUuid(), drive.totalStored());
                }
            }
        }

        // Pass 2: spill into first drive(s) with available capacity
        if (remaining > 0) {
            for (StorageDriveData drive : network.drives().values()) {
                if (remaining <= 0) {
                    break;
                }
                if (drive.freeSpace() > 0) {
                    long accepted = drive.deposit(serialized.hash(), serialized.bytes(), serialized.singleCopy(), remaining);
                    remaining -= accepted;
                    if (accepted > 0) {
                        driveCountCache.put(drive.driveUuid(), drive.totalStored());
                    }
                }
            }
        }

        return (int) (stack.getAmount() - remaining);
    }

    /**
     * Withdraws up to {@code requestedAmount} of {@code itemHash} from the network.
     */
    public WithdrawResult withdraw(MENetwork network, String itemHash, long requestedAmount) {
        if (requestedAmount <= 0) {
            return new WithdrawResult(null, 0);
        }
        long remaining = requestedAmount;
        ItemStack prototype = null;

        List<StorageDriveData> drivesReversed = new ArrayList<>(network.drives().values());
        drivesReversed.sort(Comparator.comparingInt((StorageDriveData d) -> d.slotIndex() == null ? 0 : d.slotIndex()).reversed());

        for (StorageDriveData drive : drivesReversed) {
            if (remaining <= 0) {
                break;
            }
            StoredItemEntry entry = drive.getItem(itemHash);
            if (entry != null && entry.amount() > 0) {
                if (prototype == null) {
                    prototype = entry.prototypeCopy();
                }
                long taken = drive.withdraw(itemHash, remaining);
                remaining -= taken;
                if (taken > 0) {
                    driveCountCache.put(drive.driveUuid(), drive.totalStored());
                }
            }
        }

        return new WithdrawResult(prototype, requestedAmount - remaining);
    }

    public java.util.Set<String> getStoredItemHashes(MENetwork network) {
        java.util.Set<String> hashes = new java.util.HashSet<>();
        for (StorageDriveData drive : network.drives().values()) {
            for (StoredItemEntry entry : drive.itemsView().values()) {
                if (entry.amount() > 0) {
                    hashes.add(entry.itemHash());
                }
            }
        }
        return hashes;
    }

    public List<AggregatedItem> getAggregatedItems(MENetwork network) {
        Map<String, StoredItemEntry> prototypes = new LinkedHashMap<>();
        Map<String, Long> totals = new LinkedHashMap<>();

        for (StorageDriveData drive : network.drives().values()) {
            for (StoredItemEntry entry : drive.itemsView().values()) {
                if (entry.amount() <= 0) {
                    continue;
                }
                prototypes.putIfAbsent(entry.itemHash(), entry);
                totals.merge(entry.itemHash(), entry.amount(), Long::sum);
            }
        }

        List<AggregatedItem> result = new ArrayList<>(totals.size());
        for (Map.Entry<String, Long> e : totals.entrySet()) {
            StoredItemEntry first = prototypes.get(e.getKey());
            result.add(new AggregatedItem(e.getKey(), first.prototypeCopy(), first.searchIndex(), e.getValue()));
        }
        return result;
    }

    // -------------------------------------------------------------------------
    // Persistence Flushing
    // -------------------------------------------------------------------------

    private List<StorageDriveData.DriveFlushSnapshot> collectDirtySnapshots() {
        List<StorageDriveData.DriveFlushSnapshot> batch = new ArrayList<>(pendingDetachedSnapshots);
        pendingDetachedSnapshots.clear();

        for (MENetwork network : networkCache.values()) {
            for (StorageDriveData drive : network.drives().values()) {
                if (drive.isDirty()) {
                    StorageDriveData.DriveFlushSnapshot snap = drive.drainDirtySnapshot();
                    if (snap.hasChanges()) {
                        batch.add(snap);
                    }
                }
            }
        }
        return batch;
    }

    public void flushDirtyAsync() {
        List<StorageDriveData.DriveFlushSnapshot> batch = collectDirtySnapshots();
        if (batch.isEmpty()) {
            return;
        }
        dbExecutor.submit(() -> db.flushSnapshots(batch));
    }

    /**
     * Synchronously flushes all dirty changes and shuts down the async DB writer.
     * Must be called during {@code onDisable()}.
     */
    public void shutdownAndFlushSync() {
        stopFlushTask();
        List<StorageDriveData.DriveFlushSnapshot> finalBatch = collectDirtySnapshots();
        dbExecutor.shutdown();
        try {
            if (!dbExecutor.awaitTermination(15, TimeUnit.SECONDS)) {
                plugin.getLogger().warning("Timed out waiting for async EasyME DB tasks to finish.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            plugin.getLogger().log(Level.WARNING, "Interrupted while waiting for EasyME DB flush", e);
        }
        if (!finalBatch.isEmpty()) {
            db.flushSnapshots(finalBatch);
        }
    }
}
