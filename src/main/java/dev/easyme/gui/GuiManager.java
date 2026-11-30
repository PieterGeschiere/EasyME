package dev.easyme.gui;

import dev.easyme.item.ItemFactory;
import dev.easyme.item.ItemHasher;
import dev.easyme.model.DriveTier;
import dev.easyme.model.MENetwork;
import dev.easyme.model.StorageDriveData;
import dev.easyme.network.NetworkManager;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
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

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class GuiManager implements Listener {
    public record PendingTrustPrompt(String networkId) {
    }

    private final Plugin plugin;
    private final NetworkManager networkManager;
    private final ItemFactory itemFactory;
    private final DriveBayGui driveBayGui;
    private final TerminalGui terminalGui;
    private final TrustManagerGui trustManagerGui;

    private final Map<UUID, TerminalSession> terminalSessions = new HashMap<>();
    private final Map<UUID, List<UUID>> trustSlots = new HashMap<>();
    private final Map<UUID, Set<UUID>> activeNetworkViewers = new HashMap<>();
    private final Map<UUID, PendingTrustPrompt> pendingTrustPrompts = new HashMap<>();

    public GuiManager(Plugin plugin, NetworkManager networkManager, ItemFactory itemFactory) {
        this.plugin = plugin;
        this.networkManager = networkManager;
        this.itemFactory = itemFactory;
        this.driveBayGui = new DriveBayGui(itemFactory);
        this.terminalGui = new TerminalGui(networkManager);
        this.trustManagerGui = new TrustManagerGui();
    }

    // -------------------------------------------------------------------------
    // Opening GUIs
    // -------------------------------------------------------------------------

    public void openDriveBay(Player player, MENetwork network) {
        UUID netUuid = UUID.fromString(network.networkId());
        Inventory inv = driveBayGui.create(network);
        registerViewer(netUuid, player.getUniqueId());
        player.openInventory(inv);
    }

    public void openTerminal(Player player, MENetwork network) {
        UUID playerUuid = player.getUniqueId();
        UUID netUuid = UUID.fromString(network.networkId());
        TerminalSession session = terminalSessions.compute(playerUuid, (uuid, existing) -> {
            if (existing != null && existing.networkId.equals(netUuid)) {
                existing.awaitingSearch = false;
                return existing;
            }
            return new TerminalSession(playerUuid, netUuid);
        });
        Inventory inv = terminalGui.create(network, session);
        registerViewer(netUuid, playerUuid);
        player.openInventory(inv);
    }

    public void openTrustManager(Player player, MENetwork network) {
        UUID netUuid = UUID.fromString(network.networkId());
        List<UUID> slots = new ArrayList<>();
        Inventory inv = trustManagerGui.create(network, slots);
        trustSlots.put(player.getUniqueId(), slots);
        registerViewer(netUuid, player.getUniqueId());
        player.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // Paper 26.3 Dialog API — Search Modal
    // -------------------------------------------------------------------------

    private void openSearchDialog(Player player, TerminalSession session) {
        session.awaitingSearch = true;
        player.closeInventory();

        ClickCallback.Options callbackOptions = ClickCallback.Options.builder()
                .uses(1)
                .lifetime(Duration.ofMinutes(5))
                .build();

        ActionButton confirmButton = ActionButton.builder(Component.text("Search", NamedTextColor.GREEN))
                .width(120)
                .action(DialogAction.customClick((responseView, audience) -> {
                    String raw = responseView.getText("query");
                    String trimmed = raw == null ? "" : raw.trim();
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        TerminalSession current = terminalSessions.get(player.getUniqueId());
                        if (current == null || !current.networkId.equals(session.networkId)) {
                            return;
                        }
                        current.searchQuery = trimmed.isEmpty() ? null : trimmed.toLowerCase(Locale.ROOT);
                        current.rowOffset = 0;
                        current.awaitingSearch = false;
                        if (player.isOnline()) {
                            networkManager.getNetwork(current.networkId.toString())
                                    .ifPresent(net -> openTerminal(player, net));
                        } else {
                            terminalSessions.remove(player.getUniqueId());
                        }
                    });
                }, callbackOptions))
                .build();

        ActionButton cancelButton = ActionButton.builder(Component.text("Cancel", NamedTextColor.RED))
                .width(120)
                .action(DialogAction.customClick((responseView, audience) ->
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            TerminalSession current = terminalSessions.get(player.getUniqueId());
                            if (current == null || !current.networkId.equals(session.networkId)) {
                                return;
                            }
                            current.awaitingSearch = false;
                            if (player.isOnline()) {
                                networkManager.getNetwork(current.networkId.toString())
                                        .ifPresent(net -> openTerminal(player, net));
                            } else {
                                terminalSessions.remove(player.getUniqueId());
                            }
                        }), callbackOptions))
                .build();

        String initialText = session.searchQuery != null ? session.searchQuery : "";

        Dialog dialog = Dialog.create(factory -> factory.empty()
                .base(DialogBase.builder(Component.text("ME Terminal Search", NamedTextColor.AQUA))
                        .body(List.of(DialogBody.plainMessage(
                                Component.text("Multi-word AND matching. Prefixes: #enchant  $lore  @material", NamedTextColor.GRAY))))
                        .inputs(List.of(
                                DialogInput.text("query", Component.text("Search Query"))
                                        .initial(initialText)
                                        .maxLength(128)
                                        .width(260)
                                        .build()
                        ))
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.CLOSE)
                        .build())
                .type(DialogType.confirmation(confirmButton, cancelButton)));

        player.showDialog(dialog);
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

    /**
     * Immediately re-renders all open Terminals, Drive Bays, and Trust Managers for a network
     * using each viewer's own TerminalSession (searchQuery, sortMode, rowOffset).
     */
    public void refreshNetwork(String networkIdStr) {
        Optional<MENetwork> netOpt = networkManager.getNetwork(networkIdStr);
        if (netOpt.isEmpty()) {
            closeAllForNetwork(networkIdStr);
            return;
        }
        MENetwork network = netOpt.get();
        UUID netUuid = UUID.fromString(networkIdStr);
        Set<UUID> viewers = activeNetworkViewers.get(netUuid);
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
            if (!(top.getHolder() instanceof MEGuiHolder holder) || !holder.networkId().equals(networkIdStr)) {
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

    public void closeAllForNetwork(String networkIdStr) {
        UUID netUuid = UUID.fromString(networkIdStr);
        Set<UUID> viewers = activeNetworkViewers.remove(netUuid);
        if (viewers == null) {
            return;
        }
        for (UUID viewerUuid : new ArrayList<>(viewers)) {
            terminalSessions.remove(viewerUuid);
            Player viewer = Bukkit.getPlayer(viewerUuid);
            if (viewer != null && viewer.isOnline()) {
                Inventory top = viewer.getOpenInventory().getTopInventory();
                if (top.getHolder() instanceof MEGuiHolder holder && holder.networkId().equals(networkIdStr)) {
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

        // Anti-dupe: block double-click collect and hotbar/offhand swaps across ME GUIs
        if (event.getAction() == InventoryAction.COLLECT_TO_CURSOR
                || event.getClick() == ClickType.DOUBLE_CLICK
                || event.getClick() == ClickType.NUMBER_KEY
                || event.getClick() == ClickType.SWAP_OFFHAND) {
            event.setCancelled(true);
            return;
        }

        Optional<MENetwork> netOpt = networkManager.getNetwork(holder.networkId());
        if (netOpt.isEmpty()) {
            event.setCancelled(true);
            player.closeInventory();
            return;
        }
        MENetwork network = netOpt.get();

        switch (holder.type()) {
            case DRIVE_BAY -> handleDriveBayClick(event, player, network);
            case TERMINAL -> handleTerminalClick(event, player, network);
            case TRUST_MANAGER -> handleTrustManagerClick(event, player, network);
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
            UUID playerUuid = event.getPlayer().getUniqueId();
            UUID netUuid = UUID.fromString(holder.networkId());
            unregisterViewer(netUuid, playerUuid);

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
                if (!itemFactory.isStorageDrive(clicked) || clicked.getAmount() != 1) {
                    player.sendActionBar(ItemFactory.text("Only Storage Drives can be inserted into a Drive Bay.", NamedTextColor.RED));
                    return;
                }
                int emptySlot = findFirstEmptyDriveSlot(network);
                if (emptySlot < 0) {
                    player.sendActionBar(ItemFactory.text("This ME Drive Bay is full (9/9 drives).", NamedTextColor.RED));
                    return;
                }
                String driveUuid = itemFactory.getDriveUuid(clicked).orElseThrow();
                DriveTier tier = itemFactory.getDriveTier(clicked).orElse(DriveTier.TIER_16K);
                networkManager.insertDrive(network, emptySlot, driveUuid, tier);
                event.setCurrentItem(null);
                player.playSound(player.getLocation(), Sound.BLOCK_IRON_TRAPDOOR_CLOSE, 0.7f, 1.3f);
                refreshNetwork(network.networkId());
            }
            return;
        }

        event.setCancelled(true);

        if (rawSlot == DriveBayGui.SLOT_TRUST_MANAGER) {
            openTrustManager(player, network);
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
            player.playSound(player.getLocation(), Sound.BLOCK_IRON_TRAPDOOR_OPEN, 0.7f, 1.2f);
            // Drive Removal Lock: immediately refresh all open Terminals for this network
            refreshNetwork(network.networkId());
            return;
        }

        if (!cursorEmpty) {
            if (!itemFactory.isStorageDrive(cursor) || cursor.getAmount() != 1) {
                player.sendActionBar(ItemFactory.text("Only Storage Drives can be placed in Drive Slots.", NamedTextColor.RED));
                return;
            }
            String newUuid = itemFactory.getDriveUuid(cursor).orElseThrow();
            DriveTier newTier = itemFactory.getDriveTier(cursor).orElse(DriveTier.TIER_16K);

            if (existing == null) {
                networkManager.insertDrive(network, driveSlot, newUuid, newTier);
                event.getView().setCursor(null);
            } else {
                ItemStack oldItem = itemFactory.createStorageDrive(existing.tier(), existing.driveUuid(), existing.totalStored());
                networkManager.removeDrive(network, driveSlot);
                networkManager.insertDrive(network, driveSlot, newUuid, newTier);
                event.getView().setCursor(oldItem);
            }
            player.playSound(player.getLocation(), Sound.BLOCK_IRON_TRAPDOOR_CLOSE, 0.7f, 1.3f);
            refreshNetwork(network.networkId());
        }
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

        UUID netUuid = UUID.fromString(network.networkId());
        TerminalSession session = terminalSessions.computeIfAbsent(
                player.getUniqueId(), uuid -> new TerminalSession(uuid, netUuid));

        // Bottom (player) inventory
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
                refreshNetwork(network.networkId());
            }
            return;
        }

        // Top inventory: cancel default movement and handle explicitly
        event.setCancelled(true);

        // Control Bar (slots 45-53)
        if (rawSlot >= TerminalGui.DISPLAY_SLOTS) {
            handleTerminalControlClick(event, player, network, session, rawSlot);
            return;
        }

        // Display Area (slots 0-44)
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
            refreshNetwork(network.networkId());
            return;
        }

        // Withdraw from clicked virtual item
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
                networkManager.deposit(network, extra);
            }
            refreshNetwork(network.networkId());
        } else if (event.isRightClick()) {
            NetworkManager.WithdrawResult res = networkManager.withdraw(network, entry.itemHash(), 1);
            if (res.amount() > 0 && res.prototype() != null) {
                ItemStack give = res.prototype().clone();
                give.setAmount((int) res.amount());
                event.getView().setCursor(give);
            }
            refreshNetwork(network.networkId());
        } else if (event.isLeftClick()) {
            NetworkManager.WithdrawResult res = networkManager.withdraw(network, entry.itemHash(), maxStack);
            if (res.amount() > 0 && res.prototype() != null) {
                ItemStack give = res.prototype().clone();
                give.setAmount((int) res.amount());
                event.getView().setCursor(give);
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
                if (event.isRightClick()) {
                    session.rowOffset = Math.max(0, session.rowOffset - 1);
                } else {
                    session.rowOffset = Math.max(0, session.rowOffset - 5);
                }
                terminalGui.render(top, network, session);
            }
            case TerminalGui.SLOT_SCROLL_DOWN -> {
                if (session.rowOffset >= session.maxRowOffset) {
                    return;
                }
                if (event.isRightClick()) {
                    session.rowOffset = Math.min(session.maxRowOffset, session.rowOffset + 1);
                } else {
                    session.rowOffset = Math.min(session.maxRowOffset, session.rowOffset + 5);
                }
                terminalGui.render(top, network, session);
            }
            case TerminalGui.SLOT_SEARCH -> {
                if (event.isRightClick()) {
                    session.searchQuery = null;
                    session.rowOffset = 0;
                    terminalGui.render(top, network, session);
                    player.sendActionBar(ItemFactory.text("Search filter cleared.", NamedTextColor.YELLOW));
                } else {
                    openSearchDialog(player, session);
                }
            }
            case TerminalGui.SLOT_SORT -> {
                session.sortMode = session.sortMode.next();
                session.rowOffset = 0;
                terminalGui.render(top, network, session);
                player.sendActionBar(ItemFactory.text("Sort Mode: " + session.sortMode.label(), NamedTextColor.GOLD));
            }
            case TerminalGui.SLOT_QUICK_DUMP -> {
                QuickDumpResult result = quickDump(player.getInventory(), network);
                if (result.itemsDeposited() > 0) {
                    player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.7f, 1.2f);
                    String stackLabel = result.stacksAffected() == 1 ? "stack" : "stacks";
                    player.sendActionBar(ItemFactory.text(
                            "Deposited " + ItemFactory.formatNumber(result.itemsDeposited())
                                    + " items across " + result.stacksAffected() + " " + stackLabel,
                            NamedTextColor.GREEN));
                    refreshNetwork(network.networkId());
                } else {
                    player.sendActionBar(ItemFactory.text(
                            "No matching items to Quick-Dump (or network is full).", NamedTextColor.YELLOW));
                }
            }
            default -> {
                // Spacers / capacity bar: no-op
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
                    player.sendActionBar(ItemFactory.text("Removed trusted player from ME Network.", NamedTextColor.YELLOW));
                    refreshNetwork(network.networkId());
                }
            }
        }
    }
}
