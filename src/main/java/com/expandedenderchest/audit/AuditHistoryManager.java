package com.expandedenderchest.audit;

import com.expandedenderchest.gui.ExpandedEnderChestHolder;
import com.expandedenderchest.model.EnderChestData;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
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
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Manages active admin audit sessions and writes/reads before/after 54-slot snapshot diffs under
 * {@code plugins/ExpandedEnderChest/history/<TargetUUID>/<yyyy-MM-dd_HH-mm-ss>_by_<AdminName>.yml}.
 */
public final class AuditHistoryManager {

    private static final DateTimeFormatter FILE_TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private static final DateTimeFormatter DISPLAY_TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss Z");
    private static final int MAX_ADMIN_FILENAME_LENGTH = 32;
    private static final int MAX_UNIQUE_FILE_ATTEMPTS = 1000;

    private final JavaPlugin plugin;
    private final File historyRootDir;
    private final Path normalizedHistoryRoot;
    private final Map<UUID, AuditSession> activeSessions = new HashMap<>();

    public AuditHistoryManager(@NotNull JavaPlugin plugin) {
        this.plugin = plugin;
        this.historyRootDir = new File(plugin.getDataFolder(), "history");
        this.normalizedHistoryRoot = historyRootDir.toPath().toAbsolutePath().normalize();
        if (!historyRootDir.exists() && !historyRootDir.mkdirs()) {
            plugin.getLogger().warning("Failed to create history directory: " + historyRootDir.getAbsolutePath());
        }
    }

    /**
     * Begins tracking an admin's viewing session on another player's ender chest.
     * Does nothing if the player is opening their own ender chest.
     */
    public void startSession(@NotNull Player admin, @NotNull ExpandedEnderChestHolder holder) {
        if (admin.getUniqueId().equals(holder.getOwnerUuid())) {
            return;
        }
        AuditSession session = new AuditSession(
                admin.getUniqueId(),
                admin.getName(),
                holder.getOwnerUuid(),
                holder.getOwnerName(),
                holder.snapshotContents()
        );
        activeSessions.put(admin.getUniqueId(), session);
    }

    @Nullable
    public AuditSession getActiveSession(@NotNull UUID actorUuid, @NotNull UUID ownerUuid) {
        AuditSession session = activeSessions.get(actorUuid);
        if (session != null && session.getTargetUuid().equals(ownerUuid)) {
            return session;
        }
        return null;
    }

    /**
     * Completes and persists the admin's audit session ONLY if it matches {@code expectedTargetUuid},
     * the admin interacted with edit permission, and the before/after 54-slot snapshots differ.
     */
    public void finishSession(
            @NotNull UUID adminUuid,
            @NotNull UUID expectedTargetUuid,
            @NotNull ItemStack[] afterSnapshot
    ) {
        AuditSession existing = activeSessions.get(adminUuid);
        if (existing == null || !existing.getTargetUuid().equals(expectedTargetUuid)) {
            return;
        }
        AuditSession session = activeSessions.remove(adminUuid);
        if (session == null || !session.wasInteractedWithEditPermission()) {
            return;
        }

        List<String> changesSummary = session.buildChangesSummary(afterSnapshot);
        if (changesSummary.isEmpty()) {
            return;
        }

        ZonedDateTime now = ZonedDateTime.now(ZoneId.systemDefault());
        Path targetDirPath = normalizedHistoryRoot.resolve(session.getTargetUuid().toString()).normalize();
        if (!targetDirPath.startsWith(normalizedHistoryRoot)) {
            plugin.getLogger().severe("Blocked unexpected audit target path traversal: " + targetDirPath);
            return;
        }

        File targetDir = targetDirPath.toFile();
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            plugin.getLogger().severe("Failed to create history directory for " + session.getTargetUuid());
            return;
        }

        String safeAdminName = sanitizeFileName(session.getAdminName());
        String baseName = now.format(FILE_TIMESTAMP_FORMAT) + "_by_" + safeAdminName;
        File outputFile = resolveUniqueFile(targetDir, baseName);

        Path outputPath = outputFile.toPath().toAbsolutePath().normalize();
        if (!outputPath.startsWith(targetDirPath)) {
            plugin.getLogger().severe("Blocked unexpected audit file path traversal: " + outputPath);
            return;
        }

        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("timestamp", now.format(DISPLAY_TIMESTAMP_FORMAT));
        yaml.set("admin-name", session.getAdminName());
        yaml.set("admin-uuid", session.getAdminUuid().toString());
        yaml.set("target-name", session.getTargetName());
        yaml.set("target-uuid", session.getTargetUuid().toString());
        yaml.set("changes-summary", changesSummary);

        EnderChestData.serializeNonEmptySlots(session.getBeforeSnapshot(), yaml.createSection("before"));
        EnderChestData.serializeNonEmptySlots(afterSnapshot, yaml.createSection("after"));

        File tempFile = new File(targetDir, outputFile.getName() + ".tmp");
        try {
            yaml.save(tempFile);
            try {
                Files.move(tempFile.toPath(), outputPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tempFile.toPath(), outputPath, StandardCopyOption.REPLACE_EXISTING);
            }
            plugin.getLogger().info(String.format(
                    "Saved admin audit history: %s edited %s's ender chest (%d slot changes) -> %s",
                    session.getAdminName(), session.getTargetName(), changesSummary.size(), outputFile.getName()
            ));
        } catch (IOException ex) {
            plugin.getLogger().log(Level.SEVERE, "Failed to write audit history file: " + outputFile.getAbsolutePath(), ex);
            try {
                Files.deleteIfExists(tempFile.toPath());
            } catch (IOException ignored) {
                // Best-effort cleanup
            }
        }
    }

    /**
     * Reads up to {@code limit} most recent audit history records for {@code targetUuid}, sorted newest first.
     */
    @NotNull
    public List<HistoryRecord> getRecentHistory(@NotNull UUID targetUuid, int limit) {
        Path targetDirPath = normalizedHistoryRoot.resolve(targetUuid.toString()).normalize();
        if (!targetDirPath.startsWith(normalizedHistoryRoot)) {
            return List.of();
        }

        File targetDir = targetDirPath.toFile();
        if (!targetDir.exists() || !targetDir.isDirectory()) {
            return List.of();
        }

        File[] files = targetDir.listFiles((dir, name) -> name.endsWith(".yml") && !name.endsWith(".tmp"));
        if (files == null || files.length == 0) {
            return List.of();
        }

        Arrays.sort(files, Comparator.comparing(File::getName).reversed());

        List<HistoryRecord> records = new ArrayList<>();
        int count = Math.min(limit, files.length);
        for (int i = 0; i < count; i++) {
            File file = files[i];
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
            String timestamp = yaml.getString("timestamp", file.getName());
            String adminName = yaml.getString("admin-name", "Unknown");
            String adminUuid = yaml.getString("admin-uuid", "");
            List<String> changesSummary = yaml.getStringList("changes-summary");
            records.add(new HistoryRecord(file.getName(), timestamp, adminName, adminUuid, changesSummary));
        }
        return records;
    }

    @NotNull
    private static File resolveUniqueFile(@NotNull File dir, @NotNull String baseName) {
        File candidate = new File(dir, baseName + ".yml");
        int suffix = 1;
        while (candidate.exists() && suffix <= MAX_UNIQUE_FILE_ATTEMPTS) {
            candidate = new File(dir, baseName + "_" + suffix + ".yml");
            suffix++;
        }
        if (candidate.exists()) {
            candidate = new File(dir, baseName + "_" + System.nanoTime() + ".yml");
        }
        return candidate;
    }

    @NotNull
    private static String sanitizeFileName(@NotNull String raw) {
        String sanitized = raw.replaceAll("[^a-zA-Z0-9_-]", "_");
        if (sanitized.length() > MAX_ADMIN_FILENAME_LENGTH) {
            sanitized = sanitized.substring(0, MAX_ADMIN_FILENAME_LENGTH);
        }
        if (sanitized.isBlank() || sanitized.matches("_+")) {
            return "unknown";
        }
        return sanitized;
    }

    public record HistoryRecord(
            @NotNull String fileName,
            @NotNull String timestamp,
            @NotNull String adminName,
            @NotNull String adminUuid,
            @NotNull List<String> changesSummary
    ) {}
}
