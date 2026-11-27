package com.expandedenderchest.storage;

import com.expandedenderchest.gui.ExpandedEnderChestHolder;
import com.expandedenderchest.i18n.MessageManager;
import com.expandedenderchest.model.EnderChestData;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Manages loading, atomic 27-slot vanilla migration, live shared holder caching,
 * and crash-safe {@code .tmp} atomic persistence for {@code plugins/ExpandedEnderChest/playerdata/<UUID>.yml}.
 */
public final class EnderChestManager {

    private final JavaPlugin plugin;
    private final File playerDataDir;
    private final Map<UUID, ExpandedEnderChestHolder> activeHolders = new HashMap<>();

    public EnderChestManager(@NotNull JavaPlugin plugin) {
        this.plugin = plugin;
        this.playerDataDir = new File(plugin.getDataFolder(), "playerdata");
        if (!playerDataDir.exists() && !playerDataDir.mkdirs()) {
            plugin.getLogger().warning("Failed to create playerdata directory: " + playerDataDir.getAbsolutePath());
        }
    }

    /**
     * Returns the live shared native 54-slot {@link ExpandedEnderChestHolder} for {@code ownerUuid},
     * loading from disk and atomically migrating vanilla ender chest items if needed.
     */
    @NotNull
    public ExpandedEnderChestHolder getOrLoadHolder(
            @NotNull UUID ownerUuid,
            @Nullable String ownerName,
            @NotNull String titleLocaleCode,
            boolean adminSeeTitle,
            @NotNull MessageManager messageManager
    ) {
        ExpandedEnderChestHolder existing = activeHolders.get(ownerUuid);
        if (existing != null) {
            if (ownerName != null && !ownerName.isBlank()) {
                existing.setOwnerName(ownerName);
            }
            Player onlineOwner = Bukkit.getPlayer(ownerUuid);
            if (onlineOwner != null && !existing.isVanillaMigrated()) {
                migrateVanillaIntoLiveInventory(onlineOwner, existing);
            }
            return existing;
        }

        LoadedChest loaded = loadOrCreateContents(ownerUuid, ownerName);
        ExpandedEnderChestHolder holder = new ExpandedEnderChestHolder(
                ownerUuid,
                loaded.ownerName(),
                loaded.vanillaMigrated(),
                loaded.contents(),
                titleLocaleCode,
                adminSeeTitle,
                messageManager
        );
        activeHolders.put(ownerUuid, holder);
        return holder;
    }

    /**
     * Atomically replaces the cached holder for {@code oldHolder.getOwnerUuid()} with a freshly
     * localized holder containing the exact same live {@code ItemStack[54]} contents (used when
     * refreshing window title on {@code PlayerLocaleChangeEvent}).
     */
    @Nullable
    public ExpandedEnderChestHolder replaceHolderForLocaleRefresh(
            @NotNull ExpandedEnderChestHolder oldHolder,
            @NotNull String newLocaleCode,
            @NotNull MessageManager messageManager
    ) {
        UUID ownerUuid = oldHolder.getOwnerUuid();
        if (activeHolders.get(ownerUuid) != oldHolder) {
            return null;
        }

        ItemStack[] liveContents = oldHolder.snapshotContents();
        ExpandedEnderChestHolder replacement = new ExpandedEnderChestHolder(
                ownerUuid,
                oldHolder.getOwnerName(),
                oldHolder.isVanillaMigrated(),
                liveContents,
                newLocaleCode,
                oldHolder.isAdminSeeTitle(),
                messageManager
        );
        activeHolders.put(ownerUuid, replacement);
        return replacement;
    }

    public boolean isActiveHolder(@NotNull ExpandedEnderChestHolder holder) {
        return activeHolders.get(holder.getOwnerUuid()) == holder;
    }

    @Nullable
    public ExpandedEnderChestHolder getActiveHolder(@NotNull UUID ownerUuid) {
        return activeHolders.get(ownerUuid);
    }

    @NotNull
    public Map<UUID, ExpandedEnderChestHolder> getActiveHoldersSnapshot() {
        return new HashMap<>(activeHolders);
    }

    /**
     * Saves the live contents of {@code closingHolder} and evicts it from memory if
     * {@code remainingViewers <= 0} AND the cached instance matches {@code closingHolder}.
     */
    public void saveAndCleanupIfUnused(@NotNull ExpandedEnderChestHolder closingHolder, int remainingViewers) {
        UUID ownerUuid = closingHolder.getOwnerUuid();
        if (activeHolders.get(ownerUuid) != closingHolder) {
            return;
        }
        saveHolder(closingHolder);
        if (remainingViewers <= 0) {
            activeHolders.remove(ownerUuid, closingHolder);
        }
    }

    public void saveHolder(@NotNull ExpandedEnderChestHolder holder) {
        saveRaw(holder.getOwnerUuid(), holder.getOwnerName(), holder.isVanillaMigrated(), holder.snapshotContents());
    }

    /**
     * Saves all currently loaded Ender Chests (called on plugin disable).
     */
    public void saveAll() {
        for (ExpandedEnderChestHolder holder : activeHolders.values()) {
            saveHolder(holder);
        }
        activeHolders.clear();
    }

    @NotNull
    public File getPlayerFile(@NotNull UUID ownerUuid) {
        return new File(playerDataDir, ownerUuid + ".yml");
    }

    // -------------------------------------------------------------------------
    // Loading, Atomic Vanilla Migration & Crash-Safe Persistence
    // -------------------------------------------------------------------------

    @NotNull
    private LoadedChest loadOrCreateContents(@NotNull UUID ownerUuid, @Nullable String ownerName) {
        File file = getPlayerFile(ownerUuid);
        Player onlineOwner = Bukkit.getPlayer(ownerUuid);
        String resolvedName = onlineOwner != null
                ? onlineOwner.getName()
                : (ownerName != null && !ownerName.isBlank() ? ownerName : ownerUuid.toString());

        if (!file.exists()) {
            if (onlineOwner != null) {
                // Atomic first-open migration:
                // 1. Snapshot vanilla 27-slot ender chest
                // 2. Immediately clear player.getEnderChest()
                // 3. Immediately create & save playerdata/<UUID>.yml (vanilla-migrated: true)
                // 4. Load snapshotted items into 54-slot array and save
                ItemStack[] vanillaSnapshot = snapshotVanillaEnderChest(onlineOwner);
                onlineOwner.getEnderChest().clear();

                ItemStack[] emptyInitial = new ItemStack[EnderChestData.SIZE];
                saveRaw(ownerUuid, onlineOwner.getName(), true, emptyInitial);

                ItemStack[] migratedContents = new ItemStack[EnderChestData.SIZE];
                boolean hadItems = false;
                for (int i = 0; i < vanillaSnapshot.length && i < EnderChestData.SIZE; i++) {
                    if (EnderChestData.isValidItem(vanillaSnapshot[i])) {
                        migratedContents[i] = vanillaSnapshot[i];
                        hadItems = true;
                    }
                }
                if (hadItems) {
                    saveRaw(ownerUuid, onlineOwner.getName(), true, migratedContents);
                    plugin.getLogger().info("Migrated vanilla Ender Chest for " + onlineOwner.getName()
                            + " (" + ownerUuid + ").");
                }
                return new LoadedChest(onlineOwner.getName(), true, migratedContents);
            } else {
                // Offline player who has not opened their expanded ender chest yet
                ItemStack[] empty = new ItemStack[EnderChestData.SIZE];
                saveRaw(ownerUuid, resolvedName, false, empty);
                return new LoadedChest(resolvedName, false, empty);
            }
        }

        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        String storedName = yaml.getString("owner-name", resolvedName);
        String finalName = (onlineOwner != null) ? onlineOwner.getName()
                : (ownerName != null && !ownerName.isBlank() ? ownerName : storedName);
        boolean migrated = yaml.getBoolean("vanilla-migrated", true);
        ItemStack[] contents = EnderChestData.deserializeContentsList(yaml, "contents");

        if (onlineOwner != null && !migrated) {
            ItemStack[] vanillaSnapshot = snapshotVanillaEnderChest(onlineOwner);
            onlineOwner.getEnderChest().clear();
            saveRaw(ownerUuid, finalName, true, contents);

            boolean hadItems = mergeItemsIntoArray(contents, vanillaSnapshot);
            if (hadItems) {
                saveRaw(ownerUuid, finalName, true, contents);
                plugin.getLogger().info("Migrated vanilla Ender Chest for " + onlineOwner.getName()
                        + " (" + ownerUuid + ").");
            }
            migrated = true;
        }

        return new LoadedChest(finalName, migrated, contents);
    }

    private void migrateVanillaIntoLiveInventory(@NotNull Player onlineOwner, @NotNull ExpandedEnderChestHolder holder) {
        ItemStack[] vanillaSnapshot = snapshotVanillaEnderChest(onlineOwner);
        onlineOwner.getEnderChest().clear();
        holder.setOwnerName(onlineOwner.getName());
        holder.setVanillaMigrated(true);
        saveHolder(holder);

        boolean hadItems = false;
        Inventory liveInv = holder.getInventory();
        for (ItemStack item : vanillaSnapshot) {
            if (EnderChestData.isValidItem(item)) {
                hadItems = true;
                Map<Integer, ItemStack> overflow = liveInv.addItem(item);
                if (!overflow.isEmpty()) {
                    // Preserve any overflow safely in player's inventory or drop at feet if full
                    for (ItemStack leftover : overflow.values()) {
                        Map<Integer, ItemStack> dropOverflow = onlineOwner.getInventory().addItem(leftover);
                        dropOverflow.values().forEach(d -> onlineOwner.getWorld().dropItemNaturally(onlineOwner.getLocation(), d));
                    }
                }
            }
        }
        if (hadItems) {
            saveHolder(holder);
            plugin.getLogger().info("Migrated vanilla Ender Chest for " + onlineOwner.getName()
                    + " (" + onlineOwner.getUniqueId() + ").");
        }
    }

    @NotNull
    private static ItemStack[] snapshotVanillaEnderChest(@NotNull Player owner) {
        ItemStack[] raw = owner.getEnderChest().getContents();
        ItemStack[] copy = new ItemStack[raw.length];
        for (int i = 0; i < raw.length; i++) {
            if (EnderChestData.isValidItem(raw[i])) {
                copy[i] = raw[i].clone();
            }
        }
        return copy;
    }

    private static boolean mergeItemsIntoArray(@NotNull ItemStack[] target, @NotNull ItemStack[] incoming) {
        boolean hadItems = false;
        for (ItemStack item : incoming) {
            if (!EnderChestData.isValidItem(item)) {
                continue;
            }
            hadItems = true;
            ItemStack toPlace = item.clone();
            int maxStack = Math.max(1, toPlace.getMaxStackSize());

            // Merge into existing partial stacks first
            if (maxStack > 1) {
                for (int i = 0; i < target.length && toPlace.getAmount() > 0; i++) {
                    ItemStack existing = target[i];
                    if (EnderChestData.isValidItem(existing)
                            && existing.isSimilar(toPlace)
                            && existing.getAmount() < maxStack) {
                        int add = Math.min(toPlace.getAmount(), maxStack - existing.getAmount());
                        existing.setAmount(existing.getAmount() + add);
                        toPlace.setAmount(toPlace.getAmount() - add);
                    }
                }
            }

            // Place remainder into empty slots
            for (int i = 0; i < target.length && toPlace.getAmount() > 0; i++) {
                if (!EnderChestData.isValidItem(target[i])) {
                    int add = Math.min(toPlace.getAmount(), maxStack);
                    ItemStack placed = toPlace.clone();
                    placed.setAmount(add);
                    target[i] = placed;
                    toPlace.setAmount(toPlace.getAmount() - add);
                }
            }
        }
        return hadItems;
    }

    private void saveRaw(
            @NotNull UUID ownerUuid,
            @NotNull String ownerName,
            boolean vanillaMigrated,
            @NotNull ItemStack[] contents
    ) {
        if (!playerDataDir.exists() && !playerDataDir.mkdirs()) {
            plugin.getLogger().severe("Could not create playerdata directory for saving " + ownerUuid);
            return;
        }

        File targetFile = getPlayerFile(ownerUuid);
        File tempFile = new File(playerDataDir, ownerUuid + ".yml.tmp");

        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("owner-uuid", ownerUuid.toString());
        yaml.set("owner-name", ownerName);
        yaml.set("vanilla-migrated", vanillaMigrated);
        EnderChestData.serializeContentsList(contents, yaml, "contents");

        try {
            yaml.save(tempFile);
            Path src = tempFile.toPath();
            Path dst = targetFile.toPath();
            try {
                Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            plugin.getLogger().log(Level.SEVERE, "Failed to save ExpandedEnderChest data for " + ownerUuid, ex);
            try {
                Files.deleteIfExists(tempFile.toPath());
            } catch (IOException ignored) {
                // Best-effort cleanup
            }
        }
    }

    private record LoadedChest(@NotNull String ownerName, boolean vanillaMigrated, @NotNull ItemStack[] contents) {}
}
