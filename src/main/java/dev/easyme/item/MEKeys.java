package dev.easyme.item;

import org.bukkit.NamespacedKey;
import org.bukkit.plugin.Plugin;

public final class MEKeys {
    public final NamespacedKey itemType;
    public final NamespacedKey driveUuid;
    public final NamespacedKey driveTier;
    public final NamespacedKey linkedNetwork;
    public final NamespacedKey autoRestock;
    private final Plugin plugin;

    public MEKeys(Plugin plugin) {
        this.plugin = plugin;
        this.itemType = new NamespacedKey(plugin, "me_item_type");
        this.driveUuid = new NamespacedKey(plugin, "me_drive_uuid");
        this.driveTier = new NamespacedKey(plugin, "me_drive_tier");
        this.linkedNetwork = new NamespacedKey(plugin, "me_linked_network");
        this.autoRestock = new NamespacedKey(plugin, "me_auto_restock");
    }

    /**
     * Generates a NamespacedKey for storing ME block data inside a Chunk's PersistentDataContainer.
     * Note: NamespacedKey values only allow [a-z0-9/._-], so negative coordinates use 'n' prefix.
     */
    public NamespacedKey chunkBlockKey(int x, int y, int z) {
        String key = "me_blk_" + encodeCoord(x) + "_" + encodeCoord(y) + "_" + encodeCoord(z);
        return new NamespacedKey(plugin, key);
    }

    private static String encodeCoord(int value) {
        return value < 0 ? "n" + Math.abs((long) value) : String.valueOf(value);
    }
}
