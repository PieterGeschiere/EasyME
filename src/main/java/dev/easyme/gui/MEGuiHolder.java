package dev.easyme.gui;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

public final class MEGuiHolder implements InventoryHolder {
    public enum GuiType {
        DRIVE_BAY,
        TERMINAL,
        TRUST_MANAGER
    }

    private final GuiType type;
    private final String networkId;
    private Inventory inventory;

    public MEGuiHolder(GuiType type, String networkId) {
        this.type = type;
        this.networkId = networkId;
    }

    public GuiType type() {
        return type;
    }

    public String networkId() {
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
