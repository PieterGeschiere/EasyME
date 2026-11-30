package dev.easyme.model;

import net.kyori.adventure.text.format.NamedTextColor;

import java.util.Optional;

public enum DriveTier {
    TIER_2K("2K", "2k Storage Drive", 2_048, NamedTextColor.GREEN, false),
    TIER_8K("8K", "8k Storage Drive", 8_192, NamedTextColor.GOLD, false),
    TIER_32K("32K", "32k Storage Drive", 32_768, NamedTextColor.AQUA, true),
    TIER_256K("256K", "256k Storage Drive", 262_144, NamedTextColor.LIGHT_PURPLE, true);

    private final String id;
    private final String displayName;
    private final int capacity;
    private final NamedTextColor color;
    private final boolean glint;

    DriveTier(String id, String displayName, int capacity, NamedTextColor color, boolean glint) {
        this.id = id;
        this.displayName = displayName;
        this.capacity = capacity;
        this.color = color;
        this.glint = glint;
    }

    public String id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    public int capacity() {
        return capacity;
    }

    public NamedTextColor color() {
        return color;
    }

    public boolean glint() {
        return glint;
    }

    public static Optional<DriveTier> fromId(String id) {
        if (id == null) {
            return Optional.empty();
        }
        for (DriveTier tier : values()) {
            if (tier.id.equalsIgnoreCase(id)) {
                return Optional.of(tier);
            }
        }
        // Legacy tier ID compatibility from pre-rebalance databases and items
        return switch (id.toUpperCase(java.util.Locale.ROOT)) {
            case "16K" -> Optional.of(TIER_2K);
            case "64K" -> Optional.of(TIER_8K);
            case "1M" -> Optional.of(TIER_256K);
            default -> Optional.empty();
        };
    }
}
