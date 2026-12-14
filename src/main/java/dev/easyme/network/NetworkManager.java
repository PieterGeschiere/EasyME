package dev.easyme.network;

import dev.easyme.db.DatabaseException;
import dev.easyme.db.DatabaseManager;
import dev.easyme.db.OrderedWriter;
import dev.easyme.item.ItemFactory;
import dev.easyme.item.ItemHasher;
import dev.easyme.item.MEKeys;
import dev.easyme.item.SearchIndex;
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

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class NetworkManager {
    public static final String BLOCK_TYPE_DRIVE_BAY = "DRIVE_BAY";
    public static final String BLOCK_TYPE_TERMINAL = "TERMINAL";

    public record BlockRecord(String type, UUID networkId) {
        public boolean isDriveBay() {
            return BLOCK_TYPE_DRIVE_BAY.equals(type);
        }

        public boolean isTerminal() {
            return BLOCK_TYPE_TERMINAL.equals(type);
        }
    }

    public record AggregatedItem(String itemHash, ItemStack prototype, SearchIndex searchIndex, long amount) {
    }

    public record WithdrawResult(ItemStack prototype, long amount) {
    }

    public record DriveBayAmbientInfo(
            String worldName,
            int x,
            int y,
            int z,
            boolean hasDimensionalCard,
            boolean hasRangeBoosters
    ) {
    }

    private final Plugin plugin;
    private final DatabaseManager db;
    private final MEKeys keys;

    /** Main-thread only. */
    private final Map<UUID, MENetwork> networkCache = new HashMap<>();
    /**
     * Retains recently detached drives in memory so a fast remove -> re-insert
     * never reads stale data from SQL while the async write is still queued.
     */
    private final Map<String, StorageDriveData> detachedDriveCache = new HashMap<>();
    private final Map<String, Long> driveCountCache = new ConcurrentHashMap<>();
    /**
     * In-memory "world;x;y;z" -> network id index of every Drive Bay. Replaces a per-event SQL lookup that ran on
     * the main thread for every block break / explosion / piston / hopper event.
     */
    private final Map<String, UUID> bayLocations = new HashMap<>();
    /**
     * Networks destroyed this session. Their DB rows are deleted asynchronously; until that lands a main-thread
     * DB read could resurrect them (with drives that were already dropped as items = duplication).
     * Network ids are random UUIDs, so remembering them for the lifetime of the process is safe.
     */
    private final Set<UUID> destroyedNetworks = new HashSet<>();

    /**
     * Every DB mutation goes through this strictly ordered queue with head-of-line retry, so an older failed
     * write can never be applied after (and clobber) a newer one, and nothing is ever silently dropped.
     */
    private final OrderedWriter writer;

    private BukkitTask flushTask;

    /**
     * @param itemFactory unused; retained for constructor compatibility
     */
    public NetworkManager(Plugin plugin, DatabaseManager db, MEKeys keys, ItemFactory itemFactory) {
        this.plugin = plugin;
        this.db = db;
        this.keys = keys;
        this.writer = new OrderedWriter(plugin.getLogger());
        this.driveCountCache.putAll(db.loadAllDriveItemCounts());
        this.bayLocations.putAll(db.loadAllNetworkLocations());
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

    public void saveBlockToChunk(Block block, String blockType, UUID networkId) {
        PersistentDataContainer pdc = block.getChunk().getPersistentDataContainer();
        pdc.set(keys.chunkBlockKey(block.getX(), block.getY(), block.getZ()),
                PersistentDataType.STRING, blockType + ":" + networkId);
    }

    public Optional<BlockRecord> getBlockRecord(Block block) {
        PersistentDataContainer pdc = block.getChunk().getPersistentDataContainer();
        String raw = pdc.get(keys.chunkBlockKey(block.getX(), block.getY(), block.getZ()), PersistentDataType.STRING);
        if (raw == null) {
            UUID indexed = bayLocations.get(DatabaseManager.locationKey(
                    block.getWorld().getName(), block.getX(), block.getY(), block.getZ()));
            if (indexed != null && !destroyedNetworks.contains(indexed)) {
                saveBlockToChunk(block, BLOCK_TYPE_DRIVE_BAY, indexed);
                return Optional.of(new BlockRecord(BLOCK_TYPE_DRIVE_BAY, indexed));
            }
            return Optional.empty();
        }
        int sep = raw.indexOf(':');
        if (sep <= 0 || sep >= raw.length() - 1) {
            return Optional.empty();
        }
        try {
            UUID networkId = UUID.fromString(raw.substring(sep + 1));
            return Optional.of(new BlockRecord(raw.substring(0, sep), networkId));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    public void removeBlockFromChunk(Block block) {
        PersistentDataContainer pdc = block.getChunk().getPersistentDataContainer();
        pdc.remove(keys.chunkBlockKey(block.getX(), block.getY(), block.getZ()));
    }

    public boolean isMEBlock(Block block) {
        return getBlockRecord(block).isPresent();
    }

    /**
     * Returns lightweight location & upgrade metadata for every known Drive Bay from memory
     * (main-thread only, zero database queries) for subtle ambient visual effects.
     */
    public List<DriveBayAmbientInfo> getDriveBayAmbientInfos() {
        if (bayLocations.isEmpty()) {
            return List.of();
        }
        List<DriveBayAmbientInfo> result = new ArrayList<>(bayLocations.size());
        for (Map.Entry<String, UUID> entry : bayLocations.entrySet()) {
            UUID networkId = entry.getValue();
            if (destroyedNetworks.contains(networkId)) {
                continue;
            }
            String key = entry.getKey();
            int s3 = key.lastIndexOf(';');
            if (s3 <= 0) {
                continue;
            }
            int s2 = key.lastIndexOf(';', s3 - 1);
            if (s2 <= 0) {
                continue;
            }
            int s1 = key.lastIndexOf(';', s2 - 1);
            if (s1 <= 0) {
                continue;
            }
            String worldName = key.substring(0, s1);
            try {
                int x = Integer.parseInt(key.substring(s1 + 1, s2));
                int y = Integer.parseInt(key.substring(s2 + 1, s3));
                int z = Integer.parseInt(key.substring(s3 + 1));
                MENetwork cached = networkCache.get(networkId);
                boolean dimCard = cached != null && cached.hasDimensionalCard();
                boolean boosters = cached != null && cached.rangeBoosters() > 0;
                result.add(new DriveBayAmbientInfo(worldName, x, y, z, dimCard, boosters));
            } catch (NumberFormatException ignored) {
                // Skip malformed location key
            }
        }
        return result;
    }

    // -------------------------------------------------------------------------
    // Network Lifecycle
    // -------------------------------------------------------------------------

    public MENetwork createNetwork(UUID ownerUuid, Block driveBayBlock) {
        UUID networkId = UUID.randomUUID();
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
        bayLocations.put(DatabaseManager.locationKey(network.worldName(), network.x(), network.y(), network.z()), networkId);
        saveBlockToChunk(driveBayBlock, BLOCK_TYPE_DRIVE_BAY, networkId);
        writer.submit("insert-network " + networkId, () -> db.insertNetwork(network));
        return network;
    }

    public Optional<MENetwork> getNetwork(UUID networkId) {
        if (networkId == null || destroyedNetworks.contains(networkId)) {
            return Optional.empty();
        }
        MENetwork cached = networkCache.get(networkId);
        if (cached != null) {
            return Optional.of(cached);
        }
        Optional<MENetwork> loaded = db.loadNetwork(networkId);
        loaded.ifPresent(this::cacheLoadedNetwork);
        return loaded;
    }

    /**
     * Like {@link #getNetwork(UUID)} but a database failure is reported (as {@link DatabaseException}) instead of
     * being mistaken for "network does not exist". Required before any destructive operation.
     */
    public Optional<MENetwork> getNetworkStrict(UUID networkId) {
        if (networkId == null || destroyedNetworks.contains(networkId)) {
            return Optional.empty();
        }
        MENetwork cached = networkCache.get(networkId);
        if (cached != null) {
            return Optional.of(cached);
        }
        try {
            Optional<MENetwork> loaded = db.loadNetworkStrict(networkId);
            loaded.ifPresent(this::cacheLoadedNetwork);
            return loaded;
        } catch (SQLException e) {
            throw new DatabaseException("Failed to load network " + networkId, e);
        }
    }

    private void cacheLoadedNetwork(MENetwork net) {
        networkCache.put(net.networkId(), net);
        for (StorageDriveData drive : net.drives().values()) {
            driveCountCache.put(drive.driveUuid(), drive.totalStored());
        }
    }

    /**
     * Tears the network down and returns every drive that must be handed back to the world as an item.
     * The caller drops them; their data stays in the DB, detached.
     *
     * @throws DatabaseException if the network cannot be loaded (nothing has been changed in that case)
     */
    public List<StorageDriveData> destroyNetwork(UUID networkId, Block driveBayBlock) {
        // Resolve first: if this throws, no state has been modified and the break can be refused.
        getNetworkStrict(networkId);

        removeBlockFromChunk(driveBayBlock);
        return detachAndDelete(networkId, DatabaseManager.locationKey(
                driveBayBlock.getWorld().getName(), driveBayBlock.getX(), driveBayBlock.getY(), driveBayBlock.getZ()));
    }

    /**
     * World-independent core of {@link #destroyNetwork}: detaches every drive (kept in memory + queued to the DB),
     * tombstones the network so it can never be re-read from the not-yet-deleted DB row, and queues the row delete.
     */
    public List<StorageDriveData> detachAndDelete(UUID networkId, String locationKey) {
        Optional<MENetwork> opt = getNetworkStrict(networkId);
        bayLocations.remove(locationKey);

        List<StorageDriveData> detachedDrives = new ArrayList<>();
        List<StorageDriveData.DriveFlushSnapshot> snapshots = new ArrayList<>();

        if (opt.isPresent()) {
            MENetwork network = opt.get();
            for (StorageDriveData drive : new ArrayList<>(network.drives().values())) {
                drive.detach();
                detachedDriveCache.put(drive.driveUuid(), drive);
                driveCountCache.put(drive.driveUuid(), drive.totalStored());
                detachedDrives.add(drive);
                StorageDriveData.DriveFlushSnapshot snap = drive.drainDirtySnapshot();
                if (snap.hasChanges()) {
                    snapshots.add(snap);
                }
            }
            networkCache.remove(networkId);
        }
        destroyedNetworks.add(networkId);

        submitSnapshots(snapshots);
        writer.submit("delete-network " + networkId, () -> db.deleteNetwork(networkId));
        return detachedDrives;
    }

    // -------------------------------------------------------------------------
    // Network Wireless Upgrades
    // -------------------------------------------------------------------------

    public void setRangeBoosters(MENetwork network, int count) {
        int clamped = Math.clamp(count, 0, ItemFactory.MAX_RANGE_BOOSTERS);
        network.setRangeBoosters(clamped);
        UUID networkId = network.networkId();
        boolean dim = network.hasDimensionalCard();
        writer.submit("update-upgrades " + networkId, () -> db.updateNetworkUpgrades(networkId, clamped, dim));
    }

    public void setDimensionalCard(MENetwork network, boolean installed) {
        network.setDimensionalCard(installed);
        UUID networkId = network.networkId();
        int boosters = network.rangeBoosters();
        writer.submit("update-upgrades " + networkId, () -> db.updateNetworkUpgrades(networkId, boosters, installed));
    }

    // -------------------------------------------------------------------------
    // Drive Operations
    // -------------------------------------------------------------------------

    public void registerNewDriveAsync(String driveUuid, DriveTier tier) {
        driveCountCache.putIfAbsent(driveUuid, 0L);
        writer.submit("register-drive " + driveUuid, () -> db.insertDriveIfAbsent(driveUuid, tier));
    }

    public void upgradeDriveAsync(String driveUuid, DriveTier newTier) {
        StorageDriveData detached = detachedDriveCache.get(driveUuid);
        if (detached != null) {
            detached.upgradeTier(newTier);
        }
        for (MENetwork net : networkCache.values()) {
            for (StorageDriveData drive : net.drives().values()) {
                if (drive.driveUuid().equals(driveUuid)) {
                    drive.upgradeTier(newTier);
                }
            }
        }
        writer.submit("upgrade-drive " + driveUuid, () -> db.upgradeDriveTier(driveUuid, newTier));
    }

    public long getCachedDriveStoredCount(String driveUuid) {
        StorageDriveData detached = detachedDriveCache.get(driveUuid);
        if (detached != null) {
            return detached.totalStored();
        }
        for (MENetwork net : networkCache.values()) {
            for (StorageDriveData drive : net.drives().values()) {
                if (drive.driveUuid().equals(driveUuid)) {
                    return drive.totalStored();
                }
            }
        }
        return driveCountCache.getOrDefault(driveUuid, 0L);
    }

    public boolean isDriveMounted(String driveUuid) {
        for (MENetwork net : networkCache.values()) {
            for (StorageDriveData drive : net.drives().values()) {
                if (drive.driveUuid().equals(driveUuid)) {
                    return true;
                }
            }
        }
        if (detachedDriveCache.containsKey(driveUuid)) {
            return false;
        }
        return db.isDriveMountedInDb(driveUuid);
    }

    /**
     * Mounts a drive.
     *
     * @return the mounted drive, or {@code null} if it must NOT be mounted (already mounted somewhere, or the
     * database could not be read). On {@code null} nothing was changed and the caller must keep the item.
     */
    public StorageDriveData insertDrive(MENetwork network, int slotIndex, String driveUuid, DriveTier itemTier) {
        if (network.getDrive(slotIndex) != null || isDriveMounted(driveUuid)) {
            return null;
        }
        // Prefer in-memory detached cache to avoid stale SQL reads if re-inserted before the async write lands
        StorageDriveData drive = detachedDriveCache.get(driveUuid);
        if (drive == null) {
            try {
                drive = db.loadOrCreateDrive(driveUuid, itemTier);
            } catch (DatabaseException e) {
                return null;
            }
        } else {
            detachedDriveCache.remove(driveUuid);
        }
        // Never downgrade from a stale item label; the stored tier is authoritative unless the item is higher.
        if (itemTier.capacity() > drive.tier().capacity()) {
            drive.upgradeTier(itemTier);
        }
        drive.attach(network.networkId().toString(), slotIndex);
        network.setDrive(slotIndex, drive);
        driveCountCache.put(driveUuid, drive.totalStored());

        submitSnapshots(List.of(drive.drainDirtySnapshot()));
        return drive;
    }

    public StorageDriveData removeDrive(MENetwork network, int slotIndex) {
        StorageDriveData removed = network.removeDrive(slotIndex);
        if (removed == null) {
            return null;
        }
        removed.detach();
        detachedDriveCache.put(removed.driveUuid(), removed);
        driveCountCache.put(removed.driveUuid(), removed.totalStored());
        submitSnapshots(List.of(removed.drainDirtySnapshot()));
        return removed;
    }

    // -------------------------------------------------------------------------
    // Admin Drive Recovery
    // -------------------------------------------------------------------------

    public List<DatabaseManager.DriveSummary> listDrives(boolean onlyUnmounted) {
        List<DatabaseManager.DriveSummary> rows = db.listDrives(onlyUnmounted);
        List<DatabaseManager.DriveSummary> enriched = new ArrayList<>(rows.size());
        for (DatabaseManager.DriveSummary row : rows) {
            enriched.add(enrichSummaryWithLiveState(row));
        }
        return enriched;
    }

    public List<DatabaseManager.DriveSummary> findDrivesByPrefix(String prefix) {
        List<DatabaseManager.DriveSummary> rows = db.findDrivesByPrefix(prefix);
        List<DatabaseManager.DriveSummary> enriched = new ArrayList<>(rows.size());
        for (DatabaseManager.DriveSummary row : rows) {
            enriched.add(enrichSummaryWithLiveState(row));
        }
        return enriched;
    }

    /**
     * Force-detaches a drive from any mounted network (in memory + queued to DB) for admin recovery
     * (e.g., when a Drive Bay block was removed by WorldEdit without firing BlockBreakEvent).
     *
     * @return the networkId the drive was detached from (if any), so callers can refresh open GUIs
     */
    public Optional<UUID> forceDetachDrive(String driveUuid) {
        UUID detachedFrom = null;
        for (MENetwork net : networkCache.values()) {
            for (Map.Entry<Integer, StorageDriveData> entry : new ArrayList<>(net.drives().entrySet())) {
                if (entry.getValue().driveUuid().equals(driveUuid)) {
                    StorageDriveData removed = net.removeDrive(entry.getKey());
                    if (removed != null) {
                        removed.detach();
                        detachedDriveCache.put(driveUuid, removed);
                        driveCountCache.put(driveUuid, removed.totalStored());
                        submitSnapshots(List.of(removed.drainDirtySnapshot()));
                        detachedFrom = net.networkId();
                    }
                }
            }
        }
        if (detachedFrom == null) {
            writer.submit("force-detach-drive " + driveUuid, () -> db.detachDrive(driveUuid));
        }
        return Optional.ofNullable(detachedFrom);
    }

    private DatabaseManager.DriveSummary enrichSummaryWithLiveState(DatabaseManager.DriveSummary row) {
        for (MENetwork net : networkCache.values()) {
            for (StorageDriveData drive : net.drives().values()) {
                if (drive.driveUuid().equals(row.driveUuid())) {
                    return new DatabaseManager.DriveSummary(
                            drive.driveUuid(), drive.tier(), drive.capacity(),
                            drive.totalStored(), net.networkId().toString(), drive.slotIndex());
                }
            }
        }
        StorageDriveData detached = detachedDriveCache.get(row.driveUuid());
        if (detached != null) {
            return new DatabaseManager.DriveSummary(
                    detached.driveUuid(), detached.tier(), detached.capacity(),
                    detached.totalStored(), null, null);
        }
        return row;
    }

    // -------------------------------------------------------------------------
    // Storage Operations (Deposit / Withdraw / Aggregate)
    // -------------------------------------------------------------------------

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

    public Set<String> getStoredItemHashes(MENetwork network) {
        Set<String> hashes = new HashSet<>();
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
        List<StorageDriveData.DriveFlushSnapshot> batch = new ArrayList<>();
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

    /**
     * Queues snapshots (oldest first) on the ordered writer. The snapshots are immutable, so a retry re-applies the
     * exact same data in the exact same position of the write order.
     */
    public void submitSnapshots(List<StorageDriveData.DriveFlushSnapshot> snapshots) {
        List<StorageDriveData.DriveFlushSnapshot> batch = new ArrayList<>();
        for (StorageDriveData.DriveFlushSnapshot snap : snapshots) {
            if (snap.hasChanges()) {
                batch.add(snap);
            }
        }
        if (batch.isEmpty()) {
            return;
        }
        writer.submit("flush-drives(" + batch.size() + ")", () -> db.flushSnapshots(batch));
    }

    public void flushDirtyAsync() {
        submitSnapshots(collectDirtySnapshots());
    }

    public void shutdownAndFlushSync() {
        stopFlushTask();
        flushDirtyAsync();
        int unpersisted = writer.shutdown(30_000L);
        if (unpersisted > 0) {
            plugin.getLogger().severe(unpersisted + " EasyME write(s) could not be persisted during shutdown!");
        }
    }
}
