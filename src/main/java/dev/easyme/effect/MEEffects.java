package dev.easyme.effect;

import dev.easyme.model.DriveTier;
import dev.easyme.network.NetworkManager;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.List;
import java.util.function.Supplier;

/**
 * Centralized, non-intrusive sound effects and lightweight particle animations for EasyME.
 * Every effect is fire-and-forget and never delays or blocks GUI interactions.
 */
public final class MEEffects {
    private static final Particle.DustOptions CYAN_DUST =
            new Particle.DustOptions(Color.fromRGB(0x00, 0xE5, 0xFF), 0.75f);
    private static final Particle.DustOptions AQUA_DUST =
            new Particle.DustOptions(Color.fromRGB(0x55, 0xFF, 0xFF), 0.85f);
    private static final Particle.DustOptions PURPLE_DUST =
            new Particle.DustOptions(Color.fromRGB(0xC0, 0x6C, 0xFF), 0.8f);
    private static final double AMBIENT_VIEW_RANGE_SQ = 24.0 * 24.0;

    private final Plugin plugin;
    private BukkitTask ambientTask;
    private long ambientPulseCount;

    public MEEffects(Plugin plugin) {
        this.plugin = plugin;
    }

    private boolean soundsEnabled() {
        return plugin.getConfig().getBoolean("effects.sounds", true);
    }

    private boolean particlesEnabled() {
        return plugin.getConfig().getBoolean("effects.particles", true);
    }

    private boolean ambientParticlesEnabled() {
        return plugin.getConfig().getBoolean("effects.ambient-particles", true);
    }

    public void startAmbientTask(Supplier<List<NetworkManager.DriveBayAmbientInfo>> baySupplier) {
        stopAmbientTask();
        this.ambientTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!particlesEnabled() || !ambientParticlesEnabled() || Bukkit.getOnlinePlayers().isEmpty()) {
                return;
            }
            ambientPulseCount++;
            double angle = (ambientPulseCount % 16) * (Math.PI / 8.0);
            for (NetworkManager.DriveBayAmbientInfo bay : baySupplier.get()) {
                World world = Bukkit.getWorld(bay.worldName());
                if (world == null || !world.isChunkLoaded(bay.x() >> 4, bay.z() >> 4)) {
                    continue;
                }
                double cx = bay.x() + 0.5;
                double cy = bay.y() + 0.5;
                double cz = bay.z() + 0.5;
                if (!hasNearbyPlayer(world, cx, cy, cz)) {
                    continue;
                }
                Particle.DustOptions dust = bay.hasDimensionalCard() ? PURPLE_DUST : CYAN_DUST;
                Location orbit = new Location(world,
                        cx + Math.cos(angle) * 0.62,
                        cy + 0.15 + Math.sin(angle * 2.0) * 0.18,
                        cz + Math.sin(angle) * 0.62);
                world.spawnParticle(Particle.DUST, orbit, 1, 0, 0, 0, 0, dust);

                if (bay.hasDimensionalCard()) {
                    world.spawnParticle(Particle.REVERSE_PORTAL, cx, cy + 0.55, cz, 2, 0.25, 0.15, 0.25, 0.02);
                } else if (bay.hasRangeBoosters()) {
                    world.spawnParticle(Particle.END_ROD, cx, cy + 0.6, cz, 1, 0.22, 0.12, 0.22, 0.008);
                } else if ((ambientPulseCount & 1L) == 0L) {
                    world.spawnParticle(Particle.ELECTRIC_SPARK, cx, cy + 0.55, cz, 1, 0.28, 0.18, 0.28, 0.01);
                }
            }
        }, 20L, 20L);
    }

    public void stopAmbientTask() {
        if (ambientTask != null) {
            ambientTask.cancel();
            ambientTask = null;
        }
    }

    private static boolean hasNearbyPlayer(World world, double x, double y, double z) {
        for (Player p : world.getPlayers()) {
            Location loc = p.getLocation();
            double dx = loc.getX() - x;
            double dy = loc.getY() - y;
            double dz = loc.getZ() - z;
            if ((dx * dx) + (dy * dy) + (dz * dz) <= AMBIENT_VIEW_RANGE_SQ) {
                return true;
            }
        }
        return false;
    }

    private void playSound(Player player, Sound sound, float volume, float pitch) {
        if (soundsEnabled() && player != null && player.isOnline()) {
            player.playSound(player.getLocation(), sound, volume, pitch);
        }
    }

    // -------------------------------------------------------------------------
    // Block & Linking Effects
    // -------------------------------------------------------------------------

    public void playDriveBayPlaced(Player player, Location blockLoc) {
        playSound(player, Sound.BLOCK_BEACON_ACTIVATE, 0.55f, 1.4f);
        if (!particlesEnabled() || blockLoc.getWorld() == null) {
            return;
        }
        Location center = blockLoc.clone().add(0.5, 0.5, 0.5);
        spawnRing(center, 0.65, 12, CYAN_DUST);
        center.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, center, 8, 0.35, 0.35, 0.35, 0.02);
    }

    public void playDriveBayBroken(Player player, Location blockLoc) {
        playSound(player, Sound.BLOCK_BEACON_DEACTIVATE, 0.55f, 1.2f);
        if (!particlesEnabled() || blockLoc.getWorld() == null) {
            return;
        }
        Location center = blockLoc.clone().add(0.5, 0.5, 0.5);
        center.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, center, 10, 0.3, 0.3, 0.3, 0.04);
        center.getWorld().spawnParticle(Particle.SMOKE, center, 6, 0.25, 0.25, 0.25, 0.02);
    }

    public void playTerminalConnected(Player player, Location terminalBlockLoc, Location driveBayLoc) {
        playSound(player, Sound.BLOCK_NOTE_BLOCK_CHIME, 0.55f, 1.5f);
        if (!particlesEnabled() || terminalBlockLoc.getWorld() == null) {
            return;
        }
        Location start = terminalBlockLoc.clone().add(0.5, 0.5, 0.5);
        start.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, start, 8, 0.3, 0.3, 0.3, 0.02);

        if (driveBayLoc != null && driveBayLoc.getWorld() != null
                && driveBayLoc.getWorld().equals(terminalBlockLoc.getWorld())) {
            playConnectionBeam(start, driveBayLoc.clone().add(0.5, 0.5, 0.5));
        }
    }

    public void playLinked(Player player, Location driveBayBlockLoc, boolean wireless) {
        playSound(player, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.65f, wireless ? 1.6f : 1.35f);
        playSound(player, Sound.BLOCK_ENCHANTMENT_TABLE_USE, 0.45f, 1.6f);
        if (!particlesEnabled() || driveBayBlockLoc.getWorld() == null) {
            return;
        }
        Particle.DustOptions dust = wireless ? PURPLE_DUST : CYAN_DUST;
        Location base = driveBayBlockLoc.clone().add(0.5, 0.1, 0.5);
        // Smooth 8-tick rising spiral around the Drive Bay
        for (int tick = 0; tick < 8; tick++) {
            final int step = tick;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                World world = base.getWorld();
                if (world == null) {
                    return;
                }
                double angle = step * (Math.PI / 2.5);
                double y = step * 0.14;
                double radius = 0.65;
                Location p1 = base.clone().add(Math.cos(angle) * radius, y, Math.sin(angle) * radius);
                Location p2 = base.clone().add(Math.cos(angle + Math.PI) * radius, y, Math.sin(angle + Math.PI) * radius);
                world.spawnParticle(Particle.DUST, p1, 1, 0, 0, 0, 0, dust);
                world.spawnParticle(Particle.DUST, p2, 1, 0, 0, 0, 0, dust);
                if (step == 7) {
                    world.spawnParticle(Particle.ELECTRIC_SPARK, base.clone().add(0, 1.0, 0), 8, 0.25, 0.15, 0.25, 0.03);
                }
            }, tick);
        }
    }

    private void playConnectionBeam(Location from, Location to) {
        Vector dir = to.toVector().subtract(from.toVector());
        double dist = dir.length();
        if (dist < 0.5) {
            return;
        }
        double visualDist = Math.min(dist, 16.0);
        Vector stepVec = dir.normalize().multiply(visualDist / 6.0);
        for (int i = 1; i <= 6; i++) {
            final int step = i;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                World world = from.getWorld();
                if (world == null) {
                    return;
                }
                Location point = from.clone().add(stepVec.clone().multiply(step));
                world.spawnParticle(Particle.DUST, point, 2, 0.04, 0.04, 0.04, 0, CYAN_DUST);
                world.spawnParticle(Particle.ELECTRIC_SPARK, point, 1, 0.02, 0.02, 0.02, 0.01);
            }, i);
        }
    }

    // -------------------------------------------------------------------------
    // Drive Upgrade Animation
    // -------------------------------------------------------------------------

    public void playDriveUpgrade(Player player, DriveTier newTier) {
        playSound(player, Sound.ENTITY_PLAYER_LEVELUP, 0.45f, 1.45f);
        playSound(player, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 0.45f, 1.5f);
        if (!particlesEnabled() || player == null || !player.isOnline()) {
            return;
        }
        Color tierColor = switch (newTier) {
            case TIER_2K -> Color.fromRGB(0x55, 0xFF, 0x55);
            case TIER_8K -> Color.fromRGB(0xFF, 0xAA, 0x00);
            case TIER_32K -> Color.fromRGB(0x55, 0xFF, 0xFF);
            case TIER_256K -> Color.fromRGB(0xFF, 0x55, 0xFF);
        };
        Particle.DustOptions dust = new Particle.DustOptions(tierColor, 0.85f);
        Location center = player.getLocation().add(0, 1.1, 0);
        spawnRing(center, 0.8, 12, dust);
        center.getWorld().spawnParticle(Particle.END_ROD, center, 8, 0.4, 0.3, 0.4, 0.04);
    }

    // -------------------------------------------------------------------------
    // GUI & Terminal Audio Feedback (Subtle & Snappy)
    // -------------------------------------------------------------------------

    public void playOpenDriveBay(Player player) {
        playSound(player, Sound.BLOCK_BARREL_OPEN, 0.45f, 1.35f);
    }

    public void playOpenTerminal(Player player, boolean wireless) {
        if (wireless) {
            playSound(player, Sound.ENTITY_ENDERMAN_TELEPORT, 0.3f, 1.85f);
            playSound(player, Sound.BLOCK_BEACON_POWER_SELECT, 0.35f, 1.6f);
            if (particlesEnabled() && player.isOnline()) {
                Location waist = player.getLocation().add(0, 1.0, 0);
                spawnRing(waist, 0.65, 10, PURPLE_DUST);
            }
        } else {
            playSound(player, Sound.UI_BUTTON_CLICK, 0.35f, 1.3f);
            playSound(player, Sound.BLOCK_BEACON_POWER_SELECT, 0.3f, 1.75f);
        }
    }

    public void playDriveInsert(Player player, Location driveBayLoc) {
        playSound(player, Sound.BLOCK_IRON_TRAPDOOR_CLOSE, 0.55f, 1.35f);
        playSound(player, Sound.BLOCK_NOTE_BLOCK_PLING, 0.3f, 1.6f);
        if (particlesEnabled() && driveBayLoc != null && driveBayLoc.getWorld() != null) {
            driveBayLoc.getWorld().spawnParticle(
                    Particle.ELECTRIC_SPARK, driveBayLoc.clone().add(0.5, 0.6, 0.5), 6, 0.3, 0.25, 0.3, 0.02);
        }
    }

    public void playRangeBoosterInstall(Player player, Location driveBayLoc) {
        playSound(player, Sound.BLOCK_BEACON_POWER_SELECT, 0.5f, 1.55f);
        playSound(player, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.55f, 1.45f);
        if (!particlesEnabled() || driveBayLoc == null || driveBayLoc.getWorld() == null) {
            return;
        }
        Location center = driveBayLoc.clone().add(0.5, 0.6, 0.5);
        for (int tick = 0; tick < 6; tick++) {
            final int step = tick;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                World world = center.getWorld();
                if (world == null) {
                    return;
                }
                double radius = 0.5 + (step * 0.14);
                spawnRing(center, radius, 12, AQUA_DUST);
                if (step == 5) {
                    world.spawnParticle(Particle.END_ROD, center, 6, 0.3, 0.2, 0.3, 0.03);
                }
            }, tick);
        }
    }

    public void playDimensionalCardInstall(Player player, Location driveBayLoc) {
        playSound(player, Sound.BLOCK_END_PORTAL_FRAME_FILL, 0.65f, 1.2f);
        playSound(player, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 0.6f, 1.35f);
        playSound(player, Sound.BLOCK_BEACON_ACTIVATE, 0.4f, 1.8f);
        if (!particlesEnabled() || driveBayLoc == null || driveBayLoc.getWorld() == null) {
            return;
        }
        Location base = driveBayLoc.clone().add(0.5, 0.15, 0.5);
        for (int tick = 0; tick < 10; tick++) {
            final int step = tick;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                World world = base.getWorld();
                if (world == null) {
                    return;
                }
                double angle = step * (Math.PI / 2.2);
                double y = step * 0.13;
                double radius = 0.72 - (step * 0.03);
                Location p1 = base.clone().add(Math.cos(angle) * radius, y, Math.sin(angle) * radius);
                Location p2 = base.clone().add(Math.cos(angle + Math.PI) * radius, y, Math.sin(angle + Math.PI) * radius);
                world.spawnParticle(Particle.DUST, p1, 1, 0, 0, 0, 0, PURPLE_DUST);
                world.spawnParticle(Particle.DUST, p2, 1, 0, 0, 0, 0, PURPLE_DUST);
                world.spawnParticle(Particle.REVERSE_PORTAL, base.clone().add(0, y, 0), 3, 0.2, 0.1, 0.2, 0.04);
                if (step == 9) {
                    Location crown = base.clone().add(0, 1.15, 0);
                    spawnRing(crown, 0.65, 14, PURPLE_DUST);
                    world.spawnParticle(Particle.END_ROD, crown, 10, 0.3, 0.2, 0.3, 0.05);
                }
            }, tick);
        }
    }

    public void playAutoRestockToggle(Player player, boolean enabled) {
        if (enabled) {
            playSound(player, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.5f, 1.65f);
            playSound(player, Sound.UI_CARTOGRAPHY_TABLE_TAKE_RESULT, 0.4f, 1.4f);
            if (particlesEnabled() && player != null && player.isOnline()) {
                spawnRing(player.getLocation().add(0, 1.0, 0), 0.65, 10, AQUA_DUST);
            }
        } else {
            playSound(player, Sound.UI_BUTTON_CLICK, 0.4f, 0.85f);
            playSound(player, Sound.BLOCK_BEACON_DEACTIVATE, 0.25f, 1.6f);
        }
    }

    public void playAutoRestock(Player player, Location placedBlockLoc) {
        playSound(player, Sound.ENTITY_ENDERMAN_TELEPORT, 0.22f, 1.95f);
        playSound(player, Sound.ENTITY_ITEM_PICKUP, 0.35f, 1.25f);
        if (!particlesEnabled() || player == null || !player.isOnline()) {
            return;
        }
        if (placedBlockLoc != null && placedBlockLoc.getWorld() != null) {
            Location center = placedBlockLoc.clone().add(0.5, 0.5, 0.5);
            center.getWorld().spawnParticle(Particle.DUST, center, 3, 0.25, 0.25, 0.25, 0, AQUA_DUST);
            center.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, center, 3, 0.25, 0.25, 0.25, 0.02);
        }
        Location handPos = player.getLocation().add(0, 1.1, 0);
        handPos.getWorld().spawnParticle(Particle.DUST, handPos, 2, 0.2, 0.15, 0.2, 0, PURPLE_DUST);
    }

    public void playVoidRescue(Location landingLoc) {
        if (landingLoc == null || landingLoc.getWorld() == null) {
            return;
        }
        World world = landingLoc.getWorld();
        if (soundsEnabled()) {
            world.playSound(landingLoc, Sound.ENTITY_ENDERMAN_TELEPORT, 0.6f, 1.35f);
            world.playSound(landingLoc, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.6f, 1.6f);
        }
        if (particlesEnabled()) {
            Location center = landingLoc.clone().add(0, 0.4, 0);
            spawnRing(center, 0.75, 12, PURPLE_DUST);
            world.spawnParticle(Particle.REVERSE_PORTAL, center, 12, 0.3, 0.3, 0.3, 0.05);
            world.spawnParticle(Particle.END_ROD, center, 6, 0.25, 0.25, 0.25, 0.04);
        }
    }

    public void playDriveRemove(Player player) {
        playSound(player, Sound.BLOCK_IRON_TRAPDOOR_OPEN, 0.55f, 1.15f);
    }

    public void playDeposit(Player player) {
        playSound(player, Sound.ENTITY_ITEM_PICKUP, 0.35f, 1.35f);
    }

    public void playWithdraw(Player player) {
        playSound(player, Sound.ENTITY_ITEM_PICKUP, 0.35f, 0.95f);
    }

    public void playQuickDump(Player player) {
        if (!soundsEnabled() || player == null || !player.isOnline()) {
            return;
        }
        float[] pitches = {1.1f, 1.35f, 1.6f};
        for (int i = 0; i < pitches.length; i++) {
            final float pitch = pitches[i];
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline()) {
                    player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.35f, pitch);
                }
            }, i * 2L);
        }
    }

    public void playScroll(Player player, boolean up) {
        playSound(player, Sound.UI_BUTTON_CLICK, 0.35f, up ? 1.25f : 0.95f);
    }

    public void playSortCycle(Player player) {
        playSound(player, Sound.UI_BUTTON_CLICK, 0.4f, 1.45f);
    }

    public void playSearchApplied(Player player) {
        playSound(player, Sound.UI_CARTOGRAPHY_TABLE_TAKE_RESULT, 0.45f, 1.35f);
    }

    public void playSearchCleared(Player player) {
        playSound(player, Sound.UI_BUTTON_CLICK, 0.35f, 0.85f);
    }

    public void playError(Player player) {
        playSound(player, Sound.ENTITY_VILLAGER_NO, 0.35f, 1.2f);
    }

    private static void spawnRing(Location center, double radius, int points, Particle.DustOptions dust) {
        World world = center.getWorld();
        if (world == null) {
            return;
        }
        for (int i = 0; i < points; i++) {
            double angle = (2.0 * Math.PI * i) / points;
            Location pt = center.clone().add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
            world.spawnParticle(Particle.DUST, pt, 1, 0, 0, 0, 0, dust);
        }
    }
}
