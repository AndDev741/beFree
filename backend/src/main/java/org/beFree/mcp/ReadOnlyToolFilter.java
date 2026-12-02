package org.beFree.mcp;

import io.quarkiverse.mcp.server.FilterContext;
import io.quarkiverse.mcp.server.ToolFilter;
import io.quarkiverse.mcp.server.ToolManager;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.beFree.oauth.McpTokenAuthMechanism;

/**
 * An app the owner connected for reading is not shown the tools that change
 * things. It could not call them anyway, the role check on each tool sees to
 * that; leaving them out of the list spares the agent from trying.
 */
@Singleton
public class ReadOnlyToolFilter implements ToolFilter {

    @Inject
    SecurityIdentity identity;

    @Override
    public boolean test(ToolManager.ToolInfo tool, FilterContext context) {
        if (identity.hasRole(McpTokenAuthMechanism.WRITE_ROLE)) {
            return true;
        }
        return tool.annotations().map(ToolManager.ToolAnnotations::readOnlyHint).orElse(false);
    }
}
