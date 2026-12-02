package org.beFree.oauth;

import io.quarkus.security.AuthenticationFailedException;
import io.quarkus.security.identity.AuthenticationRequestContext;
import io.quarkus.security.identity.IdentityProvider;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.security.identity.request.TokenAuthenticationRequest;
import io.quarkus.security.runtime.QuarkusPrincipal;
import io.quarkus.security.runtime.QuarkusSecurityIdentity;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * Turns an access token into who it speaks for. The identity carries the
 * owner's name, so every row an agent writes gets the right owner, and one
 * role for reading plus a second one only when the owner allowed changes.
 */
@ApplicationScoped
public class McpTokenIdentityProvider implements IdentityProvider<TokenAuthenticationRequest> {

    @Inject
    OAuthService oauth;

    @Override
    public Class<TokenAuthenticationRequest> getRequestType() {
        return TokenAuthenticationRequest.class;
    }

    @Override
    public Uni<SecurityIdentity> authenticate(TokenAuthenticationRequest request, AuthenticationRequestContext context) {
        // The lookup reads the database, which must stay off the event loop
        return context.runBlocking(() -> {
            OAuthService.Access access = oauth.authenticate(request.getToken().getToken())
                    .orElseThrow(() -> new AuthenticationFailedException("unknown or expired access token"));
            QuarkusSecurityIdentity.Builder identity = QuarkusSecurityIdentity.builder()
                    .setPrincipal(new QuarkusPrincipal(access.owner()))
                    .addRole(McpTokenAuthMechanism.READ_ROLE);
            if (access.write()) {
                identity.addRole(McpTokenAuthMechanism.WRITE_ROLE);
            }
            return identity.build();
        });
    }
}
