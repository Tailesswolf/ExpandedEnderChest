package com.expandedenderchest.permission;

import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Manages tiered admin permissions backed by {@code config.yml}.
 */
public final class AdminPermissionManager {

    public static final String ADMIN_PERMISSION_NODE = "expandedenderchest.admin";

    private final JavaPlugin plugin;
    private final Map<UUID, AdminEntry> authorizedAdmins = new LinkedHashMap<>();

    public AdminPermissionManager(@NotNull JavaPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        authorizedAdmins.clear();
        ConfigurationSection section = plugin.getConfig().getConfigurationSection("admins");
        if (section == null) {
            return;
        }

        for (String key : section.getKeys(false)) {
            UUID uuid;
            try {
                uuid = UUID.fromString(key);
            } catch (IllegalArgumentException ignored) {
                plugin.getLogger().warning("Ignoring invalid UUID in config.yml admins section: " + key);
                continue;
            }
            String name = section.getString(key + ".name", key);
            String levelRaw = section.getString(key + ".level", "READONLY");
            AccessLevel level = AccessLevel.parse(levelRaw).orElse(AccessLevel.READONLY);
            authorizedAdmins.put(uuid, new AdminEntry(uuid, name, level));
        }
    }

    public void grant(@NotNull UUID uuid, @NotNull String name, @NotNull AccessLevel level) {
        authorizedAdmins.put(uuid, new AdminEntry(uuid, name, level));
        String basePath = "admins." + uuid;
        plugin.getConfig().set(basePath + ".name", name);
        plugin.getConfig().set(basePath + ".level", level.name());
        plugin.saveConfig();
    }

    public boolean revoke(@NotNull UUID uuid) {
        AdminEntry removed = authorizedAdmins.remove(uuid);
        if (removed == null) {
            return false;
        }
        plugin.getConfig().set("admins." + uuid, null);
        plugin.saveConfig();
        return true;
    }

    @Nullable
    public AccessLevel getConfiguredLevel(@NotNull UUID uuid) {
        AdminEntry entry = authorizedAdmins.get(uuid);
        return entry != null ? entry.level() : null;
    }

    @NotNull
    public List<AdminEntry> getAllAdmins() {
        List<AdminEntry> list = new ArrayList<>(authorizedAdmins.values());
        list.sort(Comparator.comparing(AdminEntry::name, String.CASE_INSENSITIVE_ORDER));
        return list;
    }

    @NotNull
    public Optional<AdminEntry> findByName(@NotNull String name) {
        for (AdminEntry entry : authorizedAdmins.values()) {
            if (entry.name().equalsIgnoreCase(name)) {
                return Optional.of(entry);
            }
        }
        return Optional.empty();
    }

    /**
     * Updates the stored display name for a configured admin when they join or run commands.
     */
    public void updateKnownNameIfPresent(@NotNull UUID uuid, @NotNull String latestName) {
        AdminEntry entry = authorizedAdmins.get(uuid);
        if (entry != null && !entry.name().equals(latestName)) {
            grant(uuid, latestName, entry.level());
        }
    }

    /**
     * Checks whether the sender is a server OP or the console.
     */
    public boolean isOpOrConsole(@NotNull CommandSender sender) {
        return sender instanceof ConsoleCommandSender || sender.isOp();
    }

    /**
     * Checks whether the given player can execute {@code /ec see <player>}.
     */
    public boolean canUseSeeCommand(@NotNull Player player) {
        return getEffectiveLevelForOthers(player) != null;
    }

    /**
     * Resolves a player's effective access level when inspecting SOMEONE ELSE'S ender chest.
     * OP or {@code expandedenderchest.admin} always gets {@link AccessLevel#EDIT};
     * otherwise falls back to {@code config.yml}.
     */
    @Nullable
    public AccessLevel getEffectiveLevelForOthers(@NotNull Player player) {
        if (player.isOp() || player.hasPermission(ADMIN_PERMISSION_NODE)) {
            return AccessLevel.EDIT;
        }
        return getConfiguredLevel(player.getUniqueId());
    }

    /**
     * Dynamically determines on every click/drag event whether {@code actor} is still allowed to
     * view {@code ownerUuid}'s Expanded Ender Chest.
     * <p>
     * The chest owner ALWAYS has view rights to their own chest. If an admin's permission is
     * revoked while viewing someone else's chest, this immediately returns {@code false}.
     */
    public boolean canViewChest(@NotNull Player actor, @NotNull UUID ownerUuid) {
        if (actor.getUniqueId().equals(ownerUuid)) {
            return true;
        }
        return getEffectiveLevelForOthers(actor) != null;
    }

    /**
     * Dynamically determines on every click/drag event whether {@code actor} is allowed to modify
     * {@code ownerUuid}'s Expanded Ender Chest.
     * <p>
     * The chest owner ALWAYS has edit rights to their own chest, regardless of their admin entry.
     */
    public boolean canEditChest(@NotNull Player actor, @NotNull UUID ownerUuid) {
        if (actor.getUniqueId().equals(ownerUuid)) {
            return true;
        }
        return getEffectiveLevelForOthers(actor) == AccessLevel.EDIT;
    }

    public record AdminEntry(@NotNull UUID uuid, @NotNull String name, @NotNull AccessLevel level) {}
}
