package org.beFree.oauth;

import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import org.beFree.auth.CurrentUser;
import org.jboss.resteasy.reactive.RestResponse;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

import java.util.List;

/**
 * The owner's side of a connection: the consent screen and the list of apps
 * that were let in.
 *
 * It sits under /api, so only the session cookie opens it. That matters more
 * here than anywhere: an access token must never be able to approve another
 * app, and the MCP token check does not look at these paths at all. The
 * decision is a JSON POST, which a form on another site cannot send, on top
 * of a SameSite cookie that would not travel with one.
 *
 * The SPA serves /oauth/authorize and passes its query string on untouched,
 * which is why the parameters keep their OAuth names.
 */
@Path("/api/oauth")
@Produces(MediaType.APPLICATION_JSON)
public class OAuthConsentResource {

    @Inject
    OAuthService oauth;

    @Inject
    CurrentUser currentUser;

    @GET
    @Path("/authorize")
    public OAuthDto.Consent consent(@QueryParam("client_id") String clientId,
                                    @QueryParam("redirect_uri") String redirectUri,
                                    @QueryParam("response_type") String responseType,
                                    @QueryParam("code_challenge") String codeChallenge,
                                    @QueryParam("code_challenge_method") String codeChallengeMethod,
                                    @QueryParam("state") String state) {
        return oauth.consent(new OAuthService.Authorization(
                clientId, redirectUri, responseType, codeChallenge, codeChallengeMethod, state));
    }

    @POST
    @Path("/authorize")
    @Consumes(MediaType.APPLICATION_JSON)
    public OAuthDto.Redirect decide(@QueryParam("client_id") String clientId,
                                    @QueryParam("redirect_uri") String redirectUri,
                                    @QueryParam("response_type") String responseType,
                                    @QueryParam("code_challenge") String codeChallenge,
                                    @QueryParam("code_challenge_method") String codeChallengeMethod,
                                    @QueryParam("state") String state,
                                    OAuthDto.Decision decision) {
        if (decision == null || decision.approve() == null) {
            throw new BadRequestException("approve is required");
        }
        var request = new OAuthService.Authorization(
                clientId, redirectUri, responseType, codeChallenge, codeChallengeMethod, state);
        if (!decision.approve()) {
            return new OAuthDto.Redirect(oauth.deny(request));
        }
        // Changing things is asked for, never assumed
        boolean write = Boolean.TRUE.equals(decision.write());
        return new OAuthDto.Redirect(oauth.approve(currentUser.name(), request, write));
    }

    @GET
    @Path("/connections")
    public List<OAuthDto.Connection> connections() {
        return oauth.connections(currentUser.name());
    }

    @DELETE
    @Path("/connections/{id}")
    public RestResponse<Void> disconnect(@PathParam("id") long id) {
        if (!oauth.disconnect(currentUser.name(), id)) {
            throw new NotFoundException();
        }
        return RestResponse.noContent();
    }

    /** A request the consent screen cannot act on. The owner reads why; nothing is redirected. */
    @ServerExceptionMapper
    public RestResponse<OAuthDto.Error> refused(OAuthError e) {
        return RestResponse.status(RestResponse.Status.BAD_REQUEST, new OAuthDto.Error(e.error, e.getMessage()));
    }
}
