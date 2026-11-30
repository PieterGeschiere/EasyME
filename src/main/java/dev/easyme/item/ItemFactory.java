package dev.easyme.item;

import dev.easyme.model.DriveTier;
import dev.easyme.model.MEItemType;
import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

public final class ItemFactory {
    public static final Material DRIVE_BAY_MATERIAL = Material.LODESTONE;
    public static final Material TERMINAL_MATERIAL = Material.OBSERVER;
    public static final Material WIRELESS_TERMINAL_MATERIAL = Material.RECOVERY_COMPASS;
    public static final Material STORAGE_DRIVE_MATERIAL = Material.DISC_FRAGMENT_5;
    public static final Material RANGE_BOOSTER_MATERIAL = Material.ECHO_SHARD;
    public static final Material DIMENSIONAL_CARD_MATERIAL = Material.HEART_OF_THE_SEA;
    public static final int MAX_RANGE_BOOSTERS = 16;

    private final MEKeys keys;

    public ItemFactory(MEKeys keys) {
        this.keys = keys;
    }

    public ItemStack createDriveBay() {
        ItemStack item = new ItemStack(DRIVE_BAY_MATERIAL);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(text("ME Drive Bay", NamedTextColor.AQUA).decorate(TextDecoration.BOLD));
        meta.lore(List.of(
                text("Core ME Storage Network block.", NamedTextColor.GRAY),
                text("Holds up to 9 Storage Drives.", NamedTextColor.GRAY),
                Component.empty(),
                text("Shift-right-click with a Terminal to link.", NamedTextColor.DARK_GRAY)
        ));
        meta.getPersistentDataContainer().set(keys.itemType, PersistentDataType.STRING, MEItemType.DRIVE_BAY.name());
        item.setItemMeta(meta);
        return item;
    }

    public ItemStack createTerminal(String linkedNetworkId) {
        ItemStack item = new ItemStack(TERMINAL_MATERIAL);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(text("ME Terminal", NamedTextColor.AQUA).decorate(TextDecoration.BOLD));
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(keys.itemType, PersistentDataType.STRING, MEItemType.TERMINAL.name());
        if (linkedNetworkId != null && !linkedNetworkId.isBlank()) {
            pdc.set(keys.linkedNetwork, PersistentDataType.STRING, linkedNetworkId);
        }
        item.setItemMeta(meta);
        updateLinkLore(item, linkedNetworkId, false);
        return item;
    }

    public ItemStack createWirelessTerminal(String linkedNetworkId) {
        ItemStack item = new ItemStack(WIRELESS_TERMINAL_MATERIAL);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(text("Wireless ME Terminal", NamedTextColor.LIGHT_PURPLE).decorate(TextDecoration.BOLD));
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(keys.itemType, PersistentDataType.STRING, MEItemType.WIRELESS_TERMINAL.name());
        if (linkedNetworkId != null && !linkedNetworkId.isBlank()) {
            pdc.set(keys.linkedNetwork, PersistentDataType.STRING, linkedNetworkId);
        }
        item.setItemMeta(meta);
        item.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        item.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true);
        updateLinkLore(item, linkedNetworkId, true);
        return item;
    }

    public ItemStack createRangeBooster(int amount) {
        ItemStack item = new ItemStack(RANGE_BOOSTER_MATERIAL, Math.clamp(amount, 1, MAX_RANGE_BOOSTERS));
        ItemMeta meta = item.getItemMeta();
        meta.displayName(text("Wireless Range Booster", NamedTextColor.AQUA).decorate(TextDecoration.BOLD));
        meta.lore(List.of(
                text("Expands Wireless Terminal range for", NamedTextColor.GRAY),
                text("a single ME Network (+64 blocks each).", NamedTextColor.GRAY),
                Component.empty(),
                text("Max per Drive Bay: " + MAX_RANGE_BOOSTERS, NamedTextColor.YELLOW),
                text("Insert into an ME Drive Bay upgrade slot.", NamedTextColor.DARK_GRAY)
        ));
        meta.getPersistentDataContainer().set(keys.itemType, PersistentDataType.STRING, MEItemType.RANGE_BOOSTER.name());
        item.setItemMeta(meta);
        item.setData(DataComponentTypes.MAX_STACK_SIZE, MAX_RANGE_BOOSTERS);
        item.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true);
        return item;
    }

    public ItemStack createDimensionalCard() {
        ItemStack item = new ItemStack(DIMENSIONAL_CARD_MATERIAL);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(text("Dimensional Wireless Card", NamedTextColor.LIGHT_PURPLE).decorate(TextDecoration.BOLD));
        meta.lore(List.of(
                text("Unlocks unlimited-range cross-dimension", NamedTextColor.GRAY),
                text("Wireless Terminal access for this network.", NamedTextColor.GRAY),
                Component.empty(),
                text("Insert into an ME Drive Bay upgrade slot.", NamedTextColor.DARK_GRAY)
        ));
        meta.getPersistentDataContainer().set(keys.itemType, PersistentDataType.STRING, MEItemType.DIMENSIONAL_CARD.name());
        item.setItemMeta(meta);
        item.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        item.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true);
        return item;
    }

    /**
     * Returns a copy safe for GUI display: every EasyME tag is removed so that a display item that ever escapes a
     * GUI (other plugin, client quirk) is an inert look-alike, never a real drive/booster/card.
     */
    public ItemStack asDisplayCopy(ItemStack real) {
        ItemStack copy = real.clone();
        ItemMeta meta = copy.getItemMeta();
        if (meta == null) {
            return copy;
        }
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.remove(keys.itemType);
        pdc.remove(keys.driveUuid);
        pdc.remove(keys.driveTier);
        pdc.remove(keys.linkedNetwork);
        copy.setItemMeta(meta);
        return copy;
    }

    public ItemStack createStorageDrive(DriveTier tier) {
        return createStorageDrive(tier, UUID.randomUUID().toString(), 0L);
    }

    public ItemStack createStorageDrive(DriveTier tier, String driveUuid, long storedItems) {
        ItemStack item = new ItemStack(STORAGE_DRIVE_MATERIAL);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(text(tier.displayName(), tier.color()).decorate(TextDecoration.BOLD));
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(keys.itemType, PersistentDataType.STRING, MEItemType.STORAGE_DRIVE.name());
        pdc.set(keys.driveUuid, PersistentDataType.STRING, driveUuid);
        pdc.set(keys.driveTier, PersistentDataType.STRING, tier.id());
        item.setItemMeta(meta);

        item.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        if (tier.glint()) {
            item.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true);
        }
        updateDriveLore(item, tier, driveUuid, storedItems);
        return item;
    }

    /**
     * Creates a recipe preview Storage Drive (no persistent UUID until crafted).
     */
    public ItemStack createRecipePreviewDrive(DriveTier tier) {
        ItemStack item = new ItemStack(STORAGE_DRIVE_MATERIAL);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(text(tier.displayName(), tier.color()).decorate(TextDecoration.BOLD));
        meta.lore(List.of(
                text("Stored: 0 / " + formatNumber(tier.capacity()) + " items", NamedTextColor.GRAY),
                text("Tier: " + tier.id(), NamedTextColor.DARK_GRAY),
                Component.empty(),
                text("Insert into an ME Drive Bay.", NamedTextColor.DARK_GRAY)
        ));
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(keys.itemType, PersistentDataType.STRING, MEItemType.STORAGE_DRIVE.name());
        pdc.set(keys.driveTier, PersistentDataType.STRING, tier.id());
        item.setItemMeta(meta);
        item.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        if (tier.glint()) {
            item.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true);
        }
        return item;
    }

    public void updateDriveLore(ItemStack item, DriveTier tier, String driveUuid, long storedItems) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }
        meta.displayName(text(tier.displayName(), tier.color()).decorate(TextDecoration.BOLD));
        String shortId = driveUuid.length() >= 8 ? driveUuid.substring(0, 8) : driveUuid;
        double pct = tier.capacity() > 0 ? Math.min(100.0, (storedItems * 100.0) / tier.capacity()) : 0.0;
        NamedTextColor countColor = pct >= 90.0 ? NamedTextColor.RED : (pct >= 70.0 ? NamedTextColor.YELLOW : NamedTextColor.GREEN);

        List<Component> lore = new ArrayList<>();
        lore.add(text(formatNumber(storedItems) + " / " + formatNumber(tier.capacity()) + " items", countColor));
        lore.add(text(String.format(Locale.US, "Usage: %.1f%% (%s)", pct, tier.id()), NamedTextColor.GRAY));
        lore.add(text("Drive ID: " + shortId, NamedTextColor.DARK_GRAY));
        lore.add(Component.empty());
        lore.add(text("Insert into an ME Drive Bay.", NamedTextColor.DARK_GRAY));
        meta.lore(lore);

        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(keys.itemType, PersistentDataType.STRING, MEItemType.STORAGE_DRIVE.name());
        pdc.set(keys.driveUuid, PersistentDataType.STRING, driveUuid);
        pdc.set(keys.driveTier, PersistentDataType.STRING, tier.id());
        item.setItemMeta(meta);

        item.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        if (tier.glint()) {
            item.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true);
        }
    }

    public void updateLinkLore(ItemStack item, String networkId, boolean wireless) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        if (networkId != null && !networkId.isBlank()) {
            pdc.set(keys.linkedNetwork, PersistentDataType.STRING, networkId);
        } else {
            pdc.remove(keys.linkedNetwork);
        }

        List<Component> lore = new ArrayList<>();
        if (wireless) {
            lore.add(text("Opens your linked ME Network remotely.", NamedTextColor.GRAY));
        } else {
            lore.add(text("Interface block for your ME Network.", NamedTextColor.GRAY));
        }
        if (networkId != null && !networkId.isBlank()) {
            String shortNet = networkId.length() >= 8 ? networkId.substring(0, 8) : networkId;
            lore.add(text("Linked Network: ", NamedTextColor.GRAY)
                    .append(text(shortNet, NamedTextColor.GREEN)));
        } else {
            lore.add(text("Status: ", NamedTextColor.GRAY)
                    .append(text("Unlinked", NamedTextColor.RED)));
        }
        if (wireless && isAutoRestockEnabled(item)) {
            lore.add(text("Auto-Restock: ", NamedTextColor.GRAY)
                    .append(text("ON", NamedTextColor.GREEN)));
        }
        lore.add(Component.empty());
        lore.add(text("Shift-right-click an ME Drive Bay to link.", NamedTextColor.DARK_GRAY));
        if (wireless) {
            lore.add(text("Shift-left-click to toggle Auto-Restock (FreeRPG).", NamedTextColor.DARK_GRAY));
        }
        meta.lore(lore);
        item.setItemMeta(meta);
    }

    public boolean isAutoRestockEnabled(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return false;
        }
        Byte flag = item.getItemMeta().getPersistentDataContainer().get(keys.autoRestock, PersistentDataType.BYTE);
        return flag != null && flag == 1;
    }

    public void setAutoRestockEnabled(ItemStack item, boolean enabled) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        if (enabled) {
            pdc.set(keys.autoRestock, PersistentDataType.BYTE, (byte) 1);
        } else {
            pdc.remove(keys.autoRestock);
        }
        item.setItemMeta(meta);
        String linked = getLinkedNetwork(item).orElse(null);
        updateLinkLore(item, linked, true);
    }

    public Optional<MEItemType> getItemType(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return Optional.empty();
        }
        String raw = item.getItemMeta().getPersistentDataContainer().get(keys.itemType, PersistentDataType.STRING);
        if (raw == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(MEItemType.valueOf(raw));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    public boolean isEasyMEItem(ItemStack item) {
        return getItemType(item).isPresent() || getDriveUuid(item).isPresent();
    }

    public boolean isDriveBay(ItemStack item) {
        return getItemType(item).map(t -> t == MEItemType.DRIVE_BAY).orElse(false);
    }

    public boolean isTerminal(ItemStack item) {
        return getItemType(item).map(t -> t == MEItemType.TERMINAL).orElse(false);
    }

    public boolean isWirelessTerminal(ItemStack item) {
        return getItemType(item).map(t -> t == MEItemType.WIRELESS_TERMINAL).orElse(false);
    }

    public boolean isRangeBooster(ItemStack item) {
        return getItemType(item).map(t -> t == MEItemType.RANGE_BOOSTER).orElse(false);
    }

    public boolean isDimensionalCard(ItemStack item) {
        return getItemType(item).map(t -> t == MEItemType.DIMENSIONAL_CARD).orElse(false);
    }

    public boolean isStorageDrive(ItemStack item) {
        return getDriveUuid(item).isPresent();
    }

    public Optional<String> getDriveUuid(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return Optional.empty();
        }
        return Optional.ofNullable(item.getItemMeta().getPersistentDataContainer().get(keys.driveUuid, PersistentDataType.STRING));
    }

    public Optional<DriveTier> getDriveTier(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return Optional.empty();
        }
        String raw = item.getItemMeta().getPersistentDataContainer().get(keys.driveTier, PersistentDataType.STRING);
        return DriveTier.fromId(raw);
    }

    public Optional<String> getLinkedNetwork(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return Optional.empty();
        }
        return Optional.ofNullable(item.getItemMeta().getPersistentDataContainer().get(keys.linkedNetwork, PersistentDataType.STRING));
    }

    public Optional<UUID> getLinkedNetworkUuid(ItemStack item) {
        return getLinkedNetwork(item).flatMap(raw -> {
            try {
                return Optional.of(UUID.fromString(raw));
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
        });
    }

    public static Component text(String content, NamedTextColor color) {
        return Component.text(content, color).decoration(TextDecoration.ITALIC, false);
    }

    public static String formatNumber(long value) {
        return NumberFormat.getIntegerInstance(Locale.US).format(value);
    }
}
