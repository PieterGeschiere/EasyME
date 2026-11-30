package dev.easyme.item;

import org.bukkit.inventory.ItemStack;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class ItemHasher {
    private static final HexFormat HEX = HexFormat.of();

    private ItemHasher() {
    }

    public record SerializedItem(String hash, byte[] bytes, ItemStack singleCopy) {
    }

    public static SerializedItem serialize(ItemStack stack) {
        ItemStack single = stack.clone();
        single.setAmount(1);
        byte[] bytes = single.serializeAsBytes();
        String hash = sha256(bytes);
        return new SerializedItem(hash, bytes, single);
    }

    public static String sha256(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HEX.formatHex(digest.digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    public static ItemStack deserialize(byte[] data) {
        ItemStack stack = ItemStack.deserializeBytes(data);
        stack.setAmount(1);
        return stack;
    }
}
