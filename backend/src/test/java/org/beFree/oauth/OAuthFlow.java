package org.beFree.oauth;

import io.restassured.http.ContentType;
import org.eclipse.microprofile.config.ConfigProvider;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

import static io.restassured.RestAssured.given;

/**
 * Walks the sign-in the way an MCP client does, over HTTP only, so the same
 * steps serve the JVM tests and the run against the native binary.
 */
public final class OAuthFlow {

    public static final String CLAUDE_CALLBACK = "https://claude.ai/api/mcp/auth_callback";
    public static final String COOKIE = "befree-session";

    private static final SecureRandom RANDOM = new SecureRandom();

    private OAuthFlow() {
    }

    public record Tokens(String access, String refresh, String scope) {
    }

    /** A client that registered, and the PKCE pair it will prove itself with. */
    public record Client(String id, String redirect, String verifier) {

        public String challenge() {
            return OAuthFlow.challenge(verifier);
        }

        /** The authorization request, as the query string the SPA passes on to the API. */
        public Map<String, String> query() {
            return Map.of(
                    "client_id", id,
                    "redirect_uri", redirect,
                    "response_type", "code",
                    "code_challenge", challenge(),
                    "code_challenge_method", "S256",
                    "state", "st-" + id.substring(id.length() - 6));
        }
    }

    /**
     * What the test profile seeds the owner's account with, read from the
     * configuration that sets it. For tests that run inside the app; a run
     * against the packaged binary brings its own.
     */
    public static String seededPassword() {
        return ConfigProvider.getConfig().getValue("befree.auth.initial-password", String.class);
    }

    public static String signIn(String password) {
        return given()
                .contentType(ContentType.URLENC)
                .formParam("j_username", "andre")
                .formParam("j_password", password)
                .when().post("/api/login")
                .then().statusCode(200)
                .extract().cookie(COOKIE);
    }

    public static Client register(String name, String redirect) {
        String id = given()
                .contentType(ContentType.JSON)
                .body("""
                        {"client_name":"%s","redirect_uris":["%s"],"grant_types":["authorization_code","refresh_token"],
                         "response_types":["code"],"token_endpoint_auth_method":"none","scope":"whatever"}
                        """.formatted(name, redirect))
                .when().post("/oauth/register")
                .then().statusCode(201)
                .extract().path("client_id");
        return new Client(id, redirect, verifier());
    }

    /** The owner presses Allow; the code is read off the address the browser would be sent to. */
    public static String approve(String cookie, Client client, boolean write) {
        String redirect = given().cookie(COOKIE, cookie)
                .contentType(ContentType.JSON)
                .body("{\"approve\":true,\"write\":%s}".formatted(write))
                .queryParams(client.query())
                .when().post("/api/oauth/authorize")
                .then().statusCode(200)
                .extract().path("redirect");
        return param(redirect, "code");
    }

    public static Tokens trade(Client client, String code) {
        var response = given()
                .contentType(ContentType.URLENC)
                .formParam("grant_type", "authorization_code")
                .formParam("code", code)
                .formParam("redirect_uri", client.redirect())
                .formParam("client_id", client.id())
                .formParam("code_verifier", client.verifier())
                .when().post("/oauth/token")
                .then().statusCode(200)
                .extract();
        return new Tokens(response.path("access_token"), response.path("refresh_token"), response.path("scope"));
    }

    /** Register, approve and trade in one go: an app the owner just connected. */
    public static Tokens connect(String cookie, String name, boolean write) {
        Client client = register(name, CLAUDE_CALLBACK);
        return trade(client, approve(cookie, client, write));
    }

    public static String param(String url, String name) {
        String query = url.substring(url.indexOf('?') + 1);
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && pair.substring(0, eq).equals(name)) {
                return URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    public static String verifier() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String challenge(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
