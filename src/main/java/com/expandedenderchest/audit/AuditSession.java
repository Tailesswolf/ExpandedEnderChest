package com.expandedenderchest.audit;

import com.expandedenderchest.model.EnderChestData;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Tracks a single admin's inspection session on another player's native 54-slot Expanded Ender Chest.
 * <p>
 * Captures the before 54-slot {@code ItemStack[]} snapshot on open and compares it against the
 * closing snapshot to produce standardized English diff summaries (e.g. {@code Slot #0: DIAMOND x64 -> x32 (-32)}).
 */
public final class AuditSession {

    private final UUID adminUuid;
    private final String adminName;
    private final UUID targetUuid;
    private final String targetName;
    private final ZonedDateTime openedAt;
    private final ItemStack[] beforeSnapshot;
    private boolean interactedWithEditPermission = false;

    public AuditSession(
            @NotNull UUID adminUuid,
            @NotNull String adminName,
            @NotNull UUID targetUuid,
            @NotNull String targetName,
            @NotNull ItemStack[] beforeSnapshot
    ) {
        this.adminUuid = adminUuid;
        this.adminName = adminName;
        this.targetUuid = targetUuid;
        this.targetName = targetName;
        this.openedAt = ZonedDateTime.now(ZoneId.systemDefault());
        this.beforeSnapshot = beforeSnapshot;
    }

    @NotNull
    public UUID getAdminUuid() {
        return adminUuid;
    }

    @NotNull
    public String getAdminName() {
        return adminName;
    }

    @NotNull
    public UUID getTargetUuid() {
        return targetUuid;
    }

    @NotNull
    public String getTargetName() {
        return targetName;
    }

    @NotNull
    public ZonedDateTime getOpenedAt() {
        return openedAt;
    }

    @NotNull
    public ItemStack[] getBeforeSnapshot() {
        return beforeSnapshot;
    }

    /**
     * Marks that this admin performed at least one permitted click/drag interaction while inspecting.
     * Prevents false-positive audit records when a READONLY admin or non-editing admin merely watches
     * while the online owner edits their own chest.
     */
    public void markInteractedWithEditPermission() {
        this.interactedWithEditPermission = true;
    }

    public boolean wasInteractedWithEditPermission() {
        return interactedWithEditPermission;
    }

    /**
     * Computes a standardized English slot-by-slot diff comparing {@code beforeSnapshot} and {@code afterSnapshot}.
     */
    @NotNull
    public List<String> buildChangesSummary(@NotNull ItemStack[] afterSnapshot) {
        List<String> summary = new ArrayList<>();
        for (int i = 0; i < EnderChestData.SIZE; i++) {
            ItemStack before = i < beforeSnapshot.length && EnderChestData.isValidItem(beforeSnapshot[i])
                    ? beforeSnapshot[i]
                    : null;
            ItemStack after = i < afterSnapshot.length && EnderChestData.isValidItem(afterSnapshot[i])
                    ? afterSnapshot[i]
                    : null;

            if (before == null && after == null) {
                continue;
            }
            if (before == null) {
                summary.add(String.format("Slot #%d: %s x0 -> x%d (+%d)",
                        i, EnderChestData.describeItem(after), after.getAmount(), after.getAmount()));
            } else if (after == null) {
                summary.add(String.format("Slot #%d: %s x%d -> x0 (-%d)",
                        i, EnderChestData.describeItem(before), before.getAmount(), before.getAmount()));
            } else if (before.isSimilar(after)) {
                int diff = after.getAmount() - before.getAmount();
                if (diff != 0) {
                    String sign = diff > 0 ? "+" : "";
                    summary.add(String.format("Slot #%d: %s x%d -> x%d (%s%d)",
                            i, EnderChestData.describeItem(before), before.getAmount(), after.getAmount(), sign, diff));
                }
            } else {
                summary.add(String.format("Slot #%d: %s x%d -> %s x%d",
                        i,
                        EnderChestData.describeItem(before),
                        before.getAmount(),
                        EnderChestData.describeItem(after),
                        after.getAmount()));
            }
        }
        return summary;
    }
}
