package dev.easyme.model;

public enum SortMode {
    QUANTITY_DESC("Quantity"),
    ALPHABETICAL_ASC("A–Z"),
    ITEM_TYPE("Item Type");

    private final String label;

    SortMode(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public SortMode next() {
        SortMode[] values = values();
        return values[(ordinal() + 1) % values.length];
    }
}
