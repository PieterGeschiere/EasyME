package dev.easyme.gui;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.UUID;

public final class MEGuiHolder implements InventoryHolder {
    public enum GuiType {
        DRIVE_BAY,
        TERMINAL,
        TRUST_MANAGER,
        GUIDE_INDEX,
        GUIDE_RECIPE
    }

    private final GuiType type;
    private final UUID networkId;
    private Inventory inventory;

    public MEGuiHolder(GuiType type, UUID networkId) {
        this.type = type;
        this.networkId = networkId;
    }

    public GuiType type() {
        return type;
    }

    public UUID networkId() {
        return networkId;
    }

    public void setInventory(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
