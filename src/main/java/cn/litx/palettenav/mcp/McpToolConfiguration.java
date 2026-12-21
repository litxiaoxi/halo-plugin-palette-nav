package cn.litx.palettenav.mcp;

import cn.litx.palettenav.config.NavSettingsService;
import cn.litx.palettenav.service.NavIconStorageService;
import cn.litx.palettenav.service.NavLinkMetaService;
import cn.litx.palettenav.service.NavManageService;
import cn.litx.palettenav.service.NavStatsService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers the MCP tool provider only when the optional Halo MCP Server plugin API
 * is present.
 *
 * <p>The condition must use the API class name as a string: without the MCP Server
 * plugin the API classes are not on the runtime classpath. The provider itself is not
 * annotated with {@code @Component} for the same reason; the MCP Server discovers the
 * bean through {@code McpToolProvider}.</p>
 */
@Configuration
@ConditionalOnClass(name = "run.halo.mcpserver.api.McpToolProvider")
public class McpToolConfiguration {

    @Bean
    public PaletteNavMcpToolProvider paletteNavMcpToolProvider(
        NavSettingsService settingsService, NavManageService manageService,
        NavLinkMetaService metaService, NavIconStorageService iconStorageService,
        NavStatsService statsService) {
        return new PaletteNavMcpToolProvider(settingsService, manageService, metaService,
            iconStorageService, statsService);
    }
}
