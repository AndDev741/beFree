package org.beFree.oauth;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.quarkus.runtime.annotations.RegisterForReflection;

import java.time.Instant;
import java.util.List;

/**
 * The JSON this server speaks: the snake_case shapes the OAuth RFCs fix, and
 * the camelCase ones the SPA reads for the consent screen. Registered for
 * reflection by hand because the error body leaves through an exception
 * mapper, where the native build cannot see its type.
 */
@RegisterForReflection(targets = {
        OAuthDto.Registration.class, OAuthDto.Registered.class, OAuthDto.Tokens.class, OAuthDto.Error.class,
        OAuthDto.ProtectedResource.class, OAuthDto.AuthorizationServer.class, OAuthDto.Decision.class,
        OAuthDto.Consent.class, OAuthDto.Redirect.class, OAuthDto.Connection.class})
public final class OAuthDto {

    private OAuthDto() {
    }

    /** RFC 7591 registration request. Fields this server has no use for are ignored. */
    public record Registration(@JsonProperty("client_name") String clientName,
                               @JsonProperty("redirect_uris") List<String> redirectUris) {
    }

    public record Registered(@JsonProperty("client_id") String clientId,
                             @JsonProperty("client_name") String clientName,
                             @JsonProperty("redirect_uris") List<String> redirectUris,
                             @JsonProperty("grant_types") List<String> grantTypes,
                             @JsonProperty("response_types") List<String> responseTypes,
                             @JsonProperty("token_endpoint_auth_method") String tokenEndpointAuthMethod,
                             @JsonProperty("client_id_issued_at") long clientIdIssuedAt) {
    }

    public record Tokens(@JsonProperty("access_token") String accessToken,
                         @JsonProperty("token_type") String tokenType,
                         @JsonProperty("expires_in") long expiresIn,
                         @JsonProperty("refresh_token") String refreshToken,
                         String scope) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Error(String error, @JsonProperty("error_description") String errorDescription) {
    }

    /** RFC 9728: where the MCP endpoint is and who issues tokens for it. */
    public record ProtectedResource(String resource,
                                    @JsonProperty("authorization_servers") List<String> authorizationServers,
                                    @JsonProperty("bearer_methods_supported") List<String> bearerMethodsSupported,
                                    @JsonProperty("resource_name") String resourceName) {
    }

    /** RFC 8414: the endpoints, and that PKCE with S256 is the only way in. */
    public record AuthorizationServer(String issuer,
                                      @JsonProperty("authorization_endpoint") String authorizationEndpoint,
                                      @JsonProperty("token_endpoint") String tokenEndpoint,
                                      @JsonProperty("registration_endpoint") String registrationEndpoint,
                                      @JsonProperty("revocation_endpoint") String revocationEndpoint,
                                      @JsonProperty("response_types_supported") List<String> responseTypesSupported,
                                      @JsonProperty("grant_types_supported") List<String> grantTypesSupported,
                                      @JsonProperty("code_challenge_methods_supported") List<String> codeChallengeMethodsSupported,
                                      @JsonProperty("token_endpoint_auth_methods_supported") List<String> tokenEndpointAuthMethodsSupported,
                                      @JsonProperty("revocation_endpoint_auth_methods_supported") List<String> revocationEndpointAuthMethodsSupported) {
    }

    /** What the owner chose on the consent screen. */
    public record Decision(Boolean approve, Boolean write) {
    }

    /**
     * What the consent screen shows: who is asking and where the answer goes.
     *
     * @param local true when the answer goes to a program on this machine
     */
    public record Consent(String app, String redirectHost, boolean local) {
    }

    /** Where the browser goes next, with the code or the refusal attached. */
    public record Redirect(String redirect) {
    }

    public record Connection(Long id, String app, boolean writeAccess, Instant connectedAt, Instant lastUsedAt) {
    }
}
