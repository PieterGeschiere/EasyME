package dev.easyme.listener;

import dev.easyme.EasyMEPlugin;
import dev.easyme.effect.MEEffects;
import dev.easyme.gui.GuiManager;
import dev.easyme.db.DatabaseException;
import dev.easyme.item.ItemFactory;
import dev.easyme.model.MENetwork;
import dev.easyme.model.StorageDriveData;
import dev.easyme.network.NetworkManager;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Level;

public final class BlockListener implements Listener {
    private final EasyMEPlugin plugin;
    private final NetworkManager networkManager;
    private final ItemFactory itemFactory;
    private final GuiManager guiManager;
    private final MEEffects effects;

    public BlockListener(
            EasyMEPlugin plugin,
            NetworkManager networkManager,
            ItemFactory itemFactory,
            GuiManager guiManager,
            MEEffects effects
    ) {
        this.plugin = plugin;
        this.networkManager = networkManager;
        this.itemFactory = itemFactory;
        this.guiManager = guiManager;
        this.effects = effects;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        ItemStack hand = event.getItemInHand();
        Block block = event.getBlockPlaced();

        if (itemFactory.isDriveBay(hand)) {
            // Network creation is committed in onBlockPlaceCommit (MONITOR) so a later cancel by a claim plugin
            // can never leave a ghost network record behind.
            return;
        }

        if (itemFactory.isTerminal(hand)) {
            Optional<UUID> linkedOpt = itemFactory.getLinkedNetworkUuid(hand);
            if (linkedOpt.isEmpty()) {
                event.setCancelled(true);
                player.sendActionBar(ItemFactory.text(
                        "Shift-right-click an ME Drive Bay first to link this Terminal.", NamedTextColor.RED));
                return;
            }
            UUID networkId = linkedOpt.get();
            Optional<MENetwork> netOpt = networkManager.getNetwork(networkId);
            if (netOpt.isEmpty()) {
                event.setCancelled(true);
                player.sendActionBar(ItemFactory.text("Linked ME Drive Bay no longer exists.", NamedTextColor.RED));
                return;
            }
            MENetwork network = netOpt.get();
            if (!network.canAccess(player.getUniqueId()) && !player.hasPermission("easyme.admin")) {
                event.setCancelled(true);
                player.sendActionBar(ItemFactory.text("You do not have access to that ME Network.", NamedTextColor.RED));
                return;
            }
            int maxRange = plugin.getConfig().getInt("network.terminal-range", 64);
            if (!network.isWithinRange(block.getLocation(), maxRange, false)) {
                event.setCancelled(true);
                player.sendActionBar(ItemFactory.text(
                        "Out of range! ME Terminals must be within " + maxRange + " blocks of their Drive Bay.", NamedTextColor.RED));
                return;
            }
            // Terminal registration is committed in onBlockPlaceCommit (MONITOR).
        }
    }

    /**
     * State-changing half of block placement. Runs at MONITOR (only for events that survived every other plugin),
     * so a claim plugin cancelling at HIGHEST can no longer leave a network/terminal record for a block that
     * was never placed.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockPlaceCommit(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        ItemStack hand = event.getItemInHand();
        Block block = event.getBlockPlaced();

        if (itemFactory.isDriveBay(hand)) {
            MENetwork network = networkManager.createNetwork(player.getUniqueId(), block);
            effects.playDriveBayPlaced(player, block.getLocation());
            player.sendActionBar(ItemFactory.text("ME Drive Bay placed! Network: " + network.shortId(), NamedTextColor.GREEN));
            return;
        }

        if (itemFactory.isTerminal(hand)) {
            Optional<UUID> linkedOpt = itemFactory.getLinkedNetworkUuid(hand);
            if (linkedOpt.isEmpty()) {
                return;
            }
            Optional<MENetwork> netOpt = networkManager.getNetwork(linkedOpt.get());
            if (netOpt.isEmpty()) {
                return;
            }
            MENetwork network = netOpt.get();
            networkManager.saveBlockToChunk(block, NetworkManager.BLOCK_TYPE_TERMINAL, linkedOpt.get());
            effects.playTerminalConnected(player, block.getLocation(), network.location());
            player.sendActionBar(ItemFactory.text(
                    "ME Terminal connected to network " + network.shortId() + "!", NamedTextColor.GREEN));
        }
    }

    /**
     * Validation half of breaking an ME block. Only cancels / pre-flights; nothing is mutated here, because any
     * plugin at HIGHEST or MONITOR may still cancel the event after this handler runs.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        Optional<NetworkManager.BlockRecord> recOpt = networkManager.getBlockRecord(block);
        if (recOpt.isEmpty()) {
            return;
        }

        Player player = event.getPlayer();
        NetworkManager.BlockRecord record = recOpt.get();

        if (record.isDriveBay()) {
            Optional<MENetwork> netOpt;
            try {
                netOpt = networkManager.getNetworkStrict(record.networkId());
            } catch (DatabaseException e) {
                // Breaking while the DB is unreadable would delete the network without being able to return its drives.
                event.setCancelled(true);
                player.sendActionBar(ItemFactory.text(
                        "ME database unavailable - the Drive Bay cannot be broken right now. Try again shortly.",
                        NamedTextColor.RED));
                return;
            }
            if (netOpt.isPresent()) {
                MENetwork network = netOpt.get();
                if (!network.canAccess(player.getUniqueId()) && !player.hasPermission("easyme.admin")) {
                    event.setCancelled(true);
                    player.sendActionBar(ItemFactory.text("You do not have permission to break this ME Drive Bay.", NamedTextColor.RED));
                    return;
                }
            }
            // Harmless if a later plugin cancels (a cancelled break drops nothing).
            event.setDropItems(false);
            return;
        }

        if (record.isTerminal()) {
            event.setDropItems(false);
        }
    }

    /**
     * Commit half of breaking an ME block. Runs at MONITOR so it only fires for breaks that really happen.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreakCommit(BlockBreakEvent event) {
        Block block = event.getBlock();
        Optional<NetworkManager.BlockRecord> recOpt = networkManager.getBlockRecord(block);
        if (recOpt.isEmpty()) {
            return;
        }

        Player player = event.getPlayer();
        NetworkManager.BlockRecord record = recOpt.get();
        Location dropLoc = block.getLocation().add(0.5, 0.5, 0.5);

        if (record.isDriveBay()) {
            event.setDropItems(false);
            List<StorageDriveData> detached;
            int boostersToDrop;
            boolean dropDimensionalCard;
            try {
                Optional<MENetwork> netBeforeBreak = networkManager.getNetworkStrict(record.networkId());
                boostersToDrop = netBeforeBreak.map(MENetwork::rangeBoosters).orElse(0);
                dropDimensionalCard = netBeforeBreak.map(MENetwork::hasDimensionalCard).orElse(false);
                guiManager.closeAllForNetwork(record.networkId());
                detached = networkManager.destroyNetwork(record.networkId(), block);
            } catch (DatabaseException e) {
                // Pre-flight succeeded in onBlockBreak, so this is a race with a DB outage. The block is already
                // gone: keep the record (do not touch it) and let the admin recover; never drop partial data.
                plugin.getLogger().log(Level.SEVERE, "Drive Bay at " + block.getLocation()
                        + " broke but network " + record.networkId() + " could not be loaded; drives remain stored in the database.", e);
                player.sendActionBar(ItemFactory.text(
                        "ME database error: drives remain safely stored in the database.", NamedTextColor.RED));
                return;
            }
            block.getWorld().dropItemNaturally(dropLoc, itemFactory.createDriveBay());
            for (StorageDriveData drive : detached) {
                block.getWorld().dropItemNaturally(dropLoc,
                        itemFactory.createStorageDrive(drive.tier(), drive.driveUuid(), drive.totalStored()));
            }
            if (boostersToDrop > 0) {
                block.getWorld().dropItemNaturally(dropLoc, itemFactory.createRangeBooster(boostersToDrop));
            }
            if (dropDimensionalCard) {
                block.getWorld().dropItemNaturally(dropLoc, itemFactory.createDimensionalCard());
            }
            effects.playDriveBayBroken(player, block.getLocation());
            player.sendActionBar(ItemFactory.text("ME Drive Bay dismantled. All drives dropped safely.", NamedTextColor.YELLOW));
            return;
        }

        if (record.isTerminal()) {
            event.setDropItems(false);
            networkManager.removeBlockFromChunk(block);
            boolean retainLink = plugin.getConfig().getBoolean("network.retain-link-on-break", true);
            block.getWorld().dropItemNaturally(dropLoc, itemFactory.createTerminal(retainLink ? record.networkId().toString() : null));
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_BLOCK && action != Action.RIGHT_CLICK_AIR) {
            return;
        }

        Player player = event.getPlayer();
        ItemStack hand = player.getInventory().getItemInMainHand();
        Block clicked = event.getClickedBlock();

        // 1. Interaction with a placed ME Block
        if (action == Action.RIGHT_CLICK_BLOCK && clicked != null) {
            Optional<NetworkManager.BlockRecord> recOpt = networkManager.getBlockRecord(clicked);
            if (recOpt.isPresent()) {
                NetworkManager.BlockRecord record = recOpt.get();

                if (record.isDriveBay()) {
                    // Shift-right-click with an ME Terminal or Wireless Terminal to link
                    if (player.isSneaking() && (itemFactory.isTerminal(hand) || itemFactory.isWirelessTerminal(hand))) {
                        event.setCancelled(true);
                        Optional<MENetwork> netOpt = networkManager.getNetwork(record.networkId());
                        if (netOpt.isEmpty()) {
                            player.sendActionBar(ItemFactory.text("ME Network data not found.", NamedTextColor.RED));
                            return;
                        }
                        MENetwork network = netOpt.get();
                        if (!network.canAccess(player.getUniqueId()) && !player.hasPermission("easyme.admin")) {
                            player.sendActionBar(ItemFactory.text("You are not trusted on this ME Network.", NamedTextColor.RED));
                            return;
                        }
                        boolean wireless = itemFactory.isWirelessTerminal(hand);
                        itemFactory.updateLinkLore(hand, network.networkId().toString(), wireless);
                        effects.playLinked(player, clicked.getLocation(), wireless);
                        player.sendActionBar(ItemFactory.text(
                                "Linked to ME Network " + network.shortId() + "!", NamedTextColor.GREEN));
                        return;
                    }

                    // Normal right-click opens Drive Bay GUI
                    if (!player.isSneaking()) {
                        event.setCancelled(true);
                        Optional<MENetwork> netOpt = networkManager.getNetwork(record.networkId());
                        if (netOpt.isEmpty()) {
                            player.sendActionBar(ItemFactory.text("ME Network data not found.", NamedTextColor.RED));
                            return;
                        }
                        MENetwork network = netOpt.get();
                        if (!network.canAccess(player.getUniqueId()) && !player.hasPermission("easyme.admin")) {
                            player.sendActionBar(ItemFactory.text("You are not trusted on this ME Network.", NamedTextColor.RED));
                            return;
                        }
                        effects.playOpenDriveBay(player);
                        guiManager.openDriveBay(player, network);
                        return;
                    }
                }

                if (record.isTerminal() && !player.isSneaking()) {
                    event.setCancelled(true);
                    Optional<MENetwork> netOpt = networkManager.getNetwork(record.networkId());
                    if (netOpt.isEmpty()) {
                        player.sendActionBar(ItemFactory.text("Linked ME Drive Bay no longer exists.", NamedTextColor.RED));
                        return;
                    }
                    MENetwork network = netOpt.get();
                    if (!network.canAccess(player.getUniqueId()) && !player.hasPermission("easyme.admin")) {
                        player.sendActionBar(ItemFactory.text("You are not trusted on this ME Network.", NamedTextColor.RED));
                        return;
                    }
                    int maxRange = plugin.getConfig().getInt("network.terminal-range", 64);
                    if (!network.isWithinRange(clicked.getLocation(), maxRange, false)) {
                        player.sendActionBar(ItemFactory.text("This Terminal is out of range of its ME Drive Bay.", NamedTextColor.RED));
                        return;
                    }
                    effects.playOpenTerminal(player, false);
                    guiManager.openTerminal(player, network);
                    return;
                }
            }
        }

        // 2. Right-clicking with a Wireless Terminal
        if (itemFactory.isWirelessTerminal(hand)) {
            event.setCancelled(true);
            Optional<UUID> linkedOpt = itemFactory.getLinkedNetworkUuid(hand);
            if (linkedOpt.isEmpty()) {
                player.sendActionBar(ItemFactory.text(
                        "Unlinked! Shift-right-click an ME Drive Bay to link this Wireless Terminal.", NamedTextColor.RED));
                return;
            }
            Optional<MENetwork> netOpt = networkManager.getNetwork(linkedOpt.get());
            if (netOpt.isEmpty()) {
                player.sendActionBar(ItemFactory.text("Linked ME Drive Bay no longer exists.", NamedTextColor.RED));
                return;
            }
            MENetwork network = netOpt.get();
            if (!network.canAccess(player.getUniqueId()) && !player.hasPermission("easyme.admin")) {
                player.sendActionBar(ItemFactory.text("You are not trusted on this ME Network.", NamedTextColor.RED));
                return;
            }
            int baseRange = plugin.getConfig().getInt("network.terminal-range", 64);
            int bonusPerBooster = plugin.getConfig().getInt("network.range-booster-bonus", 64);
            boolean hasDimCard = network.hasDimensionalCard();
            boolean crossDim = hasDimCard || plugin.getConfig().getBoolean("network.wireless-cross-dimension", false);
            int effectiveRange = hasDimCard || baseRange < 0
                    ? -1
                    : baseRange + (network.rangeBoosters() * bonusPerBooster);
            if (!network.isWithinRange(player.getLocation(), effectiveRange, crossDim)) {
                effects.playError(player);
                boolean otherWorld = !player.getWorld().getName().equals(network.worldName());
                player.sendActionBar(ItemFactory.text(
                        otherWorld
                                ? "This network is in another dimension. Install a Dimensional Card to reach it."
                                : "Out of wireless range (" + effectiveRange + " blocks)!",
                        NamedTextColor.RED));
                return;
            }
            effects.playOpenTerminal(player, true);
            guiManager.openTerminal(player, network);
        }
    }

    // -------------------------------------------------------------------------
    // Protection: Pistons, Explosions, Hoppers
    // -------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        for (Block block : event.getBlocks()) {
            if (networkManager.isMEBlock(block)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        for (Block block : event.getBlocks()) {
            if (networkManager.isMEBlock(block)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        event.blockList().removeIf(networkManager::isMEBlock);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        event.blockList().removeIf(networkManager::isMEBlock);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        if (networkManager.isMEBlock(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryMoveItem(InventoryMoveItemEvent event) {
        if (isMEHolder(event.getSource().getHolder()) || isMEHolder(event.getDestination().getHolder())) {
            event.setCancelled(true);
        }
    }

    private boolean isMEHolder(InventoryHolder holder) {
        if (holder instanceof BlockState state) {
            return networkManager.isMEBlock(state.getBlock());
        }
        return false;
    }
}
