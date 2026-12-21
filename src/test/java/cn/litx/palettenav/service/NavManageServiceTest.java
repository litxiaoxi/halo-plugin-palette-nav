package cn.litx.palettenav.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import cn.litx.palettenav.dto.ReorderRequest;
import cn.litx.palettenav.extension.NavCategory;
import cn.litx.palettenav.extension.NavLink;
import cn.litx.palettenav.extension.NavQuickLink;
import cn.litx.palettenav.extension.NavSearchEngine;
import java.time.Duration;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import run.halo.app.extension.Metadata;
import run.halo.app.extension.ReactiveExtensionClient;

class NavManageServiceTest {

    private ReactiveExtensionClient client;
    private NavConsoleService consoleService;
    private NavManageService service;

    @BeforeEach
    void setUp() {
        client = mock(ReactiveExtensionClient.class);
        consoleService = mock(NavConsoleService.class);
        service = new NavManageService(client, consoleService);
    }

    @Test
    void createCategoryAppendsAfterLargestSortAndDefaultsVisible() {
        var existing = NavEntitySupportTest.category("cat-old", 30, true);
        stubList(NavCategory.class, existing);
        when(client.create(any(NavCategory.class)))
            .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        var created = service.createCategory("  Tools  ", "pn-cat-tools", null)
            .block(Duration.ofSeconds(5));

        assertNotNull(created);
        assertTrue(created.getMetadata().getName().startsWith("cat-"));
        assertEquals("Tools", created.getSpec().getDisplayName());
        assertEquals("pn-cat-tools", created.getSpec().getIcon());
        assertEquals(40, created.getSpec().getSort());
        assertTrue(created.getSpec().getVisible());
    }

    @Test
    void createCategoryRejectsInvalidInputWithoutTouchingTheStore() {
        assertThrows(IllegalArgumentException.class,
            () -> service.createCategory(" ", "", true).block(Duration.ofSeconds(5)));
        assertThrows(IllegalArgumentException.class, () -> service
            .createCategory("x".repeat(51), "", true).block(Duration.ofSeconds(5)));
        var unsafeSvg = assertThrows(IllegalArgumentException.class, () -> service
            .createCategory("OK", "<svg onload=alert(1)></svg>", true)
            .block(Duration.ofSeconds(5)));
        assertTrue(unsafeSvg.getMessage().contains("SVG"));

        verifyNoInteractions(client, consoleService);
    }

    @Test
    void updateCategoryRejectsStaleVersionAndLeavesEntityUntouched() {
        var category = NavEntitySupportTest.category("cat-1", 10, true);
        category.getMetadata().setVersion(5L);
        when(client.fetch(NavCategory.class, "cat-1")).thenReturn(Mono.just(category));

        var error = assertThrows(NavConflictException.class, () -> service
            .updateCategory("cat-1", Map.of("displayName", "New"), 4L)
            .block(Duration.ofSeconds(5)));

        assertTrue(error.getMessage().contains("5"));
        assertEquals("cat-1", category.getSpec().getDisplayName());
        verify(client, never()).update(any(NavCategory.class));
    }

    @Test
    void updateCategoryAppliesOnlyProvidedFields() {
        var category = NavEntitySupportTest.category("cat-1", 10, true);
        category.getSpec().setIcon("pn-cat-old");
        category.getMetadata().setVersion(2L);
        when(client.fetch(NavCategory.class, "cat-1")).thenReturn(Mono.just(category));
        when(client.update(any(NavCategory.class)))
            .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        var changes = new LinkedHashMap<String, Object>();
        changes.put("displayName", "Renamed");
        changes.put("visible", false);
        var updated = service.updateCategory("cat-1", changes, 2L).block(Duration.ofSeconds(5));

        assertNotNull(updated);
        assertEquals("Renamed", updated.getSpec().getDisplayName());
        assertFalse(updated.getSpec().getVisible());
        assertEquals("pn-cat-old", updated.getSpec().getIcon());

        assertThrows(IllegalArgumentException.class, () -> service
            .updateCategory("cat-1", Map.of("sort", 99), 2L).block(Duration.ofSeconds(5)));
    }

    @Test
    void createLinkValidatesBeforeReadingAndAppendsToCategory() {
        assertThrows(IllegalArgumentException.class, () -> service
            .createLink("cat", "Bad", "javascript:alert(1)", "", true)
            .block(Duration.ofSeconds(5)));
        verifyNoInteractions(client);

        var category = NavEntitySupportTest.category("cat", 10, true);
        when(client.fetch(NavCategory.class, "cat")).thenReturn(Mono.just(category));
        stubList(NavLink.class, link("l1", "cat", 20), link("l2", "cat", 5));
        when(client.create(any(NavLink.class)))
            .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        var created = service.createLink("cat", "Example", "https://example.com", "🌐", null)
            .block(Duration.ofSeconds(5));

        assertNotNull(created);
        assertEquals("cat", created.getSpec().getCategoryName());
        assertEquals("https://example.com", created.getSpec().getUrl());
        assertEquals(30, created.getSpec().getSort());
        assertTrue(created.getSpec().getVisible());
        assertTrue(created.getMetadata().getName().startsWith("link-"));
    }

    @Test
    void updateLinkMovingCategoryAppendsToTargetAndChecksVersion() {
        var link = link("l1", "cat-a", 10);
        link.getMetadata().setVersion(3L);
        var target = NavEntitySupportTest.category("cat-b", 10, true);
        var existingTarget = link("l2", "cat-b", 50);
        when(client.fetch(NavLink.class, "l1")).thenReturn(Mono.just(link));
        when(client.fetch(NavCategory.class, "cat-b")).thenReturn(Mono.just(target));
        stubList(NavLink.class, existingTarget);
        when(client.update(any(NavLink.class)))
            .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        assertThrows(NavConflictException.class, () -> service
            .updateLink("l1", Map.of("categoryName", "cat-b"), 2L)
            .block(Duration.ofSeconds(5)));
        assertEquals("cat-a", link.getSpec().getCategoryName());

        var updated = service.updateLink("l1", Map.of("categoryName", "cat-b"), 3L)
            .block(Duration.ofSeconds(5));

        assertNotNull(updated);
        assertEquals("cat-b", updated.getSpec().getCategoryName());
        assertEquals(60, updated.getSpec().getSort());
    }

    @Test
    void moveLinksPreFetchesAllSourcesBeforeUpdating() {
        var target = NavEntitySupportTest.category("cat-b", 10, true);
        when(client.fetch(NavCategory.class, "cat-b")).thenReturn(Mono.just(target));
        when(client.fetch(NavLink.class, "l1")).thenReturn(Mono.just(link("l1", "cat-a", 0)));
        when(client.fetch(NavLink.class, "missing")).thenReturn(Mono.empty());
        stubList(NavLink.class, link("l9", "cat-b", 20));
        when(client.update(any(NavLink.class)))
            .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        assertThrows(NavNotFoundException.class, () -> service
            .moveLinks(List.of("l1", "missing"), "cat-b", Map.of("l1", 0L, "missing", 0L))
            .block(Duration.ofSeconds(5)));
        verify(client, never()).update(any(NavLink.class));

        var result = service.moveLinks(List.of("l1"), "cat-b", Map.of("l1", 0L))
            .block(Duration.ofSeconds(5));
        assertNotNull(result);
        assertEquals(1, result.moved().size());
        assertEquals(0, result.skipped());
        assertEquals("cat-b", result.moved().getFirst().getSpec().getCategoryName());
        assertEquals(30, result.moved().getFirst().getSpec().getSort());
    }

    @Test
    void moveLinksRequiresVersionsSkipsTargetLinksAndRollsBackFailures() {
        var target = NavEntitySupportTest.category("cat-b", 10, true);
        when(client.fetch(NavCategory.class, "cat-b")).thenReturn(Mono.just(target));
        var inSource = link("l1", "cat-a", 0);
        var inTarget = link("l2", "cat-b", 5);
        when(client.fetch(NavLink.class, "l1")).thenReturn(Mono.just(inSource));
        when(client.fetch(NavLink.class, "l2")).thenReturn(Mono.just(inTarget));
        stubList(NavLink.class, inTarget);

        // Missing version information is rejected before any mutation.
        assertThrows(IllegalArgumentException.class, () -> service
            .moveLinks(List.of("l1", "l2"), "cat-b", Map.of("l1", 0L))
            .block(Duration.ofSeconds(5)));
        // Stale version is a conflict.
        assertThrows(NavConflictException.class, () -> service
            .moveLinks(List.of("l1", "l2"), "cat-b", Map.of("l1", 9L, "l2", 0L))
            .block(Duration.ofSeconds(5)));
        verify(client, never()).update(any(NavLink.class));

        when(client.update(any(NavLink.class)))
            .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));
        var skipped = service.moveLinks(List.of("l1", "l2"), "cat-b",
            Map.of("l1", 0L, "l2", 0L)).block(Duration.ofSeconds(5));
        assertNotNull(skipped);
        assertEquals(1, skipped.moved().size());
        assertEquals(1, skipped.skipped());
        assertEquals("l1", skipped.moved().getFirst().getMetadata().getName());
    }

    @Test
    void moveLinksRestoresEarlierLinksWhenALaterUpdateFails() {
        var target = NavEntitySupportTest.category("cat-b", 10, true);
        when(client.fetch(NavCategory.class, "cat-b")).thenReturn(Mono.just(target));
        var first = link("l1", "cat-a", 10);
        var second = link("l2", "cat-a", 20);
        when(client.fetch(NavLink.class, "l1")).thenReturn(Mono.just(first));
        when(client.fetch(NavLink.class, "l2")).thenReturn(Mono.just(second));
        stubList(NavLink.class, link("l9", "cat-b", 40));
        when(client.update(any(NavLink.class)))
            .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)))
            .thenReturn(Mono.error(new IllegalStateException("store failed")))
            .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        assertThrows(IllegalStateException.class, () -> service
            .moveLinks(List.of("l1", "l2"), "cat-b", Map.of("l1", 0L, "l2", 0L))
            .block(Duration.ofSeconds(5)));

        // l1 was rolled back to its original category and sort.
        assertEquals("cat-a", first.getSpec().getCategoryName());
        assertEquals(10, first.getSpec().getSort());
        verify(client, times(3)).update(any(NavLink.class));
    }

    @Test
    void copyLinksCreatesNewNamesAndAppendsSort() {
        var target = NavEntitySupportTest.category("cat-b", 10, true);
        when(client.fetch(NavCategory.class, "cat-b")).thenReturn(Mono.just(target));
        when(client.fetch(NavLink.class, "l1")).thenReturn(Mono.just(link("l1", "cat-a", 0)));
        stubList(NavLink.class, link("l9", "cat-b", 10));
        when(client.create(any(NavLink.class)))
            .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        var copies = service.copyLinks(List.of("l1"), "cat-b").block(Duration.ofSeconds(5));

        assertNotNull(copies);
        assertEquals(1, copies.size());
        var copy = copies.getFirst();
        assertNotEquals("l1", copy.getMetadata().getName());
        assertEquals("cat-b", copy.getSpec().getCategoryName());
        assertEquals("https://example.com/l1", copy.getSpec().getUrl());
        assertEquals(20, copy.getSpec().getSort());
    }

    @Test
    void copyLinksDeletesCreatedCopiesWhenALaterCreateFails() {
        var target = NavEntitySupportTest.category("cat-b", 10, true);
        when(client.fetch(NavCategory.class, "cat-b")).thenReturn(Mono.just(target));
        when(client.fetch(NavLink.class, "l1")).thenReturn(Mono.just(link("l1", "cat-a", 0)));
        when(client.fetch(NavLink.class, "l2")).thenReturn(Mono.just(link("l2", "cat-a", 10)));
        stubList(NavLink.class);
        when(client.create(any(NavLink.class)))
            .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)))
            .thenReturn(Mono.error(new IllegalStateException("store failed")));
        when(client.delete(any(NavLink.class)))
            .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        assertThrows(IllegalStateException.class, () -> service
            .copyLinks(List.of("l1", "l2"), "cat-b").block(Duration.ofSeconds(5)));

        verify(client, times(1)).delete(any(NavLink.class));
    }

    @Test
    void reorderRenumbersWholeScopeAndAppendsOmittedItems() {
        stubList(NavCategory.class,
            NavEntitySupportTest.category("cat-a", 10, true),
            NavEntitySupportTest.category("cat-b", 20, true),
            NavEntitySupportTest.category("cat-c", 30, true));
        when(consoleService.reorder(any(ReorderRequest.class))).thenReturn(Mono.empty());
        var versions = Map.of("cat-a", 0L, "cat-b", 0L, "cat-c", 0L);

        var result = service.reorder("NavCategory", null, List.of("cat-c", "cat-a"),
            versions).block(Duration.ofSeconds(5));

        assertNotNull(result);
        assertEquals(List.of("cat-c", "cat-a", "cat-b"), result.order());
        assertEquals(3, result.count());
        var captor = ArgumentCaptor.forClass(ReorderRequest.class);
        verify(consoleService).reorder(captor.capture());
        var request = captor.getValue();
        assertEquals("NavCategory", request.getKind());
        assertEquals(List.of("cat-c", "cat-a", "cat-b"),
            request.getItems().stream().map(ReorderRequest.Item::getName).toList());
        assertEquals(List.of(10, 20, 30),
            request.getItems().stream().map(ReorderRequest.Item::getSort).toList());
    }

    @Test
    void reorderRejectsUnknownNamesMissingOrStaleVersionsBeforeWriting() {
        var catA = NavEntitySupportTest.category("cat-a", 10, true);
        var catB = NavEntitySupportTest.category("cat-b", 20, true);
        catA.getMetadata().setVersion(3L);
        catB.getMetadata().setVersion(4L);
        stubList(NavCategory.class, catA, catB);

        assertThrows(IllegalArgumentException.class, () -> service
            .reorder("NavCategory", null, List.of("missing"),
                Map.of("cat-a", 3L, "cat-b", 4L))
            .block(Duration.ofSeconds(5)));
        assertThrows(IllegalArgumentException.class, () -> service
            .reorder("NavCategory", null, List.of("cat-b"),
                Map.of("cat-b", 4L))
            .block(Duration.ofSeconds(5)));
        assertThrows(NavConflictException.class, () -> service
            .reorder("NavCategory", null, List.of("cat-b"),
                Map.of("cat-a", 2L, "cat-b", 4L))
            .block(Duration.ofSeconds(5)));
        verify(consoleService, never()).reorder(any(ReorderRequest.class));
    }

    @Test
    void reorderRestoresPreviousSortsWhenWritingFails() {
        var catA = NavEntitySupportTest.category("cat-a", 10, true);
        var catB = NavEntitySupportTest.category("cat-b", 20, true);
        stubList(NavCategory.class, catA, catB);
        when(consoleService.reorder(any(ReorderRequest.class)))
            .thenReturn(Mono.error(new IllegalStateException("store failed")))
            .thenReturn(Mono.empty());

        assertThrows(IllegalStateException.class, () -> service
            .reorder("NavCategory", null, List.of("cat-b"),
                Map.of("cat-a", 0L, "cat-b", 0L))
            .block(Duration.ofSeconds(5)));

        var captor = ArgumentCaptor.forClass(ReorderRequest.class);
        verify(consoleService, times(2)).reorder(captor.capture());
        var restore = captor.getAllValues().get(1);
        assertEquals(List.of("cat-a", "cat-b"),
            restore.getItems().stream().map(ReorderRequest.Item::getName).toList());
        assertEquals(List.of(10, 20),
            restore.getItems().stream().map(ReorderRequest.Item::getSort).toList());
    }

    @Test
    void reorderLinksRequiresCategoryAndKnownNames() {
        assertThrows(IllegalArgumentException.class, () -> service
            .reorder("NavLink", null, List.of("l1"), Map.of()).block(Duration.ofSeconds(5)));
        assertThrows(IllegalArgumentException.class,
            () -> service.reorder("NavPost", null, List.of("x"), Map.of())
                .block(Duration.ofSeconds(5)));

        var category = NavEntitySupportTest.category("cat", 10, true);
        when(client.fetch(NavCategory.class, "cat")).thenReturn(Mono.just(category));
        stubList(NavLink.class, link("l1", "cat", 10), link("l2", "cat", 20));
        when(consoleService.reorder(any(ReorderRequest.class))).thenReturn(Mono.empty());
        var versions = Map.of("l1", 0L, "l2", 0L);

        assertThrows(IllegalArgumentException.class, () -> service
            .reorder("NavLink", "cat", List.of("l3"), versions).block(Duration.ofSeconds(5)));
        assertThrows(IllegalArgumentException.class, () -> service
            .reorder("NavLink", "cat", List.of("l1", "l1"), versions)
            .block(Duration.ofSeconds(5)));
        verify(consoleService, never()).reorder(any(ReorderRequest.class));

        var result = service.reorder("NavLink", "cat", List.of("l2"), versions)
            .block(Duration.ofSeconds(5));
        assertNotNull(result);
        assertEquals("cat", result.categoryName());
        assertEquals(List.of("l2", "l1"), result.order());
    }

    @Test
    void listLinksSupportsOnlyOneCategoryOrOrphans() {
        when(client.fetch(NavCategory.class, "missing")).thenReturn(Mono.empty());
        assertThrows(NavNotFoundException.class,
            () -> service.listLinks("missing", false).block(Duration.ofSeconds(5)));

        var category = NavEntitySupportTest.category("cat", 10, true);
        when(client.fetch(NavCategory.class, "cat")).thenReturn(Mono.just(category));
        stubList(NavCategory.class, category);
        stubList(NavLink.class, link("l1", "cat", 10), link("orphan", "gone", 20));
        // The mock list ignores the predicate, so the orphan branch filters in the
        // service itself and keeps only links whose category is not alive.
        var orphans = service.listLinks(null, true).block(Duration.ofSeconds(5));
        assertNotNull(orphans);
        assertEquals(List.of("orphan"),
            orphans.stream().map(item -> item.getMetadata().getName()).toList());

        var categoryLinks = service.listLinks("cat", false).block(Duration.ofSeconds(5));
        assertNotNull(categoryLinks);
        assertEquals(2, categoryLinks.size());
        verify(client, times(1)).fetch(NavCategory.class, "missing");
    }

    @Test
    void createSearchEngineValidatesUrlsAndAppendsSort() {
        assertThrows(IllegalArgumentException.class, () -> service
            .createSearchEngine("bing", "Bing", "", "/search?q=", "", "", true)
            .block(Duration.ofSeconds(5)));
        assertThrows(IllegalArgumentException.class, () -> service
            .createSearchEngine("bing", "Bing", "", "https://bing.com/search?q=",
                "ftp://bing.com", "", true)
            .block(Duration.ofSeconds(5)));
        verifyNoInteractions(client);

        var existingEngine = new NavSearchEngine();
        var existingSpec = new NavSearchEngine.Spec();
        existingSpec.setSort(20);
        existingEngine.setSpec(existingSpec);
        existingEngine.setMetadata(new Metadata());
        stubList(NavSearchEngine.class, existingEngine);
        when(client.create(any(NavSearchEngine.class)))
            .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        var created = service.createSearchEngine("bing", "Bing", " 搜索 ",
                "https://www.bing.com/search?q=", "", "pn-bing", null)
            .block(Duration.ofSeconds(5));

        assertNotNull(created);
        assertEquals("bing", created.getSpec().getAlias());
        assertEquals("搜索", created.getSpec().getHint());
        assertEquals(30, created.getSpec().getSort());
        assertEquals(null, created.getSpec().getMobileUrlTemplate());
        assertTrue(created.getSpec().getVisible());
    }

    @Test
    void quickLinkCrudUsesDefaultsAndChecksVersion() {
        stubList(NavQuickLink.class);
        when(client.create(any(NavQuickLink.class)))
            .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        var created = service.createQuickLink("Bing", "https://bing.com", null, null)
            .block(Duration.ofSeconds(5));
        assertNotNull(created);
        assertTrue(created.getSpec().getOpenInNewTab());
        assertTrue(created.getSpec().getVisible());
        assertEquals(10, created.getSpec().getSort());
        assertTrue(created.getMetadata().getName().startsWith("quick-"));

        assertThrows(IllegalArgumentException.class, () -> service
            .createQuickLink("Bad", "//evil.example.com", true, true)
            .block(Duration.ofSeconds(5)));

        created.getMetadata().setVersion(4L);
        when(client.fetch(NavQuickLink.class, created.getMetadata().getName()))
            .thenReturn(Mono.just(created));
        assertThrows(NavConflictException.class, () -> service.updateQuickLink(
            created.getMetadata().getName(), Map.of("displayName", "Next"), 3L)
            .block(Duration.ofSeconds(5)));
        verify(client, never()).update(any(NavQuickLink.class));
    }

    @Test
    void deleteSearchEngineReportsMissingEntity() {
        when(client.fetch(NavSearchEngine.class, "se-x")).thenReturn(Mono.empty());

        assertThrows(NavNotFoundException.class,
            () -> service.deleteSearchEngine("se-x", 1L).block(Duration.ofSeconds(5)));
        verify(client, never()).delete(any(NavSearchEngine.class));
    }

    @Test
    void deleteRequiresCurrentVersion() {
        var link = link("l1", "cat", 10);
        link.getMetadata().setVersion(5L);
        when(client.fetch(NavLink.class, "l1")).thenReturn(Mono.just(link));

        assertThrows(NavConflictException.class, () -> service
            .deleteLink("l1", 4L).block(Duration.ofSeconds(5)));
        verify(client, never()).delete(any(NavLink.class));

        when(client.delete(link)).thenReturn(Mono.just(link));
        service.deleteLink("l1", 5L).block(Duration.ofSeconds(5));
        verify(client, times(1)).delete(link);
    }

    @Test
    void normalizeIconAcceptsAllowedShapesAndRejectsUnsafeSvg() {
        assertEquals("", NavManageService.normalizeIcon(null));
        assertEquals("<svg><use href=\"#pn-cat-tools\"/></svg>",
            NavManageService.normalizeIcon(" <svg><use href=\"#pn-cat-tools\"/></svg> "));
        assertEquals("🌐", NavManageService.normalizeIcon(" 🌐 "));
        assertEquals("/upload/icon.png",
            NavManageService.normalizeIcon("/upload/icon.png"));
        assertEquals("https://example.com/i.png",
            NavManageService.normalizeIcon("https://example.com/i.png"));
        assertThrows(IllegalArgumentException.class,
            () -> NavManageService.normalizeIcon("javascript:alert(1)"));
        assertThrows(IllegalArgumentException.class,
            () -> NavManageService.normalizeIcon("<svg><script>x</script></svg>"));
        assertThrows(IllegalArgumentException.class,
            () -> NavManageService.normalizeIcon("a very long plain text icon"));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void stubList(Class<?> type, Object... items) {
        when(client.list(eq((Class) type), any(Predicate.class), any()))
            .thenReturn(Flux.fromIterable(Arrays.asList(items)));
    }

    private static NavLink link(String name, String categoryName, Integer sort) {
        var link = new NavLink();
        var metadata = new Metadata();
        metadata.setName(name);
        link.setMetadata(metadata);
        var spec = new NavLink.Spec();
        spec.setCategoryName(categoryName);
        spec.setDisplayName(name);
        spec.setUrl("https://example.com/" + name);
        spec.setSort(sort);
        link.setSpec(spec);
        return link;
    }
}
