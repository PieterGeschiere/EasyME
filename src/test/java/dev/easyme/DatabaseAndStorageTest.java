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
        assertEquals(16_384, DriveTier.TIER_16K.capacity());
        assertEquals(65_536, DriveTier.TIER_64K.capacity());
        assertEquals(262_144, DriveTier.TIER_256K.capacity());
        assertEquals(1_048_576, DriveTier.TIER_1M.capacity());
        assertEquals(DriveTier.TIER_64K, DriveTier.fromId("64K").orElseThrow());
    }

    @Test
    void nonDestructiveDriveUpgradePreservesItemsInDatabase(@TempDir Path tempDir) {
        Path dbFile = tempDir.resolve("test-easyme.db");
        DatabaseManager db = new DatabaseManager("jdbc:sqlite:" + dbFile.toAbsolutePath(), Logger.getLogger("EasyME-Test"));
        try {
            UUID networkId = UUID.randomUUID();
            UUID owner = UUID.randomUUID();
            UUID trusted = UUID.randomUUID();

            MENetwork network = new MENetwork(networkId, owner, "world", 10, 64, -20);
            db.insertNetwork(network);
            db.addTrusted(networkId, trusted);

            assertEquals(networkId, db.findNetworkIdByLocation("world", 10, 64, -20).orElseThrow());

            // Create a 16k drive that is 100% full (16,384 items)
            String driveUuid = UUID.randomUUID().toString();
            byte[] fakeSerializedItem = "mock-item-bytes-v1".getBytes(StandardCharsets.UTF_8);
            String itemHash = ItemHasher.sha256(fakeSerializedItem);

            StorageDriveData.DriveFlushSnapshot initialSnap = new StorageDriveData.DriveFlushSnapshot(
                    driveUuid,
                    DriveTier.TIER_16K,
                    DriveTier.TIER_16K.capacity(),
                    networkId.toString(),
                    0,
                    true,
                    Map.of(itemHash, new StorageDriveData.ItemSnapshot(itemHash, fakeSerializedItem, 16_384L)),
                    Set.of()
            );
            assertTrue(db.flushSnapshots(List.of(initialSnap)));
            assertTrue(db.isDriveMountedInDb(driveUuid));

            assertEquals(16_384L, db.queryDriveStoredCount(driveUuid));

            // Upgrade 16k -> 64k -> 256k -> 1M without touching drive_items
            db.upgradeDriveTier(driveUuid, DriveTier.TIER_64K);
            assertEquals(16_384L, db.queryDriveStoredCount(driveUuid));

            db.upgradeDriveTier(driveUuid, DriveTier.TIER_256K);
            assertEquals(16_384L, db.queryDriveStoredCount(driveUuid));

            db.upgradeDriveTier(driveUuid, DriveTier.TIER_1M);
            assertEquals(16_384L, db.queryDriveStoredCount(driveUuid));

            // Verify all drive counts map still reflects exact stored count
            Map<String, Long> counts = db.loadAllDriveItemCounts();
            assertEquals(16_384L, counts.get(driveUuid));

            // Delete network detaches drive without deleting drive_items
            db.deleteNetwork(networkId);
            assertTrue(db.findNetworkIdByLocation("world", 10, 64, -20).isEmpty());
            assertFalse(db.isDriveMountedInDb(driveUuid));
            assertEquals(16_384L, db.queryDriveStoredCount(driveUuid));
        } finally {
            db.close();
        }
    }

    @Test
    void networkTrustAndRangeChecks() {
        UUID owner = UUID.randomUUID();
        UUID friend = UUID.randomUUID();
        UUID stranger = UUID.randomUUID();

        MENetwork network = new MENetwork(UUID.randomUUID(), owner, "world", 0, 64, 0);
        assertTrue(network.isOwner(owner));
        assertTrue(network.canAccess(owner));
        assertFalse(network.canAccess(friend));

        network.addTrusted(friend);
        assertTrue(network.canAccess(friend));
        assertFalse(network.canAccess(stranger));

        assertTrue(network.removeTrusted(friend));
        assertFalse(network.canAccess(friend));
    }
}
