package dev.easyme.recipe;

import dev.easyme.item.ItemFactory;
import dev.easyme.model.DriveTier;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.recipe.CraftingBookCategory;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.Map;

public final class RecipeManager {
    private final Plugin plugin;
    private final ItemFactory itemFactory;

    public final NamespacedKey driveBayKey;
    public final NamespacedKey terminalKey;
    public final NamespacedKey wirelessTerminalKey;
    public final NamespacedKey drive2kKey;
    public final NamespacedKey drive8kKey;
    public final NamespacedKey drive32kKey;
    public final NamespacedKey drive256kKey;
    public final NamespacedKey rangeBoosterKey;
    public final NamespacedKey dimensionalCardKey;

    private final Map<NamespacedKey, UpgradeSpec> upgradeRecipes;

    public record UpgradeSpec(DriveTier requiredInput, DriveTier targetOutput) {
    }

    public RecipeManager(Plugin plugin, ItemFactory itemFactory) {
        this.plugin = plugin;
        this.itemFactory = itemFactory;

        this.driveBayKey = new NamespacedKey(plugin, "me_drive_bay");
        this.terminalKey = new NamespacedKey(plugin, "me_terminal");
        this.wirelessTerminalKey = new NamespacedKey(plugin, "wireless_terminal");
        this.drive2kKey = new NamespacedKey(plugin, "drive_2k");
        this.drive8kKey = new NamespacedKey(plugin, "drive_8k");
        this.drive32kKey = new NamespacedKey(plugin, "drive_32k");
        this.drive256kKey = new NamespacedKey(plugin, "drive_256k");
        this.rangeBoosterKey = new NamespacedKey(plugin, "range_booster");
        this.dimensionalCardKey = new NamespacedKey(plugin, "dimensional_card");

        this.upgradeRecipes = Map.of(
                drive8kKey, new UpgradeSpec(DriveTier.TIER_2K, DriveTier.TIER_8K),
                drive32kKey, new UpgradeSpec(DriveTier.TIER_8K, DriveTier.TIER_32K),
                drive256kKey, new UpgradeSpec(DriveTier.TIER_32K, DriveTier.TIER_256K)
        );
    }

    public UpgradeSpec getUpgradeSpec(NamespacedKey recipeKey) {
        return upgradeRecipes.get(recipeKey);
    }

    /**
     * Recipes whose result only makes sense when produced through the workbench listeners
     * (they need a per-item uuid or must carry state over from an input item).
     */
    public boolean isStatefulRecipe(NamespacedKey recipeKey) {
        return recipeKey != null
                && (drive2kKey.equals(recipeKey)
                || wirelessTerminalKey.equals(recipeKey)
                || dimensionalCardKey.equals(recipeKey)
                || upgradeRecipes.containsKey(recipeKey));
    }

    public List<NamespacedKey> allKeys() {
        return List.of(
                driveBayKey,
                terminalKey,
                wirelessTerminalKey,
                drive2kKey,
                drive8kKey,
                drive32kKey,
                drive256kKey,
                rangeBoosterKey,
                dimensionalCardKey
        );
    }

    public void registerAll() {
        registerDriveBay();
        registerTerminal();
        registerWirelessTerminal();
        registerDrive2k();
        registerDrive8k();
        registerDrive32k();
        registerDrive256k();
        registerRangeBooster();
        registerDimensionalCard();
    }

    public void unregisterAll() {
        Bukkit.removeRecipe(driveBayKey);
        Bukkit.removeRecipe(terminalKey);
        Bukkit.removeRecipe(wirelessTerminalKey);
        Bukkit.removeRecipe(drive2kKey);
        Bukkit.removeRecipe(drive8kKey);
        Bukkit.removeRecipe(drive32kKey);
        Bukkit.removeRecipe(drive256kKey);
        Bukkit.removeRecipe(rangeBoosterKey);
        Bukkit.removeRecipe(dimensionalCardKey);
    }

    private void registerDriveBay() {
        ShapedRecipe recipe = new ShapedRecipe(driveBayKey, itemFactory.createDriveBay());
        recipe.setCategory(CraftingBookCategory.REDSTONE);
        recipe.shape("IRI", "ICI", "IDI");
        recipe.setIngredient('I', Material.IRON_INGOT);
        recipe.setIngredient('R', Material.REDSTONE_BLOCK);
        recipe.setIngredient('C', Material.CHEST);
        recipe.setIngredient('D', Material.DIAMOND);
        Bukkit.addRecipe(recipe);
    }

    private void registerTerminal() {
        ShapedRecipe recipe = new ShapedRecipe(terminalKey, itemFactory.createTerminal(null));
        recipe.setCategory(CraftingBookCategory.REDSTONE);
        recipe.shape("IGI", "RTR", "IEI");
        recipe.setIngredient('I', Material.IRON_INGOT);
        recipe.setIngredient('G', Material.GLASS_PANE);
        recipe.setIngredient('R', Material.REDSTONE);
        recipe.setIngredient('T', Material.CRAFTING_TABLE);
        recipe.setIngredient('E', Material.ENDER_PEARL);
        Bukkit.addRecipe(recipe);
    }

    private void registerWirelessTerminal() {
        ShapedRecipe recipe = new ShapedRecipe(wirelessTerminalKey, itemFactory.createWirelessTerminal(null));
        recipe.setCategory(CraftingBookCategory.EQUIPMENT);
        recipe.shape(" E ", "ITI", " R ");
        recipe.setIngredient('E', Material.ENDER_EYE);
        recipe.setIngredient('I', Material.IRON_INGOT);
        recipe.setIngredient('T', ItemFactory.TERMINAL_MATERIAL);
        recipe.setIngredient('R', Material.REDSTONE_BLOCK);
        Bukkit.addRecipe(recipe);
    }

    private void registerDrive2k() {
        ShapedRecipe recipe = new ShapedRecipe(drive2kKey, itemFactory.createRecipePreviewDrive(DriveTier.TIER_2K));
        recipe.setCategory(CraftingBookCategory.MISC);
        recipe.shape("GRG", "RCR", "III");
        recipe.setIngredient('G', Material.GLASS);
        recipe.setIngredient('R', Material.REDSTONE);
        recipe.setIngredient('C', Material.CHEST);
        recipe.setIngredient('I', Material.IRON_INGOT);
        Bukkit.addRecipe(recipe);
    }

    private void registerDrive8k() {
        ShapedRecipe recipe = new ShapedRecipe(drive8kKey, itemFactory.createRecipePreviewDrive(DriveTier.TIER_8K));
        recipe.setCategory(CraftingBookCategory.MISC);
        recipe.shape("RGR", "GDG", "RGR");
        recipe.setIngredient('R', Material.REDSTONE);
        recipe.setIngredient('G', Material.GOLD_INGOT);
        recipe.setIngredient('D', ItemFactory.STORAGE_DRIVE_MATERIAL);
        Bukkit.addRecipe(recipe);
    }

    private void registerDrive32k() {
        ShapedRecipe recipe = new ShapedRecipe(drive32kKey, itemFactory.createRecipePreviewDrive(DriveTier.TIER_32K));
        recipe.setCategory(CraftingBookCategory.MISC);
        recipe.shape("LDL", "DCD", "LDL");
        recipe.setIngredient('L', Material.GLOWSTONE);
        recipe.setIngredient('D', Material.DIAMOND);
        recipe.setIngredient('C', ItemFactory.STORAGE_DRIVE_MATERIAL);
        Bukkit.addRecipe(recipe);
    }

    private void registerDrive256k() {
        ShapedRecipe recipe = new ShapedRecipe(drive256kKey, itemFactory.createRecipePreviewDrive(DriveTier.TIER_256K));
        recipe.setCategory(CraftingBookCategory.MISC);
        recipe.shape("ANA", "DCD", "ASA");
        recipe.setIngredient('A', Material.AMETHYST_SHARD);
        recipe.setIngredient('N', Material.NETHERITE_INGOT);
        recipe.setIngredient('D', Material.DIAMOND);
        recipe.setIngredient('C', ItemFactory.STORAGE_DRIVE_MATERIAL);
        recipe.setIngredient('S', Material.NETHER_STAR);
        Bukkit.addRecipe(recipe);
    }

    private void registerRangeBooster() {
        ShapedRecipe recipe = new ShapedRecipe(rangeBoosterKey, itemFactory.createRangeBooster(1));
        recipe.setCategory(CraftingBookCategory.REDSTONE);
        recipe.shape("NEN", "SBS", "NRN");
        recipe.setIngredient('N', Material.NETHERITE_SCRAP);
        recipe.setIngredient('E', Material.ENDER_EYE);
        recipe.setIngredient('S', Material.ECHO_SHARD);
        recipe.setIngredient('B', Material.DIAMOND_BLOCK);
        recipe.setIngredient('R', Material.REDSTONE_BLOCK);
        Bukkit.addRecipe(recipe);
    }

    private void registerDimensionalCard() {
        ShapedRecipe recipe = new ShapedRecipe(dimensionalCardKey, itemFactory.createDimensionalCard());
        recipe.setCategory(CraftingBookCategory.REDSTONE);
        recipe.shape("NSN", "CBC", "NSN");
        recipe.setIngredient('N', Material.NETHERITE_INGOT);
        recipe.setIngredient('S', Material.NETHER_STAR);
        recipe.setIngredient('C', Material.END_CRYSTAL);
        recipe.setIngredient('B', ItemFactory.RANGE_BOOSTER_MATERIAL);
        Bukkit.addRecipe(recipe);
    }
}
