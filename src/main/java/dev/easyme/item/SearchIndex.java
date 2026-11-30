package dev.easyme.item;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.inventory.meta.trim.ArmorTrim;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionType;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Precomputed, immutable lowercase search index built once per StoredItemEntry.
 * Supports multi-word AND matching and field prefixes (#enchant, $lore, @material).
 */
public final class SearchIndex {
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    private final String fullIndex;
    private final String enchantIndex;
    private final String loreIndex;
    private final String materialIndex;
    private final String plainDisplayName;

    public SearchIndex(String fullIndex, String enchantIndex, String loreIndex, String materialIndex, String plainDisplayName) {
        this.fullIndex = fullIndex.toLowerCase(Locale.ROOT);
        this.enchantIndex = enchantIndex.toLowerCase(Locale.ROOT);
        this.loreIndex = loreIndex.toLowerCase(Locale.ROOT);
        this.materialIndex = materialIndex.toLowerCase(Locale.ROOT);
        this.plainDisplayName = plainDisplayName;
    }

    public static SearchIndex fromItemStack(ItemStack stack) {
        String matKey = stack.getType().key().value().toLowerCase(Locale.ROOT);
        String matReadable = matKey.replace('_', ' ');

        StringBuilder materialSb = new StringBuilder(matKey).append(' ').append(matReadable);
        StringBuilder enchantSb = new StringBuilder();
        StringBuilder loreSb = new StringBuilder();
        StringBuilder extraSb = new StringBuilder();

        String displayName = matReadable;
        ItemMeta meta = stack.hasItemMeta() ? stack.getItemMeta() : null;
        if (meta != null) {
            // Display name
            if (meta.hasDisplayName() && meta.displayName() != null) {
                String plain = PLAIN.serialize(meta.displayName());
                if (!plain.isBlank()) {
                    displayName = plain;
                    extraSb.append(plain).append(' ');
                }
            }

            // Lore lines
            List<Component> lore = meta.lore();
            if (lore != null) {
                for (Component line : lore) {
                    if (line != null) {
                        loreSb.append(PLAIN.serialize(line)).append(' ');
                    }
                }
            }

            // Applied enchantments
            appendEnchants(enchantSb, meta.getEnchants());

            // Stored enchantments (Enchanted Books)
            if (meta instanceof EnchantmentStorageMeta storageMeta) {
                appendEnchants(enchantSb, storageMeta.getStoredEnchants());
            }

            // Potion base type & custom effects
            if (meta instanceof PotionMeta potionMeta) {
                PotionType baseType = potionMeta.getBasePotionType();
                if (baseType != null) {
                    String pKey = baseType.key().value();
                    extraSb.append(pKey).append(' ').append(pKey.replace('_', ' ')).append(' ');
                }
                for (PotionEffect effect : potionMeta.getCustomEffects()) {
                    String eKey = effect.getType().key().value();
                    extraSb.append(eKey).append(' ').append(eKey.replace('_', ' ')).append(' ');
                }
            }

            // Smithing armor trims
            if (meta instanceof ArmorMeta armorMeta && armorMeta.hasTrim()) {
                ArmorTrim trim = armorMeta.getTrim();
                if (trim != null) {
                    NamespacedKey patKey = RegistryAccess.registryAccess()
                            .getRegistry(RegistryKey.TRIM_PATTERN).getKey(trim.getPattern());
                    NamespacedKey matKeyTrim = RegistryAccess.registryAccess()
                            .getRegistry(RegistryKey.TRIM_MATERIAL).getKey(trim.getMaterial());
                    if (patKey != null) {
                        String pat = patKey.getKey();
                        extraSb.append(pat).append(' ').append(pat.replace('_', ' ')).append(' ');
                    }
                    if (matKeyTrim != null) {
                        String mat = matKeyTrim.getKey();
                        extraSb.append(mat).append(' ').append(mat.replace('_', ' ')).append(' ');
                    }
                }
            }
        }

        String materialStr = materialSb.toString();
        String enchantStr = enchantSb.toString();
        String loreStr = loreSb.toString();
        String fullStr = materialStr + " " + extraSb + " " + loreStr + " " + enchantStr;

        return new SearchIndex(fullStr, enchantStr, loreStr, materialStr, displayName);
    }

    private static void appendEnchants(StringBuilder sb, Map<Enchantment, Integer> enchants) {
        for (Map.Entry<Enchantment, Integer> entry : enchants.entrySet()) {
            String key = entry.getKey().key().value();
            int level = entry.getValue();
            sb.append(key).append(' ')
                    .append(key.replace('_', ' ')).append(' ')
                    .append(key).append(' ').append(level).append(' ');
        }
    }

    public String fullIndex() {
        return fullIndex;
    }

    public String plainDisplayName() {
        return plainDisplayName;
    }

    /**
     * Multi-word AND matching with prefix support (#enchant, $lore, @material).
     */
    public boolean matches(String query) {
        if (query == null || query.isBlank()) {
            return true;
        }
        String[] tokens = query.trim().toLowerCase(Locale.ROOT).split("\\s+");
        for (String token : tokens) {
            if (token.isEmpty()) {
                continue;
            }
            char prefix = token.charAt(0);
            if (prefix == '#' && token.length() > 1) {
                if (!enchantIndex.contains(token.substring(1))) {
                    return false;
                }
            } else if (prefix == '$' && token.length() > 1) {
                if (!loreIndex.contains(token.substring(1))) {
                    return false;
                }
            } else if (prefix == '@' && token.length() > 1) {
                if (!materialIndex.contains(token.substring(1))) {
                    return false;
                }
            } else {
                if (!fullIndex.contains(token)) {
                    return false;
                }
            }
        }
        return true;
    }
}
