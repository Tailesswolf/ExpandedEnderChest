package com.expandedenderchest.gui;

import com.expandedenderchest.i18n.MessageManager;
import com.expandedenderchest.model.EnderChestData;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;

/**
 * Native 54-slot shared {@link InventoryHolder} for a player's Expanded Ender Chest.
 * <p>
 * All simultaneous viewers (the owner and any inspecting admins) share this exact native
 * {@link Inventory} instance, enabling 100% vanilla container feel (double-click, drag split,
 * hotbar 1-9 swap, offhand F swap, shift-click) with zero split-brain duplication.
 */
public final class ExpandedEnderChestHolder implements InventoryHolder {

    private final UUID ownerUuid;
    private String ownerName;
    private boolean vanillaMigrated;
    private final String titleLocaleCode;
    private final boolean adminSeeTitle;
    private final Inventory inventory;

    public ExpandedEnderChestHolder(
            @NotNull UUID ownerUuid,
            @Nullable String ownerName,
            boolean vanillaMigrated,
            @NotNull ItemStack[] initialContents,
            @NotNull String titleLocaleCode,
            boolean adminSeeTitle,
            @NotNull MessageManager messageManager
    ) {
        this.ownerUuid = Objects.requireNonNull(ownerUuid, "ownerUuid");
        this.ownerName = (ownerName != null && !ownerName.isBlank()) ? ownerName : ownerUuid.toString();
        this.vanillaMigrated = vanillaMigrated;
        this.titleLocaleCode = Objects.requireNonNull(titleLocaleCode, "titleLocaleCode");
        this.adminSeeTitle = adminSeeTitle;

        Component title = adminSeeTitle
                ? messageManager.get(
                        titleLocaleCode,
                        "gui.title.see",
                        Placeholder.unparsed("player", this.ownerName),
                        Placeholder.unparsed("owner", this.ownerName)
                )
                : messageManager.get(titleLocaleCode, "gui.title.own");

        this.inventory = Bukkit.createInventory(this, EnderChestData.SIZE, title);
        ItemStack[] safeContents = new ItemStack[EnderChestData.SIZE];
        int len = Math.min(initialContents.length, EnderChestData.SIZE);
        for (int i = 0; i < len; i++) {
            if (EnderChestData.isValidItem(initialContents[i])) {
                safeContents[i] = initialContents[i].clone();
            }
        }
        this.inventory.setContents(safeContents);
    }

    @NotNull
    public UUID getOwnerUuid() {
        return ownerUuid;
    }

    @NotNull
    public String getOwnerName() {
        return ownerName;
    }

    public void setOwnerName(@Nullable String ownerName) {
        if (ownerName != null && !ownerName.isBlank()) {
            this.ownerName = ownerName;
        }
    }

    public boolean isVanillaMigrated() {
        return vanillaMigrated;
    }

    public void setVanillaMigrated(boolean vanillaMigrated) {
        this.vanillaMigrated = vanillaMigrated;
    }

    @NotNull
    public String getTitleLocaleCode() {
        return titleLocaleCode;
    }

    public boolean isAdminSeeTitle() {
        return adminSeeTitle;
    }

    @Override
    @NotNull
    public Inventory getInventory() {
        return inventory;
    }

    @NotNull
    public ItemStack[] snapshotContents() {
        return EnderChestData.snapshotContents(inventory);
    }
}
