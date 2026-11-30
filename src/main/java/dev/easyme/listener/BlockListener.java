package dev.easyme.listener;

import dev.easyme.EasyMEPlugin;
import dev.easyme.gui.GuiManager;
import dev.easyme.item.ItemFactory;
import dev.easyme.model.MENetwork;
import dev.easyme.network.NetworkManager;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Sound;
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
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Optional;

public final class BlockListener implements Listener {
    private final EasyMEPlugin plugin;
    private final NetworkManager networkManager;
    private final ItemFactory itemFactory;
    private final GuiManager guiManager;

    public BlockListener(EasyMEPlugin plugin, NetworkManager networkManager, ItemFactory itemFactory, GuiManager guiManager) {
        this.plugin = plugin;
        this.networkManager = networkManager;
        this.itemFactory = itemFactory;
        this.guiManager = guiManager;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        ItemStack hand = event.getItemInHand();
        Block block = event.getBlockPlaced();

        if (itemFactory.isDriveBay(hand)) {
            MENetwork network = networkManager.createNetwork(player.getUniqueId(), block);
            String shortId = network.networkId().substring(0, 8);
            player.sendActionBar(ItemFactory.text("ME Drive Bay placed! Network: " + shortId, NamedTextColor.GREEN));
            return;
        }

        if (itemFactory.isTerminal(hand)) {
            Optional<String> linkedOpt = itemFactory.getLinkedNetwork(hand);
            if (linkedOpt.isEmpty()) {
                event.setCancelled(true);
                player.sendActionBar(ItemFactory.text(
                        "Shift-right-click an ME Drive Bay first to link this Terminal.", NamedTextColor.RED));
                return;
            }
            String networkId = linkedOpt.get();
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
            networkManager.saveBlockToChunk(block, NetworkManager.BLOCK_TYPE_TERMINAL, networkId);
            player.sendActionBar(ItemFactory.text(
                    "ME Terminal connected to network " + networkId.substring(0, 8) + "!", NamedTextColor.GREEN));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        Optional<NetworkManager.BlockRecord> recOpt = networkManager.getBlockRecord(block);
        if (recOpt.isEmpty()) {
            return;
        }

        Player player = event.getPlayer();
        NetworkManager.BlockRecord record = recOpt.get();
        Location dropLoc = block.getLocation().add(0.5, 0.5, 0.5);

        if (record.isDriveBay()) {
            Optional<MENetwork> netOpt = networkManager.getNetwork(record.networkId());
            if (netOpt.isPresent()) {
                MENetwork network = netOpt.get();
                if (!network.canAccess(player.getUniqueId()) && !player.hasPermission("easyme.admin")) {
                    event.setCancelled(true);
                    player.sendActionBar(ItemFactory.text("You do not have permission to break this ME Drive Bay.", NamedTextColor.RED));
                    return;
                }
            }
            event.setDropItems(false);
            guiManager.closeAllForNetwork(record.networkId());
            List<ItemStack> driveDrops = networkManager.destroyNetwork(record.networkId(), block);
            block.getWorld().dropItemNaturally(dropLoc, itemFactory.createDriveBay());
            for (ItemStack drive : driveDrops) {
                block.getWorld().dropItemNaturally(dropLoc, drive);
            }
            player.sendActionBar(ItemFactory.text("ME Drive Bay dismantled. All drives dropped safely.", NamedTextColor.YELLOW));
            return;
        }

        if (record.isTerminal()) {
            event.setDropItems(false);
            networkManager.removeBlockFromChunk(block);
            boolean retainLink = plugin.getConfig().getBoolean("network.retain-link-on-break", true);
            block.getWorld().dropItemNaturally(dropLoc, itemFactory.createTerminal(retainLink ? record.networkId() : null));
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
                        itemFactory.updateLinkLore(hand, network.networkId(), wireless);
                        player.playSound(player.getLocation(), Sound.BLOCK_ENCHANTMENT_TABLE_USE, 0.8f, 1.5f);
                        player.sendActionBar(ItemFactory.text(
                                "Linked to ME Network " + network.networkId().substring(0, 8) + "!", NamedTextColor.GREEN));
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
                    guiManager.openTerminal(player, network);
                    return;
                }
            }
        }

        // 2. Right-clicking with a Wireless Terminal
        if (itemFactory.isWirelessTerminal(hand)) {
            event.setCancelled(true);
            Optional<String> linkedOpt = itemFactory.getLinkedNetwork(hand);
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
            int maxRange = plugin.getConfig().getInt("network.terminal-range", 64);
            boolean crossDim = plugin.getConfig().getBoolean("network.wireless-cross-dimension", false);
            if (!network.isWithinRange(player.getLocation(), maxRange, crossDim)) {
                player.sendActionBar(ItemFactory.text(
                        "Out of wireless range (" + maxRange + " blocks)!", NamedTextColor.RED));
                return;
            }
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
