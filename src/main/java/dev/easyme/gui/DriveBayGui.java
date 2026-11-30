package dev.easyme.gui;

import dev.easyme.item.ItemFactory;
import dev.easyme.model.MENetwork;
import dev.easyme.model.StorageDriveData;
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
    public static final int SLOT_TRUST_MANAGER = 22;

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
                inv.setItem(guiSlot, itemFactory.createStorageDrive(drive.tier(), drive.driveUuid(), drive.totalStored()));
            } else {
                inv.setItem(guiSlot, null);
            }
        }

        // Row 3 (18-26)
        for (int i = 18; i < 27; i++) {
            inv.setItem(i, filler);
        }
        inv.setItem(SLOT_TRUST_MANAGER, createTrustManagerItem(network));
    }

    private ItemStack createNetworkInfoItem(MENetwork network) {
        ItemStack item = new ItemStack(Material.BEACON);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(ItemFactory.text("ME Network Info", NamedTextColor.AQUA).decorate(TextDecoration.BOLD));

        long used = network.totalStored();
        long cap = network.totalCapacity();
        double pct = cap > 0 ? Math.min(100.0, (used * 100.0) / cap) : 0.0;
        String shortId = network.networkId().length() >= 8 ? network.networkId().substring(0, 8) : network.networkId();
        OfflinePlayer owner = Bukkit.getOfflinePlayer(network.ownerUuid());
        String ownerName = owner.getName() != null ? owner.getName() : network.ownerUuid().toString().substring(0, 8);

        List<Component> lore = new ArrayList<>();
        lore.add(ItemFactory.text("Stored: ", NamedTextColor.GRAY)
                .append(ItemFactory.text(ItemFactory.formatNumber(used) + " / " + ItemFactory.formatNumber(cap) + " items",
                        pct >= 90.0 ? NamedTextColor.RED : NamedTextColor.GREEN)));
        lore.add(ItemFactory.text(String.format(Locale.US, "Usage: %.1f%%", pct), NamedTextColor.GRAY));
        lore.add(ItemFactory.text("Active Drives: ", NamedTextColor.GRAY)
                .append(ItemFactory.text(network.driveCount() + " / " + MENetwork.DRIVE_SLOTS, NamedTextColor.YELLOW)));
        lore.add(ItemFactory.text("Owner: ", NamedTextColor.GRAY)
                .append(ItemFactory.text(ownerName, NamedTextColor.WHITE)));
        lore.add(ItemFactory.text("Network ID: " + shortId, NamedTextColor.DARK_GRAY));
        meta.lore(lore);
        item.setItemMeta(meta);
        return item;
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
        glass.setData(io.papermc.paper.datacomponent.DataComponentTypes.TOOLTIP_DISPLAY,
                io.papermc.paper.datacomponent.item.TooltipDisplay.tooltipDisplay().hideTooltip(true).build());
        return glass;
    }
}
