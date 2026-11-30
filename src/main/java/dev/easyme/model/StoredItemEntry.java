package dev.easyme.model;

import dev.easyme.item.SearchIndex;
import org.bukkit.inventory.ItemStack;

import java.util.Arrays;

public final class StoredItemEntry {
    private final String itemHash;
    private final byte[] itemData;
    private final ItemStack prototype;
    private final SearchIndex searchIndex;
    private long amount;

    public StoredItemEntry(String itemHash, byte[] itemData, ItemStack prototype, long amount) {
        this.itemHash = itemHash;
        this.itemData = Arrays.copyOf(itemData, itemData.length);
        this.prototype = prototype.clone();
        this.prototype.setAmount(1);
        this.searchIndex = SearchIndex.fromItemStack(this.prototype);
        this.amount = amount;
    }

    public String itemHash() {
        return itemHash;
    }

    public byte[] itemData() {
        return Arrays.copyOf(itemData, itemData.length);
    }

    public ItemStack prototypeCopy() {
        return prototype.clone();
    }

    public SearchIndex searchIndex() {
        return searchIndex;
    }

    public long amount() {
        return amount;
    }

    public void addAmount(long delta) {
        this.amount += delta;
    }

    public void setAmount(long amount) {
        this.amount = amount;
    }
}
