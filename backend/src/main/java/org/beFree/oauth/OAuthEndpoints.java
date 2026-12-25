package org.beFree.oauth;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponseSchema;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirements;
import org.jboss.resteasy.reactive.RestForm;
import org.jboss.resteasy.reactive.RestResponse;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

/**
 * The endpoints an app calls by itself, with no browser and no session:
 * register, trade a code or a refresh token, hand a token back.
 *
 * /oauth/authorize is not here. It is a page the owner looks at, so the SPA
 * serves it and talks to {@link OAuthConsentResource} behind the login.
 */
@Path("/oauth")
@SecurityRequirements
@Produces(MediaType.APPLICATION_JSON)
public class OAuthEndpoints {

    @Inject
    OAuthService oauth;

    @POST
    @Path("/register")
    @APIResponseSchema(value = OAuthDto.Registered.class, responseCode = "201")
    @Consumes(MediaType.APPLICATION_JSON)
    public RestResponse<OAuthDto.Registered> register(OAuthDto.Registration request) {
        return RestResponse.status(RestResponse.Status.CREATED, oauth.register(request));
    }

    @POST
    @Path("/token")
    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
    public RestResponse<OAuthDto.Tokens> token(@RestForm("grant_type") String grantType,
                                               @RestForm("code") String code,
                                               @RestForm("redirect_uri") String redirectUri,
                                               @RestForm("client_id") String clientId,
                                               @RestForm("code_verifier") String codeVerifier,
                                               @RestForm("refresh_token") String refreshToken) {
        OAuthDto.Tokens tokens = switch (grantType == null ? "" : grantType) {
            case "authorization_code" -> oauth.exchange(code, clientId, redirectUri, codeVerifier);
            case "refresh_token" -> oauth.refresh(refreshToken, clientId);
            case "" -> throw OAuthError.invalidRequest("grant_type is required");
            default -> throw OAuthError.unsupportedGrantType("grant_type must be authorization_code or refresh_token");
        };
        // RFC 6749 section 5.1: a response carrying tokens must never be stored along the way
        return RestResponse.ResponseBuilder.ok(tokens)
                .header("Cache-Control", "no-store")
                .header("Pragma", "no-cache")
                .build();
    }

    @POST
    @Path("/revoke")
    @APIResponse(responseCode = "200", description = "Revoked, or there was nothing to revoke")
    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
    public RestResponse<Void> revoke(@RestForm("token") String token) {
        oauth.revoke(token);
        return RestResponse.ok();
    }

    /** Every refusal leaves as RFC 6749 section 5.2 describes it: 400 with an error code a client can act on. */
    @ServerExceptionMapper
    public RestResponse<OAuthDto.Error> refused(OAuthError e) {
        return RestResponse.ResponseBuilder
                .create(RestResponse.Status.BAD_REQUEST, new OAuthDto.Error(e.error, e.getMessage()))
                .type(MediaType.APPLICATION_JSON)
                .header("Cache-Control", "no-store")
                .build();
    }
}
