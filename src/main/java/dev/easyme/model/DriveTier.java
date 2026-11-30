package dev.easyme.model;

import net.kyori.adventure.text.format.NamedTextColor;

import java.util.Optional;

public enum DriveTier {
    TIER_16K("16K", "16k Storage Drive", 16_384, NamedTextColor.GREEN, false),
    TIER_64K("64K", "64k Storage Drive", 65_536, NamedTextColor.GOLD, false),
    TIER_256K("256K", "256k Storage Drive", 262_144, NamedTextColor.AQUA, true),
    TIER_1M("1M", "1M Storage Drive", 1_048_576, NamedTextColor.LIGHT_PURPLE, true);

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
        return Optional.empty();
    }
}
