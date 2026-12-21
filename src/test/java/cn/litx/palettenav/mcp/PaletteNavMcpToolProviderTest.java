package cn.litx.palettenav.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import cn.litx.palettenav.config.NavSettings;
import cn.litx.palettenav.config.NavSettingsService;
import cn.litx.palettenav.config.NavSettingsService.LoadedSettings;
import cn.litx.palettenav.service.NavConflictException;
import cn.litx.palettenav.service.NavIconStorageService;
import cn.litx.palettenav.service.NavLinkMetaService;
import cn.litx.palettenav.service.NavManageService;
import cn.litx.palettenav.service.NavNotFoundException;
import cn.litx.palettenav.service.NavStatsService;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import reactor.core.publisher.Mono;
import run.halo.mcpserver.api.McpToolDefinition;
import run.halo.mcpserver.api.McpToolException;
import run.halo.mcpserver.api.McpToolInvocation;
import run.halo.mcpserver.api.McpToolResult;

class PaletteNavMcpToolProviderTest {

    private NavSettingsService settingsService;
    private NavManageService manageService;
    private NavLinkMetaService metaService;
    private NavIconStorageService iconStorageService;
    private NavStatsService statsService;
    private List<McpToolDefinition> tools;

    @BeforeEach
    void setUp() {
        settingsService = mock(NavSettingsService.class);
        manageService = mock(NavManageService.class);
        metaService = mock(NavLinkMetaService.class);
        iconStorageService = mock(NavIconStorageService.class);
        statsService = mock(NavStatsService.class);
        tools = new PaletteNavMcpToolProvider(settingsService, manageService, metaService,
            iconStorageService, statsService).tools().collectList().block(Duration.ofSeconds(5));
        assertNotNull(tools);
    }

    @Test
    void contributesAllDocumentedToolsWithValidSchemas() {
        assertEquals(23, tools.size());
        var names = tools.stream().map(McpToolDefinition::name).collect(Collectors.toSet());
        assertEquals(Set.of(
            "get_nav_settings", "update_nav_settings_group",
            "list_nav_categories", "create_nav_category", "update_nav_category",
            "delete_nav_category",
            "list_nav_links", "create_nav_link", "update_nav_link", "delete_nav_link",
            "move_nav_links", "copy_nav_links",
            "list_nav_search_engines", "create_nav_search_engine",
            "update_nav_search_engine", "delete_nav_search_engine",
            "list_nav_quick_links", "create_nav_quick_link", "update_nav_quick_link",
            "delete_nav_quick_link",
            "reorder_nav_items", "fetch_nav_link_meta", "get_nav_stats"
        ), names);
        assertEquals(23, tools.stream().map(McpToolDefinition::name).distinct().count());
        for (var tool : tools) {
            assertTrue(tool.name().matches("[a-z][a-z0-9_]*"), tool.name());
            assertEquals("object", tool.inputSchema().get("type"), tool.name());
            assertEquals(Boolean.FALSE, tool.inputSchema().get("additionalProperties"),
                tool.name());
            assertNotNull(tool.title(), tool.name());
            assertFalse(tool.description().isBlank(), tool.name());
            assertFalse(tool.displayTitle().isBlank(), tool.name());
            assertNotNull(tool.permission(), tool.name());
            assertNotNull(tool.handler(), tool.name());
        }
        assertEquals("导航页设置", tool("get_nav_settings").category());
        assertEquals("导航数据", tool("list_nav_categories").category());
        assertEquals("导航页工具", tool("get_nav_stats").category());
    }

    @Test
    void permissionCallbackRequiresAnAuthenticatedCaller() {
        var support = new NavMcpToolSupport();
        var invocation = new McpToolInvocation("test", Map.of());
        assertFalse(Boolean.TRUE.equals(support.authorized(invocation).block()));

        var authentication = new TestingAuthenticationToken("admin", "n/a", List.of());
        var allowed = support.authorized(invocation)
            .contextWrite(ReactiveSecurityContextHolder.withAuthentication(authentication))
            .block();
        assertEquals(Boolean.TRUE, allowed);
    }

    @Test
    void getSettingsReturnsNormalizedGroupsAndVersion() {
        when(settingsService.load()).thenReturn(Mono.just(
            new LoadedSettings(NavSettings.Snapshot.defaults(), 3L)));

        var result = call("get_nav_settings", Map.of());

        assertFalse(result.error());
        assertEquals(3L, result.structuredContent().get("configVersion"));
        @SuppressWarnings("unchecked")
        var settings = (Map<String, Object>) result.structuredContent().get("settings");
        assertEquals(Set.of("general", "appearance", "search", "icons"), settings.keySet());
        @SuppressWarnings("unchecked")
        var general = (Map<String, Object>) settings.get("general");
        assertEquals(NavSettings.General.defaults().getSiteName(), general.get("siteName"));
        @SuppressWarnings("unchecked")
        var appearance = (Map<String, Object>) settings.get("appearance");
        assertFalse(appearance.containsKey("backgroundImage"));
        assertFalse(appearance.containsKey("backgroundVideo"));
        assertTrue(appearance.containsKey("backgroundUrl"));
    }

    @Test
    void updateSettingsMapsErrorsToStableCodes() {
        when(settingsService.updateGroup("general", Map.of("siteName", "X"), 1L))
            .thenReturn(Mono.error(new NavConflictException("stale version")));
        var conflict = assertThrows(McpToolException.class, () -> call(
            "update_nav_settings_group",
            Map.of("group", "general", "patch", Map.of("siteName", "X"),
                "expectedVersion", 1)));
        assertEquals("VERSION_CONFLICT", conflict.code());

        when(settingsService.updateGroup("general", Map.of("siteName", "Y"), 2L))
            .thenReturn(Mono.error(new IllegalArgumentException("bad field")));
        var invalid = assertThrows(McpToolException.class, () -> call(
            "update_nav_settings_group",
            Map.of("group", "general", "patch", Map.of("siteName", "Y"),
                "expectedVersion", 2)));
        assertEquals("INVALID_ARGUMENT", invalid.code());

        var missingVersion = assertThrows(McpToolException.class, () -> call(
            "update_nav_settings_group",
            Map.of("group", "general", "patch", Map.of())));
        assertEquals("INVALID_ARGUMENT", missingVersion.code());
    }

    @Test
    void listLinksRequiresAConcreteCategoryOrOrphanMode() {
        var missing = assertThrows(McpToolException.class,
            () -> call("list_nav_links", Map.of()));
        assertEquals("INVALID_ARGUMENT", missing.code());

        var both = assertThrows(McpToolException.class, () -> call("list_nav_links",
            Map.of("categoryName", "cat", "orphaned", true)));
        assertEquals("INVALID_ARGUMENT", both.code());

        when(manageService.listLinks("cat", false)).thenReturn(Mono.just(List.of()));
        var result = call("list_nav_links", Map.of("categoryName", "cat"));
        assertFalse(result.error());
        @SuppressWarnings("unchecked")
        var items = (List<Object>) result.structuredContent().get("items");
        assertTrue(items.isEmpty());
        assertEquals(0, result.structuredContent().get("total"));
    }

    @Test
    void deleteMapsNotFoundAndReturnsDeletedFlag() {
        when(manageService.deleteLink("gone", 3L))
            .thenReturn(Mono.error(new NavNotFoundException("链接不存在: gone")));
        var notFound = assertThrows(McpToolException.class,
            () -> call("delete_nav_link", Map.of("name", "gone", "expectedVersion", 3)));
        assertEquals("NOT_FOUND", notFound.code());

        when(manageService.deleteLink("l1", 2L)).thenReturn(Mono.empty());
        var result = call("delete_nav_link",
            Map.of("name", "l1", "expectedVersion", 2));
        assertFalse(result.error());
        assertEquals(Boolean.TRUE, result.structuredContent().get("deleted"));

        var missingVersion = assertThrows(McpToolException.class,
            () -> call("delete_nav_link", Map.of("name", "l1")));
        assertEquals("INVALID_ARGUMENT", missingVersion.code());
    }

    @Test
    void optimisticLockingFailuresMapToVersionConflict() {
        when(manageService.createLink("cat", "X", "https://example.com", null, true))
            .thenReturn(Mono.error(
                new OptimisticLockingFailureException("stale resourceVersion")));
        var conflict = assertThrows(McpToolException.class, () -> call("create_nav_link",
            Map.of("categoryName", "cat", "displayName", "X",
                "url", "https://example.com")));
        assertEquals("VERSION_CONFLICT", conflict.code());
    }

    @Test
    void createLinkPassesDefaultsAndValidatedArguments() {
        var link = new cn.litx.palettenav.extension.NavLink();
        var metadata = new run.halo.app.extension.Metadata();
        metadata.setName("link-abc");
        metadata.setVersion(1L);
        link.setMetadata(metadata);
        var spec = new cn.litx.palettenav.extension.NavLink.Spec();
        spec.setCategoryName("cat");
        spec.setDisplayName("Example");
        spec.setUrl("https://example.com");
        spec.setIcon("");
        spec.setSort(10);
        spec.setVisible(true);
        link.setSpec(spec);
        when(manageService.createLink("cat", "Example", "https://example.com", null, true))
            .thenReturn(Mono.just(link));

        var result = call("create_nav_link",
            Map.of("categoryName", "cat", "displayName", "Example",
                "url", "https://example.com"));

        assertFalse(result.error());
        @SuppressWarnings("unchecked")
        var item = (Map<String, Object>) result.structuredContent().get("item");
        assertEquals("link-abc", item.get("name"));
        assertEquals(1L, item.get("version"));
        assertEquals("https://example.com", item.get("url"));
    }

    @Test
    void updateToolsRequireAtLeastOneChangedField() {
        var error = assertThrows(McpToolException.class, () -> call("update_nav_link",
            Map.of("name", "l1", "expectedVersion", 1)));
        assertEquals("INVALID_ARGUMENT", error.code());
        var categoryError = assertThrows(McpToolException.class, () -> call(
            "update_nav_category", Map.of("name", "cat", "expectedVersion", 1)));
        assertEquals("INVALID_ARGUMENT", categoryError.code());
        verify(manageService, never()).updateLink(any(), any(), anyLong());
        verify(manageService, never()).updateCategory(any(), any(), anyLong());
    }

    @Test
    void reorderRequiresCategoryForLinks() {
        var error = assertThrows(McpToolException.class, () -> call("reorder_nav_items",
            Map.of("kind", "NavLink", "orderedNames", List.of("l1"))));
        assertEquals("INVALID_ARGUMENT", error.code());

        when(manageService.reorder("NavCategory", null, List.of("cat-b", "cat-a"),
            Map.of("cat-b", 2L, "cat-a", 1L)))
            .thenReturn(Mono.just(new NavManageService.ReorderResult("NavCategory", null,
                List.of("cat-b", "cat-a"), 2)));
        var result = call("reorder_nav_items",
            Map.of("kind", "NavCategory", "orderedNames", List.of("cat-b", "cat-a"),
                "expectedVersions", Map.of("cat-b", 2, "cat-a", 1)));
        assertFalse(result.error());
        assertEquals(List.of("cat-b", "cat-a"), result.structuredContent().get("order"));
        assertEquals(2, result.structuredContent().get("count"));
    }

    @Test
    void moveLinksPassesExpectedVersionsAndReportsSkipped() {
        var moved = new cn.litx.palettenav.extension.NavLink();
        var metadata = new run.halo.app.extension.Metadata();
        metadata.setName("l1");
        metadata.setVersion(4L);
        moved.setMetadata(metadata);
        var spec = new cn.litx.palettenav.extension.NavLink.Spec();
        spec.setCategoryName("cat-b");
        spec.setDisplayName("L1");
        spec.setUrl("https://example.com/l1");
        moved.setSpec(spec);
        when(manageService.moveLinks(List.of("l1", "l2"), "cat-b",
            Map.of("l1", 4L, "l2", 5L)))
            .thenReturn(Mono.just(new NavManageService.MoveResult(List.of(moved), 1)));

        var result = call("move_nav_links",
            Map.of("names", List.of("l1", "l2"), "categoryName", "cat-b",
                "expectedVersions", Map.of("l1", 4, "l2", 5)));
        assertFalse(result.error());
        assertEquals(1, result.structuredContent().get("moved"));
        assertEquals(1, result.structuredContent().get("skipped"));
        @SuppressWarnings("unchecked")
        var items = (List<Object>) result.structuredContent().get("items");
        assertEquals(1, items.size());

        var missing = assertThrows(McpToolException.class, () -> call("move_nav_links",
            Map.of("names", List.of("l1"), "categoryName", "cat-b")));
        assertEquals("INVALID_ARGUMENT", missing.code());
    }

    @Test
    void fetchLinkMetaStoresIconOnlyForFetchedPages() {
        when(metaService.fetchMeta("https://ok.example.com")).thenReturn(Mono.just(
            new cn.litx.palettenav.dto.NavLinkMeta("https://ok.example.com", "OK",
                "https://ok.example.com/favicon.ico", true)));
        when(iconStorageService.store("https://ok.example.com/favicon.ico"))
            .thenReturn(Mono.just("/upload/ok.png"));
        var fetched = call("fetch_nav_link_meta", Map.of("url", "https://ok.example.com"));
        assertEquals(Boolean.TRUE, fetched.structuredContent().get("fetched"));
        assertEquals("/upload/ok.png", fetched.structuredContent().get("icon"));
        assertEquals("OK", fetched.structuredContent().get("name"));

        when(metaService.fetchMeta("https://down.example.com")).thenReturn(Mono.just(
            new cn.litx.palettenav.dto.NavLinkMeta("https://down.example.com", "Down",
                "https://down.example.com/favicon.ico", false)));
        var fallback = call("fetch_nav_link_meta", Map.of("url", "https://down.example.com"));
        assertEquals(Boolean.FALSE, fallback.structuredContent().get("fetched"));
        assertEquals("https://down.example.com/favicon.ico",
            fallback.structuredContent().get("icon"));
        verify(iconStorageService, never()).store("https://down.example.com/favicon.ico");
    }

    @Test
    void getStatsReturnsDashboardFields() {
        when(statsService.dashboardStats()).thenReturn(Mono.just(
            new cn.litx.palettenav.dto.NavDashboardStats(5, 10, 2, 100, List.of())));
        var result = call("get_nav_stats", Map.of());
        assertFalse(result.error());
        assertEquals(5L, result.structuredContent().get("linkCount"));
        assertEquals(10L, result.structuredContent().get("todayPv"));
        assertEquals(2L, result.structuredContent().get("todayUv"));
        assertEquals(100L, result.structuredContent().get("totalPv"));
    }

    private Map<String, Object> arguments(Object... pairs) {
        var map = new LinkedHashMap<String, Object>();
        for (var index = 0; index < pairs.length; index += 2) {
            map.put((String) pairs[index], pairs[index + 1]);
        }
        return map;
    }

    private McpToolDefinition tool(String name) {
        return tools.stream().filter(item -> item.name().equals(name)).findFirst()
            .orElseThrow();
    }

    private McpToolResult call(String name, Map<String, Object> arguments) {
        return tool(name).handler().execute(new McpToolInvocation(name, arguments)).block();
    }
}
