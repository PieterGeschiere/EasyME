package dev.easyme;

import dev.easyme.command.EasyMECommand;
import dev.easyme.db.DatabaseManager;
import dev.easyme.effect.MEEffects;
import dev.easyme.gui.GuiManager;
import dev.easyme.integration.FreeRpgHook;
import dev.easyme.item.ItemFactory;
import dev.easyme.item.MEKeys;
import dev.easyme.listener.AutoRestockListener;
import dev.easyme.listener.BlockListener;
import dev.easyme.listener.DriveItemProtectionListener;
import dev.easyme.network.NetworkManager;
import dev.easyme.recipe.CraftListener;
import dev.easyme.recipe.RecipeManager;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

public final class EasyMEPlugin extends JavaPlugin {
    private DatabaseManager databaseManager;
    private NetworkManager networkManager;
    private RecipeManager recipeManager;
    private MEEffects effects;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        MEKeys keys = new MEKeys(this);
        ItemFactory itemFactory = new ItemFactory(keys);
        this.effects = new MEEffects(this);
        FreeRpgHook freeRpgHook = new FreeRpgHook(this);

        this.databaseManager = new DatabaseManager(getDataFolder(), getConfig(), getLogger());
        this.networkManager = new NetworkManager(this, databaseManager, keys, itemFactory);
        GuiManager guiManager = new GuiManager(this, networkManager, itemFactory, effects);

        this.recipeManager = new RecipeManager(this, itemFactory);
        this.recipeManager.registerAll();
        getServer().getOnlinePlayers().forEach(p -> p.discoverRecipes(this.recipeManager.allKeys()));

        PluginManager pm = getServer().getPluginManager();
        pm.registerEvents(guiManager, this);
        pm.registerEvents(new CraftListener(recipeManager, itemFactory, networkManager, effects), this);
        pm.registerEvents(new BlockListener(this, networkManager, itemFactory, guiManager, effects), this);
        DriveItemProtectionListener itemProtection = new DriveItemProtectionListener(
                this, itemFactory, effects, getConfig().getBoolean("protection.dropped-items-never-despawn", true));
        pm.registerEvents(itemProtection, this);
        itemProtection.startRescueTask();
        pm.registerEvents(new AutoRestockListener(this, freeRpgHook, networkManager, itemFactory, guiManager, effects), this);

        PluginCommand cmd = getCommand("easyme");
        if (cmd != null) {
            EasyMECommand executor = new EasyMECommand(this, itemFactory, networkManager, guiManager);
            cmd.setExecutor(executor);
            cmd.setTabCompleter(executor);
        }

        int flushInterval = getConfig().getInt("persistence.flush-interval-seconds", 5);
        networkManager.startFlushTask(flushInterval);
        effects.startAmbientTask(networkManager::getDriveBayAmbientInfos);

        getLogger().info("EasyME enabled successfully (Database: "
                + getConfig().getString("database.type", "sqlite") + ").");
    }

    @Override
    public void onDisable() {
        if (effects != null) {
            effects.stopAmbientTask();
        }
        if (recipeManager != null) {
            recipeManager.unregisterAll();
        }
        if (networkManager != null) {
            networkManager.shutdownAndFlushSync();
        }
        if (databaseManager != null) {
            databaseManager.close();
        }
        getLogger().info("EasyME disabled cleanly.");
    }
}
