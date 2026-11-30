package dev.easyme.integration;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Optional soft-dependency bridge to FreeRPG (Minecraft_FreeRPG).
 * Uses a cached reflective handle to PlayerStats#getAllPlayerData() so EasyME compiles and runs
 * cleanly whether FreeRPG is installed or not.
 */
public final class FreeRpgHook {
    private static final String FREERPG_PLUGIN_NAME = "FreeRPG";
    private static final String PLAYER_STATS_CLASS = "mc.carlton.freerpg.core.info.player.PlayerStats";

    private final Plugin plugin;
    private final Method getAllPlayerDataMethod;

    public FreeRpgHook(Plugin plugin) {
        this.plugin = plugin;
        Method resolved = null;
        if (Bukkit.getPluginManager().isPluginEnabled(FREERPG_PLUGIN_NAME)) {
            try {
                Class<?> statsClass = Class.forName(PLAYER_STATS_CLASS);
                resolved = statsClass.getMethod("getAllPlayerData");
                plugin.getLogger().info("Hooked into FreeRPG (Building Auto-Restock unlocks at Building Lv. "
                        + requiredBuildingLevel() + ").");
            } catch (ReflectiveOperationException e) {
                plugin.getLogger().log(Level.WARNING, "FreeRPG detected, but PlayerStats API could not be hooked.", e);
            }
        }
        this.getAllPlayerDataMethod = resolved;
    }

    public boolean isAvailable() {
        return getAllPlayerDataMethod != null
                && plugin.getConfig().getBoolean("integrations.freerpg.enabled", true)
                && Bukkit.getPluginManager().isPluginEnabled(FREERPG_PLUGIN_NAME);
    }

    public int requiredBuildingLevel() {
        return Math.max(1, plugin.getConfig().getInt("integrations.freerpg.auto-restock-building-level", 100));
    }

    @SuppressWarnings("unchecked")
    public int getBuildingLevel(UUID playerUuid) {
        if (!isAvailable() || playerUuid == null) {
            return 0;
        }
        try {
            Object rawMap = getAllPlayerDataMethod.invoke(null);
            if (!(rawMap instanceof Map<?, ?> allPlayers)) {
                return 0;
            }
            Object rawSkills = allPlayers.get(playerUuid);
            if (!(rawSkills instanceof Map<?, ?> skills)) {
                return 0;
            }
            Object rawBuilding = skills.get("building");
            if (rawBuilding instanceof List<?> list && !list.isEmpty() && list.getFirst() instanceof Number lvl) {
                return lvl.intValue();
            }
        } catch (ReflectiveOperationException | ClassCastException e) {
            plugin.getLogger().log(Level.FINE, "Failed to read FreeRPG Building level for " + playerUuid, e);
        }
        return 0;
    }

    public boolean hasAutoRestockUnlocked(UUID playerUuid) {
        return isAvailable() && getBuildingLevel(playerUuid) >= requiredBuildingLevel();
    }
}
