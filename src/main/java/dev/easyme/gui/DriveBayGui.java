package dev.easyme.gui;

import dev.easyme.item.ItemFactory;
import dev.easyme.model.MENetwork;
import dev.easyme.model.StorageDriveData;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.TooltipDisplay;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class DriveBayGui {
    public static final int SIZE = 27;
    public static final int SLOT_NETWORK_INFO = 4;
    public static final int DRIVE_SLOT_START = 9;
    public static final int DRIVE_SLOT_END = 17;
    public static final int SLOT_RANGE_BOOSTER = 20;
    public static final int SLOT_TRUST_MANAGER = 22;
    public static final int SLOT_DIMENSIONAL_CARD = 24;

    private final ItemFactory itemFactory;

    public DriveBayGui(ItemFactory itemFactory) {
        this.itemFactory = itemFactory;
    }

    public Inventory create(MENetwork network) {
        MEGuiHolder holder = new MEGuiHolder(MEGuiHolder.GuiType.DRIVE_BAY, network.networkId());
        Inventory inv = Bukkit.createInventory(holder, SIZE,
                ItemFactory.text("ME Drive Bay", NamedTextColor.DARK_AQUA).decorate(TextDecoration.BOLD));
        holder.setInventory(inv);
        render(inv, network);
        return inv;
    }

    public void render(Inventory inv, MENetwork network) {
        ItemStack filler = createFiller();

        // Row 1 (0-8)
        for (int i = 0; i < 9; i++) {
            inv.setItem(i, filler);
        }
        inv.setItem(SLOT_NETWORK_INFO, createNetworkInfoItem(network));

        // Row 2 (9-17): 9 Drive Slots
        for (int driveSlot = 0; driveSlot < MENetwork.DRIVE_SLOTS; driveSlot++) {
            StorageDriveData drive = network.getDrive(driveSlot);
            int guiSlot = DRIVE_SLOT_START + driveSlot;
            if (drive != null) {
                inv.setItem(guiSlot, itemFactory.asDisplayCopy(
                        itemFactory.createStorageDrive(drive.tier(), drive.driveUuid(), drive.totalStored())));
            } else {
                inv.setItem(guiSlot, null);
            }
        }

        // Row 3 (18-26): Upgrades & Trust Manager
        for (int i = 18; i < 27; i++) {
            inv.setItem(i, filler);
        }
        inv.setItem(SLOT_RANGE_BOOSTER, network.rangeBoosters() > 0
                ? itemFactory.asDisplayCopy(itemFactory.createRangeBooster(network.rangeBoosters()))
                : createRangeBoosterPlaceholder());
        inv.setItem(SLOT_TRUST_MANAGER, createTrustManagerItem(network));
        inv.setItem(SLOT_DIMENSIONAL_CARD, network.hasDimensionalCard()
                ? itemFactory.asDisplayCopy(itemFactory.createDimensionalCard())
                : createDimensionalCardPlaceholder());
    }

    private ItemStack createNetworkInfoItem(MENetwork network) {
        ItemStack item = new ItemStack(Material.BEACON);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(ItemFactory.text("ME Network Info", NamedTextColor.AQUA).decorate(TextDecoration.BOLD));

        long used = network.totalStored();
        long cap = network.totalCapacity();
        double pct = cap > 0 ? Math.min(100.0, (used * 100.0) / cap) : 0.0;
        String shortId = network.shortId();
        OfflinePlayer owner = Bukkit.getOfflinePlayer(network.ownerUuid());
        String ownerName = owner.getName() != null ? owner.getName() : network.ownerUuid().toString().substring(0, 8);

        String wirelessStatus;
        NamedTextColor wirelessColor;
        if (network.hasDimensionalCard()) {
            wirelessStatus = "Cross-Dimension (Dimensional Card)";
            wirelessColor = NamedTextColor.LIGHT_PURPLE;
        } else if (network.rangeBoosters() > 0) {
            wirelessStatus = "+" + network.rangeBoosters() + " Range Booster" + (network.rangeBoosters() == 1 ? "" : "s");
            wirelessColor = NamedTextColor.AQUA;
        } else {
            wirelessStatus = "Standard";
            wirelessColor = NamedTextColor.WHITE;
        }

        List<Component> lore = new ArrayList<>();
        lore.add(ItemFactory.text("Stored: ", NamedTextColor.GRAY)
                .append(ItemFactory.text(ItemFactory.formatNumber(used) + " / " + ItemFactory.formatNumber(cap) + " items",
                        pct >= 90.0 ? NamedTextColor.RED : NamedTextColor.GREEN)));
        lore.add(ItemFactory.text(String.format(Locale.US, "Usage: %.1f%%", pct), NamedTextColor.GRAY));
        lore.add(ItemFactory.text("Active Drives: ", NamedTextColor.GRAY)
                .append(ItemFactory.text(network.driveCount() + " / " + MENetwork.DRIVE_SLOTS, NamedTextColor.YELLOW)));
        lore.add(ItemFactory.text("Wireless: ", NamedTextColor.GRAY)
                .append(ItemFactory.text(wirelessStatus, wirelessColor)));
        lore.add(ItemFactory.text("Owner: ", NamedTextColor.GRAY)
                .append(ItemFactory.text(ownerName, NamedTextColor.WHITE)));
        lore.add(ItemFactory.text("Network ID: " + shortId, NamedTextColor.DARK_GRAY));
        meta.lore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createRangeBoosterPlaceholder() {
        ItemStack pane = new ItemStack(Material.LIGHT_BLUE_STAINED_GLASS_PANE);
        ItemMeta meta = pane.getItemMeta();
        meta.displayName(ItemFactory.text("Wireless Range Booster Slot", NamedTextColor.AQUA));
        meta.lore(List.of(
                ItemFactory.text("Installed: 0 / " + ItemFactory.MAX_RANGE_BOOSTERS, NamedTextColor.GRAY),
                Component.empty(),
                ItemFactory.text("Place Wireless Range Boosters here", NamedTextColor.YELLOW),
                ItemFactory.text("to expand this network's wireless range.", NamedTextColor.GRAY)
        ));
        pane.setItemMeta(meta);
        return pane;
    }

    private ItemStack createDimensionalCardPlaceholder() {
        ItemStack pane = new ItemStack(Material.PURPLE_STAINED_GLASS_PANE);
        ItemMeta meta = pane.getItemMeta();
        meta.displayName(ItemFactory.text("Dimensional Card Slot", NamedTextColor.LIGHT_PURPLE));
        meta.lore(List.of(
                ItemFactory.text("Status: Empty", NamedTextColor.GRAY),
                Component.empty(),
                ItemFactory.text("Place a Dimensional Wireless Card here", NamedTextColor.YELLOW),
                ItemFactory.text("for unlimited cross-dimension access.", NamedTextColor.GRAY)
        ));
        pane.setItemMeta(meta);
        return pane;
    }

    private ItemStack createTrustManagerItem(MENetwork network) {
        ItemStack item = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) item.getItemMeta();
        meta.setOwningPlayer(Bukkit.getOfflinePlayer(network.ownerUuid()));
        meta.displayName(ItemFactory.text("Trust Manager", NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
        meta.lore(List.of(
                ItemFactory.text("Trusted Players: ", NamedTextColor.GRAY)
                        .append(ItemFactory.text(String.valueOf(network.trustedPlayers().size()), NamedTextColor.GREEN)),
                Component.empty(),
                ItemFactory.text("Click to manage network access.", NamedTextColor.YELLOW)
        ));
        item.setItemMeta(meta);
        return item;
    }

    public static ItemStack createFiller() {
        ItemStack glass = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        glass.setData(DataComponentTypes.TOOLTIP_DISPLAY,
                TooltipDisplay.tooltipDisplay().hideTooltip(true).build());
        return glass;
    }
}
