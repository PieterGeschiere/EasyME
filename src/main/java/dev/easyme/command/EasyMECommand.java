package dev.easyme.command;

import dev.easyme.EasyMEPlugin;
import dev.easyme.item.ItemFactory;
import dev.easyme.model.DriveTier;
import dev.easyme.network.NetworkManager;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class EasyMECommand implements CommandExecutor, TabCompleter {
    private static final List<String> ITEM_IDS = List.of(
            "drive_bay", "terminal", "wireless_terminal",
            "drive_16k", "drive_64k", "drive_256k", "drive_1m"
    );

    private final EasyMEPlugin plugin;
    private final ItemFactory itemFactory;
    private final NetworkManager networkManager;

    public EasyMECommand(EasyMEPlugin plugin, ItemFactory itemFactory, NetworkManager networkManager) {
        this.plugin = plugin;
        this.itemFactory = itemFactory;
        this.networkManager = networkManager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("easyme.admin")) {
            sender.sendMessage(ItemFactory.text("You do not have permission to use this command.", NamedTextColor.RED));
            return true;
        }
        if (args.length == 0) {
            sender.sendMessage(ItemFactory.text("Usage: /easyme <give|reload|info>", NamedTextColor.YELLOW));
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "reload" -> {
                plugin.reloadConfig();
                int flushInterval = plugin.getConfig().getInt("persistence.flush-interval-seconds", 5);
                networkManager.startFlushTask(flushInterval);
                sender.sendMessage(ItemFactory.text("[EasyME] Configuration reloaded.", NamedTextColor.GREEN));
            }
            case "info" -> {
                String dbType = plugin.getConfig().getString("database.type", "sqlite");
                int range = plugin.getConfig().getInt("network.terminal-range", 64);
                boolean crossDim = plugin.getConfig().getBoolean("network.wireless-cross-dimension", false);
                sender.sendMessage(ItemFactory.text(
                        "[EasyME] v" + plugin.getPluginMeta().getVersion()
                                + " | DB: " + dbType
                                + " | Range: " + range
                                + " | Cross-Dim Wireless: " + crossDim,
                        NamedTextColor.AQUA));
            }
            case "give" -> handleGive(sender, args);
            default -> sender.sendMessage(ItemFactory.text("Unknown subcommand. Usage: /easyme <give|reload|info>", NamedTextColor.RED));
        }
        return true;
    }

    private void handleGive(CommandSender sender, String[] args) {
        if (args.length < 3) {
            sender.sendMessage(ItemFactory.text(
                    "Usage: /easyme give <player> <drive_bay|terminal|wireless_terminal|drive_16k|drive_64k|drive_256k|drive_1m>",
                    NamedTextColor.YELLOW));
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            sender.sendMessage(ItemFactory.text("Player not found: " + args[1], NamedTextColor.RED));
            return;
        }
        String itemId = args[2].toLowerCase(Locale.ROOT);
        ItemStack stack = switch (itemId) {
            case "drive_bay" -> itemFactory.createDriveBay();
            case "terminal" -> itemFactory.createTerminal(null);
            case "wireless_terminal" -> itemFactory.createWirelessTerminal(null);
            case "drive_16k" -> createAndRegisterDrive(DriveTier.TIER_16K);
            case "drive_64k" -> createAndRegisterDrive(DriveTier.TIER_64K);
            case "drive_256k" -> createAndRegisterDrive(DriveTier.TIER_256K);
            case "drive_1m" -> createAndRegisterDrive(DriveTier.TIER_1M);
            default -> null;
        };
        if (stack == null) {
            sender.sendMessage(ItemFactory.text("Unknown EasyME item: " + itemId, NamedTextColor.RED));
            return;
        }
        target.getInventory().addItem(stack).values()
                .forEach(extra -> target.getWorld().dropItemNaturally(target.getLocation(), extra));
        sender.sendMessage(ItemFactory.text("Gave " + itemId + " to " + target.getName() + ".", NamedTextColor.GREEN));
    }

    private ItemStack createAndRegisterDrive(DriveTier tier) {
        String uuid = UUID.randomUUID().toString();
        networkManager.registerNewDriveAsync(uuid, tier);
        return itemFactory.createStorageDrive(tier, uuid, 0L);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("easyme.admin")) {
            return List.of();
        }
        if (args.length == 1) {
            return List.of("give", "reload", "info").stream()
                    .filter(s -> s.startsWith(args[0].toLowerCase(Locale.ROOT)))
                    .toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("give")) {
            return Bukkit.getOnlinePlayers().stream()
                    .map(Player::getName)
                    .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT)))
                    .toList();
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("give")) {
            return ITEM_IDS.stream()
                    .filter(s -> s.startsWith(args[2].toLowerCase(Locale.ROOT)))
                    .toList();
        }
        return List.of();
    }
}
