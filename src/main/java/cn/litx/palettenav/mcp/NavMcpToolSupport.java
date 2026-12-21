package cn.litx.palettenav.mcp;

import cn.litx.palettenav.extension.NavCategory;
import cn.litx.palettenav.extension.NavLink;
import cn.litx.palettenav.extension.NavQuickLink;
import cn.litx.palettenav.extension.NavSearchEngine;
import cn.litx.palettenav.service.NavConflictException;
import cn.litx.palettenav.service.NavNotFoundException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.security.authentication.AuthenticationTrustResolver;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import reactor.core.publisher.Mono;
import run.halo.mcpserver.api.McpToolException;
import run.halo.mcpserver.api.McpToolInvocation;
import run.halo.mcpserver.api.McpToolResult;

/**
 * Shared building blocks for the Palette Nav MCP tools: JSON schemas, strict argument
 * parsing, authorization callback and error mapping.
 *
 * <p>All argument errors become {@link McpToolException} with stable codes so an agent
 * can distinguish bad input ({@code INVALID_ARGUMENT}), stale versions
 * ({@code VERSION_CONFLICT}), missing resources ({@code NOT_FOUND}) and authorization
 * failures ({@code FORBIDDEN}).</p>
 */
@Slf4j
final class NavMcpToolSupport {

    private final AuthenticationTrustResolver authTrustResolver =
        new AuthenticationTrustResolverImpl();

    /**
     * Authorization callback. The MCP Server already validated the access key and
     * its per-tool allowlist before invoking this callback; checking the security
     * context rejects unauthenticated invocations as a second line of defence.
     */
    Mono<Boolean> authorized(McpToolInvocation invocation) {
        return ReactiveSecurityContextHolder.getContext()
            .map(SecurityContext::getAuthentication)
            .map(authTrustResolver::isAuthenticated)
            .defaultIfEmpty(false);
    }

    /**
     * Runs a handler, converting synchronous throws and reactive errors to stable
     * MCP tool errors and logging unexpected failures.
     */
    <T> Mono<T> guarded(Supplier<Mono<T>> action) {
        Mono<T> result;
        try {
            result = action.get();
        } catch (Throwable error) {
            return Mono.error(mapError(error));
        }
        if (result == null) {
            return Mono.error(new McpToolException("INTERNAL", "工具没有返回结果"));
        }
        return result.onErrorMap(this::mapError);
    }

    private Throwable mapError(Throwable error) {
        if (error instanceof McpToolException) {
            return error;
        }
        if (error instanceof NavConflictException) {
            return new McpToolException("VERSION_CONFLICT", message(error));
        }
        if (error instanceof NavNotFoundException) {
            return new McpToolException("NOT_FOUND", message(error));
        }
        if (error instanceof OptimisticLockingFailureException) {
            return new McpToolException("VERSION_CONFLICT",
                "资源已被并发修改，请重新读取后再试");
        }
        if (error instanceof IllegalArgumentException) {
            return new McpToolException("INVALID_ARGUMENT", message(error));
        }
        log.warn("Palette Nav MCP tool failed unexpectedly", error);
        return new McpToolException("INTERNAL", "内部错误，请稍后重试");
    }

    private static String message(Throwable error) {
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }

    /* ------------------------------- Results ------------------------------- */

    static McpToolResult success(Map<String, Object> structured, String text) {
        return McpToolResult.success(structured, text);
    }

    /* -------------------------------- Schemas ------------------------------- */

    static Map<String, Object> objectSchema(Map<String, Object> properties,
        List<String> required) {
        var schema = new LinkedHashMap<String, Object>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", required);
        schema.put("additionalProperties", false);
        return schema;
    }

    static Map<String, Object> string(String description) {
        var schema = new LinkedHashMap<String, Object>();
        schema.put("type", "string");
        schema.put("description", description);
        return schema;
    }

    static Map<String, Object> nonEmptyString(String description, Integer maxLength) {
        var schema = string(description);
        schema.put("minLength", 1);
        if (maxLength != null) {
            schema.put("maxLength", maxLength);
        }
        return schema;
    }

    static Map<String, Object> optionalString(String description, Integer maxLength) {
        var schema = string(description);
        if (maxLength != null) {
            schema.put("maxLength", maxLength);
        }
        return schema;
    }

    static Map<String, Object> bool(String description) {
        var schema = new LinkedHashMap<String, Object>();
        schema.put("type", "boolean");
        schema.put("description", description);
        return schema;
    }

    static Map<String, Object> integer(String description, long minimum) {
        var schema = new LinkedHashMap<String, Object>();
        schema.put("type", "integer");
        schema.put("description", description);
        schema.put("minimum", minimum);
        return schema;
    }

    static Map<String, Object> enumString(String description, List<String> values) {
        var schema = new LinkedHashMap<String, Object>();
        schema.put("type", "string");
        schema.put("description", description);
        schema.put("enum", values);
        return schema;
    }

    static Map<String, Object> stringArray(String description, int minItems) {
        var schema = new LinkedHashMap<String, Object>();
        schema.put("type", "array");
        schema.put("description", description);
        schema.put("items", string("条目"));
        schema.put("minItems", minItems);
        schema.put("uniqueItems", true);
        return schema;
    }

    static Map<String, Object> arbitraryObject(String description) {
        var schema = new LinkedHashMap<String, Object>();
        schema.put("type", "object");
        schema.put("description", description);
        schema.put("additionalProperties", true);
        return schema;
    }

    static Map<String, Object> versionMap(String description) {
        var schema = new LinkedHashMap<String, Object>();
        schema.put("type", "object");
        schema.put("description", description);
        schema.put("additionalProperties", integer("当前 metadata.version。", 0));
        return schema;
    }

    /* ------------------------------ Arguments ------------------------------ */

    static String requiredString(McpToolInvocation invocation, String key) {
        var value = invocation.arguments().get(key);
        if (!(value instanceof String text) || text.isBlank()) {
            throw invalid(key + " 必须是非空字符串");
        }
        return text;
    }

    static String optionalString(McpToolInvocation invocation, String key) {
        if (!invocation.arguments().containsKey(key) || invocation.arguments().get(key) == null) {
            return null;
        }
        var value = invocation.arguments().get(key);
        if (!(value instanceof String text)) {
            throw invalid(key + " 必须是字符串");
        }
        return text;
    }

    static Boolean optionalBoolean(McpToolInvocation invocation, String key) {
        if (!invocation.arguments().containsKey(key) || invocation.arguments().get(key) == null) {
            return null;
        }
        var value = invocation.arguments().get(key);
        if (!(value instanceof Boolean flag)) {
            throw invalid(key + " 必须是布尔值");
        }
        return flag;
    }

    static Boolean booleanOr(McpToolInvocation invocation, String key, boolean fallback) {
        var value = optionalBoolean(invocation, key);
        return value == null ? fallback : value;
    }

    static long requiredLong(McpToolInvocation invocation, String key) {
        return toLong(invocation.arguments().get(key), key);
    }

    private static long toLong(Object value, String key) {
        if (!(value instanceof Number number)) {
            throw invalid(key + " 必须是整数");
        }
        if (number instanceof Double || number instanceof Float) {
            var doubleValue = number.doubleValue();
            if (doubleValue != Math.rint(doubleValue)) {
                throw invalid(key + " 必须是整数");
            }
        }
        var result = number.longValue();
        if (result < 0) {
            throw invalid(key + " 不能小于 0");
        }
        return result;
    }

    static Map<String, Long> requiredVersionMap(McpToolInvocation invocation, String key) {
        var value = invocation.arguments().get(key);
        if (!(value instanceof Map<?, ?> map)) {
            throw invalid(key + " 必须是对象");
        }
        var result = new LinkedHashMap<String, Long>();
        for (var entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String rawName) || rawName.isBlank()) {
                throw invalid(key + " 的字段名必须是非空字符串");
            }
            var name = rawName.trim();
            if (result.containsKey(name)) {
                throw invalid(key + " 包含重复的名称: " + name);
            }
            result.put(name, toLong(entry.getValue(), key + "." + name));
        }
        return result;
    }

    static Map<String, Object> requiredMap(McpToolInvocation invocation, String key) {
        var value = invocation.arguments().get(key);
        if (!(value instanceof Map<?, ?> map)) {
            throw invalid(key + " 必须是对象");
        }
        var result = new LinkedHashMap<String, Object>();
        for (var entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String name)) {
                throw invalid(key + " 的字段名必须是字符串");
            }
            result.put(name, entry.getValue());
        }
        return result;
    }

    static List<String> requiredStringList(McpToolInvocation invocation, String key) {
        var value = invocation.arguments().get(key);
        if (!(value instanceof List<?> list) || list.isEmpty()) {
            throw invalid(key + " 必须是非空字符串数组");
        }
        var result = new ArrayList<String>();
        for (var item : list) {
            if (!(item instanceof String text) || text.isBlank()) {
                throw invalid(key + " 的每一项都必须是非空字符串");
            }
            result.add(text);
        }
        return result;
    }

    /** Adds a string argument to a change map when present; null clears nullable fields. */
    static void stringChange(McpToolInvocation invocation, Map<String, Object> changes,
        String key, boolean nullable) {
        if (!invocation.arguments().containsKey(key)) {
            return;
        }
        var value = invocation.arguments().get(key);
        if (value == null) {
            if (!nullable) {
                throw invalid(key + " 必须是字符串");
            }
            changes.put(key, null);
            return;
        }
        if (!(value instanceof String text)) {
            throw invalid(key + " 必须是字符串");
        }
        changes.put(key, text);
    }

    static void booleanChange(McpToolInvocation invocation, Map<String, Object> changes,
        String key) {
        if (!invocation.arguments().containsKey(key)) {
            return;
        }
        var value = invocation.arguments().get(key);
        if (!(value instanceof Boolean flag)) {
            throw invalid(key + " 必须是布尔值");
        }
        changes.put(key, flag);
    }

    static void requireChanges(Map<String, Object> changes) {
        if (changes.isEmpty()) {
            throw invalid("至少需要提供一个要修改的字段");
        }
    }

    private static McpToolException invalid(String message) {
        return new McpToolException("INVALID_ARGUMENT", message);
    }

    /* ------------------------------- Views -------------------------------- */

    static long versionOf(run.halo.app.extension.Extension extension) {
        var metadata = extension.getMetadata();
        return metadata == null || metadata.getVersion() == null ? 0L : metadata.getVersion();
    }

    static Map<String, Object> categoryView(NavCategory category, Long linkCount) {
        var view = new LinkedHashMap<String, Object>();
        var spec = category.getSpec();
        view.put("name", nameOf(category));
        view.put("version", versionOf(category));
        view.put("displayName", spec.getDisplayName());
        view.put("icon", spec.getIcon());
        view.put("sort", spec.getSort());
        view.put("visible", !Boolean.FALSE.equals(spec.getVisible()));
        if (linkCount != null) {
            view.put("linkCount", linkCount);
        }
        return view;
    }

    static Map<String, Object> linkView(NavLink link) {
        var view = new LinkedHashMap<String, Object>();
        var spec = link.getSpec();
        view.put("name", nameOf(link));
        view.put("version", versionOf(link));
        view.put("categoryName", spec.getCategoryName());
        view.put("displayName", spec.getDisplayName());
        view.put("url", spec.getUrl());
        view.put("icon", spec.getIcon());
        view.put("sort", spec.getSort());
        view.put("visible", !Boolean.FALSE.equals(spec.getVisible()));
        return view;
    }

    static Map<String, Object> searchEngineView(NavSearchEngine engine) {
        var view = new LinkedHashMap<String, Object>();
        var spec = engine.getSpec();
        view.put("name", nameOf(engine));
        view.put("version", versionOf(engine));
        view.put("alias", spec.getAlias());
        view.put("displayName", spec.getDisplayName());
        view.put("hint", spec.getHint());
        view.put("urlTemplate", spec.getUrlTemplate());
        view.put("mobileUrlTemplate", spec.getMobileUrlTemplate());
        view.put("icon", spec.getIcon());
        view.put("sort", spec.getSort());
        view.put("visible", !Boolean.FALSE.equals(spec.getVisible()));
        return view;
    }

    static Map<String, Object> quickLinkView(NavQuickLink quickLink) {
        var view = new LinkedHashMap<String, Object>();
        var spec = quickLink.getSpec();
        view.put("name", nameOf(quickLink));
        view.put("version", versionOf(quickLink));
        view.put("displayName", spec.getDisplayName());
        view.put("url", spec.getUrl());
        view.put("openInNewTab", !Boolean.FALSE.equals(spec.getOpenInNewTab()));
        view.put("sort", spec.getSort());
        view.put("visible", !Boolean.FALSE.equals(spec.getVisible()));
        return view;
    }

    private static String nameOf(run.halo.app.extension.Extension extension) {
        return extension.getMetadata() == null || extension.getMetadata().getName() == null
            ? "" : extension.getMetadata().getName();
    }

    static Set<String> setOf(String... values) {
        return Set.of(values);
    }
}
