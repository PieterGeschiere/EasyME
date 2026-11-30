package dev.easyme;

import dev.easyme.db.DatabaseManager;
import dev.easyme.item.ItemHasher;
import dev.easyme.model.DriveTier;
import dev.easyme.model.MENetwork;
import dev.easyme.model.StorageDriveData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseAndStorageTest {

    @Test
    void driveTiersMatchSpecification() {
        assertEquals(2_048, DriveTier.TIER_2K.capacity());
        assertEquals(8_192, DriveTier.TIER_8K.capacity());
        assertEquals(32_768, DriveTier.TIER_32K.capacity());
        assertEquals(262_144, DriveTier.TIER_256K.capacity());
        assertEquals(DriveTier.TIER_8K, DriveTier.fromId("8K").orElseThrow());
        // Legacy IDs map cleanly to their rebalanced tiers
        assertEquals(DriveTier.TIER_2K, DriveTier.fromId("16K").orElseThrow());
        assertEquals(DriveTier.TIER_8K, DriveTier.fromId("64K").orElseThrow());
        assertEquals(DriveTier.TIER_256K, DriveTier.fromId("1M").orElseThrow());
    }

    @Test
    void nonDestructiveDriveUpgradePreservesItemsInDatabase(@TempDir Path tempDir) {
        Path dbFile = tempDir.resolve("test-easyme.db");
        DatabaseManager db = new DatabaseManager("jdbc:sqlite:" + dbFile.toAbsolutePath(), Logger.getLogger("EasyME-Test"));
        try {
            UUID networkId = UUID.randomUUID();
            UUID owner = UUID.randomUUID();

            MENetwork network = new MENetwork(networkId, owner, "world", 10, 64, -20);
            db.insertNetwork(network);

            assertEquals(networkId, db.findNetworkIdByLocation("world", 10, 64, -20).orElseThrow());

            // Create a 2k drive that is 100% full (2,048 items)
            String driveUuid = UUID.randomUUID().toString();
            byte[] fakeSerializedItem = "mock-item-bytes-v1".getBytes(StandardCharsets.UTF_8);
            String itemHash = ItemHasher.sha256(fakeSerializedItem);

            StorageDriveData.DriveFlushSnapshot initialSnap = new StorageDriveData.DriveFlushSnapshot(
                    driveUuid,
                    DriveTier.TIER_2K,
                    DriveTier.TIER_2K.capacity(),
                    networkId.toString(),
                    0,
                    true,
                    Map.of(itemHash, new StorageDriveData.ItemSnapshot(itemHash, fakeSerializedItem, 2_048L)),
                    Set.of()
            );
            assertTrue(db.flushSnapshots(List.of(initialSnap)));
            assertTrue(db.isDriveMountedInDb(driveUuid));

            assertEquals(2_048L, db.queryDriveStoredCount(driveUuid));

            // Upgrade 2k -> 8k -> 32k -> 256k without touching drive_items
            db.upgradeDriveTier(driveUuid, DriveTier.TIER_8K);
            assertEquals(2_048L, db.queryDriveStoredCount(driveUuid));

            db.upgradeDriveTier(driveUuid, DriveTier.TIER_32K);
            assertEquals(2_048L, db.queryDriveStoredCount(driveUuid));

            db.upgradeDriveTier(driveUuid, DriveTier.TIER_256K);
            assertEquals(2_048L, db.queryDriveStoredCount(driveUuid));

            // Verify all drive counts map still reflects exact stored count
            Map<String, Long> counts = db.loadAllDriveItemCounts();
            assertEquals(2_048L, counts.get(driveUuid));

            // Delete network detaches drive without deleting drive_items
            db.deleteNetwork(networkId);
            assertTrue(db.findNetworkIdByLocation("world", 10, 64, -20).isEmpty());
            assertFalse(db.isDriveMountedInDb(driveUuid));
            assertEquals(2_048L, db.queryDriveStoredCount(driveUuid));
        } finally {
            db.close();
        }
    }

    @Test
    void adminDriveRecoveryQueriesAndForceDetach(@TempDir Path tempDir) {
        Path dbFile = tempDir.resolve("test-recovery.db");
        DatabaseManager db = new DatabaseManager("jdbc:sqlite:" + dbFile.toAbsolutePath(), Logger.getLogger("EasyME-Test"));
        try {
            UUID networkId = UUID.randomUUID();
            db.insertNetwork(new MENetwork(networkId, UUID.randomUUID(), "world", 1, 64, 1));

            String mountedUuid = "aaaa1111-0000-0000-0000-000000000001";
            String orphanUuid = "bbbb2222-0000-0000-0000-000000000002";
            byte[] itemBytes = "diamond-mock".getBytes(StandardCharsets.UTF_8);
            String hash = ItemHasher.sha256(itemBytes);

            assertTrue(db.flushSnapshots(List.of(
                    new StorageDriveData.DriveFlushSnapshot(
                            mountedUuid, DriveTier.TIER_8K, DriveTier.TIER_8K.capacity(),
                            networkId.toString(), 2, true,
                            Map.of(hash, new StorageDriveData.ItemSnapshot(hash, itemBytes, 500L)),
                            Set.of()
                    ),
                    new StorageDriveData.DriveFlushSnapshot(
                            orphanUuid, DriveTier.TIER_32K, DriveTier.TIER_32K.capacity(),
                            null, null, true,
                            Map.of(hash, new StorageDriveData.ItemSnapshot(hash, itemBytes, 12_000L)),
                            Set.of()
                    )
            )));

            // Only unmounted returns just the orphaned drive
            List<DatabaseManager.DriveSummary> unmounted = db.listDrives(true);
            assertEquals(1, unmounted.size());
            assertEquals(orphanUuid, unmounted.getFirst().driveUuid());
            assertEquals(12_000L, unmounted.getFirst().storedItems());
            assertFalse(unmounted.getFirst().isMounted());

            // All returns both, ordered by storedItems DESC
            List<DatabaseManager.DriveSummary> all = db.listDrives(false);
            assertEquals(2, all.size());
            assertEquals(orphanUuid, all.get(0).driveUuid());
            assertEquals(mountedUuid, all.get(1).driveUuid());
            assertTrue(all.get(1).isMounted());

            // Prefix lookup is case-insensitive
            List<DatabaseManager.DriveSummary> found = db.findDrivesByPrefix("AAAA1111");
            assertEquals(1, found.size());
            assertEquals(mountedUuid, found.getFirst().driveUuid());

            // Force detach clears network_id/slot_index while preserving all stored items
            assertTrue(db.detachDrive(mountedUuid));
            assertFalse(db.isDriveMountedInDb(mountedUuid));
            assertEquals(500L, db.queryDriveStoredCount(mountedUuid));
            assertEquals(2, db.listDrives(true).size());
        } finally {
            db.close();
        }
    }

    @Test
    void networkWirelessUpgradesPersistAcrossReload(@TempDir Path tempDir) {
        Path dbFile = tempDir.resolve("test-upgrades.db");
        DatabaseManager db = new DatabaseManager("jdbc:sqlite:" + dbFile.toAbsolutePath(), Logger.getLogger("EasyME-Test"));
        try {
            UUID networkId = UUID.randomUUID();
            MENetwork network = new MENetwork(networkId, UUID.randomUUID(), "world", 5, 70, -10);
            assertTrue(db.insertNetwork(network));

            MENetwork initial = db.loadNetwork(networkId).orElseThrow();
            assertEquals(0, initial.rangeBoosters());
            assertFalse(initial.hasDimensionalCard());

            assertTrue(db.updateNetworkUpgrades(networkId, 4, true));

            MENetwork reloaded = db.loadNetwork(networkId).orElseThrow();
            assertEquals(4, reloaded.rangeBoosters());
            assertTrue(reloaded.hasDimensionalCard());
        } finally {
            db.close();
        }
    }

    @Test
    void oldSchemaIsMigratedWithUpgradeColumns(@TempDir Path tempDir) throws Exception {
        Path dbFile = tempDir.resolve("old.db");
        String url = "jdbc:sqlite:" + dbFile.toAbsolutePath();
        try (java.sql.Connection c = java.sql.DriverManager.getConnection(url); java.sql.Statement st = c.createStatement()) {
            st.execute("CREATE TABLE networks (network_id TEXT PRIMARY KEY, owner_uuid TEXT NOT NULL, world TEXT NOT NULL, x INT NOT NULL, y INT NOT NULL, z INT NOT NULL)");
            st.execute("INSERT INTO networks VALUES ('" + UUID.randomUUID() + "', '" + UUID.randomUUID() + "', 'w', 1, 2, 3)");
        }
        DatabaseManager db = new DatabaseManager(url, Logger.getLogger("EasyME-Test"));
        try {
            UUID id = UUID.randomUUID();
            assertTrue(db.insertNetwork(new MENetwork(id, UUID.randomUUID(), "w", 9, 9, 9)));
            assertTrue(db.updateNetworkUpgrades(id, 3, true));
            assertEquals(3, db.loadNetwork(id).orElseThrow().rangeBoosters());
        } finally {
            db.close();
        }
        // Re-opening an already-migrated DB must not fail or throw.
        new DatabaseManager(url, Logger.getLogger("EasyME-Test")).close();
    }
}
