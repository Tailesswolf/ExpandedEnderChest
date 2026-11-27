package com.expandedenderchest.command;

import com.expandedenderchest.audit.AuditHistoryManager;
import com.expandedenderchest.gui.ExpandedEnderChestHolder;
import com.expandedenderchest.i18n.MessageManager;
import com.expandedenderchest.listener.EnderChestListener;
import com.expandedenderchest.permission.AccessLevel;
import com.expandedenderchest.permission.AdminPermissionManager;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;

/**
 * Unified {@code /ec} Brigadier command tree registered via Paper's {@code LifecycleEvents.COMMANDS},
 * with full automatic per-sender localization via {@link MessageManager}.
 */
public final class EcCommand {

    private static final int HISTORY_DISPLAY_LIMIT = 5;
    private static final int MAX_PLAYER_NAME_LENGTH = 32;
    private static final Pattern SAFE_PLAYER_NAME_PATTERN = Pattern.compile("^[a-zA-Z0-9_.*-]{1,32}$");

    private final AdminPermissionManager permissionManager;
    private final AuditHistoryManager auditHistoryManager;
    private final EnderChestListener enderChestListener;
    private final MessageManager messageManager;

    public EcCommand(
            @NotNull AdminPermissionManager permissionManager,
            @NotNull AuditHistoryManager auditHistoryManager,
            @NotNull EnderChestListener enderChestListener,
            @NotNull MessageManager messageManager
    ) {
        this.permissionManager = permissionManager;
        this.auditHistoryManager = auditHistoryManager;
        this.enderChestListener = enderChestListener;
        this.messageManager = messageManager;
    }

    public void register(@NotNull Commands registrar) {
        LiteralCommandNode<CommandSourceStack> root = Commands.literal("ec")
                .executes(this::executeHelp)
                .then(Commands.literal("help")
                        .executes(this::executeHelp))
                .then(Commands.literal("see")
                        .requires(source -> !(source.getSender() instanceof Player player)
                                || permissionManager.canUseSeeCommand(player))
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(this::suggestPlayerNames)
                                .executes(this::executeSee)))
                .then(Commands.literal("grant")
                        .requires(source -> permissionManager.isOpOrConsole(source.getSender()))
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(this::suggestPlayerNames)
                                .then(Commands.argument("level", StringArgumentType.word())
                                        .suggests(this::suggestAccessLevels)
                                        .executes(this::executeGrant))))
                .then(Commands.literal("revoke")
                        .requires(source -> permissionManager.isOpOrConsole(source.getSender()))
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(this::suggestAuthorizedAdmins)
                                .executes(this::executeRevoke)))
                .then(Commands.literal("list")
                        .requires(source -> permissionManager.isOpOrConsole(source.getSender()))
                        .executes(this::executeList))
                .then(Commands.literal("history")
                        .requires(source -> permissionManager.isOpOrConsole(source.getSender()))
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(this::suggestPlayerNames)
                                .executes(this::executeHistory)))
                .build();

        registrar.register(
                root,
                "ExpandedEnderChest management and inspection command",
                List.of("expandedenderchest")
        );
    }

    // -------------------------------------------------------------------------
    // Subcommand Executors
    // -------------------------------------------------------------------------

    private int executeHelp(@NotNull CommandContext<CommandSourceStack> ctx) {
        CommandSender sender = ctx.getSource().getSender();
        boolean isOpOrConsole = permissionManager.isOpOrConsole(sender);
        AccessLevel seeLevel = sender instanceof Player player
                ? permissionManager.getEffectiveLevelForOthers(player)
                : null;

        messageManager.send(sender, "command.help.header");
        messageManager.send(sender, "command.help.usage-chest");
        messageManager.send(sender, "command.help.entry-help");

        if (seeLevel != null) {
            messageManager.send(
                    sender,
                    "command.help.entry-see",
                    Placeholder.component("level_badge", buildLevelBadge(seeLevel))
            );
        }

        if (isOpOrConsole) {
            messageManager.send(sender, "command.help.entry-grant");
            messageManager.send(sender, "command.help.entry-revoke");
            messageManager.send(sender, "command.help.entry-list");
            messageManager.send(sender, "command.help.entry-history");
        }

        return Command.SINGLE_SUCCESS;
    }

    private int executeSee(@NotNull CommandContext<CommandSourceStack> ctx) {
        CommandSender sender = ctx.getSource().getSender();
        if (!(sender instanceof Player viewer)) {
            messageManager.send(sender, "command.player-only");
            return Command.SINGLE_SUCCESS;
        }

        AccessLevel effectiveLevel = permissionManager.getEffectiveLevelForOthers(viewer);
        if (effectiveLevel == null) {
            messageManager.send(viewer, "command.no-permission-see");
            return Command.SINGLE_SUCCESS;
        }

        String targetInput = StringArgumentType.getString(ctx, "player");
        if (!isValidPlayerNameInput(targetInput)) {
            sendInvalidPlayerNameError(viewer, targetInput);
            return Command.SINGLE_SUCCESS;
        }

        ResolvedPlayer target = resolvePlayerZeroLag(targetInput);
        if (target == null) {
            sendNotFoundError(viewer, targetInput);
            return Command.SINGLE_SUCCESS;
        }

        boolean isViewingOther = !viewer.getUniqueId().equals(target.uuid());
        boolean opened = enderChestListener.openEnderChest(
                viewer,
                target.uuid(),
                target.name(),
                viewer.getLocation(),
                isViewingOther
        );
        if (!opened) {
            messageManager.send(viewer, "command.open-failed");
            return Command.SINGLE_SUCCESS;
        }

        if (!isViewingOther) {
            messageManager.send(viewer, "command.see.opened-own");
        } else {
            String localeCode = messageManager.resolveLocaleCode(viewer);
            String modeText = messageManager.getRaw(
                    localeCode,
                    effectiveLevel == AccessLevel.EDIT ? "command.see.mode-edit" : "command.see.mode-readonly"
            );
            messageManager.send(
                    viewer,
                    "command.see.opened-other",
                    Placeholder.unparsed("mode", modeText),
                    Placeholder.unparsed("player", target.name())
            );
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeGrant(@NotNull CommandContext<CommandSourceStack> ctx) {
        CommandSender sender = ctx.getSource().getSender();
        if (!permissionManager.isOpOrConsole(sender)) {
            messageManager.send(sender, "command.op-or-console-only");
            return Command.SINGLE_SUCCESS;
        }

        String targetInput = StringArgumentType.getString(ctx, "player");
        String levelInput = StringArgumentType.getString(ctx, "level");
        if (!isValidPlayerNameInput(targetInput)) {
            sendInvalidPlayerNameError(sender, targetInput);
            return Command.SINGLE_SUCCESS;
        }

        Optional<AccessLevel> parsedLevel = AccessLevel.parse(levelInput);
        if (parsedLevel.isEmpty()) {
            messageManager.send(
                    sender,
                    "command.invalid-level",
                    Placeholder.unparsed("level", truncateForDisplay(levelInput))
            );
            return Command.SINGLE_SUCCESS;
        }

        ResolvedPlayer target = resolvePlayerZeroLag(targetInput);
        if (target == null) {
            sendNotFoundError(sender, targetInput);
            return Command.SINGLE_SUCCESS;
        }

        AccessLevel level = parsedLevel.get();
        permissionManager.grant(target.uuid(), target.name(), level);
        messageManager.send(
                sender,
                "command.grant.success",
                Placeholder.unparsed("player", target.name()),
                Placeholder.unparsed("uuid", target.uuid().toString()),
                Placeholder.unparsed("level", level.name())
        );
        return Command.SINGLE_SUCCESS;
    }

    private int executeRevoke(@NotNull CommandContext<CommandSourceStack> ctx) {
        CommandSender sender = ctx.getSource().getSender();
        if (!permissionManager.isOpOrConsole(sender)) {
            messageManager.send(sender, "command.op-or-console-only");
            return Command.SINGLE_SUCCESS;
        }

        String targetInput = StringArgumentType.getString(ctx, "player");
        if (!isValidPlayerNameInput(targetInput)) {
            sendInvalidPlayerNameError(sender, targetInput);
            return Command.SINGLE_SUCCESS;
        }

        ResolvedPlayer target = resolvePlayerZeroLag(targetInput);
        if (target == null) {
            sendNotFoundError(sender, targetInput);
            return Command.SINGLE_SUCCESS;
        }

        boolean removed = permissionManager.revoke(target.uuid());
        if (removed) {
            // Proactively close any currently open other-player ender chest viewed by the revoked admin
            Player onlineRevoked = Bukkit.getPlayer(target.uuid());
            if (onlineRevoked != null
                    && onlineRevoked.getOpenInventory().getTopInventory().getHolder() instanceof ExpandedEnderChestHolder openHolder
                    && !permissionManager.canViewChest(onlineRevoked, openHolder.getOwnerUuid())) {
                onlineRevoked.closeInventory();
                messageManager.send(onlineRevoked, "command.revoke.kicked-notice");
            }
            messageManager.send(
                    sender,
                    "command.revoke.success",
                    Placeholder.unparsed("player", target.name()),
                    Placeholder.unparsed("uuid", target.uuid().toString())
            );
        } else {
            messageManager.send(
                    sender,
                    "command.revoke.not-found",
                    Placeholder.unparsed("player", target.name())
            );
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeList(@NotNull CommandContext<CommandSourceStack> ctx) {
        CommandSender sender = ctx.getSource().getSender();
        if (!permissionManager.isOpOrConsole(sender)) {
            messageManager.send(sender, "command.op-or-console-only");
            return Command.SINGLE_SUCCESS;
        }

        List<AdminPermissionManager.AdminEntry> admins = permissionManager.getAllAdmins();
        messageManager.send(
                sender,
                "command.list.header",
                Placeholder.unparsed("count", String.valueOf(admins.size()))
        );

        if (admins.isEmpty()) {
            messageManager.send(sender, "command.list.empty");
            return Command.SINGLE_SUCCESS;
        }

        for (AdminPermissionManager.AdminEntry entry : admins) {
            messageManager.send(
                    sender,
                    "command.list.entry",
                    Placeholder.unparsed("player", entry.name()),
                    Placeholder.component("level_badge", buildLevelBadge(entry.level())),
                    Placeholder.unparsed("uuid", entry.uuid().toString())
            );
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeHistory(@NotNull CommandContext<CommandSourceStack> ctx) {
        CommandSender sender = ctx.getSource().getSender();
        if (!permissionManager.isOpOrConsole(sender)) {
            messageManager.send(sender, "command.op-or-console-only");
            return Command.SINGLE_SUCCESS;
        }

        String targetInput = StringArgumentType.getString(ctx, "player");
        if (!isValidPlayerNameInput(targetInput)) {
            sendInvalidPlayerNameError(sender, targetInput);
            return Command.SINGLE_SUCCESS;
        }

        ResolvedPlayer target = resolvePlayerZeroLag(targetInput);
        if (target == null) {
            sendNotFoundError(sender, targetInput);
            return Command.SINGLE_SUCCESS;
        }

        List<AuditHistoryManager.HistoryRecord> records =
                auditHistoryManager.getRecentHistory(target.uuid(), HISTORY_DISPLAY_LIMIT);

        messageManager.send(
                sender,
                "command.history.header",
                Placeholder.unparsed("player", target.name())
        );

        if (records.isEmpty()) {
            messageManager.send(sender, "command.history.empty");
            return Command.SINGLE_SUCCESS;
        }

        int index = 1;
        for (AuditHistoryManager.HistoryRecord record : records) {
            messageManager.send(
                    sender,
                    "command.history.record-header",
                    Placeholder.unparsed("index", String.valueOf(index)),
                    Placeholder.unparsed("timestamp", record.timestamp()),
                    Placeholder.unparsed("admin", record.adminName()),
                    Placeholder.unparsed("changes", String.valueOf(record.changesSummary().size()))
            );

            List<String> summary = record.changesSummary();
            int shown = 0;
            for (String line : summary) {
                if (shown >= 4) {
                    messageManager.send(
                            sender,
                            "command.history.record-more",
                            Placeholder.unparsed("remaining", String.valueOf(summary.size() - shown)),
                            Placeholder.unparsed("file", record.fileName())
                    );
                    break;
                }
                messageManager.send(
                        sender,
                        "command.history.record-line",
                        Placeholder.unparsed("summary", line)
                );
                shown++;
            }
            index++;
        }

        return Command.SINGLE_SUCCESS;
    }

    // -------------------------------------------------------------------------
    // Tab Completion Suggestions (Zero Network / Zero Blocking Disk I/O)
    // -------------------------------------------------------------------------

    private CompletableFuture<Suggestions> suggestPlayerNames(
            @NotNull CommandContext<CommandSourceStack> ctx,
            @NotNull SuggestionsBuilder builder
    ) {
        String remaining = builder.getRemaining().toLowerCase(Locale.ROOT);
        Set<String> candidates = new LinkedHashSet<>();

        for (Player online : Bukkit.getOnlinePlayers()) {
            candidates.add(online.getName());
        }
        for (AdminPermissionManager.AdminEntry entry : permissionManager.getAllAdmins()) {
            candidates.add(entry.name());
        }

        for (String name : candidates) {
            if (name.toLowerCase(Locale.ROOT).startsWith(remaining)) {
                builder.suggest(name);
            }
        }
        return builder.buildFuture();
    }

    private CompletableFuture<Suggestions> suggestAuthorizedAdmins(
            @NotNull CommandContext<CommandSourceStack> ctx,
            @NotNull SuggestionsBuilder builder
    ) {
        String remaining = builder.getRemaining().toLowerCase(Locale.ROOT);
        for (AdminPermissionManager.AdminEntry entry : permissionManager.getAllAdmins()) {
            if (entry.name().toLowerCase(Locale.ROOT).startsWith(remaining)) {
                builder.suggest(entry.name());
            }
        }
        return builder.buildFuture();
    }

    private CompletableFuture<Suggestions> suggestAccessLevels(
            @NotNull CommandContext<CommandSourceStack> ctx,
            @NotNull SuggestionsBuilder builder
    ) {
        String remaining = builder.getRemaining().toLowerCase(Locale.ROOT);
        for (String option : List.of("readonly", "edit")) {
            if (option.startsWith(remaining)) {
                builder.suggest(option);
            }
        }
        return builder.buildFuture();
    }

    // -------------------------------------------------------------------------
    // Zero-Lag Offline Player Lookup & Input Validation
    // -------------------------------------------------------------------------

    @Nullable
    private ResolvedPlayer resolvePlayerZeroLag(@NotNull String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            return new ResolvedPlayer(online.getUniqueId(), online.getName());
        }

        OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(name);
        if (cached != null) {
            String resolvedName = cached.getName() != null ? cached.getName() : name;
            return new ResolvedPlayer(cached.getUniqueId(), resolvedName);
        }

        Optional<AdminPermissionManager.AdminEntry> adminEntry = permissionManager.findByName(name);
        if (adminEntry.isPresent()) {
            return new ResolvedPlayer(adminEntry.get().uuid(), adminEntry.get().name());
        }

        return null;
    }

    private static boolean isValidPlayerNameInput(@Nullable String input) {
        if (input == null || input.isEmpty() || input.length() > MAX_PLAYER_NAME_LENGTH) {
            return false;
        }
        if (input.contains("..") || input.indexOf('/') >= 0 || input.indexOf('\\') >= 0) {
            return false;
        }
        return SAFE_PLAYER_NAME_PATTERN.matcher(input).matches();
    }

    @NotNull
    private static String truncateForDisplay(@NotNull String input) {
        String cleaned = input.replaceAll("[\\r\\n\\t\\p{Cntrl}]", "");
        return cleaned.length() > MAX_PLAYER_NAME_LENGTH
                ? cleaned.substring(0, MAX_PLAYER_NAME_LENGTH) + "..."
                : cleaned;
    }

    @NotNull
    private static Component buildLevelBadge(@NotNull AccessLevel level) {
        NamedTextColor color = level == AccessLevel.EDIT ? NamedTextColor.GREEN : NamedTextColor.GOLD;
        return Component.text("[" + level.name() + "]", color);
    }

    private void sendInvalidPlayerNameError(@NotNull CommandSender sender, @NotNull String playerName) {
        messageManager.send(
                sender,
                "command.invalid-player-name",
                Placeholder.unparsed("player", truncateForDisplay(playerName))
        );
    }

    private void sendNotFoundError(@NotNull CommandSender sender, @NotNull String playerName) {
        messageManager.send(
                sender,
                "command.player-not-found",
                Placeholder.unparsed("player", truncateForDisplay(playerName))
        );
    }

    private record ResolvedPlayer(@NotNull UUID uuid, @NotNull String name) {}
}
