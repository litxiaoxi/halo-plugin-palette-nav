package cn.litx.palettenav.mcp;

import cn.litx.palettenav.config.NavSettingsService;
import cn.litx.palettenav.service.NavIconStorageService;
import cn.litx.palettenav.service.NavLinkMetaService;
import cn.litx.palettenav.service.NavManageService;
import cn.litx.palettenav.service.NavStatsService;
import java.util.ArrayList;
import java.util.List;
import reactor.core.publisher.Flux;
import run.halo.mcpserver.api.McpToolDefinition;
import run.halo.mcpserver.api.McpToolProvider;

/**
 * Contributes the Palette Nav management tools to Halo's optional MCP Server plugin.
 *
 * <p>Local tool names use {@code snake_case}; the MCP Server prefixes them with the
 * plugin id (for example {@code palette-nav__get_nav_settings}) and handles access-key
 * allowlists. This class must only be instantiated when
 * {@code run.halo.mcpserver.api.McpToolProvider} is on the classpath; see
 * {@link McpToolConfiguration}.</p>
 */
public final class PaletteNavMcpToolProvider implements McpToolProvider {

    private final List<McpToolDefinition> tools;

    public PaletteNavMcpToolProvider(NavSettingsService settingsService,
        NavManageService manageService, NavLinkMetaService metaService,
        NavIconStorageService iconStorageService, NavStatsService statsService) {
        var support = new NavMcpToolSupport();
        var definitions = new ArrayList<McpToolDefinition>();
        definitions.addAll(new NavSettingsMcpTools(settingsService, support).tools());
        definitions.addAll(new NavDataMcpTools(manageService, support).tools());
        definitions.addAll(new NavUtilityMcpTools(metaService, iconStorageService,
            statsService, support).tools());
        this.tools = List.copyOf(definitions);
    }

    @Override
    public Flux<McpToolDefinition> tools() {
        return Flux.fromIterable(tools);
    }
}
