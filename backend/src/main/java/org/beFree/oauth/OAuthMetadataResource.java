package org.beFree.oauth;

import io.vertx.core.http.HttpServerRequest;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;

import java.util.List;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirements;

/**
 * The two documents a client reads before it knows anything else. The 401
 * from /mcp points at the first, which names this server as the place to get
 * a token; the second says where to register, ask and trade.
 *
 * Open to everyone by design: they describe the door, they do not open it.
 */
@Path("/.well-known")
@SecurityRequirements
@Produces(MediaType.APPLICATION_JSON)
public class OAuthMetadataResource {

    public static final String MCP_PATH = "/mcp";

    @Inject
    PublicUrl publicUrl;

    @Context
    HttpServerRequest request;

    /** RFC 9728. Clients try the path-specific address first, then the bare one. */
    @GET
    @Path("/oauth-protected-resource/mcp")
    public OAuthDto.ProtectedResource protectedResourceForMcp() {
        return protectedResource();
    }

    @GET
    @Path("/oauth-protected-resource")
    public OAuthDto.ProtectedResource protectedResource() {
        String base = publicUrl.of(request);
        return new OAuthDto.ProtectedResource(base + MCP_PATH, List.of(base), List.of("header"), "beFree");
    }

    /** RFC 8414. */
    @GET
    @Path("/oauth-authorization-server")
    public OAuthDto.AuthorizationServer authorizationServer() {
        String base = publicUrl.of(request);
        return new OAuthDto.AuthorizationServer(
                base,
                base + "/oauth/authorize",
                base + "/oauth/token",
                base + "/oauth/register",
                base + "/oauth/revoke",
                List.of("code"),
                List.of("authorization_code", "refresh_token"),
                List.of("S256"),
                List.of("none"),
                List.of("none"));
    }
}
