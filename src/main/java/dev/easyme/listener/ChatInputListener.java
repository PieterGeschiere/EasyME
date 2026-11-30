package dev.easyme.listener;

import dev.easyme.effect.MEEffects;
import dev.easyme.gui.GuiManager;
import dev.easyme.item.ItemFactory;
import dev.easyme.model.MENetwork;
import dev.easyme.network.NetworkManager;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.util.Optional;

public final class ChatInputListener implements Listener {
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    private final Plugin plugin;
    private final GuiManager guiManager;
    private final NetworkManager networkManager;
    private final MEEffects effects;

    public ChatInputListener(Plugin plugin, GuiManager guiManager, NetworkManager networkManager, MEEffects effects) {
        this.plugin = plugin;
        this.guiManager = guiManager;
        this.networkManager = networkManager;
        this.effects = effects;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onAsyncChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        if (!guiManager.hasPendingTrustPrompt(player.getUniqueId())) {
            return;
        }
        event.setCancelled(true);
        GuiManager.PendingTrustPrompt prompt = guiManager.consumeTrustPrompt(player.getUniqueId());
        if (prompt == null) {
            return;
        }
        String input = PLAIN.serialize(event.message()).trim();

        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline()) {
                return;
            }
            Optional<MENetwork> netOpt = networkManager.getNetwork(prompt.networkId());
            if (netOpt.isEmpty()) {
                player.sendMessage(ItemFactory.text("[EasyME] ME Network no longer exists.", NamedTextColor.RED));
                return;
            }
            MENetwork network = netOpt.get();

            if (input.equalsIgnoreCase("cancel")) {
                player.sendMessage(ItemFactory.text("[EasyME] Cancelled.", NamedTextColor.YELLOW));
                guiManager.openTrustManager(player, network);
                return;
            }

            Player onlineTarget = Bukkit.getPlayerExact(input);
            OfflinePlayer target = onlineTarget != null ? onlineTarget : Bukkit.getOfflinePlayerIfCached(input);

            if (target == null) {
                player.sendMessage(ItemFactory.text(
                        "[EasyME] Player '" + input + "' has not joined this server.", NamedTextColor.RED));
                guiManager.openTrustManager(player, network);
                return;
            }
            if (network.isOwner(target.getUniqueId())) {
                player.sendMessage(ItemFactory.text("[EasyME] That player is already the network owner.", NamedTextColor.YELLOW));
                guiManager.openTrustManager(player, network);
                return;
            }
            networkManager.addTrusted(network, target.getUniqueId());
            effects.playTrustAdded(player);
            player.sendMessage(ItemFactory.text(
                    "[EasyME] Added " + (target.getName() != null ? target.getName() : input) + " to trusted players.",
                    NamedTextColor.GREEN));
            guiManager.openTrustManager(player, network);
            guiManager.refreshNetwork(prompt.networkId());
        });
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        guiManager.clearPlayerState(event.getPlayer().getUniqueId());
    }
}
