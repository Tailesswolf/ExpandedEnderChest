package com.expandedenderchest;

import com.expandedenderchest.audit.AuditHistoryManager;
import com.expandedenderchest.command.EcCommand;
import com.expandedenderchest.gui.ExpandedEnderChestHolder;
import com.expandedenderchest.i18n.MessageManager;
import com.expandedenderchest.listener.EnderChestListener;
import com.expandedenderchest.permission.AdminPermissionManager;
import com.expandedenderchest.storage.EnderChestManager;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.bukkit.entity.HumanEntity;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;

/**
 * Main entrypoint for the ExpandedEnderChest Paper 26.1.2 plugin.
 */
public final class ExpandedEnderChestPlugin extends JavaPlugin {

    private MessageManager messageManager;
    private EnderChestManager enderChestManager;
    private AdminPermissionManager adminPermissionManager;
    private AuditHistoryManager auditHistoryManager;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        this.messageManager = new MessageManager(this);
        this.enderChestManager = new EnderChestManager(this);
        this.adminPermissionManager = new AdminPermissionManager(this);
        this.auditHistoryManager = new AuditHistoryManager(this);

        EnderChestListener listener = new EnderChestListener(
                enderChestManager,
                adminPermissionManager,
                auditHistoryManager,
                messageManager
        );
        getServer().getPluginManager().registerEvents(listener, this);

        EcCommand ecCommand = new EcCommand(
                adminPermissionManager,
                auditHistoryManager,
                listener,
                messageManager
        );
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                ecCommand.register(event.registrar())
        );

        getLogger().info("ExpandedEnderChest enabled (native 54-slot Ender Chest, vanilla stacking, auto-i18n & audit logging active).");
    }

    @Override
    public void onDisable() {
        if (enderChestManager != null) {
            // Safely flush active admin audit sessions and close all open Expanded Ender Chest views first
            for (ExpandedEnderChestHolder holder : enderChestManager.getActiveHoldersSnapshot().values()) {
                List<HumanEntity> viewers = new ArrayList<>(holder.getInventory().getViewers());
                for (HumanEntity viewer : viewers) {
                    if (auditHistoryManager != null) {
                        auditHistoryManager.finishSession(
                                viewer.getUniqueId(),
                                holder.getOwnerUuid(),
                                holder.snapshotContents()
                        );
                    }
                    viewer.closeInventory();
                }
            }
            enderChestManager.saveAll();
        }
        getLogger().info("ExpandedEnderChest disabled and all player data saved safely.");
    }
}
