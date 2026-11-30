package dev.easyme.recipe;

import dev.easyme.item.ItemFactory;
import dev.easyme.model.DriveTier;
import dev.easyme.network.NetworkManager;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;

import java.util.Optional;
import java.util.UUID;

public final class CraftListener implements Listener {
    private final RecipeManager recipeManager;
    private final ItemFactory itemFactory;
    private final NetworkManager networkManager;

    public CraftListener(RecipeManager recipeManager, ItemFactory itemFactory, NetworkManager networkManager) {
        this.recipeManager = recipeManager;
        this.itemFactory = itemFactory;
        this.networkManager = networkManager;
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

        // Base 16k Storage Drive craft: enforce single-craft so every drive gets a unique UUID
        if (recipeManager.drive16kKey.equals(key)) {
            if (event.isShiftClick()) {
                event.setCancelled(true);
                event.getWhoClicked().sendMessage(ItemFactory.text(
                        "Please craft Storage Drives one at a time (shift-click disabled).", NamedTextColor.RED));
                return;
            }
            String newUuid = UUID.randomUUID().toString();
            ItemStack crafted = itemFactory.createStorageDrive(DriveTier.TIER_16K, newUuid, 0L);
            event.setCurrentItem(crafted);
            networkManager.registerNewDriveAsync(newUuid, DriveTier.TIER_16K);
            return;
        }

        // Drive Upgrade craft: enforce single-craft and persist tier/capacity update asynchronously
        RecipeManager.UpgradeSpec upgrade = recipeManager.getUpgradeSpec(key);
        if (upgrade != null) {
            ItemStack[] matrix = event.getInventory().getMatrix();
            int driveSlotsCount = 0;
            for (ItemStack stack : matrix) {
                if (itemFactory.isStorageDrive(stack)) {
                    driveSlotsCount += stack.getAmount();
                }
            }
            if (event.isShiftClick() || driveSlotsCount != 1) {
                event.setCancelled(true);
                event.getWhoClicked().sendMessage(ItemFactory.text(
                        "Drive upgrades must be crafted one at a time (shift-click disabled).", NamedTextColor.RED));
                return;
            }

            ItemStack result = event.getCurrentItem();
            Optional<String> driveUuidOpt = itemFactory.getDriveUuid(result);
            if (driveUuidOpt.isEmpty()) {
                event.setCancelled(true);
                return;
            }

            String driveUuid = driveUuidOpt.get();
            networkManager.upgradeDriveAsync(driveUuid, upgrade.targetOutput());
        }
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
