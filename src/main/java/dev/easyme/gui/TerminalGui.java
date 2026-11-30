package dev.easyme.gui;

import dev.easyme.item.ItemFactory;
import dev.easyme.model.MENetwork;
import dev.easyme.model.SortMode;
import dev.easyme.network.NetworkManager;
import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public final class TerminalGui {
    public static final int SIZE = 54;
    public static final int DISPLAY_SLOTS = 45;
    public static final int COLUMNS = 9;
    public static final int VISIBLE_ROWS = 5;

    public static final int SLOT_SCROLL_UP = 45;
    public static final int SLOT_SPACER_1 = 46;
    public static final int SLOT_SEARCH = 47;
    public static final int SLOT_SORT = 48;
    public static final int SLOT_SPACER_2 = 49;
    public static final int SLOT_QUICK_DUMP = 50;
    public static final int SLOT_CAPACITY_BAR = 51;
    public static final int SLOT_SPACER_3 = 52;
    public static final int SLOT_SCROLL_DOWN = 53;

    private final NetworkManager networkManager;

    public TerminalGui(NetworkManager networkManager) {
        this.networkManager = networkManager;
    }

    public Inventory create(MENetwork network, TerminalSession session) {
        MEGuiHolder holder = new MEGuiHolder(MEGuiHolder.GuiType.TERMINAL, network.networkId());
        Inventory inv = Bukkit.createInventory(holder, SIZE,
                ItemFactory.text("ME Terminal", NamedTextColor.DARK_AQUA).decorate(TextDecoration.BOLD));
        holder.setInventory(inv);
        render(inv, network, session);
        return inv;
    }

    public void render(Inventory inv, MENetwork network, TerminalSession session) {
        List<NetworkManager.AggregatedItem> filtered = filterAndSort(
                networkManager.getAggregatedItems(network),
                session.searchQuery,
                session.sortMode
        );

        // Scrolling & Pagination Math
        int n = filtered.size();
        int totalRows = (int) Math.ceil(n / (double) COLUMNS);
        int maxRowOffset = Math.max(0, totalRows - VISIBLE_ROWS);
        session.maxRowOffset = maxRowOffset;
        session.rowOffset = Math.clamp(session.rowOffset, 0, maxRowOffset);

        int startIndex = session.rowOffset * COLUMNS;
        int endIndex = Math.min(n, startIndex + DISPLAY_SLOTS);

        // Render Slots 0-44 (Rows 1-5)
        session.visibleEntries.clear();
        for (int slot = 0; slot < DISPLAY_SLOTS; slot++) {
            int idx = startIndex + slot;
            if (idx < endIndex) {
                NetworkManager.AggregatedItem entry = filtered.get(idx);
                session.visibleEntries.add(entry);
                inv.setItem(slot, createDisplayItem(entry));
            } else {
                inv.setItem(slot, null);
            }
        }

        // Render Row 6 Control Bar (Slots 45-53)
        ItemStack spacer = DriveBayGui.createFiller();

        // Slot 45: Scroll Up / Prev Page (gray glass pane when rowOffset == 0)
        if (session.rowOffset == 0) {
            inv.setItem(SLOT_SCROLL_UP, spacer);
        } else {
            inv.setItem(SLOT_SCROLL_UP, createScrollUpButton(session.rowOffset, totalRows));
        }

        inv.setItem(SLOT_SPACER_1, spacer);
        inv.setItem(SLOT_SEARCH, createSearchButton(session.searchQuery));
        inv.setItem(SLOT_SORT, createSortButton(session.sortMode));
        inv.setItem(SLOT_SPACER_2, spacer);
        inv.setItem(SLOT_QUICK_DUMP, createQuickDumpButton());
        inv.setItem(SLOT_CAPACITY_BAR, createCapacityBar(network));
        inv.setItem(SLOT_SPACER_3, spacer);

        // Slot 53: Scroll Down / Next Page (gray glass pane when rowOffset >= maxRowOffset)
        if (session.rowOffset >= maxRowOffset) {
            inv.setItem(SLOT_SCROLL_DOWN, spacer);
        } else {
            inv.setItem(SLOT_SCROLL_DOWN, createScrollDownButton(session.rowOffset, maxRowOffset, totalRows));
        }
    }

    public static List<NetworkManager.AggregatedItem> filterAndSort(
            List<NetworkManager.AggregatedItem> allItems,
            String searchQuery,
            SortMode sortMode
    ) {
        List<NetworkManager.AggregatedItem> filtered = new ArrayList<>();
        boolean hasQuery = searchQuery != null && !searchQuery.isBlank();
        for (NetworkManager.AggregatedItem item : allItems) {
            if (!hasQuery || item.searchIndex().matches(searchQuery)) {
                filtered.add(item);
            }
        }

        Comparator<NetworkManager.AggregatedItem> comparator = switch (sortMode) {
            case QUANTITY_DESC -> Comparator
                    .comparingLong(NetworkManager.AggregatedItem::amount).reversed()
                    .thenComparing(i -> i.searchIndex().plainDisplayName(), String.CASE_INSENSITIVE_ORDER);
            case ALPHABETICAL_ASC -> Comparator
                    .comparing((NetworkManager.AggregatedItem i) -> i.searchIndex().plainDisplayName(), String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(Comparator.comparingLong(NetworkManager.AggregatedItem::amount).reversed());
            case ITEM_TYPE -> Comparator
                    .comparingInt((NetworkManager.AggregatedItem i) -> i.prototype().getType().ordinal())
                    .thenComparing(Comparator.comparingLong(NetworkManager.AggregatedItem::amount).reversed());
        };
        filtered.sort(comparator);
        return filtered;
    }

    private ItemStack createDisplayItem(NetworkManager.AggregatedItem entry) {
        ItemStack display = entry.prototype().clone();
        display.setAmount(1);
        int maxStack = Math.max(1, display.getMaxStackSize());
        ItemMeta meta = display.getItemMeta();
        if (meta != null) {
            List<Component> lore = meta.hasLore() && meta.lore() != null
                    ? new ArrayList<>(meta.lore())
                    : new ArrayList<>();
            if (!lore.isEmpty()) {
                lore.add(ItemFactory.text("────────────────────────", NamedTextColor.DARK_GRAY));
            }
            lore.add(ItemFactory.text("Stored: ", NamedTextColor.GRAY)
                    .append(ItemFactory.text(ItemFactory.formatNumber(entry.amount()), NamedTextColor.AQUA)));
            lore.add(ItemFactory.text("Left-Click: Take " + maxStack + " | Right-Click: Take 1", NamedTextColor.DARK_GRAY));
            lore.add(ItemFactory.text("Shift-Click: Move " + maxStack + " to Inventory", NamedTextColor.DARK_GRAY));
            meta.lore(lore);
            display.setItemMeta(meta);
        }
        return display;
    }

    private ItemStack createScrollUpButton(int rowOffset, int totalRows) {
        ItemStack item = new ItemStack(Material.ARROW);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(ItemFactory.text("Scroll Up / Prev Page", NamedTextColor.YELLOW).decorate(TextDecoration.BOLD));
        meta.lore(List.of(
                ItemFactory.text("Row " + (rowOffset + 1) + " of " + Math.max(1, totalRows), NamedTextColor.GRAY),
                Component.empty(),
                ItemFactory.text("Left-Click: Previous Page (-5 rows)", NamedTextColor.YELLOW),
                ItemFactory.text("Right-Click: Scroll Up (-1 row)", NamedTextColor.AQUA)
        ));
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createScrollDownButton(int rowOffset, int maxRowOffset, int totalRows) {
        ItemStack item = new ItemStack(Material.ARROW);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(ItemFactory.text("Scroll Down / Next Page", NamedTextColor.YELLOW).decorate(TextDecoration.BOLD));
        meta.lore(List.of(
                ItemFactory.text("Row " + (rowOffset + 1) + " of " + Math.max(1, totalRows)
                        + " (" + (maxRowOffset - rowOffset) + " more below)", NamedTextColor.GRAY),
                Component.empty(),
                ItemFactory.text("Left-Click: Next Page (+5 rows)", NamedTextColor.YELLOW),
                ItemFactory.text("Right-Click: Scroll Down (+1 row)", NamedTextColor.AQUA)
        ));
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createSearchButton(String searchQuery) {
        boolean active = searchQuery != null && !searchQuery.isEmpty();
        ItemStack item = new ItemStack(Material.COMPASS);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(ItemFactory.text("Search", NamedTextColor.AQUA).decorate(TextDecoration.BOLD));
        List<Component> lore = new ArrayList<>();
        if (active) {
            lore.add(ItemFactory.text("Active Filter: ", NamedTextColor.GRAY)
                    .append(ItemFactory.text("\"" + searchQuery + "\"", NamedTextColor.GREEN)));
        } else {
            lore.add(ItemFactory.text("Active Filter: None", NamedTextColor.GRAY));
        }
        lore.add(Component.empty());
        lore.add(ItemFactory.text("Prefixes: #enchant  $lore  @material", NamedTextColor.DARK_GRAY));
        lore.add(ItemFactory.text("Left-Click: Open Search Dialog", NamedTextColor.YELLOW));
        lore.add(ItemFactory.text("Right-Click: Clear filter", NamedTextColor.RED));
        meta.lore(lore);
        item.setItemMeta(meta);

        if (active) {
            item.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true);
        }
        return item;
    }

    private ItemStack createSortButton(SortMode currentMode) {
        ItemStack item = new ItemStack(Material.HOPPER);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(ItemFactory.text("Sort Mode", NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
        List<Component> lore = new ArrayList<>();
        for (SortMode mode : SortMode.values()) {
            if (mode == currentMode) {
                lore.add(ItemFactory.text("▶ " + mode.label(), NamedTextColor.GREEN).decorate(TextDecoration.BOLD));
            } else {
                lore.add(ItemFactory.text("  " + mode.label(), NamedTextColor.GRAY));
            }
        }
        lore.add(Component.empty());
        lore.add(ItemFactory.text("Left-Click: Cycle sort mode", NamedTextColor.YELLOW));
        meta.lore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createQuickDumpButton() {
        ItemStack item = new ItemStack(Material.CHEST_MINECART);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(ItemFactory.text("Quick-Dump", NamedTextColor.GREEN).decorate(TextDecoration.BOLD));
        meta.lore(List.of(
                ItemFactory.text("Deposits all matching items from your", NamedTextColor.GRAY),
                ItemFactory.text("inventory (slots 0–35) into the network.", NamedTextColor.GRAY)
        ));
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createCapacityBar(MENetwork network) {
        long used = network.totalStored();
        long cap = network.totalCapacity();
        double pct = cap > 0 ? Math.min(100.0, (used * 100.0) / cap) : 0.0;

        ItemStack item = new ItemStack(Material.KNOWLEDGE_BOOK);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(ItemFactory.text("Network Capacity", NamedTextColor.AQUA).decorate(TextDecoration.BOLD));

        int filledBars = (int) Math.round((pct / 100.0) * 20);
        StringBuilder bar = new StringBuilder();
        for (int i = 0; i < 20; i++) {
            bar.append(i < filledBars ? '█' : '░');
        }
        NamedTextColor barColor = cap == 0 ? NamedTextColor.RED
                : (pct >= 90.0 ? NamedTextColor.RED : (pct >= 70.0 ? NamedTextColor.YELLOW : NamedTextColor.GREEN));

        meta.lore(List.of(
                ItemFactory.text(ItemFactory.formatNumber(used) + " / " + ItemFactory.formatNumber(cap) + " items", barColor),
                ItemFactory.text("[" + bar + "] " + String.format(Locale.US, "%.1f%%", pct), barColor),
                ItemFactory.text("Active Drives: " + network.driveCount() + " / " + MENetwork.DRIVE_SLOTS, NamedTextColor.GRAY)
        ));
        item.setItemMeta(meta);
        return item;
    }
}
