package cn.litx.palettenav.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import cn.litx.palettenav.service.NavConflictException;
import cn.litx.palettenav.service.NavNotFoundException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import run.halo.app.extension.ConfigMap;
import run.halo.app.extension.Metadata;
import run.halo.app.extension.ReactiveExtensionClient;
import tools.jackson.databind.json.JsonMapper;

class NavSettingsServiceUpdateTest {

    private static final JsonMapper JSON_MAPPER = JsonMapper.shared();

    @Test
    void loadReportsDefaultsAndZeroVersionWhenConfigMapIsMissing() {
        var client = mock(ReactiveExtensionClient.class);
        when(client.fetch(ConfigMap.class, NavSettings.CONFIG_MAP_NAME))
            .thenReturn(Mono.empty());

        var loaded = new NavSettingsService(client).load().block(Duration.ofSeconds(5));

        assertNotNull(loaded);
        assertEquals(0L, loaded.version());
        assertEquals(NavSettings.General.defaults().getSiteName(),
            loaded.snapshot().getGeneral().getSiteName());
    }

    @Test
    void updateMergesPatchPreservesOtherGroupsAndUnknownKeys() {
        var client = mock(ReactiveExtensionClient.class);
        var configMap = configMap(3L, Map.of(
            NavSettings.GROUP_GENERAL,
            "{\"siteName\":\"Old\",\"brandText\":\"OldBrand\",\"customFooterCode\":\"x\"}",
            NavSettings.GROUP_SEARCH, "{\"enableBaiduSuggestions\":false}",
            "customKey", "keep-me"));
        when(client.fetch(ConfigMap.class, NavSettings.CONFIG_MAP_NAME))
            .thenReturn(Mono.just(configMap));
        when(client.update(any(ConfigMap.class))).thenAnswer(invocation -> {
            ConfigMap updated = invocation.getArgument(0);
            updated.getMetadata().setVersion(4L);
            return Mono.just(updated);
        });

        var patch = new LinkedHashMap<String, Object>();
        patch.put("siteName", "  New Nav  ");
        patch.put("enableVisitStats", false);
        var loaded = new NavSettingsService(client)
            .updateGroup(NavSettings.GROUP_GENERAL, patch, 3L)
            .block(Duration.ofSeconds(5));

        assertNotNull(loaded);
        assertEquals(4L, loaded.version());
        assertEquals("New Nav", loaded.snapshot().getGeneral().getSiteName());
        assertFalse(loaded.snapshot().getGeneral().getEnableVisitStats());
        // Unpatched fields of the same group survive, including legacy keys.
        assertEquals("OldBrand", loaded.snapshot().getGeneral().getBrandText());
        assertEquals("keep-me", configMap.getData().get("customKey"));
        assertEquals("{\"enableBaiduSuggestions\":false}",
            configMap.getData().get(NavSettings.GROUP_SEARCH));
        // The rewritten group is normalized and drops obsolete unknown fields.
        assertFalse(configMap.getData().get(NavSettings.GROUP_GENERAL)
            .contains("customFooterCode"));
        assertEquals("New Nav", readGroup(configMap, NavSettings.GROUP_GENERAL)
            .get("siteName"));
    }

    @Test
    void updateRejectsInvalidPatchBeforeReadingTheStore() {
        var client = mock(ReactiveExtensionClient.class);
        var service = new NavSettingsService(client);

        var unknown = assertThrows(IllegalArgumentException.class, () -> service
            .updateGroup(NavSettings.GROUP_GENERAL, Map.of("noSuchField", "x"), 1L)
            .block(Duration.ofSeconds(5)));
        assertTrue(unknown.getMessage().contains("noSuchField"));

        var color = assertThrows(IllegalArgumentException.class, () -> service
            .updateGroup(NavSettings.GROUP_APPEARANCE, Map.of("defaultColor", "red"), 1L)
            .block(Duration.ofSeconds(5)));
        assertTrue(color.getMessage().contains("defaultColor"));

        var nightMode = assertThrows(IllegalArgumentException.class, () -> service
            .updateGroup(NavSettings.GROUP_APPEARANCE, Map.of("defaultNightMode", "dim"), 1L)
            .block(Duration.ofSeconds(5)));
        assertTrue(nightMode.getMessage().contains("defaultNightMode"));

        var backgroundType = assertThrows(IllegalArgumentException.class, () -> service
            .updateGroup(NavSettings.GROUP_APPEARANCE, Map.of("backgroundType", "gif"), 1L)
            .block(Duration.ofSeconds(5)));
        assertTrue(backgroundType.getMessage().contains("backgroundType"));

        // Deprecated split background keys are internal migration details, not patch fields.
        assertThrows(IllegalArgumentException.class, () -> service
            .updateGroup(NavSettings.GROUP_APPEARANCE,
                Map.of("backgroundImage", "https://example.com/a.png"), 1L)
            .block(Duration.ofSeconds(5)));
        assertThrows(IllegalArgumentException.class, () -> service
            .updateGroup(NavSettings.GROUP_APPEARANCE,
                Map.of("backgroundVideo", "https://example.com/a.mp4"), 1L)
            .block(Duration.ofSeconds(5)));

        assertThrows(IllegalArgumentException.class, () -> service
            .updateGroup(NavSettings.GROUP_GENERAL, Map.of("siteName", 42), 1L)
            .block(Duration.ofSeconds(5)));

        var unsafeLogo = assertThrows(IllegalArgumentException.class, () -> service
            .updateGroup(NavSettings.GROUP_GENERAL,
                Map.of("logoUrl", "javascript:alert(1)"), 1L)
            .block(Duration.ofSeconds(5)));
        assertTrue(unsafeLogo.getMessage().contains("logoUrl"));

        assertThrows(IllegalArgumentException.class, () -> service
            .updateGroup("unknown", Map.of(), 1L).block(Duration.ofSeconds(5)));

        verify(client, never()).fetch(ConfigMap.class, NavSettings.CONFIG_MAP_NAME);
        verify(client, never()).update(any(ConfigMap.class));
    }

    @Test
    void updateRejectsStaleVersion() {
        var client = mock(ReactiveExtensionClient.class);
        when(client.fetch(ConfigMap.class, NavSettings.CONFIG_MAP_NAME))
            .thenReturn(Mono.just(configMap(5L, Map.of())));

        var error = assertThrows(NavConflictException.class, () -> new NavSettingsService(client)
            .updateGroup(NavSettings.GROUP_GENERAL, Map.of("siteName", "New"), 4L)
            .block(Duration.ofSeconds(5)));
        assertTrue(error.getMessage().contains("5"));
        verify(client, never()).update(any(ConfigMap.class));
    }

    @Test
    void updateFailsWhenSettingsConfigMapIsMissing() {
        var client = mock(ReactiveExtensionClient.class);
        when(client.fetch(ConfigMap.class, NavSettings.CONFIG_MAP_NAME))
            .thenReturn(Mono.empty());

        assertThrows(NavNotFoundException.class, () -> new NavSettingsService(client)
            .updateGroup(NavSettings.GROUP_GENERAL, Map.of("siteName", "New"), 0L)
            .block(Duration.ofSeconds(5)));
        verify(client, never()).update(any(ConfigMap.class));
    }

    @Test
    void nullPatchValueResetsFieldToProductDefault() {
        var client = mock(ReactiveExtensionClient.class);
        var configMap = configMap(1L, Map.of(NavSettings.GROUP_GENERAL,
            "{\"siteName\":\"Mine\",\"brandText\":\"CustomBrand\"}"));
        when(client.fetch(ConfigMap.class, NavSettings.CONFIG_MAP_NAME))
            .thenReturn(Mono.just(configMap));
        when(client.update(any(ConfigMap.class))).thenAnswer(invocation -> {
            ConfigMap updated = invocation.getArgument(0);
            updated.getMetadata().setVersion(2L);
            return Mono.just(updated);
        });
        var patch = new LinkedHashMap<String, Object>();
        patch.put("brandText", null);

        var loaded = new NavSettingsService(client)
            .updateGroup(NavSettings.GROUP_GENERAL, patch, 1L)
            .block(Duration.ofSeconds(5));

        assertNotNull(loaded);
        assertEquals(NavSettings.General.defaults().getBrandText(),
            loaded.snapshot().getGeneral().getBrandText());
        assertEquals("Mine", loaded.snapshot().getGeneral().getSiteName());
    }

    @Test
    void appearanceUpdateMigratesLegacyBackgroundKeysAndDropsThem() {
        var client = mock(ReactiveExtensionClient.class);
        var configMap = configMap(1L, Map.of(NavSettings.GROUP_APPEARANCE,
            "{\"backgroundImage\":\"https://example.com/old.png\",\"showClock\":true}"));
        when(client.fetch(ConfigMap.class, NavSettings.CONFIG_MAP_NAME))
            .thenReturn(Mono.just(configMap));
        when(client.update(any(ConfigMap.class))).thenAnswer(invocation -> {
            ConfigMap updated = invocation.getArgument(0);
            updated.getMetadata().setVersion(2L);
            return Mono.just(updated);
        });

        var loaded = new NavSettingsService(client)
            .updateGroup(NavSettings.GROUP_APPEARANCE, Map.of("showClock", false), 1L)
            .block(Duration.ofSeconds(5));

        assertNotNull(loaded);
        assertFalse(loaded.snapshot().getAppearance().getShowClock());
        assertEquals("https://example.com/old.png",
            loaded.snapshot().getAppearance().getBackgroundUrl());
        assertEquals("image", loaded.snapshot().getAppearance().getBackgroundType());
        var stored = configMap.getData().get(NavSettings.GROUP_APPEARANCE);
        assertFalse(stored.contains("backgroundImage"));
        assertFalse(stored.contains("backgroundVideo"));
        assertTrue(stored.contains("backgroundUrl"));
    }

    @Test
    void emptyPatchReturnsCurrentVersionWithoutWriting() {
        var client = mock(ReactiveExtensionClient.class);
        when(client.fetch(ConfigMap.class, NavSettings.CONFIG_MAP_NAME))
            .thenReturn(Mono.just(configMap(7L, Map.of())));

        var loaded = new NavSettingsService(client)
            .updateGroup(NavSettings.GROUP_SEARCH, Map.of(), 7L)
            .block(Duration.ofSeconds(5));

        assertNotNull(loaded);
        assertEquals(7L, loaded.version());
        verify(client, never()).update(any(ConfigMap.class));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> readGroup(ConfigMap configMap, String group) {
        return JSON_MAPPER.readValue(configMap.getData().get(group), Map.class);
    }

    private static ConfigMap configMap(Long version, Map<String, String> data) {
        var configMap = new ConfigMap();
        var metadata = new Metadata();
        metadata.setName(NavSettings.CONFIG_MAP_NAME);
        metadata.setVersion(version);
        configMap.setMetadata(metadata);
        configMap.setData(new LinkedHashMap<>(data));
        return configMap;
    }
}
