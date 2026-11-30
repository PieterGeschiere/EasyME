package dev.easyme.db;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import dev.easyme.item.ItemHasher;
import dev.easyme.model.DriveTier;
import dev.easyme.model.MENetwork;
import dev.easyme.model.StorageDriveData;
import dev.easyme.model.StoredItemEntry;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class DatabaseManager {
    private final Logger logger;
    private final HikariDataSource dataSource;
    private final boolean sqlite;

    public DatabaseManager(File dataFolder, FileConfiguration config, Logger logger) {
        this.logger = logger;
        String type = config.getString("database.type", "sqlite").toLowerCase();
        this.sqlite = type.equals("sqlite");

        HikariConfig hikari = new HikariConfig();
        hikari.setPoolName("EasyME-Pool");

        if (sqlite) {
            if (!dataFolder.exists() && !dataFolder.mkdirs()) {
                logger.warning("Could not create plugin data folder: " + dataFolder.getAbsolutePath());
            }
            String fileName = config.getString("database.sqlite.file", "easyme.db");
            File dbFile = new File(dataFolder, fileName);
            hikari.setDriverClassName("org.sqlite.JDBC");
            hikari.setJdbcUrl("jdbc:sqlite:" + dbFile.getAbsolutePath());
            // SQLite single-writer pool prevents SQLITE_BUSY contention
            hikari.setMaximumPoolSize(1);
            // Driver properties instead of a multi-statement init SQL (which is not guaranteed to run every statement).
            // synchronous=FULL: with WAL + NORMAL an OS crash / power loss can roll back already-acknowledged
            // commits, which silently undoes withdrawals (= duplicated items) or deposits (= lost items).
            hikari.addDataSourceProperty("journal_mode", "WAL");
            hikari.addDataSourceProperty("synchronous", "FULL");
            hikari.addDataSourceProperty("busy_timeout", "5000");
            hikari.addDataSourceProperty("foreign_keys", "true");
        } else {
            String host = config.getString("database.mysql.host", "localhost");
            int port = config.getInt("database.mysql.port", 3306);
            String database = config.getString("database.mysql.database", "easyme");
            String username = config.getString("database.mysql.username", "root");
            String password = config.getString("database.mysql.password", "");
            int poolSize = Math.max(2, config.getInt("database.mysql.pool-size", 8));
            boolean useSsl = config.getBoolean("database.mysql.use-ssl", false);

            if (type.equals("mariadb")) {
                hikari.setDriverClassName("org.mariadb.jdbc.Driver");
                hikari.setJdbcUrl("jdbc:mariadb://" + host + ":" + port + "/" + database + "?useSsl=" + useSsl);
            } else {
                hikari.setDriverClassName("com.mysql.cj.jdbc.Driver");
                hikari.setJdbcUrl("jdbc:mysql://" + host + ":" + port + "/" + database
                        + "?useSSL=" + useSsl + "&allowPublicKeyRetrieval=true&useUnicode=true&characterEncoding=utf8");
            }
            hikari.setUsername(username);
            hikari.setPassword(password);
            hikari.setMaximumPoolSize(poolSize);
            hikari.setMinimumIdle(Math.min(2, poolSize));
        }

        hikari.setConnectionTimeout(10_000L);
        this.dataSource = new HikariDataSource(hikari);
        initializeSchema();
    }

    /**
     * Constructor for unit testing with an explicit JDBC URL (e.g. SQLite file or in-memory).
     */
    public DatabaseManager(String sqliteJdbcUrl, Logger logger) {
        this.logger = logger;
        this.sqlite = true;
        HikariConfig hikari = new HikariConfig();
        hikari.setPoolName("EasyME-Test-Pool");
        hikari.setDriverClassName("org.sqlite.JDBC");
        hikari.setJdbcUrl(sqliteJdbcUrl);
        hikari.setMaximumPoolSize(1);
        this.dataSource = new HikariDataSource(hikari);
        initializeSchema();
    }

    private void initializeSchema() {
        String idCol = sqlite ? "TEXT" : "VARCHAR(64)";
        String worldCol = sqlite ? "TEXT" : "VARCHAR(128)";
        String tierCol = sqlite ? "TEXT" : "VARCHAR(16)";
        String blobCol = sqlite ? "BLOB" : "LONGBLOB";

        List<String> ddl = List.of(
                """
                CREATE TABLE IF NOT EXISTS networks (
                    network_id %s PRIMARY KEY,
                    owner_uuid %s NOT NULL,
                    world %s NOT NULL,
                    x INT NOT NULL,
                    y INT NOT NULL,
                    z INT NOT NULL,
                    range_boosters INT NOT NULL DEFAULT 0,
                    dimensional_card INT NOT NULL DEFAULT 0
                )
                """.formatted(idCol, idCol, worldCol),
                """
                CREATE TABLE IF NOT EXISTS network_trusted (
                    network_id %s NOT NULL,
                    player_uuid %s NOT NULL,
                    PRIMARY KEY (network_id, player_uuid)
                )
                """.formatted(idCol, idCol),
                """
                CREATE TABLE IF NOT EXISTS drives (
                    drive_uuid %s PRIMARY KEY,
                    tier %s NOT NULL,
                    capacity INT NOT NULL,
                    network_id %s,
                    slot_index INT
                )
                """.formatted(idCol, tierCol, idCol),
                """
                CREATE TABLE IF NOT EXISTS drive_items (
                    drive_uuid %s NOT NULL,
                    item_hash %s NOT NULL,
                    item_data %s NOT NULL,
                    amount BIGINT NOT NULL,
                    PRIMARY KEY (drive_uuid, item_hash)
                )
                """.formatted(idCol, idCol, blobCol)
        );

        try (Connection conn = dataSource.getConnection(); Statement stmt = conn.createStatement()) {
            for (String sql : ddl) {
                stmt.execute(sql);
            }
            // Safe column migrations for pre-existing databases
            tryAddColumn(stmt, "ALTER TABLE networks ADD COLUMN range_boosters INT NOT NULL DEFAULT 0");
            tryAddColumn(stmt, "ALTER TABLE networks ADD COLUMN dimensional_card INT NOT NULL DEFAULT 0");
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to initialize EasyME database schema", e);
        }
    }

    private void tryAddColumn(Statement stmt, String alterSql) {
        try {
            stmt.execute(alterSql);
        } catch (SQLException e) {
            String msg = e.getMessage() == null ? "" : e.getMessage().toLowerCase();
            boolean duplicate = msg.contains("duplicate column") || e.getErrorCode() == 1060;
            if (!duplicate) {
                logger.log(Level.SEVERE, "Schema migration failed: " + alterSql, e);
            }
        }
    }

    public void close() {
        if (dataSource != null && !dataSource.isClosed()) {
            dataSource.close();
        }
    }

    // -------------------------------------------------------------------------
    // Networks
    // -------------------------------------------------------------------------

    public boolean insertNetwork(MENetwork network) {
        // Idempotent so a retried write (commit succeeded but the ack was lost) never fails on the primary key.
        String sql = (sqlite ? "INSERT OR IGNORE" : "INSERT IGNORE")
                + " INTO networks (network_id, owner_uuid, world, x, y, z, range_boosters, dimensional_card) VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
        try (Connection conn = dataSource.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, network.networkId().toString());
            ps.setString(2, network.ownerUuid().toString());
            ps.setString(3, network.worldName());
            ps.setInt(4, network.x());
            ps.setInt(5, network.y());
            ps.setInt(6, network.z());
            ps.setInt(7, network.rangeBoosters());
            ps.setInt(8, network.hasDimensionalCard() ? 1 : 0);
            ps.executeUpdate();
            return true;
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to insert network " + network.networkId(), e);
            return false;
        }
    }

    public boolean updateNetworkUpgrades(UUID networkId, int rangeBoosters, boolean dimensionalCard) {
        String sql = "UPDATE networks SET range_boosters = ?, dimensional_card = ? WHERE network_id = ?";
        try (Connection conn = dataSource.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, Math.max(0, rangeBoosters));
            ps.setInt(2, dimensionalCard ? 1 : 0);
            ps.setString(3, networkId.toString());
            ps.executeUpdate();
            return true;
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to update upgrades for network " + networkId, e);
            return false;
        }
    }

    public boolean deleteNetwork(UUID networkId) {
        String idStr = networkId.toString();
        try (Connection conn = dataSource.getConnection()) {
            boolean prevAuto = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement ps = conn.prepareStatement("UPDATE drives SET network_id = NULL, slot_index = NULL WHERE network_id = ?")) {
                    ps.setString(1, idStr);
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM network_trusted WHERE network_id = ?")) {
                    ps.setString(1, idStr);
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM networks WHERE network_id = ?")) {
                    ps.setString(1, idStr);
                    ps.executeUpdate();
                }
                conn.commit();
                return true;
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(prevAuto);
            }
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to delete network " + networkId, e);
            return false;
        }
    }

    /**
     * Loads a network, reporting database failures as {@link SQLException} instead of "not found".
     * Destructive paths (breaking a Drive Bay) must use this so a transient DB error is never mistaken
     * for "network does not exist" (which would delete the network without dropping its drives).
     */
    public Optional<MENetwork> loadNetworkStrict(UUID networkId) throws SQLException {
        String sql = "SELECT network_id, owner_uuid, world, x, y, z, range_boosters, dimensional_card FROM networks WHERE network_id = ?";
        try (Connection conn = dataSource.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, networkId.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                MENetwork network = new MENetwork(
                        UUID.fromString(rs.getString("network_id")),
                        UUID.fromString(rs.getString("owner_uuid")),
                        rs.getString("world"),
                        rs.getInt("x"),
                        rs.getInt("y"),
                        rs.getInt("z")
                );
                network.setRangeBoosters(rs.getInt("range_boosters"));
                network.setDimensionalCard(rs.getInt("dimensional_card") != 0);
                loadTrustedInto(conn, network);
                loadDrivesInto(conn, network);
                return Optional.of(network);
            }
        }
    }

    public Optional<MENetwork> loadNetwork(UUID networkId) {
        try {
            return loadNetworkStrict(networkId);
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to load network " + networkId, e);
            return Optional.empty();
        }
    }

    /**
     * @return map of "world;x;y;z" to network id for every persisted Drive Bay (in-memory location index).
     */
    public Map<String, UUID> loadAllNetworkLocations() {
        Map<String, UUID> result = new HashMap<>();
        String sql = "SELECT network_id, world, x, y, z FROM networks";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                result.put(locationKey(rs.getString("world"), rs.getInt("x"), rs.getInt("y"), rs.getInt("z")),
                        UUID.fromString(rs.getString("network_id")));
            }
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to load network locations", e);
        }
        return result;
    }

    public static String locationKey(String world, int x, int y, int z) {
        return world + ';' + x + ';' + y + ';' + z;
    }

    public Optional<UUID> findNetworkIdByLocation(String world, int x, int y, int z) {
        String sql = "SELECT network_id FROM networks WHERE world = ? AND x = ? AND y = ? AND z = ?";
        try (Connection conn = dataSource.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, world);
            ps.setInt(2, x);
            ps.setInt(3, y);
            ps.setInt(4, z);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(UUID.fromString(rs.getString("network_id")));
                }
                return Optional.empty();
            }
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to look up network by location", e);
            return Optional.empty();
        }
    }

    private void loadTrustedInto(Connection conn, MENetwork network) throws SQLException {
        String sql = "SELECT player_uuid FROM network_trusted WHERE network_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, network.networkId().toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    network.addTrusted(UUID.fromString(rs.getString("player_uuid")));
                }
            }
        }
    }

    private void loadDrivesInto(Connection conn, MENetwork network) throws SQLException {
        String sql = "SELECT drive_uuid, tier, capacity, slot_index FROM drives WHERE network_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, network.networkId().toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String driveUuid = rs.getString("drive_uuid");
                    DriveTier tier = DriveTier.fromId(rs.getString("tier")).orElse(DriveTier.TIER_16K);
                    int capacity = rs.getInt("capacity");
                    int slotIndex = rs.getInt("slot_index");
                    if (rs.wasNull() || slotIndex < 0 || slotIndex >= MENetwork.DRIVE_SLOTS) {
                        continue;
                    }
                    StorageDriveData drive = new StorageDriveData(driveUuid, tier, capacity, network.networkId().toString(), slotIndex);
                    loadDriveItemsInto(conn, drive);
                    network.setDrive(slotIndex, drive);
                }
            }
        }
    }

    private void loadDriveItemsInto(Connection conn, StorageDriveData drive) throws SQLException {
        String sql = "SELECT item_hash, item_data, amount FROM drive_items WHERE drive_uuid = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, drive.driveUuid());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String hash = rs.getString("item_hash");
                    byte[] data = rs.getBytes("item_data");
                    long amount = rs.getLong("amount");
                    if (data == null || amount <= 0) {
                        continue;
                    }
                    try {
                        ItemStack proto = ItemHasher.deserialize(data);
                        drive.loadItem(new StoredItemEntry(hash, data, proto, amount));
                    } catch (Exception ex) {
                        logger.log(Level.WARNING, "Skipping corrupt item " + hash + " on drive " + drive.driveUuid(), ex);
                    }
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Trusted Players
    // -------------------------------------------------------------------------

    public boolean addTrusted(UUID networkId, UUID playerUuid) {
        String sql = sqlite
                ? "INSERT OR IGNORE INTO network_trusted (network_id, player_uuid) VALUES (?, ?)"
                : "INSERT IGNORE INTO network_trusted (network_id, player_uuid) VALUES (?, ?)";
        try (Connection conn = dataSource.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, networkId.toString());
            ps.setString(2, playerUuid.toString());
            ps.executeUpdate();
            return true;
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to add trusted player " + playerUuid + " to " + networkId, e);
            return false;
        }
    }

    public boolean removeTrusted(UUID networkId, UUID playerUuid) {
        String sql = "DELETE FROM network_trusted WHERE network_id = ? AND player_uuid = ?";
        try (Connection conn = dataSource.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, networkId.toString());
            ps.setString(2, playerUuid.toString());
            ps.executeUpdate();
            return true;
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to remove trusted player " + playerUuid + " from " + networkId, e);
            return false;
        }
    }

    // -------------------------------------------------------------------------
    // Drives
    // -------------------------------------------------------------------------

    public boolean upsertDriveMeta(String driveUuid, DriveTier tier, int capacity, String networkId, Integer slotIndex) {
        String sql = sqlite
                ? """
                  INSERT INTO drives (drive_uuid, tier, capacity, network_id, slot_index)
                  VALUES (?, ?, ?, ?, ?)
                  ON CONFLICT(drive_uuid) DO UPDATE SET
                      tier = excluded.tier,
                      capacity = excluded.capacity,
                      network_id = excluded.network_id,
                      slot_index = excluded.slot_index
                  """
                : """
                  INSERT INTO drives (drive_uuid, tier, capacity, network_id, slot_index)
                  VALUES (?, ?, ?, ?, ?)
                  ON DUPLICATE KEY UPDATE
                      tier = VALUES(tier),
                      capacity = VALUES(capacity),
                      network_id = VALUES(network_id),
                      slot_index = VALUES(slot_index)
                  """;
        try (Connection conn = dataSource.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, driveUuid);
            ps.setString(2, tier.id());
            ps.setInt(3, capacity);
            if (networkId == null) {
                ps.setNull(4, Types.VARCHAR);
            } else {
                ps.setString(4, networkId);
            }
            if (slotIndex == null) {
                ps.setNull(5, Types.INTEGER);
            } else {
                ps.setInt(5, slotIndex);
            }
            ps.executeUpdate();
            return true;
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to upsert drive " + driveUuid, e);
            return false;
        }
    }

    /**
     * Registers a brand-new drive row without ever touching an existing one.
     */
    public boolean insertDriveIfAbsent(String driveUuid, DriveTier tier) {
        String sql = (sqlite ? "INSERT OR IGNORE" : "INSERT IGNORE")
                + " INTO drives (drive_uuid, tier, capacity, network_id, slot_index) VALUES (?, ?, ?, NULL, NULL)";
        try (Connection conn = dataSource.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, driveUuid);
            ps.setString(2, tier.id());
            ps.setInt(3, tier.capacity());
            ps.executeUpdate();
            return true;
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to register drive " + driveUuid, e);
            return false;
        }
    }

    /**
     * Executes the exact non-destructive upgrade update specified in the technical spec.
     */
    public boolean upgradeDriveTier(String driveUuid, DriveTier newTier) {
        String updateSql = "UPDATE drives SET tier = ?, capacity = ? WHERE drive_uuid = ?";
        boolean needsInsert;
        try (Connection conn = dataSource.getConnection(); PreparedStatement ps = conn.prepareStatement(updateSql)) {
            ps.setString(1, newTier.id());
            ps.setInt(2, newTier.capacity());
            ps.setString(3, driveUuid);
            needsInsert = ps.executeUpdate() == 0;
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to upgrade drive " + driveUuid + " to " + newTier.id(), e);
            return false;
        }
        // Done after the first connection is released: the SQLite pool has exactly one connection.
        return !needsInsert || upsertDriveMeta(driveUuid, newTier, newTier.capacity(), null, null);
    }

    public StorageDriveData loadOrCreateDrive(String driveUuid, DriveTier fallbackTier) {
        String sql = "SELECT tier, capacity, network_id, slot_index FROM drives WHERE drive_uuid = ?";
        try (Connection conn = dataSource.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, driveUuid);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    DriveTier tier = DriveTier.fromId(rs.getString("tier")).orElse(fallbackTier);
                    int capacity = rs.getInt("capacity");
                    String netId = rs.getString("network_id");
                    int slot = rs.getInt("slot_index");
                    Integer slotObj = rs.wasNull() ? null : slot;
                    StorageDriveData drive = new StorageDriveData(driveUuid, tier, capacity, netId, slotObj);
                    loadDriveItemsInto(conn, drive);
                    return drive;
                }
            }
        } catch (SQLException e) {
            // Never fall through to "create an empty drive": that would hide the drive's real contents and let
            // the next flush overwrite the stored amounts.
            logger.log(Level.SEVERE, "Failed to load drive " + driveUuid, e);
            throw new DatabaseException("Failed to load drive " + driveUuid, e);
        }
        upsertDriveMeta(driveUuid, fallbackTier, fallbackTier.capacity(), null, null);
        return new StorageDriveData(driveUuid, fallbackTier, fallbackTier.capacity(), null, null);
    }

    public long queryDriveStoredCount(String driveUuid) {
        String sql = "SELECT COALESCE(SUM(amount), 0) AS total FROM drive_items WHERE drive_uuid = ?";
        try (Connection conn = dataSource.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, driveUuid);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return rs.getLong("total");
                }
            }
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to query stored count for drive " + driveUuid, e);
        }
        return 0L;
    }

    public Map<String, Long> loadAllDriveItemCounts() {
        Map<String, Long> counts = new HashMap<>();
        String sql = "SELECT drive_uuid, COALESCE(SUM(amount), 0) AS total FROM drive_items GROUP BY drive_uuid";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                counts.put(rs.getString("drive_uuid"), rs.getLong("total"));
            }
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to load drive item counts", e);
        }
        return counts;
    }

    public record DriveSummary(
            String driveUuid,
            DriveTier tier,
            int capacity,
            long storedItems,
            String networkId,
            Integer slotIndex
    ) {
        public boolean isMounted() {
            return networkId != null && !networkId.isBlank();
        }
    }

    public List<DriveSummary> listDrives(boolean onlyUnmounted) {
        String sql = """
                SELECT d.drive_uuid, d.tier, d.capacity, d.network_id, d.slot_index,
                       COALESCE(SUM(i.amount), 0) AS total
                FROM drives d
                LEFT JOIN drive_items i ON d.drive_uuid = i.drive_uuid
                %s
                GROUP BY d.drive_uuid, d.tier, d.capacity, d.network_id, d.slot_index
                ORDER BY total DESC, d.drive_uuid ASC
                """.formatted(onlyUnmounted ? "WHERE d.network_id IS NULL" : "");
        List<DriveSummary> results = new ArrayList<>();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                results.add(readDriveSummary(rs));
            }
        } catch (SQLException e) {
            throw new DatabaseException("Failed to list drives", e);
        }
        return results;
    }

    public List<DriveSummary> findDrivesByPrefix(String uuidPrefix) {
        String sql = """
                SELECT d.drive_uuid, d.tier, d.capacity, d.network_id, d.slot_index,
                       COALESCE(SUM(i.amount), 0) AS total
                FROM drives d
                LEFT JOIN drive_items i ON d.drive_uuid = i.drive_uuid
                WHERE LOWER(d.drive_uuid) LIKE ?
                GROUP BY d.drive_uuid, d.tier, d.capacity, d.network_id, d.slot_index
                ORDER BY total DESC, d.drive_uuid ASC
                """;
        List<DriveSummary> results = new ArrayList<>();
        try (Connection conn = dataSource.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, uuidPrefix.toLowerCase(java.util.Locale.ROOT) + "%");
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    results.add(readDriveSummary(rs));
                }
            }
        } catch (SQLException e) {
            throw new DatabaseException("Failed to find drives by prefix " + uuidPrefix, e);
        }
        return results;
    }

    public boolean detachDrive(String driveUuid) {
        String sql = "UPDATE drives SET network_id = NULL, slot_index = NULL WHERE drive_uuid = ?";
        try (Connection conn = dataSource.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, driveUuid);
            ps.executeUpdate();
            return true;
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to detach drive " + driveUuid, e);
            return false;
        }
    }

    private static DriveSummary readDriveSummary(ResultSet rs) throws SQLException {
        String driveUuid = rs.getString("drive_uuid");
        DriveTier tier = DriveTier.fromId(rs.getString("tier")).orElse(DriveTier.TIER_16K);
        int capacity = rs.getInt("capacity");
        String netId = rs.getString("network_id");
        int slot = rs.getInt("slot_index");
        Integer slotObj = rs.wasNull() ? null : slot;
        long total = rs.getLong("total");
        return new DriveSummary(driveUuid, tier, capacity, total, netId, slotObj);
    }

    public boolean isDriveMountedInDb(String driveUuid) {
        String sql = "SELECT 1 FROM drives WHERE drive_uuid = ? AND network_id IS NOT NULL";
        try (Connection conn = dataSource.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, driveUuid);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to check mount state for drive " + driveUuid, e);
            return true; // fail closed: refuse to mount rather than risk two live copies of one drive
        }
    }

    /**
     * Flushes a batch of drive snapshots transactionally.
     *
     * @return true if committed successfully, false if an error occurred (caller should retry)
     */
    public boolean flushSnapshots(Collection<StorageDriveData.DriveFlushSnapshot> snapshots) {
        if (snapshots.isEmpty()) {
            return true;
        }
        String upsertDriveSql = sqlite
                ? """
                  INSERT INTO drives (drive_uuid, tier, capacity, network_id, slot_index)
                  VALUES (?, ?, ?, ?, ?)
                  ON CONFLICT(drive_uuid) DO UPDATE SET
                      tier = excluded.tier,
                      capacity = excluded.capacity,
                      network_id = excluded.network_id,
                      slot_index = excluded.slot_index
                  """
                : """
                  INSERT INTO drives (drive_uuid, tier, capacity, network_id, slot_index)
                  VALUES (?, ?, ?, ?, ?)
                  ON DUPLICATE KEY UPDATE
                      tier = VALUES(tier),
                      capacity = VALUES(capacity),
                      network_id = VALUES(network_id),
                      slot_index = VALUES(slot_index)
                  """;

        String upsertItemSql = sqlite
                ? """
                  INSERT INTO drive_items (drive_uuid, item_hash, item_data, amount)
                  VALUES (?, ?, ?, ?)
                  ON CONFLICT(drive_uuid, item_hash) DO UPDATE SET
                      amount = excluded.amount
                  """
                : """
                  INSERT INTO drive_items (drive_uuid, item_hash, item_data, amount)
                  VALUES (?, ?, ?, ?)
                  ON DUPLICATE KEY UPDATE
                      amount = VALUES(amount)
                  """;

        String deleteItemSql = "DELETE FROM drive_items WHERE drive_uuid = ? AND item_hash = ?";

        try (Connection conn = dataSource.getConnection()) {
            boolean prevAuto = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try (PreparedStatement drivePs = conn.prepareStatement(upsertDriveSql);
                 PreparedStatement upsertPs = conn.prepareStatement(upsertItemSql);
                 PreparedStatement deletePs = conn.prepareStatement(deleteItemSql)) {

                // Applied snapshot-by-snapshot in the given (oldest -> newest) order so that a later snapshot
                // for the same drive always wins over an earlier one (no global "all upserts, then all deletes").
                for (StorageDriveData.DriveFlushSnapshot snap : snapshots) {
                    if (!snap.hasChanges()) {
                        continue;
                    }
                    if (snap.saveMeta()) {
                        drivePs.setString(1, snap.driveUuid());
                        drivePs.setString(2, snap.tier().id());
                        drivePs.setInt(3, snap.capacity());
                        if (snap.networkId() == null) {
                            drivePs.setNull(4, Types.VARCHAR);
                        } else {
                            drivePs.setString(4, snap.networkId());
                        }
                        if (snap.slotIndex() == null) {
                            drivePs.setNull(5, Types.INTEGER);
                        } else {
                            drivePs.setInt(5, snap.slotIndex());
                        }
                        drivePs.executeUpdate();
                    }
                    for (String deletedHash : snap.deletes()) {
                        deletePs.setString(1, snap.driveUuid());
                        deletePs.setString(2, deletedHash);
                        deletePs.addBatch();
                    }
                    deletePs.executeBatch();
                    for (StorageDriveData.ItemSnapshot item : snap.upserts().values()) {
                        upsertPs.setString(1, snap.driveUuid());
                        upsertPs.setString(2, item.itemHash());
                        upsertPs.setBytes(3, item.itemData());
                        upsertPs.setLong(4, item.amount());
                        upsertPs.addBatch();
                    }
                    upsertPs.executeBatch();
                }

                conn.commit();
                return true;
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(prevAuto);
            }
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Failed to flush drive snapshots to database (will retry)", e);
            return false;
        }
    }
}
