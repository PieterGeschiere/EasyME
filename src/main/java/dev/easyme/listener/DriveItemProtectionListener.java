package dev.easyme.listener;

import dev.easyme.effect.MEEffects;
import dev.easyme.item.ItemFactory;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ItemDespawnEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

/**
 * Protects dropped Storage Drives, Range Boosters and Dimensional Cards from lava, fire, cactus, explosions,
 * damage, despawn and the void, so breaking a Drive Bay in a dangerous place can never lose them.
 *
 * <p>Void: vanilla discards any entity far below the world without firing a cancellable event, so protected
 * items are tracked and lifted back to the world spawn before they reach that depth.
 */
public final class DriveItemProtectionListener implements Listener {
    private static final long RESCUE_INTERVAL_TICKS = 5L;
    /** Vanilla discards at minHeight - 64; at terminal velocity an item falls ~20 blocks per 5 ticks. */
    private static final int RESCUE_DEPTH_BELOW_MIN = 16;

    private final Plugin plugin;
    private final ItemFactory itemFactory;
    private final MEEffects effects;
    private final boolean neverDespawn;
    private final Set<Item> tracked = new HashSet<>();

    public DriveItemProtectionListener(Plugin plugin, ItemFactory itemFactory, MEEffects effects, boolean neverDespawn) {
        this.plugin = plugin;
        this.itemFactory = itemFactory;
        this.effects = effects;
        this.neverDespawn = neverDespawn;
    }

    public void startRescueTask() {
        Bukkit.getScheduler().runTaskTimer(plugin, this::rescueFromVoid, RESCUE_INTERVAL_TICKS, RESCUE_INTERVAL_TICKS);
    }

    private boolean isProtected(ItemStack stack) {
        return stack != null && (itemFactory.isStorageDrive(stack)
                || itemFactory.isRangeBooster(stack)
                || itemFactory.isDimensionalCard(stack));
    }

    private void protect(Item item) {
        item.setInvulnerable(true);
        if (neverDespawn) {
            item.setUnlimitedLifetime(true);
        }
        tracked.add(item);
    }

    private void rescueFromVoid() {
        Iterator<Item> it = tracked.iterator();
        while (it.hasNext()) {
            Item item = it.next();
            if (!item.isValid()) {
                it.remove();
                continue;
            }
            World world = item.getWorld();
            if (item.getLocation().getY() < world.getMinHeight() - RESCUE_DEPTH_BELOW_MIN) {
                Location spawn = world.getSpawnLocation();
                int y = world.getHighestBlockYAt(spawn) + 1;
                Location landing = new Location(world, spawn.getX() + 0.5, y, spawn.getZ() + 0.5);
                item.teleport(landing);
                item.setVelocity(new org.bukkit.util.Vector(0, 0, 0));
                effects.playVoidRescue(landing);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onItemSpawn(ItemSpawnEvent event) {
        Item item = event.getEntity();
        if (isProtected(item.getItemStack())) {
            protect(item);
        }
    }

    /** Items already lying in chunks (dropped before a restart) are not covered by ItemSpawnEvent. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        for (Entity entity : event.getEntities()) {
            if (entity instanceof Item item && isProtected(item.getItemStack())) {
                protect(item);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onItemDespawn(ItemDespawnEvent event) {
        if (neverDespawn && isProtected(event.getEntity().getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onItemDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Item item && isProtected(item.getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onItemCombust(EntityCombustEvent event) {
        if (event.getEntity() instanceof Item item && isProtected(item.getItemStack())) {
            event.setCancelled(true);
        }
    }
}
