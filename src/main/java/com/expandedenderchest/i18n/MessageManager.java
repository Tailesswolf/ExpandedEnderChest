package com.expandedenderchest.i18n;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Internationalization (i18n) manager with automatic client locale detection via Paper's
 * {@link Player#locale()} API.
 * <p>
 * Extracts built-in {@code zh_TW.yml}, {@code zh_CN.yml}, and {@code en_US.yml} into
 * {@code plugins/ExpandedEnderChest/lang/} on startup so server owners can customize any message
 * or drop in additional {@code <locale>.yml} files.
 */
public final class MessageManager {

    public static final String FALLBACK_LOCALE = "en_US";
    private static final List<String> BUILTIN_LOCALES = List.of("zh_TW", "zh_CN", "en_US");

    private final JavaPlugin plugin;
    private final File langDir;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();
    private final Map<String, YamlConfiguration> bundles = new HashMap<>();

    private String defaultLocale = "zh_TW";
    private boolean autoDetectLocale = true;

    public MessageManager(@NotNull JavaPlugin plugin) {
        this.plugin = plugin;
        this.langDir = new File(plugin.getDataFolder(), "lang");
        reload();
    }

    public void reload() {
        this.defaultLocale = normalizeLocaleKey(plugin.getConfig().getString("default-locale", "zh_TW"));
        this.autoDetectLocale = plugin.getConfig().getBoolean("auto-detect-locale", true);

        if (!langDir.exists() && !langDir.mkdirs()) {
            plugin.getLogger().warning("Failed to create lang directory: " + langDir.getAbsolutePath());
        }

        // Export missing built-in language files without overwriting admin customizations
        for (String localeCode : BUILTIN_LOCALES) {
            File target = new File(langDir, localeCode + ".yml");
            if (!target.exists()) {
                plugin.saveResource("lang/" + localeCode + ".yml", false);
            }
        }

        bundles.clear();

        // Load all .yml files from plugins/ExpandedEnderChest/lang/
        File[] files = langDir.listFiles((dir, name) -> name.endsWith(".yml"));
        if (files != null) {
            for (File file : files) {
                String code = normalizeLocaleKey(file.getName().substring(0, file.getName().length() - 4));
                YamlConfiguration loaded = YamlConfiguration.loadConfiguration(file);
                attachBundledDefaults(code, loaded);
                bundles.put(code, loaded);
            }
        }

        // Guarantee built-in locales exist in memory even if disk extraction failed
        for (String builtin : BUILTIN_LOCALES) {
            bundles.computeIfAbsent(builtin, this::loadBundledOnly);
        }

        if (!bundles.containsKey(defaultLocale)) {
            plugin.getLogger().warning("Configured default-locale '" + defaultLocale
                    + "' was not found in lang/. Falling back to " + FALLBACK_LOCALE + ".");
            this.defaultLocale = FALLBACK_LOCALE;
        }
    }

    public boolean isAutoDetectLocale() {
        return autoDetectLocale;
    }

    @NotNull
    public String getDefaultLocale() {
        return defaultLocale;
    }

    /**
     * Resolves the effective locale bundle code for any {@link CommandSender}.
     * Console/non-player senders always use {@code default-locale}.
     * When {@code auto-detect-locale} is false, all players also use {@code default-locale}.
     */
    @NotNull
    public String resolveLocaleCode(@Nullable CommandSender sender) {
        if (!autoDetectLocale || !(sender instanceof Player player)) {
            return defaultLocale;
        }
        return resolveLocaleCode(player.locale());
    }

    /**
     * Resolves a Minecraft client {@link Locale} to the best matching loaded language file code.
     * <p>
     * Resolution order:
     * 1. Exact {@code lang_COUNTRY} match (e.g., {@code zh_TW}, {@code zh_CN}, {@code en_US}, or custom {@code ja_JP}).
     * 2. Chinese regional/script mapping: {@code zh_TW/zh_HK/zh_MO/Hant -> zh_TW}, {@code zh_CN/zh_SG/Hans -> zh_CN}.
     * 3. Language-only prefix match (e.g., {@code en_GB -> en_US}).
     * 4. Final fallback to {@code en_US}.
     */
    @NotNull
    public String resolveLocaleCode(@Nullable Locale clientLocale) {
        if (!autoDetectLocale) {
            return defaultLocale;
        }
        if (clientLocale == null) {
            return FALLBACK_LOCALE;
        }

        String lang = clientLocale.getLanguage().toLowerCase(Locale.ROOT);
        String country = clientLocale.getCountry().toUpperCase(Locale.ROOT);
        String script = clientLocale.getScript();

        // 1. Exact lang_COUNTRY match
        if (!lang.isEmpty() && !country.isEmpty()) {
            String exact = lang + "_" + country;
            if (bundles.containsKey(exact)) {
                return exact;
            }
        }

        // 2. Chinese regional / script mapping
        if ("zh".equals(lang)) {
            if ("TW".equals(country) || "HK".equals(country) || "MO".equals(country) || "Hant".equalsIgnoreCase(script)) {
                if (bundles.containsKey("zh_TW")) {
                    return "zh_TW";
                }
            } else if ("CN".equals(country) || "SG".equals(country) || "Hans".equalsIgnoreCase(script)) {
                if (bundles.containsKey("zh_CN")) {
                    return "zh_CN";
                }
            }
            if (bundles.containsKey("zh_TW")) {
                return "zh_TW";
            }
        }

        // 3. Language-only match (prefer en_US for en_*)
        if ("en".equals(lang) && bundles.containsKey(FALLBACK_LOCALE)) {
            return FALLBACK_LOCALE;
        }
        if (!lang.isEmpty()) {
            String prefix = lang + "_";
            for (String key : bundles.keySet()) {
                if (key.equals(lang) || key.startsWith(prefix)) {
                    return key;
                }
            }
        }

        // 4. Ultimate fallback for unrecognized locales
        return bundles.containsKey(FALLBACK_LOCALE) ? FALLBACK_LOCALE : defaultLocale;
    }

    /**
     * Retrieves a raw message string from the resolved bundle, falling back to {@code en_US}.
     */
    @NotNull
    public String getRaw(@NotNull String localeCode, @NotNull String key) {
        YamlConfiguration bundle = bundles.get(localeCode);
        if (bundle != null) {
            String value = bundle.getString(key);
            if (value != null) {
                return value;
            }
        }
        YamlConfiguration fallback = bundles.get(FALLBACK_LOCALE);
        if (fallback != null) {
            String value = fallback.getString(key);
            if (value != null) {
                return value;
            }
        }
        return key;
    }

    /**
     * Parses a localized MiniMessage template with automatic {@code <prefix>} support and caller-supplied resolvers.
     */
    @NotNull
    public Component get(@NotNull String localeCode, @NotNull String key, @NotNull TagResolver... resolvers) {
        String raw = getRaw(localeCode, key);
        String prefixRaw = getRaw(localeCode, "prefix");
        TagResolver combined = TagResolver.builder()
                .resolver(Placeholder.parsed("prefix", prefixRaw))
                .resolvers(resolvers)
                .build();
        return miniMessage.deserialize(raw, combined);
    }

    @NotNull
    public Component get(@Nullable CommandSender sender, @NotNull String key, @NotNull TagResolver... resolvers) {
        return get(resolveLocaleCode(sender), key, resolvers);
    }

    /**
     * Parses a localized component explicitly disabling default Minecraft item Lore italics.
     */
    @NotNull
    public Component getNonItalic(@NotNull String localeCode, @NotNull String key, @NotNull TagResolver... resolvers) {
        return get(localeCode, key, resolvers)
                .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    public void send(@NotNull CommandSender sender, @NotNull String key, @NotNull TagResolver... resolvers) {
        sender.sendMessage(get(sender, key, resolvers));
    }

    private void attachBundledDefaults(@NotNull String localeCode, @NotNull YamlConfiguration target) {
        YamlConfiguration bundled = loadBundledOnly(localeCode);
        if (bundled != null) {
            target.setDefaults(bundled);
        }
    }

    @Nullable
    private YamlConfiguration loadBundledOnly(@NotNull String localeCode) {
        InputStream stream = plugin.getResource("lang/" + localeCode + ".yml");
        if (stream == null) {
            return null;
        }
        try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return YamlConfiguration.loadConfiguration(reader);
        } catch (Exception ignored) {
            return null;
        }
    }

    @NotNull
    private static String normalizeLocaleKey(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return FALLBACK_LOCALE;
        }
        String trimmed = raw.trim().replace('-', '_');
        int underscore = trimmed.indexOf('_');
        if (underscore > 0 && underscore < trimmed.length() - 1) {
            String lang = trimmed.substring(0, underscore).toLowerCase(Locale.ROOT);
            String country = trimmed.substring(underscore + 1).toUpperCase(Locale.ROOT);
            return lang + "_" + country;
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }
}
