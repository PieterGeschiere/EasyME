package dev.easyme.gui;

import dev.easyme.item.ItemFactory;
import dev.easyme.model.DriveTier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;

/**
 * Read-only in-game Recipe & Quick-Start Guide GUI accessible via /easyme guide or /easyme help.
 */
public final class GuideGui {
    public static final int SIZE = 27;
    public static final int ITEM_SLOT_START = 9;
    public static final int ITEM_SLOT_END = 17;
    public static final int SLOT_BACK = 18;

    private static final int[] GRID_SLOTS = {1, 2, 3, 10, 11, 12, 19, 20, 21};
    private static final int SLOT_ARROW = 14;
    private static final int SLOT_RESULT = 16;

    private final ItemFactory itemFactory;
    private final List<RecipeEntry> entries;

    public record RecipeEntry(
            String title,
            ItemStack resultPreview,
            ItemStack[] grid,
            List<String> notes
    ) {
    }

    public GuideGui(ItemFactory itemFactory) {
        this.itemFactory = itemFactory;
        this.entries = buildEntries();
    }

    public Inventory createIndex() {
        MEGuiHolder holder = new MEGuiHolder(MEGuiHolder.GuiType.GUIDE_INDEX, null);
        Inventory inv = Bukkit.createInventory(holder, SIZE,
                ItemFactory.text("EasyME Guide & Recipes", NamedTextColor.DARK_AQUA).decorate(TextDecoration.BOLD));
        holder.setInventory(inv);

        ItemStack filler = DriveBayGui.createFiller();
        for (int i = 0; i < SIZE; i++) {
            inv.setItem(i, filler);
        }

        inv.setItem(4, createOverviewBook());

        for (int i = 0; i < entries.size() && (ITEM_SLOT_START + i) <= ITEM_SLOT_END; i++) {
            RecipeEntry entry = entries.get(i);
            ItemStack icon = entry.resultPreview().clone();
            ItemMeta meta = icon.getItemMeta();
            if (meta != null) {
                List<Component> lore = meta.hasLore() && meta.lore() != null
                        ? new ArrayList<>(meta.lore())
                        : new ArrayList<>();
                lore.add(Component.empty());
                lore.add(ItemFactory.text("Click to view 3×3 crafting recipe", NamedTextColor.YELLOW));
                meta.lore(lore);
                icon.setItemMeta(meta);
            }
            inv.setItem(ITEM_SLOT_START + i, icon);
        }
        return inv;
    }

    public Inventory createRecipeView(int entryIndex) {
        if (entryIndex < 0 || entryIndex >= entries.size()) {
            return createIndex();
        }
        RecipeEntry entry = entries.get(entryIndex);
        MEGuiHolder holder = new MEGuiHolder(MEGuiHolder.GuiType.GUIDE_RECIPE, null);
        Inventory inv = Bukkit.createInventory(holder, SIZE,
                ItemFactory.text("Recipe: " + entry.title(), NamedTextColor.DARK_AQUA).decorate(TextDecoration.BOLD));
        holder.setInventory(inv);

        ItemStack filler = DriveBayGui.createFiller();
        for (int i = 0; i < SIZE; i++) {
            inv.setItem(i, filler);
        }

        for (int i = 0; i < 9; i++) {
            inv.setItem(GRID_SLOTS[i], entry.grid()[i]);
        }

        ItemStack craftIcon = new ItemStack(Material.CRAFTING_TABLE);
        ItemMeta craftMeta = craftIcon.getItemMeta();
        craftMeta.displayName(ItemFactory.text("Shaped 3×3 Recipe", NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
        List<Component> craftLore = new ArrayList<>();
        for (String note : entry.notes()) {
            craftLore.add(ItemFactory.text(note, NamedTextColor.GRAY));
        }
        craftMeta.lore(craftLore);
        craftIcon.setItemMeta(craftMeta);
        inv.setItem(SLOT_ARROW, craftIcon);

        inv.setItem(SLOT_RESULT, entry.resultPreview().clone());

        ItemStack back = new ItemStack(Material.ARROW);
        ItemMeta backMeta = back.getItemMeta();
        backMeta.displayName(ItemFactory.text("Back to Guide", NamedTextColor.YELLOW));
        back.setItemMeta(backMeta);
        inv.setItem(SLOT_BACK, back);

        return inv;
    }

    public int entryCount() {
        return entries.size();
    }

    private ItemStack createOverviewBook() {
        ItemStack book = new ItemStack(Material.KNOWLEDGE_BOOK);
        ItemMeta meta = book.getItemMeta();
        meta.displayName(ItemFactory.text("How to Use EasyME", NamedTextColor.AQUA).decorate(TextDecoration.BOLD));
        meta.lore(List.of(
                ItemFactory.text("1. Place an ME Drive Bay & insert Storage Drives.", NamedTextColor.GRAY),
                ItemFactory.text("2. Shift-right-click the Drive Bay with a", NamedTextColor.GRAY),
                ItemFactory.text("   Terminal or Wireless Terminal to link it.", NamedTextColor.GRAY),
                ItemFactory.text("3. Upgrade drives in a crafting table without", NamedTextColor.GRAY),
                ItemFactory.text("   losing any stored items!", NamedTextColor.GREEN),
                Component.empty(),
                ItemFactory.text("Terminal Search Prefixes:", NamedTextColor.YELLOW),
                ItemFactory.text("  #enchant   $lore   @material", NamedTextColor.AQUA)
        ));
        book.setItemMeta(meta);
        return book;
    }

    private List<RecipeEntry> buildEntries() {
        ItemStack iron = new ItemStack(Material.IRON_INGOT);
        ItemStack redstone = new ItemStack(Material.REDSTONE);
        ItemStack redstoneBlock = new ItemStack(Material.REDSTONE_BLOCK);
        ItemStack chest = new ItemStack(Material.CHEST);
        ItemStack diamond = new ItemStack(Material.DIAMOND);
        ItemStack diamondBlock = new ItemStack(Material.DIAMOND_BLOCK);
        ItemStack glass = new ItemStack(Material.GLASS);
        ItemStack glassPane = new ItemStack(Material.GLASS_PANE);
        ItemStack craftingTable = new ItemStack(Material.CRAFTING_TABLE);
        ItemStack enderPearl = new ItemStack(Material.ENDER_PEARL);
        ItemStack eyeOfEnder = new ItemStack(Material.ENDER_EYE);
        ItemStack gold = new ItemStack(Material.GOLD_INGOT);
        ItemStack glowstone = new ItemStack(Material.GLOWSTONE);
        ItemStack amethyst = new ItemStack(Material.AMETHYST_SHARD);
        ItemStack netherite = new ItemStack(Material.NETHERITE_INGOT);
        ItemStack netheriteScrap = new ItemStack(Material.NETHERITE_SCRAP);
        ItemStack netherStar = new ItemStack(Material.NETHER_STAR);
        ItemStack echoShard = new ItemStack(Material.ECHO_SHARD);
        ItemStack endCrystal = new ItemStack(Material.END_CRYSTAL);

        ItemStack driveBay = itemFactory.createDriveBay();
        ItemStack terminal = itemFactory.createTerminal(null);
        ItemStack wirelessTerminal = itemFactory.createWirelessTerminal(null);
        ItemStack drive16k = itemFactory.createRecipePreviewDrive(DriveTier.TIER_16K);
        ItemStack drive64k = itemFactory.createRecipePreviewDrive(DriveTier.TIER_64K);
        ItemStack drive256k = itemFactory.createRecipePreviewDrive(DriveTier.TIER_256K);
        ItemStack drive1m = itemFactory.createRecipePreviewDrive(DriveTier.TIER_1M);
        ItemStack rangeBooster = itemFactory.createRangeBooster(1);
        ItemStack dimensionalCard = itemFactory.createDimensionalCard();

        return List.of(
                new RecipeEntry("ME Drive Bay", driveBay, new ItemStack[]{
                        iron, redstoneBlock, iron,
                        iron, chest, iron,
                        iron, diamond, iron
                }, List.of("Holds up to 9 Storage Drives", "and Wireless Upgrades.")),

                new RecipeEntry("ME Terminal", terminal, new ItemStack[]{
                        iron, glassPane, iron,
                        redstone, craftingTable, redstone,
                        iron, enderPearl, iron
                }, List.of("Shift-right-click a Drive Bay", "to link before placing.")),

                new RecipeEntry("Wireless ME Terminal", wirelessTerminal, new ItemStack[]{
                        null, eyeOfEnder, null,
                        iron, terminal, iron,
                        null, redstoneBlock, null
                }, List.of("Center slot requires a crafted", "ME Terminal (keeps link if linked).")),

                new RecipeEntry("16k Storage Drive", drive16k, new ItemStack[]{
                        glass, redstone, glass,
                        redstone, chest, redstone,
                        iron, iron, iron
                }, List.of("Stores 16,384 items (256 stacks).", "Craft one at a time.")),

                new RecipeEntry("64k Storage Drive", drive64k, new ItemStack[]{
                        redstone, gold, redstone,
                        gold, drive16k, gold,
                        redstone, gold, redstone
                }, List.of("Upgrades a 16k Drive to 65,536 items.", "Preserves all stored items!")),

                new RecipeEntry("256k Storage Drive", drive256k, new ItemStack[]{
                        glowstone, diamond, glowstone,
                        diamond, drive64k, diamond,
                        glowstone, diamond, glowstone
                }, List.of("Upgrades a 64k Drive to 262,144 items.", "Preserves all stored items!")),

                new RecipeEntry("1M Storage Drive", drive1m, new ItemStack[]{
                        amethyst, netherite, amethyst,
                        diamond, drive256k, diamond,
                        amethyst, netherStar, amethyst
                }, List.of("Upgrades a 256k Drive to 1,048,576 items.", "Preserves all stored items!")),

                new RecipeEntry("Wireless Range Booster", rangeBooster, new ItemStack[]{
                        netheriteScrap, eyeOfEnder, netheriteScrap,
                        echoShard, diamondBlock, echoShard,
                        netheriteScrap, redstoneBlock, netheriteScrap
                }, List.of("+64 blocks wireless range each.", "Stack up to 16 in a Drive Bay.")),

                new RecipeEntry("Dimensional Wireless Card", dimensionalCard, new ItemStack[]{
                        netherite, netherStar, netherite,
                        endCrystal, rangeBooster, endCrystal,
                        netherite, netherStar, netherite
                }, List.of("Center slot requires a Wireless", "Range Booster. Unlocks cross-dimension."))
        );
    }
}
