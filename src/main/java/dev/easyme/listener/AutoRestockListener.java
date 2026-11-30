package dev.easyme.listener;

import dev.easyme.EasyMEPlugin;
import dev.easyme.effect.MEEffects;
import dev.easyme.gui.GuiManager;
import dev.easyme.integration.FreeRpgHook;
import dev.easyme.item.ItemFactory;
import dev.easyme.item.ItemHasher;
import dev.easyme.model.MENetwork;
import dev.easyme.network.NetworkManager;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * FreeRPG Building Lv. 100 synergy: Wireless Auto-Restock.
 * When enabled on a linked Wireless Terminal and the player places the last block in their hand,
 * automatically withdraws another stack of that exact block from their ME Network.
 */
public final class AutoRestockListener implements Listener {
    private final EasyMEPlugin plugin;
    private final FreeRpgHook freeRpgHook;
    private final NetworkManager networkManager;
    private final ItemFactory itemFactory;
    private final GuiManager guiManager;
    private final MEEffects effects;

    public AutoRestockListener(
            EasyMEPlugin plugin,
            FreeRpgHook freeRpgHook,
            NetworkManager networkManager,
            ItemFactory itemFactory,
            GuiManager guiManager,
            MEEffects effects
    ) {
        this.plugin = plugin;
        this.freeRpgHook = freeRpgHook;
        this.networkManager = networkManager;
        this.itemFactory = itemFactory;
        this.guiManager = guiManager;
        this.effects = effects;
    }

    /**
     * Shift-left-click a Wireless Terminal to toggle Auto-Restock ON/OFF (requires FreeRPG Building Lv. 100+).
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onToggleAutoRestock(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Action action = event.getAction();
        if (action != Action.LEFT_CLICK_AIR && action != Action.LEFT_CLICK_BLOCK) {
            return;
        }
        Player player = event.getPlayer();
        if (!player.isSneaking()) {
            return;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (!itemFactory.isWirelessTerminal(hand)) {
            return;
        }
        if (!freeRpgHook.isAvailable()) {
            return;
        }

        event.setCancelled(true);
        int reqLevel = freeRpgHook.requiredBuildingLevel();
        int playerLevel = freeRpgHook.getBuildingLevel(player.getUniqueId());
        if (playerLevel < reqLevel) {
            effects.playError(player);
            player.sendActionBar(ItemFactory.text(
                    "Wireless Auto-Restock requires FreeRPG Building Level " + reqLevel
                            + " (current: " + playerLevel + ").",
                    NamedTextColor.RED));
            return;
        }

        boolean nextState = !itemFactory.isAutoRestockEnabled(hand);
        itemFactory.setAutoRestockEnabled(hand, nextState);
        if (nextState) {
            effects.playSearchApplied(player);
            player.sendActionBar(ItemFactory.text("Wireless Auto-Restock: ON", NamedTextColor.GREEN));
        } else {
            effects.playSearchCleared(player);
            player.sendActionBar(ItemFactory.text("Wireless Auto-Restock: OFF", NamedTextColor.YELLOW));
        }
    }

    /**
     * When a player places the last block of a stack, pull a replacement stack from their linked ME Network.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockPlaceRestock(BlockPlaceEvent event) {
        if (!freeRpgHook.isAvailable()) {
            return;
        }
        Player player = event.getPlayer();
        if (player.getGameMode() == GameMode.CREATIVE) {
            return;
        }
        ItemStack placed = event.getItemInHand();
        if (placed.getType().isAir() || placed.getAmount() != 1) {
            return;
        }
        if (itemFactory.isEasyMEItem(placed)) {
            return;
        }
        if (!freeRpgHook.hasAutoRestockUnlocked(player.getUniqueId())) {
            return;
        }

        MENetwork network = findActiveRestockNetwork(player);
        if (network == null) {
            return;
        }

        String hash = ItemHasher.serialize(placed).hash();
        int maxStack = Math.max(1, placed.getMaxStackSize());
        NetworkManager.WithdrawResult withdrawn = networkManager.withdraw(network, hash, maxStack);
        if (withdrawn.amount() <= 0 || withdrawn.prototype() == null) {
            return;
        }

        ItemStack replacement = withdrawn.prototype().clone();
        replacement.setAmount((int) withdrawn.amount());
        EquipmentSlot handSlot = event.getHand();
        UUID networkId = network.networkId();

        guiManager.refreshNetwork(networkId);

        // Apply on next tick after vanilla finishes consuming the last block in hand
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline()) {
                // Player disconnected in the same tick: safely return items to the network
                networkManager.getNetwork(networkId).ifPresent(net -> {
                    networkManager.deposit(net, replacement);
                    guiManager.refreshNetwork(networkId);
                });
                return;
            }
            PlayerInventory inv = player.getInventory();
            ItemStack currentInHand = handSlot == EquipmentSlot.OFF_HAND
                    ? inv.getItemInOffHand()
                    : inv.getItemInMainHand();

            if (currentInHand.getType().isAir()) {
                if (handSlot == EquipmentSlot.OFF_HAND) {
                    inv.setItemInOffHand(replacement);
                } else {
                    inv.setItemInMainHand(replacement);
                }
            } else {
                // Slot changed within the tick: add to inventory, or re-deposit / drop remainder (zero item loss)
                Map<Integer, ItemStack> overflow = inv.addItem(replacement);
                for (ItemStack extra : overflow.values()) {
                    int redeposited = networkManager.getNetwork(networkId)
                            .map(net -> networkManager.deposit(net, extra))
                            .orElse(0);
                    int stillLeft = extra.getAmount() - redeposited;
                    if (stillLeft > 0) {
                        ItemStack drop = extra.clone();
                        drop.setAmount(stillLeft);
                        player.getWorld().dropItemNaturally(player.getLocation(), drop);
                    }
                }
                guiManager.refreshNetwork(networkId);
            }

            effects.playWithdraw(player);
            player.sendActionBar(ItemFactory.text(
                    "Auto-Restocked ×" + replacement.getAmount() + " from ME Network", NamedTextColor.AQUA));
        });
    }

    private MENetwork findActiveRestockNetwork(Player player) {
        PlayerInventory inv = player.getInventory();
        boolean requireTrust = plugin.getConfig().getBoolean("network.require-trust", false);
        int baseRange = plugin.getConfig().getInt("network.terminal-range", 64);
        int bonusPerBooster = plugin.getConfig().getInt("network.range-booster-bonus", 64);
        boolean globalCrossDim = plugin.getConfig().getBoolean("network.wireless-cross-dimension", false);

        // Check offhand + main inventory (slots 0-35)
        ItemStack offhand = inv.getItemInOffHand();
        MENetwork fromOffhand = checkWirelessItem(offhand, player, requireTrust, baseRange, bonusPerBooster, globalCrossDim);
        if (fromOffhand != null) {
            return fromOffhand;
        }
        for (int slot = 0; slot < 36; slot++) {
            MENetwork net = checkWirelessItem(inv.getItem(slot), player, requireTrust, baseRange, bonusPerBooster, globalCrossDim);
            if (net != null) {
                return net;
            }
        }
        return null;
    }

    private MENetwork checkWirelessItem(
            ItemStack item,
            Player player,
            boolean requireTrust,
            int baseRange,
            int bonusPerBooster,
            boolean globalCrossDim
    ) {
        if (!itemFactory.isWirelessTerminal(item) || !itemFactory.isAutoRestockEnabled(item)) {
            return null;
        }
        Optional<UUID> netIdOpt = itemFactory.getLinkedNetworkUuid(item);
        if (netIdOpt.isEmpty()) {
            return null;
        }
        Optional<MENetwork> netOpt = networkManager.getNetwork(netIdOpt.get());
        if (netOpt.isEmpty()) {
            return null;
        }
        MENetwork network = netOpt.get();
        if (requireTrust && !network.canAccess(player.getUniqueId()) && !player.hasPermission("easyme.admin")) {
            return null;
        }
        boolean hasDimCard = network.hasDimensionalCard();
        boolean crossDim = hasDimCard || globalCrossDim;
        int effectiveRange = hasDimCard || baseRange < 0
                ? -1
                : baseRange + (network.rangeBoosters() * bonusPerBooster);
        if (!network.isWithinRange(player.getLocation(), effectiveRange, crossDim)) {
            return null;
        }
        return network;
    }
}
