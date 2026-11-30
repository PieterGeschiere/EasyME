package dev.easyme;

import dev.easyme.db.DatabaseException;
import dev.easyme.db.DatabaseManager;
import dev.easyme.db.OrderedWriter;
import dev.easyme.model.DriveTier;
import dev.easyme.model.MENetwork;
import dev.easyme.model.StorageDriveData;
import dev.easyme.network.NetworkManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression tests for the zero-item-loss / anti-dupe audit (persistence ordering, retry, fail-closed reads).
 */
class WriteOrderingAndSafetyTest {
    private static final Logger LOG = Logger.getLogger("EasyME-Safety-Test");

    @TempDir
    Path tempDir;

    private String jdbcUrl;
    private DatabaseManager db;
    private NetworkManager manager;

    @BeforeEach
    void setUp() {
        jdbcUrl = "jdbc:sqlite:" + tempDir.resolve("safety.db").toAbsolutePath();
        db = new DatabaseManager(jdbcUrl, LOG);
        manager = new NetworkManager(fakePlugin(), db, null, null);
    }

    @AfterEach
    void tearDown() {
        manager.shutdownAndFlushSync();
        db.close();
    }

    private static org.bukkit.plugin.Plugin fakePlugin() {
        return (org.bukkit.plugin.Plugin) Proxy.newProxyInstance(
                WriteOrderingAndSafetyTest.class.getClassLoader(),
                new Class<?>[]{org.bukkit.plugin.Plugin.class},
                (proxy, method, args) -> method.getName().equals("getLogger") ? LOG : null);
    }

    private void rawExec(String sql) throws SQLException {
        try (Connection c = DriverManager.getConnection(jdbcUrl); Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    private long rawLong(String sql) throws SQLException {
        try (Connection c = DriverManager.getConnection(jdbcUrl);
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getLong(1) : -1L;
        }
    }

    private String rawString(String sql) throws SQLException {
        try (Connection c = DriverManager.getConnection(jdbcUrl);
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    private static void eventually(BooleanSupplier cond) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadline) {
            if (cond.getAsBoolean()) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("condition not met in time");
    }

    private static StorageDriveData.DriveFlushSnapshot items(String drive, long amount) {
        byte[] data = "item-bytes".getBytes(StandardCharsets.UTF_8);
        return new StorageDriveData.DriveFlushSnapshot(drive, DriveTier.TIER_16K, 16_384, null, null, false,
                Map.of("H", new StorageDriveData.ItemSnapshot("H", data, amount)), Set.of());
    }

    private static StorageDriveData.DriveFlushSnapshot meta(String drive, String net, Integer slot) {
        return new StorageDriveData.DriveFlushSnapshot(drive, DriveTier.TIER_16K, 16_384, net, slot, true, Map.of(), Set.of());
    }

    // ---------------------------------------------------------------------------------------------
    // OrderedWriter
    // ---------------------------------------------------------------------------------------------

    @Test
    void writerRetriesFailedHeadBeforeAnyLaterTask() throws Exception {
        OrderedWriter writer = new OrderedWriter(LOG, 5);
        List<String> order = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger attempts = new AtomicInteger();
        writer.submit("old", () -> {
            if (attempts.incrementAndGet() < 4) {
                return false;
            }
            order.add("old");
            return true;
        });
        writer.submit("new", () -> order.add("new"));
        eventually(() -> order.size() == 2);
        assertEquals(0, writer.shutdown(10_000));
        assertEquals(List.of("old", "new"), order, "a failed older write must never be applied after a newer one");
        assertEquals(4, attempts.get());
    }

    // ---------------------------------------------------------------------------------------------
    // Stale snapshot overwrite (flushSnapshots fails, newer snapshot queued behind it)
    // ---------------------------------------------------------------------------------------------

    @Test
    void failedOlderSnapshotCannotOverwriteNewerSnapshot() throws Exception {
        String drive = UUID.randomUUID().toString();
        manager.submitSnapshots(List.of(meta(drive, null, null)));
        eventually(() -> safeLong("SELECT COUNT(*) FROM drives") == 1);

        rawExec("CREATE TRIGGER inject BEFORE INSERT ON drive_items BEGIN SELECT RAISE(ABORT, 'injected failure'); END");
        manager.submitSnapshots(List.of(items(drive, 10)));   // older: will fail and be retried
        manager.submitSnapshots(List.of(items(drive, 5)));    // newer: queued behind the failing head
        Thread.sleep(700);                                     // several failed retries happen here
        assertEquals(0, safeLong("SELECT COUNT(*) FROM drive_items"));
        rawExec("DROP TRIGGER inject");

        eventually(() -> safeLong("SELECT amount FROM drive_items WHERE drive_uuid='" + drive + "'") == 5);
        Thread.sleep(300);
        assertEquals(5L, rawLong("SELECT amount FROM drive_items WHERE drive_uuid='" + drive + "'"),
                "stale snapshot must not overwrite the newer one");
    }

    @Test
    void failedDetachCannotOverwriteLaterReattach() throws Exception {
        String drive = UUID.randomUUID().toString();
        String net = UUID.randomUUID().toString();
        manager.submitSnapshots(List.of(meta(drive, net, 1)));
        eventually(() -> safeLong("SELECT COUNT(*) FROM drives") == 1);

        rawExec("CREATE TRIGGER inject BEFORE INSERT ON drives BEGIN SELECT RAISE(ABORT, 'injected failure'); END");
        manager.submitSnapshots(List.of(meta(drive, null, null))); // remove from bay (fails)
        manager.submitSnapshots(List.of(meta(drive, net, 5)));     // re-insert into slot 5
        Thread.sleep(700);
        rawExec("DROP TRIGGER inject");

        eventually(() -> "5".equals(safeString("SELECT slot_index FROM drives WHERE drive_uuid='" + drive + "'")));
        Thread.sleep(300);
        assertEquals(net, rawString("SELECT network_id FROM drives WHERE drive_uuid='" + drive + "'"));
        assertEquals("5", rawString("SELECT slot_index FROM drives WHERE drive_uuid='" + drive + "'"));
    }

    @Test
    void laterUpsertSurvivesEarlierDeleteInSameBatch() throws Exception {
        String drive = UUID.randomUUID().toString();
        byte[] data = "x".getBytes(StandardCharsets.UTF_8);
        db.flushSnapshots(List.of(meta(drive, null, null), items(drive, 7)));

        StorageDriveData.DriveFlushSnapshot withdrewAll = new StorageDriveData.DriveFlushSnapshot(
                drive, DriveTier.TIER_16K, 16_384, null, null, false, Map.of(), Set.of("H"));
        StorageDriveData.DriveFlushSnapshot redeposited = new StorageDriveData.DriveFlushSnapshot(
                drive, DriveTier.TIER_16K, 16_384, null, null, false,
                Map.of("H", new StorageDriveData.ItemSnapshot("H", data, 3)), Set.of());
        assertTrue(db.flushSnapshots(List.of(withdrewAll, redeposited)));
        assertEquals(3L, rawLong("SELECT amount FROM drive_items WHERE drive_uuid='" + drive + "'"),
                "deposit after a full withdraw must not be wiped by the earlier delete");
    }

    // ---------------------------------------------------------------------------------------------
    // Fail-closed reads
    // ---------------------------------------------------------------------------------------------

    @Test
    void driveLoadFailureIsNotTreatedAsEmptyDrive() throws Exception {
        String drive = UUID.randomUUID().toString();
        db.flushSnapshots(List.of(meta(drive, null, null), items(drive, 100)));
        DatabaseManager broken = new DatabaseManager("jdbc:sqlite:" + tempDir.resolve("safety.db").toAbsolutePath(), LOG);
        broken.close();
        assertThrows(DatabaseException.class, () -> broken.loadOrCreateDrive(drive, DriveTier.TIER_16K));
        assertTrue(broken.isDriveMountedInDb(drive), "mount check must fail closed");
    }

    @Test
    void strictNetworkLoadReportsFailureInsteadOfMissingNetwork() throws Exception {
        UUID id = UUID.randomUUID();
        db.insertNetwork(new MENetwork(id, UUID.randomUUID(), "world", 1, 2, 3));
        DatabaseManager broken = new DatabaseManager(jdbcUrl, LOG);
        broken.close();
        assertThrows(SQLException.class, () -> broken.loadNetworkStrict(id));
        assertTrue(broken.loadNetwork(id).isEmpty());
        assertTrue(db.loadNetworkStrict(id).isPresent());
        assertTrue(db.loadNetworkStrict(UUID.randomUUID()).isEmpty());
    }

    @Test
    void upgradeOfUnregisteredDriveDoesNotDeadlockSingleConnectionPool() {
        String drive = UUID.randomUUID().toString();
        assertTimeoutPreemptively(Duration.ofSeconds(5), () ->
                assertTrue(db.upgradeDriveTier(drive, DriveTier.TIER_64K)));
        assertEquals(1L, safeLong("SELECT COUNT(*) FROM drives WHERE drive_uuid='" + drive + "' AND capacity=65536"));
    }

    // ---------------------------------------------------------------------------------------------
    // Mounting rules
    // ---------------------------------------------------------------------------------------------

    @Test
    void insertDriveRefusesDoubleMountAndNeverDowngradesTier() throws Exception {
        String drive = UUID.randomUUID().toString();
        db.flushSnapshots(List.of(new StorageDriveData.DriveFlushSnapshot(
                drive, DriveTier.TIER_1M, DriveTier.TIER_1M.capacity(), null, null, true, Map.of(), Set.of())));

        MENetwork seed = new MENetwork(UUID.randomUUID(), UUID.randomUUID(), "world", 0, 64, 0);
        db.insertNetwork(seed);
        MENetwork network = manager.getNetwork(seed.networkId()).orElseThrow();

        // Item label is stale (16k) but the stored drive is 1M: must stay 1M.
        StorageDriveData mounted = manager.insertDrive(network, 0, drive, DriveTier.TIER_16K);
        assertNotNull(mounted);
        assertEquals(DriveTier.TIER_1M, mounted.tier());

        // A second item carrying the same drive uuid must not mount a second live copy.
        assertNull(manager.insertDrive(network, 1, drive, DriveTier.TIER_1M));
        assertEquals(1, network.driveCount());

        // Slot already occupied by another drive.
        assertNull(manager.insertDrive(network, 0, UUID.randomUUID().toString(), DriveTier.TIER_16K));
    }

    @Test
    void removeThenReinsertKeepsDriveAttachedInDatabase() throws Exception {
        String drive = UUID.randomUUID().toString();
        MENetwork network = new MENetwork(UUID.randomUUID(), UUID.randomUUID(), "world", 0, 64, 0);
        db.insertNetwork(network);

        assertNotNull(manager.insertDrive(network, 2, drive, DriveTier.TIER_16K));
        assertNotNull(manager.removeDrive(network, 2));
        assertNotNull(manager.insertDrive(network, 4, drive, DriveTier.TIER_16K));
        manager.shutdownAndFlushSync();

        assertEquals(network.networkId().toString(), rawString("SELECT network_id FROM drives WHERE drive_uuid='" + drive + "'"));
        assertEquals("4", rawString("SELECT slot_index FROM drives WHERE drive_uuid='" + drive + "'"));
        manager = new NetworkManager(fakePlugin(), db, null, null); // so tearDown has a live writer
    }

    // ---------------------------------------------------------------------------------------------
    // Network destruction
    // ---------------------------------------------------------------------------------------------

    @Test
    void destroyedNetworkCannotBeResurrectedWhileDeleteIsStillPending() throws Exception {
        String drive = UUID.randomUUID().toString();
        MENetwork network = new MENetwork(UUID.randomUUID(), UUID.randomUUID(), "world", 5, 64, 5);
        db.insertNetwork(network);
        assertNotNull(manager.insertDrive(network, 0, drive, DriveTier.TIER_16K));
        manager.shutdownAndFlushSync();
        manager = new NetworkManager(fakePlugin(), db, null, null);

        UUID id = network.networkId();
        assertTrue(manager.getNetwork(id).isPresent());

        // The DB delete keeps failing (injected) -> the row stays; the network must still look destroyed.
        rawExec("CREATE TRIGGER inject BEFORE DELETE ON networks BEGIN SELECT RAISE(ABORT, 'injected failure'); END");
        List<StorageDriveData> detached = manager.detachAndDelete(id, DatabaseManager.locationKey("world", 5, 64, 5));
        assertEquals(1, detached.size());
        Thread.sleep(500);
        assertEquals(1L, rawLong("SELECT COUNT(*) FROM networks WHERE network_id='" + id + "'"));

        assertTrue(manager.getNetwork(id).isEmpty(), "must not reload the drives that were just dropped as items");
        assertThrowsNothing(() -> manager.getNetworkStrict(id));
        assertTrue(manager.getNetworkStrict(id).isEmpty());

        rawExec("DROP TRIGGER inject");
        eventually(() -> safeLong("SELECT COUNT(*) FROM networks WHERE network_id='" + id + "'") == 0);
        eventually(() -> safeLong("SELECT COUNT(*) FROM drives WHERE drive_uuid='" + drive + "' AND network_id IS NULL") == 1);
    }

    @Test
    void locationIndexIsLoadedFromDatabaseWithoutPerLookupQueries() {
        UUID id = UUID.randomUUID();
        db.insertNetwork(new MENetwork(id, UUID.randomUUID(), "world_nether", 10, 70, -3));
        Map<String, UUID> idx = db.loadAllNetworkLocations();
        assertEquals(id, idx.get(DatabaseManager.locationKey("world_nether", 10, 70, -3)));
        assertFalse(idx.containsKey(DatabaseManager.locationKey("world", 10, 70, -3)));
    }

    // ---------------------------------------------------------------------------------------------

    private static void assertThrowsNothing(Runnable r) {
        r.run();
    }

    private long safeLong(String sql) {
        try {
            return rawLong(sql);
        } catch (SQLException e) {
            return -2L;
        }
    }

    private String safeString(String sql) {
        try {
            return rawString(sql);
        } catch (SQLException e) {
            return null;
        }
    }
}
