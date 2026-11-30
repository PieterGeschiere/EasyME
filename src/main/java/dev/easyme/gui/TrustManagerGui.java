package dev.easyme.gui;

import dev.easyme.item.ItemFactory;
import dev.easyme.model.MENetwork;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class TrustManagerGui {
    public static final int SIZE = 54;
    public static final int MAX_DISPLAY = 45;
    public static final int SLOT_BACK = 48;
    public static final int SLOT_ADD_PLAYER = 50;

    public Inventory create(MENetwork network, List<UUID> slotIndexOut) {
        MEGuiHolder holder = new MEGuiHolder(MEGuiHolder.GuiType.TRUST_MANAGER, network.networkId());
        Inventory inv = Bukkit.createInventory(holder, SIZE,
                ItemFactory.text("ME Trust Manager", NamedTextColor.DARK_AQUA).decorate(TextDecoration.BOLD));
        holder.setInventory(inv);
        render(inv, network, slotIndexOut);
        return inv;
    }

    public void render(Inventory inv, MENetwork network, List<UUID> slotIndexOut) {
        inv.clear();
        slotIndexOut.clear();

        int slot = 0;
        for (UUID trustedUuid : network.trustedPlayers()) {
            if (slot >= MAX_DISPLAY) {
                break;
            }
            OfflinePlayer offline = Bukkit.getOfflinePlayer(trustedUuid);
            String name = offline.getName() != null ? offline.getName() : trustedUuid.toString().substring(0, 8);
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta meta = (SkullMeta) head.getItemMeta();
            meta.setOwningPlayer(offline);
            meta.displayName(ItemFactory.text(name, NamedTextColor.GREEN).decorate(TextDecoration.BOLD));
            List<Component> lore = new ArrayList<>();
            lore.add(ItemFactory.text("Trusted on this ME Network", NamedTextColor.GRAY));
            lore.add(Component.empty());
            lore.add(ItemFactory.text("Click to remove trust.", NamedTextColor.RED));
            meta.lore(lore);
            head.setItemMeta(meta);

            inv.setItem(slot++, head);
            slotIndexOut.add(trustedUuid);
        }

        ItemStack filler = DriveBayGui.createFiller();
        for (int i = 45; i < 54; i++) {
            inv.setItem(i, filler);
        }

        ItemStack back = new ItemStack(Material.ARROW);
        ItemMeta backMeta = back.getItemMeta();
        backMeta.displayName(ItemFactory.text("Back to Drive Bay", NamedTextColor.YELLOW));
        back.setItemMeta(backMeta);
        inv.setItem(SLOT_BACK, back);

        ItemStack add = new ItemStack(Material.LIME_DYE);
        ItemMeta addMeta = add.getItemMeta();
        addMeta.displayName(ItemFactory.text("Add Trusted Player", NamedTextColor.GREEN).decorate(TextDecoration.BOLD));
        addMeta.lore(List.of(
                ItemFactory.text("Click to type a player name in chat.", NamedTextColor.GRAY)
        ));
        add.setItemMeta(addMeta);
        inv.setItem(SLOT_ADD_PLAYER, add);
    }
}
