package dev.easyme.gui;

import dev.easyme.effect.MEEffects;
import dev.easyme.item.ItemFactory;
import dev.easyme.item.ItemHasher;
import dev.easyme.model.DriveTier;
import dev.easyme.model.MENetwork;
import dev.easyme.model.StorageDriveData;
import dev.easyme.network.NetworkManager;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class GuiManager implements Listener {
    public record PendingTrustPrompt(UUID networkId) {
    }

    private final Plugin plugin;
    private final NetworkManager networkManager;
    private final ItemFactory itemFactory;
    private final MEEffects effects;
    private final DriveBayGui driveBayGui;
    private final TerminalGui terminalGui;
    private final TrustManagerGui trustManagerGui;
    private final GuideGui guideGui;

    private final Map<UUID, TerminalSession> terminalSessions = new HashMap<>();
    private final Map<UUID, List<UUID>> trustSlots = new HashMap<>();
    private final Map<UUID, Set<UUID>> activeNetworkViewers = new HashMap<>();
    private final Map<UUID, PendingTrustPrompt> pendingTrustPrompts = new HashMap<>();

    public GuiManager(Plugin plugin, NetworkManager networkManager, ItemFactory itemFactory, MEEffects effects) {
        this.plugin = plugin;
        this.networkManager = networkManager;
        this.itemFactory = itemFactory;
        this.effects = effects;
        this.driveBayGui = new DriveBayGui(itemFactory);
        this.terminalGui = new TerminalGui(networkManager);
        this.trustManagerGui = new TrustManagerGui();
        this.guideGui = new GuideGui(itemFactory);
    }

    public void openGuide(Player player) {
        player.openInventory(guideGui.createIndex());
    }

    // -------------------------------------------------------------------------
    // Opening GUIs
    // -------------------------------------------------------------------------

    public void openDriveBay(Player player, MENetwork network) {
        Inventory inv = driveBayGui.create(network);
        player.openInventory(inv);
        registerViewer(network.networkId(), player.getUniqueId());
    }

    public void openTerminal(Player player, MENetwork network) {
        UUID playerUuid = player.getUniqueId();
        UUID netId = network.networkId();
        TerminalSession session = terminalSessions.compute(playerUuid, (uuid, existing) -> {
            if (existing != null && existing.networkId.equals(netId)) {
                existing.awaitingSearch = false;
                return existing;
            }
            return new TerminalSession(playerUuid, netId);
        });
        Inventory inv = terminalGui.create(network, session);
        player.openInventory(inv);
        registerViewer(netId, playerUuid);
    }

    public void openTrustManager(Player player, MENetwork network) {
        List<UUID> slots = new ArrayList<>();
        Inventory inv = trustManagerGui.create(network, slots);
        player.openInventory(inv);
        trustSlots.put(player.getUniqueId(), slots);
        registerViewer(network.networkId(), player.getUniqueId());
    }

    private void safeReturnCursor(Player player) {
        ItemStack cursor = player.getOpenInventory().getCursor();
        if (cursor != null && !cursor.getType().isAir()) {
            player.getOpenInventory().setCursor(null);
            Map<Integer, ItemStack> overflow = player.getInventory().addItem(cursor);
            for (ItemStack extra : overflow.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), extra);
            }
        }
    }

    private void openSearchDialog(Player player, TerminalSession session) {
        session.awaitingSearch = true;
        safeReturnCursor(player);
        player.closeInventory();

        SearchDialog.show(
                plugin,
                player,
                session.searchQuery,
                normalizedQuery -> {
                    TerminalSession current = terminalSessions.get(player.getUniqueId());
                    if (current == null || !current.networkId.equals(session.networkId)) {
                        return;
                    }
                    current.searchQuery = normalizedQuery;
                    current.rowOffset = 0;
                    current.awaitingSearch = false;
                    if (player.isOnline()) {
                        effects.playSearchApplied(player);
                        networkManager.getNetwork(current.networkId).ifPresent(net -> openTerminal(player, net));
                    } else {
                        terminalSessions.remove(player.getUniqueId());
                    }
                },
                () -> {
                    TerminalSession current = terminalSessions.get(player.getUniqueId());
                    if (current == null || !current.networkId.equals(session.networkId)) {
                        return;
                    }
                    current.awaitingSearch = false;
                    if (player.isOnline()) {
                        networkManager.getNetwork(current.networkId).ifPresent(net -> openTerminal(player, net));
                    } else {
                        terminalSessions.remove(player.getUniqueId());
                    }
                }
        );
    }

    // -------------------------------------------------------------------------
    // Live Multi-Viewer Synchronization
    // -------------------------------------------------------------------------

    private void registerViewer(UUID networkId, UUID playerUuid) {
        activeNetworkViewers.computeIfAbsent(networkId, k -> new HashSet<>()).add(playerUuid);
    }

    private void unregisterViewer(UUID networkId, UUID playerUuid) {
        Set<UUID> viewers = activeNetworkViewers.get(networkId);
        if (viewers != null) {
            viewers.remove(playerUuid);
            if (viewers.isEmpty()) {
                activeNetworkViewers.remove(networkId);
            }
        }
    }

    public void refreshNetwork(UUID networkId) {
        Optional<MENetwork> netOpt = networkManager.getNetwork(networkId);
        if (netOpt.isEmpty()) {
            closeAllForNetwork(networkId);
            return;
        }
        MENetwork network = netOpt.get();
        Set<UUID> viewers = activeNetworkViewers.get(networkId);
        if (viewers == null || viewers.isEmpty()) {
            return;
        }
        for (UUID viewerUuid : new ArrayList<>(viewers)) {
            Player viewer = Bukkit.getPlayer(viewerUuid);
            if (viewer == null || !viewer.isOnline()) {
                viewers.remove(viewerUuid);
                continue;
            }
            Inventory top = viewer.getOpenInventory().getTopInventory();
            if (!(top.getHolder() instanceof MEGuiHolder holder) || !holder.networkId().equals(networkId)) {
                continue;
            }
            switch (holder.type()) {
                case TERMINAL -> {
                    TerminalSession session = terminalSessions.get(viewerUuid);
                    if (session != null) {
                        terminalGui.render(top, network, session);
                    }
                }
                case DRIVE_BAY -> driveBayGui.render(top, network);
                case TRUST_MANAGER -> {
                    List<UUID> slots = trustSlots.computeIfAbsent(viewerUuid, k -> new ArrayList<>());
                    trustManagerGui.render(top, network, slots);
                }
            }
        }
    }

    public void closeAllForNetwork(UUID networkId) {
        Set<UUID> viewers = activeNetworkViewers.remove(networkId);
        if (viewers == null) {
            return;
        }
        for (UUID viewerUuid : new ArrayList<>(viewers)) {
            terminalSessions.remove(viewerUuid);
            Player viewer = Bukkit.getPlayer(viewerUuid);
            if (viewer != null && viewer.isOnline()) {
                Inventory top = viewer.getOpenInventory().getTopInventory();
                if (top.getHolder() instanceof MEGuiHolder holder && holder.networkId().equals(networkId)) {
                    viewer.closeInventory();
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Trust Chat Prompt State
    // -------------------------------------------------------------------------

    public PendingTrustPrompt consumeTrustPrompt(UUID playerUuid) {
        return pendingTrustPrompts.remove(playerUuid);
    }

    public boolean hasPendingTrustPrompt(UUID playerUuid) {
        return pendingTrustPrompts.containsKey(playerUuid);
    }

    public void clearPlayerState(UUID playerUuid) {
        pendingTrustPrompts.remove(playerUuid);
        terminalSessions.remove(playerUuid);
        trustSlots.remove(playerUuid);
        for (Set<UUID> set : activeNetworkViewers.values()) {
            set.remove(playerUuid);
        }
    }

    // -------------------------------------------------------------------------
    // Inventory Event Handling
    // -------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof MEGuiHolder holder)) {
            return;
        }

        if (event.getAction() == InventoryAction.COLLECT_TO_CURSOR
                || event.getClick() == ClickType.DOUBLE_CLICK
                || event.getClick() == ClickType.NUMBER_KEY
                || event.getClick() == ClickType.SWAP_OFFHAND) {
            event.setCancelled(true);
            return;
        }

        // Read-only Guide / Recipe Viewer GUIs (no network required)
        if (holder.type() == MEGuiHolder.GuiType.GUIDE_INDEX || holder.type() == MEGuiHolder.GuiType.GUIDE_RECIPE) {
            event.setCancelled(true);
            int rawSlot = event.getRawSlot();
            if (holder.type() == MEGuiHolder.GuiType.GUIDE_INDEX
                    && rawSlot >= GuideGui.ITEM_SLOT_START && rawSlot <= GuideGui.ITEM_SLOT_END) {
                int idx = rawSlot - GuideGui.ITEM_SLOT_START;
                if (idx < guideGui.entryCount()) {
                    effects.playSortCycle(player);
                    player.openInventory(guideGui.createRecipeView(idx));
                }
            } else if (holder.type() == MEGuiHolder.GuiType.GUIDE_RECIPE && rawSlot == GuideGui.SLOT_BACK) {
                effects.playScroll(player, true);
                player.openInventory(guideGui.createIndex());
            }
            return;
        }

        Optional<MENetwork> netOpt = networkManager.getNetwork(holder.networkId());
        if (netOpt.isEmpty()) {
            event.setCancelled(true);
            player.closeInventory();
            return;
        }
        MENetwork network = netOpt.get();
        boolean requireTrust = plugin.getConfig().getBoolean("network.require-trust", false);
        if (requireTrust && !network.canAccess(player.getUniqueId()) && !player.hasPermission("easyme.admin")) {
            // Trust was revoked while the GUI was open.
            event.setCancelled(true);
            player.closeInventory();
            return;
        }

        switch (holder.type()) {
            case DRIVE_BAY -> handleDriveBayClick(event, player, network);
            case TERMINAL -> handleTerminalClick(event, player, network);
            case TRUST_MANAGER -> handleTrustManagerClick(event, player, network);
            case GUIDE_INDEX, GUIDE_RECIPE -> event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInventoryDrag(InventoryDragEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof MEGuiHolder)) {
            return;
        }
        int topSize = top.getSize();
        for (int rawSlot : event.getRawSlots()) {
            if (rawSlot < topSize) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (top.getHolder() instanceof MEGuiHolder holder) {
            if (holder.networkId() == null) {
                return;
            }
            UUID playerUuid = event.getPlayer().getUniqueId();
            unregisterViewer(holder.networkId(), playerUuid);

            if (holder.type() == MEGuiHolder.GuiType.TERMINAL) {
                TerminalSession session = terminalSessions.get(playerUuid);
                if (session != null && !session.awaitingSearch) {
                    terminalSessions.remove(playerUuid);
                }
            } else if (holder.type() == MEGuiHolder.GuiType.TRUST_MANAGER) {
                trustSlots.remove(playerUuid);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Drive Bay Interaction
    // -------------------------------------------------------------------------

    private void handleDriveBayClick(InventoryClickEvent event, Player player, MENetwork network) {
        int rawSlot = event.getRawSlot();
        int topSize = event.getView().getTopInventory().getSize();

        if (rawSlot >= topSize) {
            if (event.isShiftClick()) {
                event.setCancelled(true);
                ItemStack clicked = event.getCurrentItem();
                if (clicked == null || clicked.getType().isAir()) {
                    return;
                }
                // Shift-click Range Booster into Slot 20
                if (itemFactory.isRangeBooster(clicked)) {
                    int current = network.rangeBoosters();
                    int space = ItemFactory.MAX_RANGE_BOOSTERS - current;
                    if (space <= 0) {
                        effects.playError(player);
                        player.sendActionBar(ItemFactory.text(
                                "Range Booster slot is full (" + ItemFactory.MAX_RANGE_BOOSTERS + "/" + ItemFactory.MAX_RANGE_BOOSTERS + ").",
                                NamedTextColor.RED));
                        return;
                    }
                    int toAdd = Math.min(space, clicked.getAmount());
                    networkManager.setRangeBoosters(network, current + toAdd);
                    int leftover = clicked.getAmount() - toAdd;
                    if (leftover <= 0) {
                        event.setCurrentItem(null);
                    } else {
                        clicked.setAmount(leftover);
                        event.setCurrentItem(clicked);
                    }
                    effects.playDriveInsert(player, network.location());
                    refreshNetwork(network.networkId());
                    return;
                }
                // Shift-click Dimensional Card into Slot 24
                if (itemFactory.isDimensionalCard(clicked)) {
                    if (network.hasDimensionalCard()) {
                        effects.playError(player);
                        player.sendActionBar(ItemFactory.text("A Dimensional Card is already installed.", NamedTextColor.RED));
                        return;
                    }
                    networkManager.setDimensionalCard(network, true);
                    int leftover = clicked.getAmount() - 1;
                    if (leftover <= 0) {
                        event.setCurrentItem(null);
                    } else {
                        clicked.setAmount(leftover);
                        event.setCurrentItem(clicked);
                    }
                    effects.playDriveInsert(player, network.location());
                    refreshNetwork(network.networkId());
                    return;
                }
                if (!itemFactory.isStorageDrive(clicked) || clicked.getAmount() != 1) {
                    player.sendActionBar(ItemFactory.text("Only Storage Drives or Wireless Upgrades can be inserted here.", NamedTextColor.RED));
                    return;
                }
                int emptySlot = findFirstEmptyDriveSlot(network);
                if (emptySlot < 0) {
                    player.sendActionBar(ItemFactory.text("This ME Drive Bay is full (9/9 drives).", NamedTextColor.RED));
                    return;
                }
                String driveUuid = itemFactory.getDriveUuid(clicked).orElseThrow();
                if (networkManager.isDriveMounted(driveUuid)) {
                    effects.playError(player);
                    player.sendActionBar(ItemFactory.text("This Storage Drive is already mounted in a Drive Bay!", NamedTextColor.RED));
                    return;
                }
                DriveTier tier = itemFactory.getDriveTier(clicked).orElse(DriveTier.TIER_16K);
                if (networkManager.insertDrive(network, emptySlot, driveUuid, tier) == null) {
                    effects.playError(player);
                    player.sendActionBar(ItemFactory.text("Could not mount this Storage Drive right now. Your drive was kept.", NamedTextColor.RED));
                    return;
                }
                event.setCurrentItem(null);
                effects.playDriveInsert(player, network.location());
                refreshNetwork(network.networkId());
            }
            return;
        }

        event.setCancelled(true);

        if (rawSlot == DriveBayGui.SLOT_TRUST_MANAGER) {
            openTrustManager(player, network);
            return;
        }

        if (rawSlot == DriveBayGui.SLOT_RANGE_BOOSTER) {
            handleRangeBoosterSlotClick(event, player, network);
            return;
        }

        if (rawSlot == DriveBayGui.SLOT_DIMENSIONAL_CARD) {
            handleDimensionalCardSlotClick(event, player, network);
            return;
        }

        if (rawSlot < DriveBayGui.DRIVE_SLOT_START || rawSlot > DriveBayGui.DRIVE_SLOT_END) {
            return;
        }

        int driveSlot = rawSlot - DriveBayGui.DRIVE_SLOT_START;
        StorageDriveData existing = network.getDrive(driveSlot);
        ItemStack cursor = event.getCursor();
        boolean cursorEmpty = cursor == null || cursor.getType().isAir();

        if (cursorEmpty && existing != null) {
            ItemStack driveItem = itemFactory.createStorageDrive(existing.tier(), existing.driveUuid(), existing.totalStored());
            if (event.isShiftClick()) {
                Map<Integer, ItemStack> leftover = player.getInventory().addItem(driveItem);
                if (!leftover.isEmpty()) {
                    player.sendActionBar(ItemFactory.text("Your inventory is full!", NamedTextColor.RED));
                    return;
                }
                networkManager.removeDrive(network, driveSlot);
            } else {
                networkManager.removeDrive(network, driveSlot);
                event.getView().setCursor(driveItem);
            }
            effects.playDriveRemove(player);
            refreshNetwork(network.networkId());
            return;
        }

        if (!cursorEmpty) {
            if (!itemFactory.isStorageDrive(cursor) || cursor.getAmount() != 1) {
                effects.playError(player);
                player.sendActionBar(ItemFactory.text("Only Storage Drives can be placed in Drive Slots.", NamedTextColor.RED));
                return;
            }
            String newUuid = itemFactory.getDriveUuid(cursor).orElseThrow();
            boolean swappingSameDrive = existing != null && existing.driveUuid().equals(newUuid);
            if (!swappingSameDrive && networkManager.isDriveMounted(newUuid)) {
                effects.playError(player);
                player.sendActionBar(ItemFactory.text("This Storage Drive is already mounted in a Drive Bay!", NamedTextColor.RED));
                return;
            }
            DriveTier newTier = itemFactory.getDriveTier(cursor).orElse(DriveTier.TIER_16K);

            if (existing == null) {
                if (networkManager.insertDrive(network, driveSlot, newUuid, newTier) == null) {
                    effects.playError(player);
                    player.sendActionBar(ItemFactory.text("Could not mount this Storage Drive right now. Your drive was kept.", NamedTextColor.RED));
                    return;
                }
                event.getView().setCursor(null);
            } else if (swappingSameDrive) {
                // A second item carrying the uuid of the mounted drive: never mount twice. Leave everything as is.
                effects.playError(player);
                player.sendActionBar(ItemFactory.text("This Storage Drive is already mounted in a Drive Bay!", NamedTextColor.RED));
                return;
            } else {
                ItemStack oldItem = itemFactory.createStorageDrive(existing.tier(), existing.driveUuid(), existing.totalStored());
                networkManager.removeDrive(network, driveSlot);
                if (networkManager.insertDrive(network, driveSlot, newUuid, newTier) == null) {
                    // Roll back: put the original drive back (served from the in-memory detached cache).
                    networkManager.insertDrive(network, driveSlot, existing.driveUuid(), existing.tier());
                    effects.playError(player);
                    player.sendActionBar(ItemFactory.text("Could not mount this Storage Drive right now. Your drive was kept.", NamedTextColor.RED));
                    refreshNetwork(network.networkId());
                    return;
                }
                event.getView().setCursor(oldItem);
            }
            effects.playDriveInsert(player, network.location());
            refreshNetwork(network.networkId());
        }
    }

    private void handleRangeBoosterSlotClick(InventoryClickEvent event, Player player, MENetwork network) {
        ItemStack cursor = event.getCursor();
        boolean cursorEmpty = cursor == null || cursor.getType().isAir();
        int installed = network.rangeBoosters();

        if (cursorEmpty) {
            if (installed <= 0) {
                return;
            }
            int toTake = event.isRightClick() ? 1 : installed;
            ItemStack taken = itemFactory.createRangeBooster(toTake);
            if (event.isShiftClick()) {
                Map<Integer, ItemStack> overflow = player.getInventory().addItem(taken);
                int notAdded = overflow.values().stream().mapToInt(ItemStack::getAmount).sum();
                int actuallyTaken = toTake - notAdded;
                if (actuallyTaken <= 0) {
                    effects.playError(player);
                    player.sendActionBar(ItemFactory.text("Your inventory is full!", NamedTextColor.RED));
                    return;
                }
                networkManager.setRangeBoosters(network, installed - actuallyTaken);
            } else {
                networkManager.setRangeBoosters(network, installed - toTake);
                event.getView().setCursor(taken);
            }
            effects.playDriveRemove(player);
            refreshNetwork(network.networkId());
            return;
        }

        if (!itemFactory.isRangeBooster(cursor)) {
            effects.playError(player);
            player.sendActionBar(ItemFactory.text("Only Wireless Range Boosters can be placed here.", NamedTextColor.RED));
            return;
        }
        int space = ItemFactory.MAX_RANGE_BOOSTERS - installed;
        if (space <= 0) {
            effects.playError(player);
            player.sendActionBar(ItemFactory.text(
                    "Range Booster slot is full (" + ItemFactory.MAX_RANGE_BOOSTERS + "/" + ItemFactory.MAX_RANGE_BOOSTERS + ").",
                    NamedTextColor.RED));
            return;
        }
        int wantToAdd = event.isRightClick() ? 1 : cursor.getAmount();
        int toAdd = Math.min(space, wantToAdd);
        networkManager.setRangeBoosters(network, installed + toAdd);
        int leftover = cursor.getAmount() - toAdd;
        if (leftover <= 0) {
            event.getView().setCursor(null);
        } else {
            cursor.setAmount(leftover);
            event.getView().setCursor(cursor);
        }
        effects.playDriveInsert(player, network.location());
        refreshNetwork(network.networkId());
    }

    private void handleDimensionalCardSlotClick(InventoryClickEvent event, Player player, MENetwork network) {
        ItemStack cursor = event.getCursor();
        boolean cursorEmpty = cursor == null || cursor.getType().isAir();
        boolean installed = network.hasDimensionalCard();

        if (cursorEmpty) {
            if (!installed) {
                return;
            }
            ItemStack card = itemFactory.createDimensionalCard();
            if (event.isShiftClick()) {
                Map<Integer, ItemStack> overflow = player.getInventory().addItem(card);
                if (!overflow.isEmpty()) {
                    effects.playError(player);
                    player.sendActionBar(ItemFactory.text("Your inventory is full!", NamedTextColor.RED));
                    return;
                }
                networkManager.setDimensionalCard(network, false);
            } else {
                networkManager.setDimensionalCard(network, false);
                event.getView().setCursor(card);
            }
            effects.playDriveRemove(player);
            refreshNetwork(network.networkId());
            return;
        }

        if (!itemFactory.isDimensionalCard(cursor)) {
            effects.playError(player);
            player.sendActionBar(ItemFactory.text("Only a Dimensional Wireless Card can be placed here.", NamedTextColor.RED));
            return;
        }
        if (installed) {
            effects.playError(player);
            player.sendActionBar(ItemFactory.text("A Dimensional Wireless Card is already installed.", NamedTextColor.RED));
            return;
        }
        networkManager.setDimensionalCard(network, true);
        int leftover = cursor.getAmount() - 1;
        if (leftover <= 0) {
            event.getView().setCursor(null);
        } else {
            cursor.setAmount(leftover);
            event.getView().setCursor(cursor);
        }
        effects.playDriveInsert(player, network.location());
        refreshNetwork(network.networkId());
    }

    private int findFirstEmptyDriveSlot(MENetwork network) {
        for (int i = 0; i < MENetwork.DRIVE_SLOTS; i++) {
            if (network.getDrive(i) == null) {
                return i;
            }
        }
        return -1;
    }

    // -------------------------------------------------------------------------
    // Terminal Interaction
    // -------------------------------------------------------------------------

    private void handleTerminalClick(InventoryClickEvent event, Player player, MENetwork network) {
        int rawSlot = event.getRawSlot();
        int topSize = event.getView().getTopInventory().getSize();

        TerminalSession session = terminalSessions.computeIfAbsent(
                player.getUniqueId(), uuid -> new TerminalSession(uuid, network.networkId()));

        if (rawSlot >= topSize) {
            if (event.isShiftClick()) {
                event.setCancelled(true);
                ItemStack clicked = event.getCurrentItem();
                if (clicked == null || clicked.getType().isAir()) {
                    return;
                }
                if (itemFactory.isStorageDrive(clicked)) {
                    player.sendActionBar(ItemFactory.text("Cannot store Storage Drives inside the ME Network.", NamedTextColor.RED));
                    return;
                }
                int accepted = networkManager.deposit(network, clicked);
                if (accepted <= 0) {
                    effects.playError(player);
                    player.sendActionBar(ItemFactory.text("ME Network is full or has no drives inserted!", NamedTextColor.RED));
                    return;
                }
                int remaining = clicked.getAmount() - accepted;
                if (remaining <= 0) {
                    event.setCurrentItem(null);
                } else {
                    clicked.setAmount(remaining);
                    event.setCurrentItem(clicked);
                }
                effects.playDeposit(player);
                refreshNetwork(network.networkId());
            }
            return;
        }

        if (rawSlot < 0) {
            // Click outside the window: leave to vanilla (drops the cursor) instead of depositing it.
            return;
        }

        event.setCancelled(true);

        if (rawSlot >= TerminalGui.DISPLAY_SLOTS) {
            handleTerminalControlClick(event, player, network, session, rawSlot);
            return;
        }

        ItemStack cursor = event.getCursor();
        boolean cursorEmpty = cursor == null || cursor.getType().isAir();

        if (!cursorEmpty) {
            if (itemFactory.isStorageDrive(cursor)) {
                player.sendActionBar(ItemFactory.text("Cannot store Storage Drives inside the ME Network.", NamedTextColor.RED));
                return;
            }
            int depositAmount = event.isRightClick() ? 1 : cursor.getAmount();
            ItemStack toDeposit = cursor.clone();
            toDeposit.setAmount(depositAmount);
            int accepted = networkManager.deposit(network, toDeposit);
            if (accepted <= 0) {
                effects.playError(player);
                player.sendActionBar(ItemFactory.text("ME Network is full or has no drives inserted!", NamedTextColor.RED));
                return;
            }
            int leftover = cursor.getAmount() - accepted;
            if (leftover <= 0) {
                event.getView().setCursor(null);
            } else {
                cursor.setAmount(leftover);
                event.getView().setCursor(cursor);
            }
            effects.playDeposit(player);
            refreshNetwork(network.networkId());
            return;
        }

        if (rawSlot < 0 || rawSlot >= session.visibleEntries.size()) {
            return;
        }
        NetworkManager.AggregatedItem entry = session.visibleEntries.get(rawSlot);
        int maxStack = Math.max(1, entry.prototype().getMaxStackSize());

        if (event.isShiftClick() && event.isLeftClick()) {
            NetworkManager.WithdrawResult res = networkManager.withdraw(network, entry.itemHash(), maxStack);
            if (res.amount() <= 0 || res.prototype() == null) {
                refreshNetwork(network.networkId());
                return;
            }
            ItemStack give = res.prototype().clone();
            give.setAmount((int) res.amount());
            Map<Integer, ItemStack> overflow = player.getInventory().addItem(give);
            for (ItemStack extra : overflow.values()) {
                int redeposited = networkManager.deposit(network, extra);
                int stillLeft = extra.getAmount() - redeposited;
                if (stillLeft > 0) {
                    ItemStack drop = extra.clone();
                    drop.setAmount(stillLeft);
                    player.getWorld().dropItemNaturally(player.getLocation(), drop);
                }
            }
            effects.playWithdraw(player);
            refreshNetwork(network.networkId());
        } else if (event.isRightClick()) {
            NetworkManager.WithdrawResult res = networkManager.withdraw(network, entry.itemHash(), 1);
            if (res.amount() > 0 && res.prototype() != null) {
                ItemStack give = res.prototype().clone();
                give.setAmount((int) res.amount());
                event.getView().setCursor(give);
                effects.playWithdraw(player);
            }
            refreshNetwork(network.networkId());
        } else if (event.isLeftClick()) {
            NetworkManager.WithdrawResult res = networkManager.withdraw(network, entry.itemHash(), maxStack);
            if (res.amount() > 0 && res.prototype() != null) {
                ItemStack give = res.prototype().clone();
                give.setAmount((int) res.amount());
                event.getView().setCursor(give);
                effects.playWithdraw(player);
            }
            refreshNetwork(network.networkId());
        }
    }

    private void handleTerminalControlClick(
            InventoryClickEvent event,
            Player player,
            MENetwork network,
            TerminalSession session,
            int rawSlot
    ) {
        Inventory top = event.getView().getTopInventory();
        switch (rawSlot) {
            case TerminalGui.SLOT_SCROLL_UP -> {
                if (session.rowOffset <= 0) {
                    return;
                }
                session.rowOffset = event.isRightClick()
                        ? Math.max(0, session.rowOffset - 1)
                        : Math.max(0, session.rowOffset - 5);
                effects.playScroll(player, true);
                terminalGui.render(top, network, session);
            }
            case TerminalGui.SLOT_SCROLL_DOWN -> {
                if (session.rowOffset >= session.maxRowOffset) {
                    return;
                }
                session.rowOffset = event.isRightClick()
                        ? Math.min(session.maxRowOffset, session.rowOffset + 1)
                        : Math.min(session.maxRowOffset, session.rowOffset + 5);
                effects.playScroll(player, false);
                terminalGui.render(top, network, session);
            }
            case TerminalGui.SLOT_SEARCH -> {
                if (event.isRightClick()) {
                    session.searchQuery = null;
                    session.rowOffset = 0;
                    effects.playSearchCleared(player);
                    terminalGui.render(top, network, session);
                    player.sendActionBar(ItemFactory.text("Search filter cleared.", NamedTextColor.YELLOW));
                } else {
                    openSearchDialog(player, session);
                }
            }
            case TerminalGui.SLOT_SORT -> {
                session.sortMode = session.sortMode.next();
                session.rowOffset = 0;
                effects.playSortCycle(player);
                terminalGui.render(top, network, session);
                player.sendActionBar(ItemFactory.text("Sort Mode: " + session.sortMode.label(), NamedTextColor.GOLD));
            }
            case TerminalGui.SLOT_QUICK_DUMP -> {
                QuickDumpResult result = quickDump(player.getInventory(), network);
                if (result.itemsDeposited() > 0) {
                    effects.playQuickDump(player);
                    String stackLabel = result.stacksAffected() == 1 ? "stack" : "stacks";
                    player.sendActionBar(ItemFactory.text(
                            "Deposited " + ItemFactory.formatNumber(result.itemsDeposited())
                                    + " items across " + result.stacksAffected() + " " + stackLabel,
                            NamedTextColor.GREEN));
                    refreshNetwork(network.networkId());
                } else {
                    effects.playError(player);
                    player.sendActionBar(ItemFactory.text(
                            "No matching items to Quick-Dump (or network is full).", NamedTextColor.YELLOW));
                }
            }
            default -> {
            }
        }
    }

    private record QuickDumpResult(int itemsDeposited, int stacksAffected) {
    }

    private QuickDumpResult quickDump(PlayerInventory playerInv, MENetwork network) {
        Set<String> networkHashes = networkManager.getStoredItemHashes(network);
        if (networkHashes.isEmpty()) {
            return new QuickDumpResult(0, 0);
        }

        int totalAccepted = 0;
        int stacksAffected = 0;
        for (int slot = 0; slot < 36; slot++) {
            ItemStack stack = playerInv.getItem(slot);
            if (stack == null || stack.getType().isAir()) {
                continue;
            }
            if (itemFactory.isStorageDrive(stack) || itemFactory.getLinkedNetwork(stack).isPresent()) {
                continue;
            }
            String hash = ItemHasher.serialize(stack).hash();
            if (!networkHashes.contains(hash)) {
                continue;
            }
            int accepted = networkManager.deposit(network, stack);
            if (accepted > 0) {
                totalAccepted += accepted;
                stacksAffected++;
                int remaining = stack.getAmount() - accepted;
                if (remaining <= 0) {
                    playerInv.setItem(slot, null);
                } else {
                    stack.setAmount(remaining);
                    playerInv.setItem(slot, stack);
                }
            }
        }
        return new QuickDumpResult(totalAccepted, stacksAffected);
    }

    // -------------------------------------------------------------------------
    // Trust Manager Interaction
    // -------------------------------------------------------------------------

    private void handleTrustManagerClick(InventoryClickEvent event, Player player, MENetwork network) {
        event.setCancelled(true);
        int rawSlot = event.getRawSlot();
        int topSize = event.getView().getTopInventory().getSize();
        if (rawSlot >= topSize) {
            return;
        }

        if (rawSlot == TrustManagerGui.SLOT_BACK) {
            openDriveBay(player, network);
            return;
        }

        boolean canManage = network.isOwner(player.getUniqueId()) || player.hasPermission("easyme.admin");
        if (!canManage) {
            player.sendActionBar(ItemFactory.text("Only the network owner can manage trusted players.", NamedTextColor.RED));
            return;
        }

        if (rawSlot == TrustManagerGui.SLOT_ADD_PLAYER) {
            pendingTrustPrompts.put(player.getUniqueId(), new PendingTrustPrompt(network.networkId()));
            safeReturnCursor(player);
            player.closeInventory();
            player.sendMessage(ItemFactory.text(
                    "[EasyME] Type the username of the player to trust (or type 'cancel' to abort):", NamedTextColor.AQUA));
            return;
        }

        if (rawSlot >= 0 && rawSlot < TrustManagerGui.MAX_DISPLAY) {
            List<UUID> slots = trustSlots.get(player.getUniqueId());
            if (slots != null && rawSlot < slots.size()) {
                UUID targetUuid = slots.get(rawSlot);
                if (networkManager.removeTrusted(network, targetUuid)) {
                    effects.playTrustRemoved(player);
                    player.sendActionBar(ItemFactory.text("Removed trusted player from ME Network.", NamedTextColor.YELLOW));
                    refreshNetwork(network.networkId());
                }
            }
        }
    }
}
