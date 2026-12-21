package cn.litx.palettenav.config;

import cn.litx.palettenav.config.NavSettings.Appearance;
import cn.litx.palettenav.config.NavSettings.General;
import cn.litx.palettenav.config.NavSettings.Icons;
import cn.litx.palettenav.config.NavSettings.Search;
import cn.litx.palettenav.config.NavSettings.Snapshot;
import cn.litx.palettenav.service.NavConflictException;
import cn.litx.palettenav.service.NavMediaType;
import cn.litx.palettenav.service.NavNotFoundException;
import cn.litx.palettenav.service.NavUrlValidator;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;
import run.halo.app.extension.ConfigMap;
import run.halo.app.extension.ReactiveExtensionClient;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the four setting groups from the plugin-owned business ConfigMap and always
 * falls back to safe defaults.
 *
 * <p>The ConfigMap is read directly instead of through Halo's
 * {@code ReactiveSettingFetcher}: that fetcher is bound to {@code spec.configMapName},
 * and this plugin intentionally does not declare it, because Halo's "uninstall and
 * delete config" deletes that ConfigMap while these settings are business data that
 * must survive an uninstall / reinstall.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NavSettingsService {

    /** Jackson 3's shared mapper, matching how Halo's own setting fetcher parses groups. */
    private static final JsonMapper JSON_MAPPER = JsonMapper.shared();

    private static final TypeReference<LinkedHashMap<String, Object>> OBJECT_MAP =
        new TypeReference<>() {
        };

    /** Groups writable through {@link #updateGroup(String, Map, long)}. */
    public static final Set<String> GROUPS = Set.of(
        NavSettings.GROUP_GENERAL,
        NavSettings.GROUP_APPEARANCE,
        NavSettings.GROUP_SEARCH,
        NavSettings.GROUP_ICONS
    );

    /** Upper bounds for user-facing string settings (characters). */
    private static final Map<String, Integer> MAX_LENGTHS = Map.ofEntries(
        Map.entry("general.siteName", 100),
        Map.entry("general.siteDescription", 500),
        Map.entry("general.siteKeywords", 500),
        Map.entry("general.logoUrl", 2048),
        Map.entry("general.brandText", 100),
        Map.entry("general.copyright", 20000),
        Map.entry("general.icp", 100),
        Map.entry("general.gonganbei", 100),
        Map.entry("general.icpLogoUrl", 2048),
        Map.entry("general.gonganbeiLogoUrl", 2048),
        Map.entry("general.trustedProxyIps", 2000),
        Map.entry("appearance.backgroundUrl", 2048),
        Map.entry("icons.policyName", 253),
        Map.entry("icons.groupName", 253)
    );

    private static final Map<String, String> IMAGE_URL_KEYS = Map.of(
        "general.logoUrl", "logoUrl",
        "general.icpLogoUrl", "icpLogoUrl",
        "general.gonganbeiLogoUrl", "gonganbeiLogoUrl",
        "appearance.backgroundUrl", "backgroundUrl"
    );

    private static final Set<String> LEGACY_APPEARANCE_KEYS =
        Set.of("backgroundImage", "backgroundVideo");

    private final ReactiveExtensionClient client;

    public Mono<Snapshot> get() {
        return client.fetch(ConfigMap.class, NavSettings.CONFIG_MAP_NAME)
            .map(configMap -> snapshot(configMap.getData()))
            .defaultIfEmpty(Snapshot.defaults())
            .onErrorResume(error -> {
                log.warn("Failed to read Palette Nav settings, using defaults: {}",
                    error.toString());
                return Mono.just(Snapshot.defaults());
            });
    }

    /**
     * Reads the normalized settings together with the ConfigMap's
     * {@code metadata.version}. A missing ConfigMap reports the defaults with version 0
     * instead of failing, matching the console's "never saved" state.
     */
    public Mono<LoadedSettings> load() {
        return client.fetch(ConfigMap.class, NavSettings.CONFIG_MAP_NAME)
            .map(configMap -> new LoadedSettings(snapshot(configMap.getData()),
                versionOf(configMap)))
            .defaultIfEmpty(new LoadedSettings(Snapshot.defaults(), 0L));
    }

    /**
     * Applies a flat JSON Merge Patch to one setting group after checking
     * {@code expectedVersion}. A {@code null} patch value resets that field to its
     * product default. Other groups and unknown keys in the ConfigMap are preserved.
     *
     * <p>Validation is strict for the patched keys (unknown fields, wrong types,
     * invalid enum values and unsafe image URLs are rejected) while the merged group
     * still goes through {@link Snapshot} normalization, so a legacy stored value does
     * not block an unrelated update.</p>
     */
    public Mono<LoadedSettings> updateGroup(String group, Map<String, Object> patch,
        long expectedVersion) {
        if (!StringUtils.hasText(group) || !GROUPS.contains(group)) {
            return Mono.error(new IllegalArgumentException(
                "不支持的设置分组: " + group + "，可选值: general, appearance, search, icons"));
        }
        var normalizedPatch = patch == null ? Map.<String, Object>of() : patch;
        var groupType = groupType(group);
        var fields = writableFields(groupType);
        // Validate before touching the store so a bad request never reads the ConfigMap.
        for (var entry : normalizedPatch.entrySet()) {
            validatePatchField(group, fields, entry.getKey(), entry.getValue());
        }
        return client.fetch(ConfigMap.class, NavSettings.CONFIG_MAP_NAME)
            .switchIfEmpty(Mono.error(new NavNotFoundException(
                "设置配置不存在，请重启 Palette Nav 插件后重试")))
            .flatMap(configMap -> {
                var currentVersion = versionOf(configMap);
                if (currentVersion != expectedVersion) {
                    return Mono.error(new NavConflictException(
                        "设置已被修改（当前版本 " + currentVersion + "，请求版本 "
                            + expectedVersion + "），请重新读取后再试"));
                }
                if (normalizedPatch.isEmpty()) {
                    return Mono.just(new LoadedSettings(snapshot(configMap.getData()),
                        currentVersion));
                }
                var merged = mergeGroup(configMap.getData(), group, normalizedPatch);
                var normalized = normalizeGroup(group, merged);
                var serialized = serializeGroup(group, normalized);
                var data = configMap.getData() == null
                    ? new LinkedHashMap<String, String>()
                    : new LinkedHashMap<>(configMap.getData());
                data.put(group, serialized);
                configMap.setData(data);
                return client.update(configMap)
                    .map(updated -> new LoadedSettings(snapshot(updated.getData()),
                        versionOf(updated)));
            });
    }

    private static long versionOf(ConfigMap configMap) {
        var metadata = configMap.getMetadata();
        var version = metadata == null ? null : metadata.getVersion();
        return version == null ? 0L : version;
    }

    private static Class<?> groupType(String group) {
        return switch (group) {
            case NavSettings.GROUP_GENERAL -> General.class;
            case NavSettings.GROUP_APPEARANCE -> Appearance.class;
            case NavSettings.GROUP_SEARCH -> Search.class;
            case NavSettings.GROUP_ICONS -> Icons.class;
            default -> throw new IllegalArgumentException("不支持的设置分组: " + group);
        };
    }

    /** Field names of a group class mapped to their declared Java type. */
    private static Map<String, Class<?>> writableFields(Class<?> type) {
        var fields = new LinkedHashMap<String, Class<?>>();
        Arrays.stream(type.getDeclaredFields())
            .filter(field -> !Modifier.isStatic(field.getModifiers()))
            .filter(field -> !field.isSynthetic())
            .filter(field -> !field.isAnnotationPresent(Deprecated.class))
            .forEach(field -> fields.put(field.getName(), field.getType()));
        return fields;
    }

    private static void validatePatchField(String group, Map<String, Class<?>> fields,
        String key, Object value) {
        var expectedType = fields.get(key);
        if (expectedType == null) {
            throw new IllegalArgumentException(
                "未知设置项: " + group + "." + key + "，可用字段: "
                    + String.join(", ", fields.keySet()));
        }
        if (value == null) {
            return;
        }
        if (expectedType == String.class) {
            if (!(value instanceof String text)) {
                throw new IllegalArgumentException(
                    group + "." + key + " 必须是字符串");
            }
            validateStringValue(group, key, text);
            return;
        }
        if (expectedType == Boolean.class) {
            if (!(value instanceof Boolean)) {
                throw new IllegalArgumentException(
                    group + "." + key + " 必须是布尔值");
            }
            return;
        }
        throw new IllegalArgumentException(group + "." + key + " 不支持的类型");
    }

    private static void validateStringValue(String group, String key, String text) {
        var qualified = group + "." + key;
        var maxLength = MAX_LENGTHS.get(qualified);
        if (maxLength != null && text.length() > maxLength) {
            throw new IllegalArgumentException(
                qualified + " 长度不能超过 " + maxLength + " 个字符");
        }
        if ((group + "." + key).equals("appearance.defaultColor")) {
            var color = text.trim().toLowerCase(Locale.ROOT);
            if (!NavSettings.COLORS.contains(color)) {
                throw new IllegalArgumentException(
                    "appearance.defaultColor 必须是 " + NavSettings.COLORS + " 之一");
            }
        }
        if ((group + "." + key).equals("appearance.defaultNightMode")) {
            var mode = text.trim().toLowerCase(Locale.ROOT);
            if (!NavSettings.NIGHT_MODES.contains(mode)) {
                throw new IllegalArgumentException(
                    "appearance.defaultNightMode 必须是 " + NavSettings.NIGHT_MODES + " 之一");
            }
        }
        if ((group + "." + key).equals("appearance.backgroundType")) {
            if (!NavMediaType.isValid(text.trim())) {
                throw new IllegalArgumentException(
                    "appearance.backgroundType 必须是 image 或 video");
            }
        }
        var imageKey = IMAGE_URL_KEYS.get(qualified);
        if (imageKey != null && StringUtils.hasText(text)
            && !NavUrlValidator.isSafeImageUrl(text)) {
            throw new IllegalArgumentException(
                qualified + " 必须是 http(s) 地址或以 / 开头的站内路径");
        }
    }

    private static LinkedHashMap<String, Object> mergeGroup(Map<String, String> data,
        String group, Map<String, Object> patch) {
        var merged = new LinkedHashMap<String, Object>();
        var raw = data == null ? null : data.get(group);
        if (StringUtils.hasText(raw)) {
            try {
                var parsed = JSON_MAPPER.readValue(raw, OBJECT_MAP);
                if (parsed != null) {
                    merged.putAll(parsed);
                }
            } catch (JacksonException error) {
                // A malformed stored group is replaced by the patched values and
                // group defaults, matching how reads fall back for that group.
                log.warn("Replacing malformed setting group {} during update: {}", group,
                    error.toString());
            }
        }
        for (var entry : patch.entrySet()) {
            if (entry.getValue() == null) {
                merged.remove(entry.getKey());
            } else {
                merged.put(entry.getKey(), entry.getValue());
            }
        }
        return merged;
    }

    private static Object normalizeGroup(String group, LinkedHashMap<String, Object> merged) {
        try {
            var json = JSON_MAPPER.writeValueAsString(merged);
            return switch (group) {
                case NavSettings.GROUP_GENERAL ->
                    JSON_MAPPER.readValue(json, General.class).normalized();
                case NavSettings.GROUP_APPEARANCE ->
                    JSON_MAPPER.readValue(json, Appearance.class).normalized();
                case NavSettings.GROUP_SEARCH ->
                    JSON_MAPPER.readValue(json, Search.class).normalized();
                case NavSettings.GROUP_ICONS ->
                    JSON_MAPPER.readValue(json, Icons.class).normalized();
                default -> throw new IllegalArgumentException("不支持的设置分组: " + group);
            };
        } catch (JacksonException error) {
            throw new IllegalArgumentException("设置内容类型不合法: " + error.getMessage(),
                error);
        }
    }

    private static String serializeGroup(String group, Object normalized) {
        var map = JSON_MAPPER.convertValue(normalized, OBJECT_MAP);
        if (NavSettings.GROUP_APPEARANCE.equals(group)) {
            // The merged background keys replace the legacy split fields; never write
            // the deprecated keys back (same as the console settings save).
            LEGACY_APPEARANCE_KEYS.forEach(map::remove);
        }
        return JSON_MAPPER.writeValueAsString(map);
    }

    private static Snapshot snapshot(Map<String, String> data) {
        var values = data == null ? Map.<String, String>of() : data;
        return new Snapshot(
            group(values, NavSettings.GROUP_GENERAL, General.class, General.defaults())
                .normalized(),
            group(values, NavSettings.GROUP_APPEARANCE, Appearance.class,
                Appearance.defaults()).normalized(),
            group(values, NavSettings.GROUP_SEARCH, Search.class, Search.defaults())
                .normalized(),
            group(values, NavSettings.GROUP_ICONS, Icons.class, Icons.defaults()).normalized()
        );
    }

    /**
     * Parses one config group; a missing, blank or malformed value falls back to the
     * group's defaults instead of failing the whole page.
     */
    private static <T> T group(Map<String, String> data, String group, Class<T> type,
        T fallback) {
        var json = data.get(group);
        if (json == null || json.isBlank()) {
            return fallback;
        }
        try {
            var parsed = JSON_MAPPER.readValue(json, type);
            return parsed == null ? fallback : parsed;
        } catch (JacksonException error) {
            log.warn("Failed to parse setting group {}, using defaults: {}", group,
                error.toString());
            return fallback;
        }
    }

    /** Normalized settings plus the ConfigMap version needed for optimistic updates. */
    public record LoadedSettings(Snapshot snapshot, long version) {
    }
}
