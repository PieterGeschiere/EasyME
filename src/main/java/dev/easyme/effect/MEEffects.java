package dev.easyme.effect;

import dev.easyme.model.DriveTier;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;

/**
 * Centralized, non-intrusive sound effects and lightweight particle animations for EasyME.
 * Every effect is fire-and-forget and never delays or blocks GUI interactions.
 */
public final class MEEffects {
    private static final Particle.DustOptions CYAN_DUST =
            new Particle.DustOptions(Color.fromRGB(0x00, 0xE5, 0xFF), 0.75f);
    private static final Particle.DustOptions PURPLE_DUST =
            new Particle.DustOptions(Color.fromRGB(0xC0, 0x6C, 0xFF), 0.8f);

    private final Plugin plugin;

    public MEEffects(Plugin plugin) {
        this.plugin = plugin;
    }

    private boolean soundsEnabled() {
        return plugin.getConfig().getBoolean("effects.sounds", true);
    }

    private boolean particlesEnabled() {
        return plugin.getConfig().getBoolean("effects.particles", true);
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
            case TIER_16K -> Color.fromRGB(0x55, 0xFF, 0x55);
            case TIER_64K -> Color.fromRGB(0xFF, 0xAA, 0x00);
            case TIER_256K -> Color.fromRGB(0x55, 0xFF, 0xFF);
            case TIER_1M -> Color.fromRGB(0xFF, 0x55, 0xFF);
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

    public void playTrustAdded(Player player) {
        playSound(player, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.45f, 1.5f);
    }

    public void playTrustRemoved(Player player) {
        playSound(player, Sound.BLOCK_NOTE_BLOCK_BASS, 0.4f, 0.9f);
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
