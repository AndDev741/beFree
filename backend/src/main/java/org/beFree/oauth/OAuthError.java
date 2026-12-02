package org.beFree.oauth;

/**
 * A request the authorization server turns down, in the words RFC 6749 gives
 * each case, so a client can tell "sign in again" from "you sent this wrong".
 */
public class OAuthError extends RuntimeException {

    public final String error;

    private OAuthError(String error, String description) {
        super(description);
        this.error = error;
    }

    public static OAuthError invalidRequest(String description) {
        return new OAuthError("invalid_request", description);
    }

    /** The code or refresh token is unknown, spent, expired or not this client's. */
    public static OAuthError invalidGrant(String description) {
        return new OAuthError("invalid_grant", description);
    }

    public static OAuthError invalidClient(String description) {
        return new OAuthError("invalid_client", description);
    }

    public static OAuthError invalidRedirect(String description) {
        return new OAuthError("invalid_redirect_uri", description);
    }

    public static OAuthError unsupportedGrantType(String description) {
        return new OAuthError("unsupported_grant_type", description);
    }
}
