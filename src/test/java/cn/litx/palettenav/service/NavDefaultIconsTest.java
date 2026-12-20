package cn.litx.palettenav.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.litx.palettenav.dto.NavDefaultData;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keeps the seeded navigation data and the bundled palette sprite in sync.
 */
class NavDefaultIconsTest {

    private static final Pattern SPRITE_REFERENCE =
        Pattern.compile("href=\\\\?\"#([A-Za-z0-9_-]+)");
    private static final Pattern SYMBOL_ID =
        Pattern.compile("<symbol\\b[^>]*\\bid\\s*=\\s*[\"']([A-Za-z0-9_-]+)[\"']");
    private static final Pattern ICON_ID = Pattern.compile("#([A-Za-z0-9_-]+)");

    @Test
    void everyDefaultIconExistsInThePaletteSprite() throws IOException {
        var defaults = resource("data/nav-defaults.json");
        var sprite = resource("static/nav/vendor/palette-icons.js");

        var referenced = ids(SPRITE_REFERENCE.matcher(defaults));
        var available = ids(SYMBOL_ID.matcher(sprite));

        assertFalse(referenced.isEmpty(), "default data must reference the palette sprite");
        for (var id : referenced) {
            assertTrue(available.contains(id), "missing sprite symbol: " + id);
            assertTrue(id.startsWith("pn-"), "unexpected non-palette icon id: " + id);
        }
        assertFalse(defaults.contains("lyicon-"), "default data still references the old sprite");
    }

    @Test
    void everyDefaultSiteHasItsOwnColouredEmblem() throws IOException {
        var defaults = resource("data/nav-defaults.json");
        var sprite = resource("static/nav/vendor/palette-icons.js");
        var data = JsonMapper.shared().readValue(defaults, NavDefaultData.class);

        var iconByUrl = new HashMap<String, String>();
        var urlByIcon = new HashMap<String, String>();
        var emblemIds = new LinkedHashSet<String>();
        for (var category : data.getCategories()) {
            emblemIds.add(iconId(category.getIcon()));
            for (var link : category.getLinks()) {
                var icon = iconId(link.getIcon());
                emblemIds.add(icon);
                var previous = iconByUrl.putIfAbsent(link.getUrl(), icon);
                if (previous != null) {
                    assertEquals(previous, icon, "same site must reuse its icon: " + link.getUrl());
                }
                var owner = urlByIcon.putIfAbsent(icon, link.getUrl());
                if (owner != null) {
                    assertEquals(owner, link.getUrl(),
                        "different sites must not share an icon: " + icon);
                }
            }
        }

        var engineIcons = new HashSet<String>();
        for (var engine : data.getSearchEngines()) {
            var icon = iconId(engine.getIcon());
            emblemIds.add(icon);
            assertTrue(engineIcons.add(icon), "search engines must not share icons: " + icon);
        }

        for (var id : emblemIds) {
            var markup = symbolMarkup(sprite, id);
            assertNotNull(markup, "missing sprite symbol: " + id);
            assertTrue(markup.contains("fill=\"#"),
                "default category/link/engine icons must be coloured emblems: " + id);
        }
    }

    private static String iconId(String icon) {
        var matcher = ICON_ID.matcher(icon == null ? "" : icon);
        assertTrue(matcher.find(), "icon has no sprite reference: " + icon);
        return matcher.group(1);
    }

    private static String symbolMarkup(String sprite, String id) {
        var matcher = Pattern.compile(
            "<symbol\\b[^>]*\\bid\\s*=\\s*[\"']" + Pattern.quote(id) + "[\"'][^>]*>.*?</symbol>",
            Pattern.DOTALL).matcher(sprite);
        return matcher.find() ? matcher.group() : null;
    }

    private static Set<String> ids(java.util.regex.Matcher matcher) {
        var result = new LinkedHashSet<String>();
        while (matcher.find()) {
            result.add(matcher.group(1));
        }
        return result;
    }

    private static String resource(String path) throws IOException {
        try (InputStream input = NavDefaultIconsTest.class.getClassLoader()
            .getResourceAsStream(path)) {
            if (input == null) {
                throw new IOException("Missing classpath resource: " + path);
            }
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}