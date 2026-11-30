package dev.easyme.recipe;

import dev.easyme.effect.MEEffects;
import dev.easyme.item.ItemFactory;
import dev.easyme.model.DriveTier;
import dev.easyme.network.NetworkManager;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.block.Crafter;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;

import java.util.Optional;
import java.util.UUID;

public final class CraftListener implements Listener {
    private final RecipeManager recipeManager;
    private final ItemFactory itemFactory;
    private final NetworkManager networkManager;
    private final MEEffects effects;

    public CraftListener(RecipeManager recipeManager, ItemFactory itemFactory, NetworkManager networkManager, MEEffects effects) {
        this.recipeManager = recipeManager;
        this.itemFactory = itemFactory;
        this.networkManager = networkManager;
        this.effects = effects;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        event.getPlayer().discoverRecipes(recipeManager.allKeys());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPrepareCraft(PrepareItemCraftEvent event) {
        CraftingInventory inv = event.getInventory();
        Recipe recipe = event.getRecipe();
        ItemStack[] matrix = inv.getMatrix();

        NamespacedKey key = (recipe instanceof Keyed keyed) ? keyed.getKey() : null;

        // 1. Handle Wireless Terminal recipe: center slot MUST be an actual ME Terminal
        if (recipeManager.wirelessTerminalKey.equals(key)) {
            ItemStack center = matrix.length > 4 ? matrix[4] : null;
            if (!itemFactory.isTerminal(center) || hasUnexpectedEasyMEItem(matrix, 4)) {
                inv.setResult(null);
                return;
            }
            String linkedNetwork = itemFactory.getLinkedNetwork(center).orElse(null);
            inv.setResult(itemFactory.createWirelessTerminal(linkedNetwork));
            return;
        }

        // 1b. Handle Dimensional Card recipe: center slot MUST be an actual Wireless Range Booster
        if (recipeManager.dimensionalCardKey.equals(key)) {
            ItemStack center = matrix.length > 4 ? matrix[4] : null;
            if (!itemFactory.isRangeBooster(center) || hasUnexpectedEasyMEItem(matrix, 4)) {
                inv.setResult(null);
                return;
            }
            inv.setResult(itemFactory.createDimensionalCard());
            return;
        }

        // 2. Handle Non-Destructive Drive Upgrade recipes
        RecipeManager.UpgradeSpec upgrade = key != null ? recipeManager.getUpgradeSpec(key) : null;
        if (upgrade != null) {
            ItemStack center = matrix.length > 4 ? matrix[4] : null;
            if (center == null || center.getAmount() != 1 || hasUnexpectedEasyMEItem(matrix, 4)) {
                inv.setResult(null);
                return;
            }
            Optional<String> driveUuidOpt = itemFactory.getDriveUuid(center);
            Optional<DriveTier> inputTierOpt = itemFactory.getDriveTier(center);
            if (driveUuidOpt.isEmpty() || inputTierOpt.isEmpty() || inputTierOpt.get() != upgrade.requiredInput()) {
                inv.setResult(null);
                return;
            }

            String driveUuid = driveUuidOpt.get();
            long storedCount = networkManager.getCachedDriveStoredCount(driveUuid);

            // Clone recipe result and preserve exact me_drive_uuid with upgraded tier & lore
            ItemStack result = inv.getResult();
            if (result == null) {
                result = itemFactory.createStorageDrive(upgrade.targetOutput(), driveUuid, storedCount);
            } else {
                result = result.clone();
                itemFactory.updateDriveLore(result, upgrade.targetOutput(), driveUuid, storedCount);
            }
            inv.setResult(result);
            return;
        }

        // 3. Guard: EasyME custom items cannot be used as ingredients in any other recipe
        for (ItemStack ingredient : matrix) {
            if (itemFactory.isEasyMEItem(ingredient)) {
                inv.setResult(null);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCraftItem(CraftItemEvent event) {
        Recipe recipe = event.getRecipe();
        if (!(recipe instanceof Keyed keyed)) {
            return;
        }
        NamespacedKey key = keyed.getKey();

        // Base 16k Storage Drive craft: enforce single-craft with empty cursor so every drive gets a unique UUID
        if (recipeManager.drive16kKey.equals(key)) {
            if (!isSafeSingleCraftClick(event)) {
                event.setCancelled(true);
                event.getWhoClicked().sendMessage(ItemFactory.text(
                        "Please craft Storage Drives one at a time with an empty cursor.", NamedTextColor.RED));
                return;
            }
            String newUuid = UUID.randomUUID().toString();
            ItemStack crafted = itemFactory.createStorageDrive(DriveTier.TIER_16K, newUuid, 0L);
            event.setCurrentItem(crafted);
            return;
        }

        // Drive Upgrade craft: enforce single-craft with empty cursor and persist tier/capacity update asynchronously
        RecipeManager.UpgradeSpec upgrade = recipeManager.getUpgradeSpec(key);
        if (upgrade != null) {
            ItemStack[] matrix = event.getInventory().getMatrix();
            int driveSlotsCount = 0;
            for (ItemStack stack : matrix) {
                if (itemFactory.isStorageDrive(stack)) {
                    driveSlotsCount += stack.getAmount();
                }
            }
            if (!isSafeSingleCraftClick(event) || driveSlotsCount != 1) {
                event.setCancelled(true);
                event.getWhoClicked().sendMessage(ItemFactory.text(
                        "Drive upgrades must be crafted one at a time with an empty cursor.", NamedTextColor.RED));
                return;
            }

            ItemStack center = matrix.length > 4 ? matrix[4] : null;
            ItemStack result = event.getCurrentItem();
            Optional<String> inputUuidOpt = itemFactory.getDriveUuid(center);
            Optional<String> resultUuidOpt = itemFactory.getDriveUuid(result);
            if (inputUuidOpt.isEmpty() || resultUuidOpt.isEmpty() || !inputUuidOpt.get().equals(resultUuidOpt.get())) {
                event.setCancelled(true);
                return;
            }

        }
    }

    /**
     * Commit half of crafting. Runs at MONITOR so the DB is only touched for crafts that really consume the
     * input (a plugin cancelling the craft at HIGHEST would otherwise leave the DB upgraded while the player
     * still holds the un-upgraded drive).
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCraftItemCommit(CraftItemEvent event) {
        if (!(event.getRecipe() instanceof Keyed keyed)) {
            return;
        }
        NamespacedKey key = keyed.getKey();
        Optional<String> resultUuidOpt = itemFactory.getDriveUuid(event.getCurrentItem());
        if (resultUuidOpt.isEmpty()) {
            return;
        }
        if (recipeManager.drive16kKey.equals(key)) {
            networkManager.registerNewDriveAsync(resultUuidOpt.get(), DriveTier.TIER_16K);
            return;
        }
        RecipeManager.UpgradeSpec upgrade = recipeManager.getUpgradeSpec(key);
        if (upgrade != null) {
            networkManager.upgradeDriveAsync(resultUuidOpt.get(), upgrade.targetOutput());
            if (event.getWhoClicked() instanceof Player player) {
                effects.playDriveUpgrade(player, upgrade.targetOutput());
            }
        }
    }

    /**
     * Crafter blocks never fire PrepareItemCraftEvent/CraftItemEvent, so they bypass every guard above: they would
     * consume a Storage Drive (orphaning its stored items forever) into a uuid-less result or into a vanilla recipe
     * such as 9x Disc Fragment -> Music Disc 5. Refuse any Crafter craft that touches an EasyME item or recipe.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCrafterCraft(CrafterCraftEvent event) {
        NamespacedKey key = event.getRecipe().getKey();
        boolean ourUuidRecipe = recipeManager.isStatefulRecipe(key);
        if (ourUuidRecipe) {
            event.setCancelled(true);
            return;
        }
        if (event.getBlock().getState() instanceof Crafter crafter) {
            for (ItemStack stack : crafter.getInventory().getContents()) {
                if (itemFactory.isEasyMEItem(stack)) {
                    event.setCancelled(true);
                    return;
                }
            }
        }
    }

    private static boolean isSafeSingleCraftClick(CraftItemEvent event) {
        if (event.isShiftClick()) {
            return false;
        }
        ClickType click = event.getClick();
        if (click != ClickType.LEFT && click != ClickType.RIGHT) {
            return false;
        }
        ItemStack cursor = event.getCursor();
        return cursor == null || cursor.getType().isAir();
    }

    private boolean hasUnexpectedEasyMEItem(ItemStack[] matrix, int allowedIndex) {
        for (int i = 0; i < matrix.length; i++) {
            if (i == allowedIndex) {
                continue;
            }
            if (itemFactory.isEasyMEItem(matrix[i])) {
                return true;
            }
        }
        return false;
    }
}
