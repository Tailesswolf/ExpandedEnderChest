package com.expandedenderchest.model;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.List;

/**
 * Utility helpers for native 54-slot vanilla {@link ItemStack} arrays, YAML serialization,
 * snapshotting, and sanitized item descriptions for audit logs.
 */
public final class EnderChestData {

    public static final int SIZE = 54;
    private static final int MAX_LOGGED_DISPLAY_NAME_LENGTH = 64;

    private EnderChestData() {
    }

    /**
     * Deep-copies all 54 slots of an {@link Inventory} into a fresh {@code ItemStack[54]} array.
     * Empty or air slots are normalized to {@code null}.
     */
    @NotNull
    public static ItemStack[] snapshotContents(@NotNull Inventory inventory) {
        ItemStack[] raw = inventory.getContents();
        ItemStack[] copy = new ItemStack[SIZE];
        int len = Math.min(raw.length, SIZE);
        for (int i = 0; i < len; i++) {
            ItemStack item = raw[i];
            if (isValidItem(item)) {
                copy[i] = item.clone();
            }
        }
        return copy;
    }

    /**
     * Serializes a 54-slot {@code ItemStack[]} array directly as a YAML list at {@code path}.
     */
    public static void serializeContentsList(
            @NotNull ItemStack[] contents,
            @NotNull ConfigurationSection target,
            @NotNull String path
    ) {
        ItemStack[] normalized = new ItemStack[SIZE];
        int len = Math.min(contents.length, SIZE);
        for (int i = 0; i < len; i++) {
            if (isValidItem(contents[i])) {
                normalized[i] = contents[i].clone();
            }
        }
        target.set(path, Arrays.asList(normalized));
    }

    /**
     * Deserializes a 54-slot {@code ItemStack[]} array from a YAML list at {@code path}.
     */
    @NotNull
    public static ItemStack[] deserializeContentsList(@NotNull ConfigurationSection source, @NotNull String path) {
        ItemStack[] result = new ItemStack[SIZE];
        List<?> list = source.getList(path);
        if (list == null) {
            return result;
        }
        int len = Math.min(list.size(), SIZE);
        for (int i = 0; i < len; i++) {
            if (list.get(i) instanceof ItemStack item && isValidItem(item)) {
                result[i] = item.clone();
            }
        }
        return result;
    }

    /**
     * Serializes only non-empty slots into a compact slot-indexed YAML section (for readable audit snapshots).
     */
    public static void serializeNonEmptySlots(@NotNull ItemStack[] contents, @NotNull ConfigurationSection target) {
        int len = Math.min(contents.length, SIZE);
        for (int i = 0; i < len; i++) {
            ItemStack item = contents[i];
            if (isValidItem(item)) {
                target.set(String.valueOf(i), item.clone());
            }
        }
    }

    public static boolean isValidItem(@Nullable ItemStack item) {
        return item != null && !item.getType().isAir() && item.getAmount() > 0;
    }

    /**
     * Produces a sanitized, length-bounded item identifier for standardized audit logs.
     */
    @NotNull
    public static String describeItem(@NotNull ItemStack item) {
        String baseName = item.getType().name();
        ItemMeta meta = item.getItemMeta();
        if (meta != null && meta.hasDisplayName()) {
            Component displayName = meta.displayName();
            if (displayName != null) {
                String plain = PlainTextComponentSerializer.plainText().serialize(displayName)
                        .replaceAll("[\\r\\n\\t\\p{Cntrl}]", " ")
                        .trim();
                if (!plain.isEmpty()) {
                    if (plain.length() > MAX_LOGGED_DISPLAY_NAME_LENGTH) {
                        plain = plain.substring(0, MAX_LOGGED_DISPLAY_NAME_LENGTH) + "...";
                    }
                    return baseName + " (\"" + plain + "\")";
                }
            }
        }
        return baseName;
    }
}
