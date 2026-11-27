package com.expandedenderchest.listener;

import com.expandedenderchest.audit.AuditHistoryManager;
import com.expandedenderchest.audit.AuditSession;
import com.expandedenderchest.gui.ExpandedEnderChestHolder;
import com.expandedenderchest.i18n.MessageManager;
import com.expandedenderchest.permission.AdminPermissionManager;
import com.expandedenderchest.storage.EnderChestManager;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.block.Block;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerKickEvent;
import org.bukkit.event.player.PlayerLocaleChangeEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Core interaction, READONLY protection, and live locale-refresh listener for ExpandedEnderChest.
 * <p>
 * Owners and {@code EDIT}-permitted admins interact directly with the native 54-slot vanilla
 * {@link Inventory} with zero interception, preserving full vanilla container mechanics
 * (double-click collect, drag split, hotbar 1-9 swap, offhand F swap, shift-click).
 * {@code READONLY} admins have all clicks and drags strictly cancelled.
 */
public final class EnderChestListener implements Listener {

    private final EnderChestManager enderChestManager;
    private final AdminPermissionManager adminPermissionManager;
    private final AuditHistoryManager auditHistoryManager;
    private final MessageManager messageManager;

    /**
     * Tracks viewers currently undergoing an in-place GUI reopen due to {@link PlayerLocaleChangeEvent}
     * so their audit session and live chest contents remain untouched.
     */
    private final Set<UUID> localeRefreshingPlayers = new HashSet<>();

    public EnderChestListener(
            @NotNull EnderChestManager enderChestManager,
            @NotNull AdminPermissionManager adminPermissionManager,
            @NotNull AuditHistoryManager auditHistoryManager,
            @NotNull MessageManager messageManager
    ) {
        this.enderChestManager = enderChestManager;
        this.adminPermissionManager = adminPermissionManager;
        this.auditHistoryManager = auditHistoryManager;
        this.messageManager = messageManager;
    }

    /**
     * Safely opens the native 54-slot Expanded Ender Chest for {@code viewer}.
     * Opens the inventory BEFORE registering the new {@link AuditSession} so switching chests
     * flushes any previous audit cleanly and handles cancelled {@code InventoryOpenEvent} without leaks.
     */
    public boolean openEnderChest(
            @NotNull Player viewer,
            @NotNull UUID ownerUuid,
            @Nullable String ownerName,
            @Nullable Location soundLocation,
            boolean adminSeeMode
    ) {
        if (!viewer.isOnline() || viewer.isDead()) {
            return false;
        }

        String localeCode = messageManager.resolveLocaleCode(viewer);
        ExpandedEnderChestHolder holder = enderChestManager.getOrLoadHolder(
                ownerUuid,
                ownerName,
                localeCode,
                adminSeeMode,
                messageManager
        );

        viewer.openInventory(holder.getInventory());

        // Verify another plugin did not cancel InventoryOpenEvent
        if (viewer.getOpenInventory().getTopInventory().getHolder() != holder) {
            int remaining = countRemainingViewers(holder, viewer.getUniqueId());
            enderChestManager.saveAndCleanupIfUnused(holder, remaining);
            return false;
        }

        if (!viewer.getUniqueId().equals(ownerUuid)) {
            auditHistoryManager.startSession(viewer, holder);
        }

        Location loc = soundLocation != null ? soundLocation : viewer.getLocation();
        viewer.playSound(loc, Sound.BLOCK_ENDER_CHEST_OPEN, SoundCategory.BLOCKS, 0.5f, 0.95f);
        return true;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerInteract(@NotNull PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Block clickedBlock = event.getClickedBlock();
        if (clickedBlock == null || clickedBlock.getType() != Material.ENDER_CHEST) {
            return;
        }

        Player player = event.getPlayer();
        if (player.getGameMode() == GameMode.SPECTATOR || player.isDead() || !player.isOnline()) {
            return;
        }

        // Allow vanilla block placement when sneaking while holding a block in either hand
        if (player.isSneaking() && isHoldingBlock(player)) {
            return;
        }

        // Cancel vanilla 27-slot Ender Chest opening on BOTH hands
        event.setCancelled(true);
        event.setUseInteractedBlock(Event.Result.DENY);
        event.setUseItemInHand(Event.Result.DENY);

        if (event.getHand() == EquipmentSlot.HAND) {
            openEnderChest(player, player.getUniqueId(), player.getName(), clickedBlock.getLocation(), false);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerLocaleChange(@NotNull PlayerLocaleChangeEvent event) {
        if (!messageManager.isAutoDetectLocale()) {
            return;
        }
        Player player = event.getPlayer();
        if (!player.isOnline() || player.isDead()) {
            return;
        }

        Inventory topInventory = player.getOpenInventory().getTopInventory();
        if (!(topInventory.getHolder() instanceof ExpandedEnderChestHolder currentHolder)) {
            return;
        }
        if (!enderChestManager.isActiveHolder(currentHolder)) {
            return;
        }

        String newLocaleCode = messageManager.resolveLocaleCode(event.locale());
        if (newLocaleCode.equals(currentHolder.getTitleLocaleCode())) {
            return;
        }

        // Seamlessly rebuild the shared holder with the updated localized title and exact same live contents
        ExpandedEnderChestHolder replacement = enderChestManager.replaceHolderForLocaleRefresh(
                currentHolder,
                newLocaleCode,
                messageManager
        );
        if (replacement == null) {
            return;
        }

        List<HumanEntity> viewers = new ArrayList<>(currentHolder.getInventory().getViewers());
        for (HumanEntity viewer : viewers) {
            localeRefreshingPlayers.add(viewer.getUniqueId());
        }
        try {
            for (HumanEntity viewer : viewers) {
                if (viewer instanceof Player onlineViewer && onlineViewer.isOnline() && !onlineViewer.isDead()) {
                    onlineViewer.openInventory(replacement.getInventory());
                    if (onlineViewer.getOpenInventory().getTopInventory().getHolder() != replacement) {
                        auditHistoryManager.finishSession(
                                onlineViewer.getUniqueId(),
                                replacement.getOwnerUuid(),
                                replacement.snapshotContents()
                        );
                    }
                }
            }
            if (replacement.getInventory().getViewers().isEmpty()) {
                enderChestManager.saveAndCleanupIfUnused(replacement, 0);
            }
        } finally {
            for (HumanEntity viewer : viewers) {
                localeRefreshingPlayers.remove(viewer.getUniqueId());
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryClick(@NotNull InventoryClickEvent event) {
        Inventory topInventory = event.getView().getTopInventory();
        if (!(topInventory.getHolder() instanceof ExpandedEnderChestHolder holder)) {
            return;
        }
        if (!(event.getWhoClicked() instanceof Player player)) {
            event.setCancelled(true);
            return;
        }

        // Reject dead/offline viewers or stale holders
        if (!player.isOnline() || player.isDead() || !enderChestManager.isActiveHolder(holder)) {
            event.setCancelled(true);
            player.closeInventory();
            return;
        }

        // Dynamic view check: immediately close if admin access was revoked mid-session
        if (!adminPermissionManager.canViewChest(player, holder.getOwnerUuid())) {
            event.setCancelled(true);
            messageManager.send(player, "warning.revoked-closed");
            player.closeInventory();
            return;
        }

        // READONLY protection: cancel ALL clicks (including bottom-inventory double-click/shift/hotbar)
        // so readonly admins cannot pull or push items, while never affecting the chest owner.
        if (!adminPermissionManager.canEditChest(player, holder.getOwnerUuid())) {
            event.setCancelled(true);
            messageManager.send(player, "warning.readonly");
            return;
        }

        // Owner or EDIT admin: allow 100% native vanilla handling!
        AuditSession auditSession = auditHistoryManager.getActiveSession(player.getUniqueId(), holder.getOwnerUuid());
        if (auditSession != null) {
            auditSession.markInteractedWithEditPermission();
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryDrag(@NotNull InventoryDragEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof ExpandedEnderChestHolder holder)) {
            return;
        }
        if (!(event.getWhoClicked() instanceof Player player)) {
            event.setCancelled(true);
            return;
        }

        if (!player.isOnline() || player.isDead() || !enderChestManager.isActiveHolder(holder)) {
            event.setCancelled(true);
            player.closeInventory();
            return;
        }

        if (!adminPermissionManager.canViewChest(player, holder.getOwnerUuid())) {
            event.setCancelled(true);
            messageManager.send(player, "warning.revoked-closed");
            player.closeInventory();
            return;
        }

        if (!adminPermissionManager.canEditChest(player, holder.getOwnerUuid())) {
            event.setCancelled(true);
            messageManager.send(player, "warning.readonly");
            return;
        }

        // Owner or EDIT admin: allow 100% native vanilla drag splitting!
        AuditSession auditSession = auditHistoryManager.getActiveSession(player.getUniqueId(), holder.getOwnerUuid());
        if (auditSession != null) {
            auditSession.markInteractedWithEditPermission();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInventoryClose(@NotNull InventoryCloseEvent event) {
        if (!(event.getInventory().getHolder() instanceof ExpandedEnderChestHolder holder)) {
            return;
        }
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }

        if (localeRefreshingPlayers.contains(player.getUniqueId())) {
            return;
        }

        if (player.isOnline()) {
            player.playSound(player.getLocation(), Sound.BLOCK_ENDER_CHEST_CLOSE, SoundCategory.BLOCKS, 0.5f, 0.95f);
        }

        finalizeViewerSession(player, holder);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(@NotNull PlayerJoinEvent event) {
        Player player = event.getPlayer();
        adminPermissionManager.updateKnownNameIfPresent(player.getUniqueId(), player.getName());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerDeath(@NotNull PlayerDeathEvent event) {
        flushOpenHolderForPlayer(event.getPlayer(), true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerChangedWorld(@NotNull PlayerChangedWorldEvent event) {
        flushOpenHolderForPlayer(event.getPlayer(), true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerKick(@NotNull PlayerKickEvent event) {
        flushOpenHolderForPlayer(event.getPlayer(), true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(@NotNull PlayerQuitEvent event) {
        Player player = event.getPlayer();
        localeRefreshingPlayers.remove(player.getUniqueId());
        flushOpenHolderForPlayer(player, false);

        ExpandedEnderChestHolder ownHolder = enderChestManager.getActiveHolder(player.getUniqueId());
        if (ownHolder != null) {
            int remaining = countRemainingViewers(ownHolder, player.getUniqueId());
            enderChestManager.saveAndCleanupIfUnused(ownHolder, remaining);
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private void flushOpenHolderForPlayer(@NotNull Player player, boolean closeGui) {
        Inventory topInventory = player.getOpenInventory().getTopInventory();
        if (topInventory.getHolder() instanceof ExpandedEnderChestHolder openHolder) {
            finalizeViewerSession(player, openHolder);
            if (closeGui) {
                player.closeInventory();
            }
        }
    }

    private void finalizeViewerSession(@NotNull Player viewer, @NotNull ExpandedEnderChestHolder holder) {
        auditHistoryManager.finishSession(viewer.getUniqueId(), holder.getOwnerUuid(), holder.snapshotContents());
        int remaining = countRemainingViewers(holder, viewer.getUniqueId());
        enderChestManager.saveAndCleanupIfUnused(holder, remaining);
    }

    private static int countRemainingViewers(@NotNull ExpandedEnderChestHolder holder, @NotNull UUID excludingUuid) {
        return (int) holder.getInventory().getViewers().stream()
                .filter(v -> !v.getUniqueId().equals(excludingUuid))
                .count();
    }

    private static boolean isHoldingBlock(@NotNull Player player) {
        ItemStack main = player.getInventory().getItemInMainHand();
        ItemStack off = player.getInventory().getItemInOffHand();
        return (!main.getType().isAir() && main.getType().isBlock())
                || (!off.getType().isAir() && off.getType().isBlock());
    }
}
