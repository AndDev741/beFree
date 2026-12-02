package org.beFree.oauth;

import io.netty.handler.codec.http.HttpHeaderNames;
import io.quarkus.security.credential.TokenCredential;
import io.quarkus.security.identity.IdentityProviderManager;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.security.identity.request.AuthenticationRequest;
import io.quarkus.security.identity.request.TokenAuthenticationRequest;
import io.quarkus.vertx.http.runtime.security.ChallengeData;
import io.quarkus.vertx.http.runtime.security.HttpAuthenticationMechanism;
import io.quarkus.vertx.http.runtime.security.HttpCredentialTransport;
import io.smallrye.mutiny.Uni;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.Set;

/**
 * Lets an outside agent into /mcp with the access token it got from
 * {@link OAuthService}, and nowhere else.
 *
 * It only ever looks at /mcp. The rest of the API belongs to the session
 * cookie, and a token that could reach /api would be able to approve the next
 * app, or itself with more rights. The reverse holds through the role: the
 * cookie's identity has no MCP role, so being signed in to the app opens
 * nothing here.
 *
 * Without a valid token the answer is the 401 the MCP authorization spec asks
 * for, naming the document that says where to get one. That header is what
 * makes a client start the sign-in.
 */
@ApplicationScoped
public class McpTokenAuthMechanism implements HttpAuthenticationMechanism {

    /** The name quarkus.http.auth.permission.mcp.auth-mechanism selects this by. */
    public static final String SCHEME = "mcp-token";

    public static final String READ_ROLE = "mcp-read";
    public static final String WRITE_ROLE = "mcp-write";

    private static final String BEARER = "bearer ";

    @Inject
    PublicUrl publicUrl;

    @Override
    public Uni<SecurityIdentity> authenticate(RoutingContext context, IdentityProviderManager identityProviders) {
        String token = isMcp(context) ? bearer(context) : null;
        if (token == null) {
            return Uni.createFrom().nullItem();
        }
        return identityProviders.authenticate(new TokenAuthenticationRequest(new TokenCredential(token, "bearer")));
    }

    @Override
    public Uni<ChallengeData> getChallenge(RoutingContext context) {
        StringBuilder value = new StringBuilder("Bearer ");
        if (bearer(context) != null) {
            // A token was sent and turned down: the client should refresh it, not just retry
            value.append("error=\"invalid_token\", ");
        }
        value.append("resource_metadata=\"").append(publicUrl.of(context.request()))
                .append("/.well-known/oauth-protected-resource\"");
        return Uni.createFrom().item(new ChallengeData(401, HttpHeaderNames.WWW_AUTHENTICATE, value.toString()));
    }

    /** Elsewhere the challenge is the form mechanism's to send. */
    @Override
    public Uni<Boolean> sendChallenge(RoutingContext context) {
        if (!isMcp(context)) {
            return Uni.createFrom().item(false);
        }
        return HttpAuthenticationMechanism.super.sendChallenge(context);
    }

    @Override
    public Set<Class<? extends AuthenticationRequest>> getCredentialTypes() {
        return Set.of(TokenAuthenticationRequest.class);
    }

    @Override
    public Uni<HttpCredentialTransport> getCredentialTransport(RoutingContext context) {
        return Uni.createFrom().item(
                new HttpCredentialTransport(HttpCredentialTransport.Type.AUTHORIZATION, "bearer", SCHEME));
    }

    /** Ahead of the form mechanism, so that on /mcp this one answers first. */
    @Override
    public int getPriority() {
        return DEFAULT_PRIORITY + 100;
    }

    private static boolean isMcp(RoutingContext context) {
        String path = context.normalizedPath();
        return path.equals(OAuthMetadataResource.MCP_PATH) || path.startsWith(OAuthMetadataResource.MCP_PATH + "/");
    }

    private static String bearer(RoutingContext context) {
        String header = context.request().getHeader(HttpHeaderNames.AUTHORIZATION);
        if (header == null || !header.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            return null;
        }
        String token = header.substring(BEARER.length()).trim();
        return token.isEmpty() ? null : token;
    }
}
