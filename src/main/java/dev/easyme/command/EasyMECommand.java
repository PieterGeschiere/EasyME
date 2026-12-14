package dev.easyme.command;

import dev.easyme.EasyMEPlugin;
import dev.easyme.db.DatabaseException;
import dev.easyme.db.DatabaseManager;
import dev.easyme.gui.GuiManager;
import dev.easyme.item.ItemFactory;
import dev.easyme.model.DriveTier;
import dev.easyme.network.NetworkManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

public final class EasyMECommand implements CommandExecutor, TabCompleter {
    private static final List<String> ITEM_IDS = List.of(
            "drive_bay", "terminal", "wireless_terminal",
            "drive_2k", "drive_8k", "drive_32k", "drive_256k",
            "range_booster", "dimensional_card"
    );
    private static final int MAX_LIST_RESULTS = 20;

    private final EasyMEPlugin plugin;
    private final ItemFactory itemFactory;
    private final NetworkManager networkManager;
    private final GuiManager guiManager;

    public EasyMECommand(
            EasyMEPlugin plugin,
            ItemFactory itemFactory,
            NetworkManager networkManager,
            GuiManager guiManager
    ) {
        this.plugin = plugin;
        this.itemFactory = itemFactory;
        this.networkManager = networkManager;
        this.guiManager = guiManager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            if (sender instanceof Player player && sender.hasPermission("easyme.use")) {
                guiManager.openGuide(player);
                return true;
            }
            sender.sendMessage(ItemFactory.text("Usage: /easyme <guide|help|give|drives|recover|reload|info>", NamedTextColor.YELLOW));
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("guide") || sub.equals("help")) {
            if (!sender.hasPermission("easyme.use")) {
                sender.sendMessage(ItemFactory.text("You do not have permission to use EasyME.", NamedTextColor.RED));
                return true;
            }
            if (!(sender instanceof Player player)) {
                sender.sendMessage(ItemFactory.text("Only players can open the EasyME Guide GUI.", NamedTextColor.YELLOW));
                return true;
            }
            guiManager.openGuide(player);
            return true;
        }

        if (!sender.hasPermission("easyme.admin")) {
            sender.sendMessage(ItemFactory.text("You do not have permission to use this command. Try /easyme guide.", NamedTextColor.RED));
            return true;
        }

        switch (sub) {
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
            case "drives" -> handleDrivesList(sender, args);
            case "recover" -> handleRecover(sender, args);
            default -> sender.sendMessage(ItemFactory.text(
                    "Unknown subcommand. Usage: /easyme <guide|help|give|drives|recover|reload|info>", NamedTextColor.RED));
        }
        return true;
    }

    private void handleGive(CommandSender sender, String[] args) {
        if (args.length < 3) {
            sender.sendMessage(ItemFactory.text(
                    "Usage: /easyme give <player> <drive_bay|terminal|wireless_terminal|drive_2k|drive_8k|drive_32k|drive_256k|range_booster|dimensional_card>",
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
            case "drive_2k" -> createAndRegisterDrive(DriveTier.TIER_2K);
            case "drive_8k" -> createAndRegisterDrive(DriveTier.TIER_8K);
            case "drive_32k" -> createAndRegisterDrive(DriveTier.TIER_32K);
            case "drive_256k" -> createAndRegisterDrive(DriveTier.TIER_256K);
            case "range_booster" -> itemFactory.createRangeBooster(1);
            case "dimensional_card" -> itemFactory.createDimensionalCard();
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

    private void handleDrivesList(CommandSender sender, String[] args) {
        boolean showAll = args.length >= 2 && args[1].equalsIgnoreCase("all");
        List<DatabaseManager.DriveSummary> drives;
        try {
            drives = networkManager.listDrives(!showAll);
        } catch (DatabaseException e) {
            sender.sendMessage(ItemFactory.text("[EasyME] Database error while listing drives.", NamedTextColor.RED));
            return;
        }

        if (drives.isEmpty()) {
            sender.sendMessage(ItemFactory.text(
                    showAll ? "[EasyME] No storage drives found in the database."
                            : "[EasyME] No unmounted/orphaned storage drives found. Use '/easyme drives all' to list all.",
                    NamedTextColor.YELLOW));
            return;
        }

        String header = showAll ? "All Storage Drives" : "Unmounted / Orphaned Storage Drives";
        sender.sendMessage(ItemFactory.text("[EasyME] " + header + " (" + drives.size() + "):", NamedTextColor.AQUA));

        int shown = Math.min(drives.size(), MAX_LIST_RESULTS);
        for (int i = 0; i < shown; i++) {
            DatabaseManager.DriveSummary d = drives.get(i);
            String shortId = d.driveUuid().length() >= 8 ? d.driveUuid().substring(0, 8) : d.driveUuid();
            String status = d.isMounted()
                    ? "Mounted (net " + (d.networkId().length() >= 8 ? d.networkId().substring(0, 8) : d.networkId())
                            + " slot " + d.slotIndex() + ")"
                    : "Unmounted";
            NamedTextColor statusColor = d.isMounted() ? NamedTextColor.GREEN : NamedTextColor.YELLOW;

            String suggestCmd = "/easyme recover " + shortId + (d.isMounted() ? " --force" : "");
            Component line = Component.text(" - ", NamedTextColor.DARK_GRAY)
                    .append(Component.text(shortId, d.tier().color())
                            .hoverEvent(HoverEvent.showText(Component.text(
                                    "UUID: " + d.driveUuid() + "\nClick to prepare recovery command", NamedTextColor.GRAY)))
                            .clickEvent(ClickEvent.suggestCommand(suggestCmd)))
                    .append(Component.text(" [" + d.tier().id() + "] ", NamedTextColor.GRAY))
                    .append(Component.text(ItemFactory.formatNumber(d.storedItems())
                            + " / " + ItemFactory.formatNumber(d.capacity()) + " items ", NamedTextColor.WHITE))
                    .append(Component.text("[" + status + "]", statusColor));
            sender.sendMessage(line);
        }
        if (drives.size() > shown) {
            sender.sendMessage(ItemFactory.text(
                    "... and " + (drives.size() - shown) + " more drives.", NamedTextColor.GRAY));
        }
    }

    private void handleRecover(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(ItemFactory.text(
                    "Usage: /easyme recover <drive_uuid_or_prefix> [player] [--force]", NamedTextColor.YELLOW));
            return;
        }

        String prefix = args[1];
        boolean force = false;
        String targetPlayerName = null;
        for (int i = 2; i < args.length; i++) {
            if (args[i].equalsIgnoreCase("--force")) {
                force = true;
            } else if (targetPlayerName == null) {
                targetPlayerName = args[i];
            }
        }

        Player target;
        if (targetPlayerName != null) {
            target = Bukkit.getPlayerExact(targetPlayerName);
            if (target == null) {
                sender.sendMessage(ItemFactory.text("Player not found: " + targetPlayerName, NamedTextColor.RED));
                return;
            }
        } else if (sender instanceof Player p) {
            target = p;
        } else {
            sender.sendMessage(ItemFactory.text("Console must specify a target player: /easyme recover <uuid> <player>", NamedTextColor.RED));
            return;
        }

        List<DatabaseManager.DriveSummary> matches;
        try {
            matches = networkManager.findDrivesByPrefix(prefix);
        } catch (DatabaseException e) {
            sender.sendMessage(ItemFactory.text("[EasyME] Database error while looking up drive.", NamedTextColor.RED));
            return;
        }

        if (matches.isEmpty()) {
            sender.sendMessage(ItemFactory.text("[EasyME] No storage drive found matching '" + prefix + "'.", NamedTextColor.RED));
            return;
        }
        if (matches.size() > 1) {
            sender.sendMessage(ItemFactory.text(
                    "[EasyME] Ambiguous prefix '" + prefix + "' matches " + matches.size()
                            + " drives. Please provide more characters.", NamedTextColor.RED));
            return;
        }

        DatabaseManager.DriveSummary drive = matches.getFirst();
        if (drive.isMounted()) {
            if (!force) {
                String netShort = drive.networkId().length() >= 8 ? drive.networkId().substring(0, 8) : drive.networkId();
                sender.sendMessage(ItemFactory.text(
                        "[EasyME] Drive " + drive.driveUuid().substring(0, 8)
                                + " is currently mounted in network " + netShort + " (slot " + drive.slotIndex()
                                + "). Remove it from the bay first, or pass --force to detach and recover it.",
                        NamedTextColor.RED));
                return;
            }
            Optional<UUID> detachedFrom = networkManager.forceDetachDrive(drive.driveUuid());
            detachedFrom.ifPresent(guiManager::refreshNetwork);
        }

        long storedCount = networkManager.getCachedDriveStoredCount(drive.driveUuid());
        if (storedCount == 0L && drive.storedItems() > 0L) {
            storedCount = drive.storedItems();
        }
        ItemStack recovered = itemFactory.createStorageDrive(drive.tier(), drive.driveUuid(), storedCount);
        target.getInventory().addItem(recovered).values()
                .forEach(extra -> target.getWorld().dropItemNaturally(target.getLocation(), extra));

        String shortId = drive.driveUuid().length() >= 8 ? drive.driveUuid().substring(0, 8) : drive.driveUuid();
        sender.sendMessage(ItemFactory.text(
                "[EasyME] Recovered " + drive.tier().displayName() + " (" + shortId + ", "
                        + ItemFactory.formatNumber(storedCount) + " items) to " + target.getName() + ".",
                NamedTextColor.GREEN));
        plugin.getLogger().info("Admin " + sender.getName() + " recovered Storage Drive " + drive.driveUuid()
                + " (" + drive.tier().id() + ", " + storedCount + " items, force=" + force + ") to " + target.getName());
    }

    private ItemStack createAndRegisterDrive(DriveTier tier) {
        String uuid = UUID.randomUUID().toString();
        networkManager.registerNewDriveAsync(uuid, tier);
        return itemFactory.createStorageDrive(tier, uuid, 0L);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        boolean isAdmin = sender.hasPermission("easyme.admin");
        if (!isAdmin && !sender.hasPermission("easyme.use")) {
            return List.of();
        }
        if (args.length == 1) {
            List<String> subs = isAdmin
                    ? List.of("guide", "help", "give", "drives", "recover", "reload", "info")
                    : List.of("guide", "help");
            return subs.stream()
                    .filter(s -> s.startsWith(args[0].toLowerCase(Locale.ROOT)))
                    .toList();
        }
        if (!isAdmin) {
            return List.of();
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2) {
            return switch (sub) {
                case "give" -> Bukkit.getOnlinePlayers().stream()
                        .map(Player::getName)
                        .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT)))
                        .toList();
                case "drives" -> List.of("orphaned", "all").stream()
                        .filter(s -> s.startsWith(args[1].toLowerCase(Locale.ROOT)))
                        .toList();
                default -> List.of();
            };
        }
        if (args.length == 3) {
            if (sub.equals("give")) {
                return ITEM_IDS.stream()
                        .filter(s -> s.startsWith(args[2].toLowerCase(Locale.ROOT)))
                        .toList();
            }
            if (sub.equals("recover")) {
                List<String> completions = new ArrayList<>();
                Bukkit.getOnlinePlayers().forEach(p -> completions.add(p.getName()));
                completions.add("--force");
                return completions.stream()
                        .filter(s -> s.toLowerCase(Locale.ROOT).startsWith(args[2].toLowerCase(Locale.ROOT)))
                        .toList();
            }
        }
        if (args.length == 4 && sub.equals("recover")) {
            return List.of("--force").stream()
                    .filter(s -> s.startsWith(args[3].toLowerCase(Locale.ROOT)))
                    .toList();
        }
        return List.of();
    }
}
