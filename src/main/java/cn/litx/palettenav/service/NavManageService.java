package cn.litx.palettenav.service;

import cn.litx.palettenav.dto.ReorderRequest;
import cn.litx.palettenav.extension.NavCategory;
import cn.litx.palettenav.extension.NavLink;
import cn.litx.palettenav.extension.NavQuickLink;
import cn.litx.palettenav.extension.NavSearchEngine;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import run.halo.app.extension.Extension;
import run.halo.app.extension.ReactiveExtensionClient;

/**
 * Server-side CRUD, validation and ordering rules for the navigation data.
 *
 * <p>The console enforces these rules in its Vue forms; the MCP tools need the same
 * rules on the server. All writes are built on {@link ReactiveExtensionClient} and
 * carry optimistic concurrency through {@code metadata.version}: updates require the
 * caller's {@code expectedVersion} and fail with {@link NavConflictException} when a
 * console session saved first. Sort values follow the console: new items append with
 * {@code max(sort) + 10}, and reordering renumbers the whole scope (all items, or one
 * category for links) in steps of 10 via {@link NavConsoleService#reorder}.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NavManageService {

    public static final String KIND_CATEGORY = "NavCategory";
    public static final String KIND_LINK = "NavLink";
    public static final String KIND_SEARCH_ENGINE = "NavSearchEngine";
    public static final String KIND_QUICK_LINK = "NavQuickLink";

    private static final Set<String> REORDER_KINDS = Set.of(
        KIND_CATEGORY, KIND_LINK, KIND_SEARCH_ENGINE, KIND_QUICK_LINK);

    private static final Pattern UNSAFE_SVG_MARKERS = Pattern.compile(
        "(?is)<script\\b|</script\\s*>|on[a-z]+\\s*=|javascript:");

    private final ReactiveExtensionClient client;
    private final NavConsoleService consoleService;

    /* ------------------------------ Categories ------------------------------ */

    public Mono<List<NavCategory>> listCategories() {
        return client.list(NavCategory.class, NavManageService::aliveCategory,
                NavEntitySupport.categoryOrder())
            .collectList();
    }

    public Mono<Map<String, Long>> countLinksByCategory() {
        return client.list(NavLink.class, NavManageService::aliveLink, null)
            .filter(link -> StringUtils.hasText(link.getSpec().getCategoryName()))
            .groupBy(link -> link.getSpec().getCategoryName())
            .flatMap(group -> group.count().map(count -> Map.entry(group.key(), count)))
            .collectMap(Map.Entry::getKey, Map.Entry::getValue);
    }

    public Mono<NavCategory> createCategory(String displayName, String icon, Boolean visible) {
        var name = normalizeDisplayName(displayName, "分类名称", 50);
        var normalizedIcon = normalizeIcon(icon);
        return nextCategorySort().flatMap(sort -> {
            var category = new NavCategory();
            category.setMetadata(newMetadata(newName("cat")));
            var spec = new NavCategory.Spec();
            spec.setDisplayName(name);
            spec.setIcon(normalizedIcon);
            spec.setSort(sort);
            spec.setVisible(visible == null || visible);
            category.setSpec(spec);
            return client.create(category);
        });
    }

    public Mono<NavCategory> updateCategory(String name, Map<String, Object> changes,
        long expectedVersion) {
        var requiredName = requireName(name, "分类");
        var patch = changes == null ? Map.<String, Object>of() : changes;
        validateKeys(patch, Set.of("displayName", "icon", "visible"), "分类");
        String displayName = null;
        if (patch.containsKey("displayName")) {
            displayName = normalizeDisplayName(
                requireString(patch.get("displayName"), "displayName"), "分类名称", 50);
        }
        String icon = null;
        if (patch.containsKey("icon")) {
            icon = normalizeIcon(optionalString(patch.get("icon"), "icon"));
        }
        Boolean visible = null;
        if (patch.containsKey("visible")) {
            visible = requireBoolean(patch.get("visible"), "visible");
        }
        final var finalDisplayName = displayName;
        final var finalIcon = icon;
        final var finalVisible = visible;
        return fetchAlive(NavCategory.class, requiredName, "分类不存在: " + requiredName)
            .flatMap(category -> {
                checkVersion(category, expectedVersion, "分类");
                if (finalDisplayName != null) {
                    category.getSpec().setDisplayName(finalDisplayName);
                }
                if (finalIcon != null) {
                    category.getSpec().setIcon(finalIcon);
                }
                if (finalVisible != null) {
                    category.getSpec().setVisible(finalVisible);
                }
                return client.update(category);
            });
    }

    public Mono<Void> deleteCategory(String name, long expectedVersion) {
        var requiredName = requireName(name, "分类");
        return fetchAlive(NavCategory.class, requiredName, "分类不存在: " + requiredName)
            .flatMap(category -> {
                checkVersion(category, expectedVersion, "分类");
                return consoleService.deleteCategory(requiredName);
            });
    }

    /* -------------------------------- Links -------------------------------- */

    /**
     * Lists links of exactly one category, or the orphan links (referencing a
     * missing category) when {@code orphaned} is true. There is deliberately no
     * "all links" mode, matching the console rule.
     */
    public Mono<List<NavLink>> listLinks(String categoryName, boolean orphaned) {
        if (orphaned) {
            return listCategories()
                .map(categories -> categories.stream()
                    .map(item -> item.getMetadata().getName())
                    .collect(Collectors.toSet()))
                .flatMap(known -> client.list(NavLink.class, NavManageService::aliveLink,
                        NavEntitySupport.linkOrder())
                    .filter(link -> !known.contains(link.getSpec().getCategoryName()))
                    .collectList());
        }
        var requiredCategory = requireName(categoryName, "分类");
        return requireCategory(requiredCategory)
            .thenMany(client.list(NavLink.class,
                link -> aliveLink(link) && requiredCategory.equals(link.getSpec().getCategoryName()),
                NavEntitySupport.linkOrder()))
            .collectList();
    }

    public Mono<NavLink> createLink(String categoryName, String displayName, String url,
        String icon, Boolean visible) {
        var requiredCategory = requireName(categoryName, "分类");
        var name = normalizeDisplayName(displayName, "链接名称", 255);
        var normalizedUrl = normalizeLinkUrl(url);
        var normalizedIcon = normalizeIcon(icon);
        return requireCategory(requiredCategory)
            .then(nextLinkSort(requiredCategory))
            .flatMap(sort -> {
                var link = new NavLink();
                link.setMetadata(newMetadata(newName("link")));
                var spec = new NavLink.Spec();
                spec.setCategoryName(requiredCategory);
                spec.setDisplayName(name);
                spec.setUrl(normalizedUrl);
                spec.setIcon(normalizedIcon);
                spec.setSort(sort);
                spec.setVisible(visible == null || visible);
                link.setSpec(spec);
                return client.create(link);
            });
    }

    public Mono<NavLink> updateLink(String name, Map<String, Object> changes,
        long expectedVersion) {
        var requiredName = requireName(name, "链接");
        var patch = changes == null ? Map.<String, Object>of() : changes;
        validateKeys(patch,
            Set.of("categoryName", "displayName", "url", "icon", "visible"), "链接");
        String categoryName = null;
        if (patch.containsKey("categoryName")) {
            categoryName = requireName(
                requireString(patch.get("categoryName"), "categoryName"), "分类");
        }
        String displayName = null;
        if (patch.containsKey("displayName")) {
            displayName = normalizeDisplayName(
                requireString(patch.get("displayName"), "displayName"), "链接名称", 255);
        }
        String url = null;
        if (patch.containsKey("url")) {
            url = normalizeLinkUrl(requireString(patch.get("url"), "url"));
        }
        String icon = null;
        if (patch.containsKey("icon")) {
            icon = normalizeIcon(optionalString(patch.get("icon"), "icon"));
        }
        Boolean visible = null;
        if (patch.containsKey("visible")) {
            visible = requireBoolean(patch.get("visible"), "visible");
        }
        final var finalCategory = categoryName;
        final var finalDisplayName = displayName;
        final var finalUrl = url;
        final var finalIcon = icon;
        final var finalVisible = visible;
        return fetchAlive(NavLink.class, requiredName, "链接不存在: " + requiredName)
            .flatMap(link -> {
                checkVersion(link, expectedVersion, "链接");
                var currentCategory = link.getSpec().getCategoryName();
                var targetCategory = finalCategory == null ? currentCategory : finalCategory;
                Mono<Void> prepare = Mono.empty();
                if (!Objects.equals(currentCategory, targetCategory)) {
                    // Moving a link to another category appends it there, like the
                    // console bulk move; the old category's sort values stay untouched.
                    prepare = requireCategory(targetCategory)
                        .then(nextLinkSort(targetCategory))
                        .doOnNext(link.getSpec()::setSort)
                        .then();
                }
                return prepare.then(Mono.defer(() -> {
                    link.getSpec().setCategoryName(targetCategory);
                    if (finalDisplayName != null) {
                        link.getSpec().setDisplayName(finalDisplayName);
                    }
                    if (finalUrl != null) {
                        link.getSpec().setUrl(finalUrl);
                    }
                    if (finalIcon != null) {
                        link.getSpec().setIcon(finalIcon);
                    }
                    if (finalVisible != null) {
                        link.getSpec().setVisible(finalVisible);
                    }
                    return client.update(link);
                }));
            });
    }

    public Mono<Void> deleteLink(String name, long expectedVersion) {
        var requiredName = requireName(name, "链接");
        return fetchAlive(NavLink.class, requiredName, "链接不存在: " + requiredName)
            .flatMap(link -> {
                checkVersion(link, expectedVersion, "链接");
                return client.delete(link);
            })
            .then();
    }

    public Mono<MoveResult> moveLinks(List<String> names, String categoryName,
        Map<String, Long> expectedVersions) {
        var requiredNames = normalizeNames(names, "链接");
        var targetCategory = requireName(categoryName, "目标分类");
        return requireCategory(targetCategory)
            .then(fetchLinksInOrder(requiredNames))
            .flatMap(links -> {
                checkExpectedVersions(links, expectedVersions, "链接");
                var toMove = links.stream()
                    .filter(link -> !Objects.equals(targetCategory,
                        link.getSpec().getCategoryName()))
                    .toList();
                var skipped = links.size() - toMove.size();
                if (toMove.isEmpty()) {
                    return Mono.just(new MoveResult(List.of(), skipped));
                }
                var originals = toMove.stream()
                    .map(link -> new MovedLink(link, link.getSpec().getCategoryName(),
                        link.getSpec().getSort()))
                    .toList();
                var applied = new ArrayList<MovedLink>();
                return nextLinkSort(targetCategory)
                    .flatMap(baseSort -> Flux.range(0, toMove.size())
                        .concatMap(index -> {
                            var link = toMove.get(index);
                            link.getSpec().setCategoryName(targetCategory);
                            link.getSpec().setSort(baseSort + index * 10);
                            var original = originals.get(index);
                            return client.update(link)
                                .doOnNext(updated -> applied.add(new MovedLink(updated,
                                    original.originalCategory(), original.originalSort())));
                        })
                        .collectList()
                        .onErrorResume(error -> rollbackMoved(applied)
                            .then(Mono.error(error))))
                    .map(moved -> new MoveResult(moved, skipped));
            });
    }

    public Mono<List<NavLink>> copyLinks(List<String> names, String categoryName) {
        var requiredNames = normalizeNames(names, "链接");
        var targetCategory = requireName(categoryName, "目标分类");
        return requireCategory(targetCategory)
            .then(nextLinkSort(targetCategory))
            .flatMap(baseSort -> fetchLinksInOrder(requiredNames)
                .flatMap(sources -> {
                    var created = new ArrayList<NavLink>();
                    return Flux.range(0, sources.size())
                        .concatMap(index -> {
                            var source = sources.get(index);
                            var copy = new NavLink();
                            copy.setMetadata(newMetadata(newName("link")));
                            var spec = new NavLink.Spec();
                            spec.setCategoryName(targetCategory);
                            spec.setDisplayName(source.getSpec().getDisplayName());
                            spec.setUrl(source.getSpec().getUrl());
                            spec.setIcon(source.getSpec().getIcon());
                            spec.setVisible(NavEntitySupport.isVisible(
                                source.getSpec().getVisible()));
                            spec.setSort(baseSort + index * 10);
                            copy.setSpec(spec);
                            return client.create(copy).doOnNext(created::add);
                        })
                        .collectList()
                        // If one copy fails, remove the copies already created so a retry
                        // does not leave duplicates behind.
                        .onErrorResume(error -> rollbackCreated(created)
                            .then(Mono.error(error)));
                }));
    }

    private Mono<List<NavLink>> fetchLinksInOrder(List<String> names) {
        // Pre-fetch every source before mutating anything so a missing name cannot
        // leave a batch half-applied.
        return Flux.fromIterable(names)
            .concatMap(name -> fetchAlive(NavLink.class, name, "链接不存在: " + name))
            .collectList();
    }

    /* ----------------------------- Search engines ----------------------------- */

    public Mono<List<NavSearchEngine>> listSearchEngines() {
        return client.list(NavSearchEngine.class, NavManageService::aliveSearchEngine,
                NavEntitySupport.engineOrder())
            .collectList();
    }

    public Mono<NavSearchEngine> createSearchEngine(String alias, String displayName,
        String hint, String urlTemplate, String mobileUrlTemplate, String icon,
        Boolean visible) {
        var normalizedAlias = normalizeDisplayName(alias, "搜索引擎别名", 30);
        var normalizedName = normalizeDisplayName(displayName, "搜索引擎名称", 30);
        var normalizedHint = normalizeOptionalText(hint, "提示文字", 60);
        var normalizedUrl = normalizeHttpUrl(urlTemplate, "搜索地址");
        var normalizedMobileUrl = normalizeOptionalHttpUrl(mobileUrlTemplate, "移动端搜索地址");
        var normalizedIcon = normalizeIcon(icon);
        return nextSearchEngineSort().flatMap(sort -> {
            var engine = new NavSearchEngine();
            engine.setMetadata(newMetadata(newName("se")));
            var spec = new NavSearchEngine.Spec();
            spec.setAlias(normalizedAlias);
            spec.setDisplayName(normalizedName);
            spec.setHint(normalizedHint);
            spec.setUrlTemplate(normalizedUrl);
            spec.setMobileUrlTemplate(normalizedMobileUrl.isEmpty() ? null : normalizedMobileUrl);
            spec.setIcon(normalizedIcon);
            spec.setSort(sort);
            spec.setVisible(visible == null || visible);
            engine.setSpec(spec);
            return client.create(engine);
        });
    }

    public Mono<NavSearchEngine> updateSearchEngine(String name, Map<String, Object> changes,
        long expectedVersion) {
        var requiredName = requireName(name, "搜索引擎");
        var patch = changes == null ? Map.<String, Object>of() : changes;
        validateKeys(patch,
            Set.of("alias", "displayName", "hint", "urlTemplate", "mobileUrlTemplate",
                "icon", "visible"), "搜索引擎");
        String alias = null;
        if (patch.containsKey("alias")) {
            alias = normalizeDisplayName(
                requireString(patch.get("alias"), "alias"), "搜索引擎别名", 30);
        }
        String displayName = null;
        if (patch.containsKey("displayName")) {
            displayName = normalizeDisplayName(
                requireString(patch.get("displayName"), "displayName"), "搜索引擎名称", 30);
        }
        String hint = null;
        if (patch.containsKey("hint")) {
            hint = normalizeOptionalText(
                optionalString(patch.get("hint"), "hint"), "提示文字", 60);
        }
        String urlTemplate = null;
        if (patch.containsKey("urlTemplate")) {
            urlTemplate = normalizeHttpUrl(
                requireString(patch.get("urlTemplate"), "urlTemplate"), "搜索地址");
        }
        String mobileUrlTemplate = null;
        if (patch.containsKey("mobileUrlTemplate")) {
            mobileUrlTemplate = normalizeOptionalHttpUrl(
                optionalString(patch.get("mobileUrlTemplate"), "mobileUrlTemplate"),
                "移动端搜索地址");
        }
        String icon = null;
        if (patch.containsKey("icon")) {
            icon = normalizeIcon(optionalString(patch.get("icon"), "icon"));
        }
        Boolean visible = null;
        if (patch.containsKey("visible")) {
            visible = requireBoolean(patch.get("visible"), "visible");
        }
        final var finalAlias = alias;
        final var finalDisplayName = displayName;
        final var finalHint = hint;
        final var finalUrl = urlTemplate;
        final var finalMobileUrl = mobileUrlTemplate;
        final var finalIcon = icon;
        final var finalVisible = visible;
        return fetchAlive(NavSearchEngine.class, requiredName,
            "搜索引擎不存在: " + requiredName)
            .flatMap(engine -> {
                checkVersion(engine, expectedVersion, "搜索引擎");
                if (finalAlias != null) {
                    engine.getSpec().setAlias(finalAlias);
                }
                if (finalDisplayName != null) {
                    engine.getSpec().setDisplayName(finalDisplayName);
                }
                if (finalHint != null) {
                    engine.getSpec().setHint(finalHint);
                }
                if (finalUrl != null) {
                    engine.getSpec().setUrlTemplate(finalUrl);
                }
                if (finalMobileUrl != null) {
                    engine.getSpec().setMobileUrlTemplate(
                        finalMobileUrl.isEmpty() ? null : finalMobileUrl);
                }
                if (finalIcon != null) {
                    engine.getSpec().setIcon(finalIcon);
                }
                if (finalVisible != null) {
                    engine.getSpec().setVisible(finalVisible);
                }
                return client.update(engine);
            });
    }

    public Mono<Void> deleteSearchEngine(String name, long expectedVersion) {
        var requiredName = requireName(name, "搜索引擎");
        return fetchAlive(NavSearchEngine.class, requiredName,
            "搜索引擎不存在: " + requiredName)
            .flatMap(engine -> {
                checkVersion(engine, expectedVersion, "搜索引擎");
                return client.delete(engine);
            })
            .then();
    }

    /* ------------------------------ Quick links ------------------------------ */

    public Mono<List<NavQuickLink>> listQuickLinks() {
        return client.list(NavQuickLink.class, NavManageService::aliveQuickLink,
                NavEntitySupport.quickLinkOrder())
            .collectList();
    }

    public Mono<NavQuickLink> createQuickLink(String displayName, String url,
        Boolean openInNewTab, Boolean visible) {
        var name = normalizeDisplayName(displayName, "快捷导航名称", 30);
        var normalizedUrl = normalizeLinkUrl(url);
        return nextQuickLinkSort().flatMap(sort -> {
            var quickLink = new NavQuickLink();
            quickLink.setMetadata(newMetadata(newName("quick")));
            var spec = new NavQuickLink.Spec();
            spec.setDisplayName(name);
            spec.setUrl(normalizedUrl);
            spec.setOpenInNewTab(openInNewTab == null || openInNewTab);
            spec.setSort(sort);
            spec.setVisible(visible == null || visible);
            quickLink.setSpec(spec);
            return client.create(quickLink);
        });
    }

    public Mono<NavQuickLink> updateQuickLink(String name, Map<String, Object> changes,
        long expectedVersion) {
        var requiredName = requireName(name, "快捷导航");
        var patch = changes == null ? Map.<String, Object>of() : changes;
        validateKeys(patch, Set.of("displayName", "url", "openInNewTab", "visible"), "快捷导航");
        String displayName = null;
        if (patch.containsKey("displayName")) {
            displayName = normalizeDisplayName(
                requireString(patch.get("displayName"), "displayName"), "快捷导航名称", 30);
        }
        String url = null;
        if (patch.containsKey("url")) {
            url = normalizeLinkUrl(requireString(patch.get("url"), "url"));
        }
        Boolean openInNewTab = null;
        if (patch.containsKey("openInNewTab")) {
            openInNewTab = requireBoolean(patch.get("openInNewTab"), "openInNewTab");
        }
        Boolean visible = null;
        if (patch.containsKey("visible")) {
            visible = requireBoolean(patch.get("visible"), "visible");
        }
        final var finalDisplayName = displayName;
        final var finalUrl = url;
        final var finalOpenInNewTab = openInNewTab;
        final var finalVisible = visible;
        return fetchAlive(NavQuickLink.class, requiredName, "快捷导航不存在: " + requiredName)
            .flatMap(quickLink -> {
                checkVersion(quickLink, expectedVersion, "快捷导航");
                if (finalDisplayName != null) {
                    quickLink.getSpec().setDisplayName(finalDisplayName);
                }
                if (finalUrl != null) {
                    quickLink.getSpec().setUrl(finalUrl);
                }
                if (finalOpenInNewTab != null) {
                    quickLink.getSpec().setOpenInNewTab(finalOpenInNewTab);
                }
                if (finalVisible != null) {
                    quickLink.getSpec().setVisible(finalVisible);
                }
                return client.update(quickLink);
            });
    }

    public Mono<Void> deleteQuickLink(String name, long expectedVersion) {
        var requiredName = requireName(name, "快捷导航");
        return fetchAlive(NavQuickLink.class, requiredName, "快捷导航不存在: " + requiredName)
            .flatMap(quickLink -> {
                checkVersion(quickLink, expectedVersion, "快捷导航");
                return client.delete(quickLink);
            })
            .then();
    }

    /* -------------------------------- Reorder -------------------------------- */

    /**
     * Renumbers one full ordering scope in steps of 10. Names omitted from
     * {@code orderedNames} keep their existing relative order at the end, so a
     * partial list never drops or mis-sorts remaining items.
     */
    public Mono<ReorderResult> reorder(String kind, String categoryName,
        List<String> orderedNames, Map<String, Long> expectedVersions) {
        if (!StringUtils.hasText(kind) || !REORDER_KINDS.contains(kind.trim())) {
            return Mono.error(new IllegalArgumentException(
                "不支持的排序类型: " + kind + "，可选值: NavCategory, NavLink, "
                    + "NavSearchEngine, NavQuickLink"));
        }
        var normalizedKind = kind.trim();
        var requestedOrder = normalizeNames(orderedNames, "排序名称");
        if (KIND_LINK.equals(normalizedKind)) {
            var requiredCategory = requireName(categoryName, "分类");
            return listLinks(requiredCategory, false)
                .flatMap(links -> applyOrder(normalizedKind, requiredCategory, links,
                    links.stream()
                        .map(link -> NavEntitySupport.sortOf(link.getSpec().getSort()))
                        .toList(),
                    requestedOrder, expectedVersions));
        }
        return switch (normalizedKind) {
            case KIND_CATEGORY -> listCategories()
                .flatMap(items -> applyOrder(normalizedKind, null, items,
                    items.stream()
                        .map(item -> NavEntitySupport.sortOf(item.getSpec().getSort()))
                        .toList(),
                    requestedOrder, expectedVersions));
            case KIND_SEARCH_ENGINE -> listSearchEngines()
                .flatMap(items -> applyOrder(normalizedKind, null, items,
                    items.stream()
                        .map(item -> NavEntitySupport.sortOf(item.getSpec().getSort()))
                        .toList(),
                    requestedOrder, expectedVersions));
            case KIND_QUICK_LINK -> listQuickLinks()
                .flatMap(items -> applyOrder(normalizedKind, null, items,
                    items.stream()
                        .map(item -> NavEntitySupport.sortOf(item.getSpec().getSort()))
                        .toList(),
                    requestedOrder, expectedVersions));
            default -> Mono.error(new IllegalArgumentException(
                "不支持的排序类型: " + normalizedKind));
        };
    }

    private Mono<ReorderResult> applyOrder(String kind, String categoryName,
        List<? extends Extension> currentItems, List<Integer> originalSorts,
        List<String> requestedOrder, Map<String, Long> expectedVersions) {
        var currentOrder = namesOf(currentItems);
        var known = new LinkedHashSet<>(currentOrder);
        for (var name : requestedOrder) {
            if (!known.contains(name)) {
                return Mono.error(new IllegalArgumentException(
                    "排序列表中包含不存在的条目: " + name));
            }
        }
        try {
            checkExpectedVersions(currentItems, expectedVersions, kind);
        } catch (RuntimeException error) {
            return Mono.error(error);
        }
        var fullOrder = new ArrayList<>(requestedOrder);
        for (var name : currentOrder) {
            if (!requestedOrder.contains(name)) {
                fullOrder.add(name);
            }
        }
        var request = new ReorderRequest();
        request.setKind(kind);
        var items = new ArrayList<ReorderRequest.Item>();
        for (var index = 0; index < fullOrder.size(); index++) {
            var item = new ReorderRequest.Item();
            item.setName(fullOrder.get(index));
            item.setSort((index + 1) * 10);
            items.add(item);
        }
        request.setItems(items);
        var result = new ReorderResult(kind, categoryName, List.copyOf(fullOrder),
            fullOrder.size());
        return consoleService.reorder(request)
            .onErrorResume(error -> {
                log.warn("Failed to reorder {}, restoring previous sort values", kind, error);
                return restoreSorts(kind, currentOrder, originalSorts)
                    .onErrorResume(restoreError -> {
                        log.warn("Failed to restore sort values after reorder failure",
                            restoreError);
                        return Mono.empty();
                    })
                    .then(Mono.error(error));
            })
            .thenReturn(result);
    }

    private Mono<Void> restoreSorts(String kind, List<String> currentOrder,
        List<Integer> originalSorts) {
        var request = new ReorderRequest();
        request.setKind(kind);
        var items = new ArrayList<ReorderRequest.Item>();
        for (var index = 0; index < currentOrder.size(); index++) {
            var item = new ReorderRequest.Item();
            item.setName(currentOrder.get(index));
            item.setSort(originalSorts.get(index));
            items.add(item);
        }
        request.setItems(items);
        return consoleService.reorder(request);
    }

    private static List<String> namesOf(List<? extends Extension> items) {
        return items.stream().map(NavEntitySupport::nameOf).toList();
    }

    /* -------------------------------- Helpers -------------------------------- */

    private Mono<Void> requireCategory(String name) {
        return fetchAlive(NavCategory.class, name, "分类不存在: " + name).then();
    }

    private <E extends Extension> Mono<E> fetchAlive(Class<E> type, String name,
        String notFoundMessage) {
        return client.fetch(type, name)
            .filter(NavEntitySupport::alive)
            .switchIfEmpty(Mono.error(new NavNotFoundException(notFoundMessage)));
    }

    private static void checkVersion(Extension extension, long expectedVersion, String label) {
        var current = versionOf(extension);
        if (current != expectedVersion) {
            throw new NavConflictException(label + "已被修改（当前版本 " + current
                + "，请求版本 " + expectedVersion + "），请重新读取后再试");
        }
    }

    private static long versionOf(Extension extension) {
        var metadata = extension.getMetadata();
        return metadata == null || metadata.getVersion() == null ? 0L : metadata.getVersion();
    }

    /**
     * Verifies that {@code expectedVersions} covers exactly the given items and that
     * every item still has the version the caller read.
     */
    private static void checkExpectedVersions(List<? extends Extension> items,
        Map<String, Long> expectedVersions, String label) {
        var expected = expectedVersions == null
            ? Map.<String, Long>of() : expectedVersions;
        var currentNames = new LinkedHashSet<String>();
        for (var item : items) {
            var name = NavEntitySupport.nameOf(item);
            currentNames.add(name);
            if (!expected.containsKey(name)) {
                throw new IllegalArgumentException(
                    "缺少" + label + " " + name + " 的 expectedVersion");
            }
            var currentVersion = versionOf(item);
            var requestedVersion = expected.get(name);
            if (requestedVersion == null) {
                throw new IllegalArgumentException(
                    label + " " + name + " 的 expectedVersion 不能为空");
            }
            if (currentVersion != requestedVersion) {
                throw new NavConflictException(label + " " + name + " 已被修改（当前版本 "
                    + currentVersion + "，请求版本 " + requestedVersion
                    + "），请重新读取后再试");
            }
        }
        for (var name : expected.keySet()) {
            if (!currentNames.contains(name)) {
                throw new IllegalArgumentException(
                    "expectedVersions 包含不在当前列表中的" + label + ": " + name);
            }
        }
    }

    private Mono<Void> rollbackMoved(List<MovedLink> applied) {
        if (applied.isEmpty()) {
            return Mono.empty();
        }
        return Flux.range(0, applied.size())
            .map(index -> applied.get(applied.size() - 1 - index))
            .concatMap(entry -> {
                var link = entry.updated();
                link.getSpec().setCategoryName(entry.originalCategory());
                link.getSpec().setSort(entry.originalSort());
                return client.update(link)
                    .then()
                    .onErrorResume(error -> {
                        log.warn("Failed to roll back moved link {}: {}",
                            NavEntitySupport.nameOf(link), error.toString());
                        return Mono.empty();
                    });
            })
            .then();
    }

    private Mono<Void> rollbackCreated(List<NavLink> created) {
        if (created.isEmpty()) {
            return Mono.empty();
        }
        return Flux.range(0, created.size())
            .map(index -> created.get(created.size() - 1 - index))
            .concatMap(copy -> client.delete(copy)
                .then()
                .onErrorResume(error -> {
                    log.warn("Failed to roll back copied link {}: {}",
                        NavEntitySupport.nameOf(copy), error.toString());
                    return Mono.empty();
                }))
            .then();
    }

    private Mono<Integer> nextCategorySort() {
        return client.list(NavCategory.class, NavManageService::aliveCategory, null)
            .map(item -> NavEntitySupport.sortOf(item.getSpec().getSort()))
            .reduce(0, Math::max)
            .map(max -> max + 10);
    }

    private Mono<Integer> nextLinkSort(String categoryName) {
        return client.list(NavLink.class,
                link -> aliveLink(link) && categoryName.equals(link.getSpec().getCategoryName()),
                null)
            .map(item -> NavEntitySupport.sortOf(item.getSpec().getSort()))
            .reduce(0, Math::max)
            .map(max -> max + 10);
    }

    private Mono<Integer> nextSearchEngineSort() {
        return client.list(NavSearchEngine.class, NavManageService::aliveSearchEngine, null)
            .map(item -> NavEntitySupport.sortOf(item.getSpec().getSort()))
            .reduce(0, Math::max)
            .map(max -> max + 10);
    }

    private Mono<Integer> nextQuickLinkSort() {
        return client.list(NavQuickLink.class, NavManageService::aliveQuickLink, null)
            .map(item -> NavEntitySupport.sortOf(item.getSpec().getSort()))
            .reduce(0, Math::max)
            .map(max -> max + 10);
    }

    private static boolean aliveCategory(NavCategory category) {
        return NavEntitySupport.alive(category) && category.getSpec() != null;
    }

    private static boolean aliveLink(NavLink link) {
        return NavEntitySupport.alive(link) && link.getSpec() != null;
    }

    private static boolean aliveSearchEngine(NavSearchEngine engine) {
        return NavEntitySupport.alive(engine) && engine.getSpec() != null;
    }

    private static boolean aliveQuickLink(NavQuickLink quickLink) {
        return NavEntitySupport.alive(quickLink) && quickLink.getSpec() != null;
    }

    private static run.halo.app.extension.Metadata newMetadata(String name) {
        var metadata = new run.halo.app.extension.Metadata();
        metadata.setName(name);
        return metadata;
    }

    private static String newName(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }

    private static String requireName(String value, String label) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalArgumentException(label + "的 metadata.name 不能为空");
        }
        return value.trim();
    }

    private static void validateKeys(Map<String, Object> patch, Set<String> allowed,
        String label) {
        for (var key : patch.keySet()) {
            if (!allowed.contains(key)) {
                throw new IllegalArgumentException(
                    "未知的" + label + "字段: " + key + "，可用字段: "
                        + String.join(", ", allowed));
            }
        }
    }

    private static String normalizeDisplayName(String value, String label, int maxLength) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalArgumentException(label + "不能为空");
        }
        var trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(label + "长度不能超过 " + maxLength + " 个字符");
        }
        return trimmed;
    }

    private static String normalizeOptionalText(String value, String label, int maxLength) {
        if (value == null) {
            return "";
        }
        var trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(label + "长度不能超过 " + maxLength + " 个字符");
        }
        return trimmed;
    }

    private static String normalizeLinkUrl(String url) {
        if (!StringUtils.hasText(url)) {
            throw new IllegalArgumentException("网址不能为空");
        }
        var trimmed = url.trim();
        if (trimmed.length() > 2048) {
            throw new IllegalArgumentException("网址长度不能超过 2048 个字符");
        }
        if (!NavUrlValidator.isSafeLinkUrl(trimmed)) {
            throw new IllegalArgumentException(
                "网址不合法：只允许 http(s) 地址、以 / 开头的站内路径或 #");
        }
        return trimmed;
    }

    private static String normalizeHttpUrl(String url, String label) {
        if (!StringUtils.hasText(url)) {
            throw new IllegalArgumentException(label + "不能为空");
        }
        var trimmed = url.trim();
        if (trimmed.length() > 2048) {
            throw new IllegalArgumentException(label + "长度不能超过 2048 个字符");
        }
        if (!NavUrlValidator.isSafeHttpUrl(trimmed)) {
            throw new IllegalArgumentException(label + "不合法：只允许 http(s) 地址");
        }
        return trimmed;
    }

    private static String normalizeOptionalHttpUrl(String url, String label) {
        if (url == null || !StringUtils.hasText(url)) {
            return "";
        }
        return normalizeHttpUrl(url, label);
    }

    /**
     * Accepts exactly the icon shapes {@link NavIconRenderer} renders safely: an
     * SVG (sprite reference or inline source without script/event handlers), an
     * http(s)/site-relative image URL, a short text/emoji, or empty. Unsafe SVG
     * markup is rejected instead of silently falling back to the default icon.
     */
    static String normalizeIcon(String icon) {
        if (icon == null) {
            return "";
        }
        var value = icon.trim();
        if (value.length() > 65535) {
            throw new IllegalArgumentException("图标内容过长");
        }
        if (value.regionMatches(true, 0, "<svg", 0, 4)) {
            if (UNSAFE_SVG_MARKERS.matcher(value).find()
                || !value.toLowerCase(Locale.ROOT).contains("</svg")) {
                throw new IllegalArgumentException("图标包含不安全的 SVG 内容");
            }
            return value;
        }
        if (NavUrlValidator.isSafeImageUrl(value)) {
            return value;
        }
        if (!value.contains("<") && !value.contains(">")
            && value.codePointCount(0, value.length()) <= 16) {
            return value;
        }
        throw new IllegalArgumentException(
            "图标必须是雪碧图引用、安全的 SVG、http(s)/站内图片地址或不超过 16 个字符的文本");
    }

    private static List<String> normalizeNames(List<String> names, String label) {
        if (names == null || names.isEmpty()) {
            throw new IllegalArgumentException(label + "列表不能为空");
        }
        var result = new ArrayList<String>();
        var seen = new LinkedHashSet<String>();
        for (var name : names) {
            if (!StringUtils.hasText(name)) {
                throw new IllegalArgumentException(label + "名称不能为空");
            }
            var trimmed = name.trim();
            if (!seen.add(trimmed)) {
                throw new IllegalArgumentException(label + "列表包含重复名称: " + trimmed);
            }
            result.add(trimmed);
        }
        return result;
    }

    private static String requireString(Object value, String field) {
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(field + " 必须是字符串");
        }
        return text;
    }

    private static String optionalString(Object value, String field) {
        if (value == null) {
            return "";
        }
        return requireString(value, field);
    }

    private static Boolean requireBoolean(Object value, String field) {
        if (!(value instanceof Boolean flag)) {
            throw new IllegalArgumentException(field + " 必须是布尔值");
        }
        return flag;
    }

    /** Result of a successful reorder, including the full renumbered order. */
    public record ReorderResult(String kind, String categoryName, List<String> order,
                                int count) {
    }

    /** Moved links plus links skipped because they already lived in the target category. */
    public record MoveResult(List<NavLink> moved, int skipped) {
    }

    /** Updated link plus the values needed to undo a move when a later item fails. */
    private record MovedLink(NavLink updated, String originalCategory, Integer originalSort) {
    }
}
