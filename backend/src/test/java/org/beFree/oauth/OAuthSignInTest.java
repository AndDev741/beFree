package org.beFree.oauth;

import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.ValidatableResponse;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The sign-in an outside agent goes through, over real HTTP with the real
 * session cookie: nothing here is faked with @TestSecurity, because the whole
 * point is which credential opens which half of the app.
 */
@QuarkusTest
class OAuthSignInTest {

    /** The owner, signed in to the app the way the browser does it. */
    private static String signIn() {
        return OAuthFlow.signIn(OAuthFlow.seededPassword());
    }

    private static final String INITIALIZE = """
            {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18",
             "capabilities":{},"clientInfo":{"name":"sign-in-test","version":"1"}}}""";

    /** Knocks on /mcp the way a client does first. 200 means the token was accepted. */
    private static ValidatableResponse mcp(String accessToken) {
        var request = given().contentType(ContentType.JSON)
                .accept("application/json, text/event-stream")
                .body(INITIALIZE);
        if (accessToken != null) {
            request.header("Authorization", "Bearer " + accessToken);
        }
        return request.when().post("/mcp").then();
    }

    private static ValidatableResponse refresh(String refreshToken) {
        return given().contentType(ContentType.URLENC)
                .formParam("grant_type", "refresh_token")
                .formParam("refresh_token", refreshToken)
                .when().post("/oauth/token").then();
    }

    private static ValidatableResponse trade(OAuthFlow.Client client, String code, String verifier) {
        return given().contentType(ContentType.URLENC)
                .formParam("grant_type", "authorization_code")
                .formParam("code", code)
                .formParam("redirect_uri", client.redirect())
                .formParam("client_id", client.id())
                .formParam("code_verifier", verifier)
                .when().post("/oauth/token").then();
    }

    private static ValidatableResponse register(String redirect) {
        return given().contentType(ContentType.JSON)
                .body("{\"client_name\":\"Somebody\",\"redirect_uris\":[\"%s\"]}".formatted(redirect))
                .when().post("/oauth/register").then();
    }

    /** Moves a token's expiry, standing in for time passing. */
    private static void expire(String token, Instant when) {
        QuarkusTransaction.requiringNew().run(() ->
                assertEquals(1, OAuthToken.update("expiresAt = ?1 where tokenHash = ?2", when, OAuthService.hash(token))));
    }

    // --- discovery ------------------------------------------------------

    @Test
    void anAgentWithoutATokenIsToldWhereToSignIn() {
        String challenge = mcp(null).statusCode(401).extract().header("WWW-Authenticate");
        assertTrue(challenge.startsWith("Bearer resource_metadata=\""), challenge);
        String metadata = challenge.substring(challenge.indexOf('"') + 1, challenge.lastIndexOf('"'));
        assertTrue(metadata.endsWith("/.well-known/oauth-protected-resource"), metadata);
        String base = metadata.substring(0, metadata.indexOf("/.well-known"));

        given().when().get(metadata).then().statusCode(200)
                .body("resource", is(base + "/mcp"))
                .body("authorization_servers", contains(base))
                .body("bearer_methods_supported", contains("header"));
        // The address a client tries first carries the MCP path
        given().when().get("/.well-known/oauth-protected-resource/mcp").then().statusCode(200)
                .body("resource", is(base + "/mcp"));

        given().when().get("/.well-known/oauth-authorization-server").then().statusCode(200)
                .body("issuer", is(base))
                .body("authorization_endpoint", is(base + "/oauth/authorize"))
                .body("token_endpoint", is(base + "/oauth/token"))
                .body("registration_endpoint", is(base + "/oauth/register"))
                .body("revocation_endpoint", is(base + "/oauth/revoke"))
                .body("response_types_supported", contains("code"))
                .body("grant_types_supported", contains("authorization_code", "refresh_token"))
                // Without S256 listed here a client must refuse to go on
                .body("code_challenge_methods_supported", contains("S256"))
                .body("token_endpoint_auth_methods_supported", contains("none"));
    }

    @Test
    void aTokenThatIsNotOursIsCalledInvalid() {
        mcp("bfa_not-a-real-token").statusCode(401)
                .header("WWW-Authenticate", containsString("error=\"invalid_token\""))
                .header("WWW-Authenticate", containsString("resource_metadata=\""));
    }

    @Test
    void behindTheProxiesTheDocumentsNameThePublicAddress() {
        given().header("X-Forwarded-Proto", "https").header("Host", "befree.example")
                .when().get("/.well-known/oauth-protected-resource").then().statusCode(200)
                .body("resource", is("https://befree.example/mcp"))
                .body("authorization_servers", contains("https://befree.example"));
        given().header("X-Forwarded-Proto", "https").header("Host", "befree.example")
                .when().get("/.well-known/oauth-authorization-server").then().statusCode(200)
                .body("authorization_endpoint", is("https://befree.example/oauth/authorize"));
        given().header("X-Forwarded-Proto", "https").header("Host", "befree.example")
                .contentType(ContentType.JSON).body(INITIALIZE)
                .when().post("/mcp").then().statusCode(401)
                .header("WWW-Authenticate",
                        is("Bearer resource_metadata=\"https://befree.example/.well-known/oauth-protected-resource\""));
        // A Host that is not a host never reaches a header or a document
        given().header("Host", "evil\"example")
                .when().get("/.well-known/oauth-protected-resource").then()
                .body("resource", not(containsString("evil")));
    }

    // --- the sign-in ----------------------------------------------------

    @Test
    void theWholeSignInEndsInATokenThatOpensMcp() {
        String cookie = signIn();
        OAuthFlow.Client client = OAuthFlow.register("Claude", OAuthFlow.CLAUDE_CALLBACK);

        // What the consent screen shows
        given().cookie(OAuthFlow.COOKIE, cookie).queryParams(client.query())
                .when().get("/api/oauth/authorize").then().statusCode(200)
                .body("app", is("Claude"))
                .body("redirectHost", is("claude.ai"))
                .body("local", is(false));

        String redirect = given().cookie(OAuthFlow.COOKIE, cookie).queryParams(client.query())
                .contentType(ContentType.JSON).body("{\"approve\":true,\"write\":true}")
                .when().post("/api/oauth/authorize").then().statusCode(200)
                .extract().path("redirect");
        assertTrue(redirect.startsWith(OAuthFlow.CLAUDE_CALLBACK + "?code=bfc_"), redirect);
        assertEquals(client.query().get("state"), OAuthFlow.param(redirect, "state"));

        String access = trade(client, OAuthFlow.param(redirect, "code"), client.verifier()).statusCode(200)
                .header("Cache-Control", is("no-store"))
                .body("token_type", is("Bearer"))
                .body("expires_in", is(3600))
                .body("refresh_token", startsWith("bfr_"))
                .body("scope", is("read write"))
                .extract().path("access_token");

        mcp(access).statusCode(200);
    }

    @Test
    void aCodeWorksOnceAndOnlyWithItsVerifier() {
        String cookie = signIn();

        // A wrong verifier spends the code: no second guess
        OAuthFlow.Client guesser = OAuthFlow.register("Guesser", OAuthFlow.CLAUDE_CALLBACK);
        String guessed = OAuthFlow.approve(cookie, guesser, true);
        trade(guesser, guessed, OAuthFlow.verifier()).statusCode(400).body("error", is("invalid_grant"));
        trade(guesser, guessed, guesser.verifier()).statusCode(400).body("error", is("invalid_grant"));

        // A code that worked does not work twice
        OAuthFlow.Client honest = OAuthFlow.register("Honest", OAuthFlow.CLAUDE_CALLBACK);
        String code = OAuthFlow.approve(cookie, honest, true);
        trade(honest, code, honest.verifier()).statusCode(200);
        trade(honest, code, honest.verifier()).statusCode(400).body("error", is("invalid_grant"));

        // A code is no use to a client it was not issued to, even with the right verifier
        OAuthFlow.Client victim = OAuthFlow.register("Victim", OAuthFlow.CLAUDE_CALLBACK);
        OAuthFlow.Client thief = OAuthFlow.register("Thief", OAuthFlow.CLAUDE_CALLBACK);
        String stolen = OAuthFlow.approve(cookie, victim, true);
        trade(new OAuthFlow.Client(thief.id(), victim.redirect(), victim.verifier()), stolen, victim.verifier())
                .statusCode(400).body("error", is("invalid_grant"));
    }

    @Test
    void theTokenEndpointSaysWhatItDidNotUnderstand() {
        given().contentType(ContentType.URLENC).formParam("grant_type", "password")
                .when().post("/oauth/token").then().statusCode(400)
                .body("error", is("unsupported_grant_type"));
        given().contentType(ContentType.URLENC).formParam("code", "bfc_x")
                .when().post("/oauth/token").then().statusCode(400)
                .body("error", is("invalid_request"));
        refresh("bfr_never-issued").statusCode(400)
                .body("error", is("invalid_grant"))
                .body("error_description", notNullValue());
    }

    // --- where a code may go --------------------------------------------

    @Test
    void onlyKnownAddressesAndThisMachineCanRegister() {
        register(OAuthFlow.CLAUDE_CALLBACK).statusCode(201)
                .body("client_id", startsWith("client_"))
                .body("token_endpoint_auth_method", is("none"))
                .body("redirect_uris", contains(OAuthFlow.CLAUDE_CALLBACK));
        register("http://localhost:3118/callback").statusCode(201);
        register("http://127.0.0.1:9000/cb").statusCode(201);

        register("https://evil.example/callback").statusCode(400).body("error", is("invalid_redirect_uri"));
        register("http://evil.example/callback").statusCode(400);
        register("https://claude.ai.evil.example/api/mcp/auth_callback").statusCode(400);
        register("https://localhost/callback").statusCode(400);
        register("http://localhost.evil.example/callback").statusCode(400);
        register("javascript:alert(1)").statusCode(400);
        given().contentType(ContentType.JSON).body("{\"client_name\":\"No address\"}")
                .when().post("/oauth/register").then().statusCode(400);
    }

    @Test
    void theAnswerOnlyGoesWhereTheAppRegistered() {
        String cookie = signIn();
        OAuthFlow.Client client = OAuthFlow.register("Strict", OAuthFlow.CLAUDE_CALLBACK);

        Map<String, String> elsewhere = new HashMap<>(client.query());
        elsewhere.put("redirect_uri", "http://localhost:4000/callback");
        given().cookie(OAuthFlow.COOKIE, cookie).queryParams(elsewhere)
                .when().get("/api/oauth/authorize").then().statusCode(400)
                .body("error", is("invalid_redirect_uri"));
        given().cookie(OAuthFlow.COOKIE, cookie).queryParams(elsewhere)
                .contentType(ContentType.JSON).body("{\"approve\":true,\"write\":true}")
                .when().post("/api/oauth/authorize").then().statusCode(400);
        // Even a refusal is not sent to an address the app never registered
        given().cookie(OAuthFlow.COOKIE, cookie).queryParams(elsewhere)
                .contentType(ContentType.JSON).body("{\"approve\":false}")
                .when().post("/api/oauth/authorize").then().statusCode(400);

        Map<String, String> stranger = new HashMap<>(client.query());
        stranger.put("client_id", "client_nobody");
        given().cookie(OAuthFlow.COOKIE, cookie).queryParams(stranger)
                .when().get("/api/oauth/authorize").then().statusCode(400)
                .body("error", is("invalid_client"));

        Map<String, String> plain = new HashMap<>(client.query());
        plain.put("code_challenge_method", "plain");
        given().cookie(OAuthFlow.COOKIE, cookie).queryParams(plain)
                .when().get("/api/oauth/authorize").then().statusCode(400)
                .body("error", is("invalid_request"));

        Map<String, String> noPkce = new HashMap<>(client.query());
        noPkce.remove("code_challenge");
        given().cookie(OAuthFlow.COOKIE, cookie).queryParams(noPkce)
                .when().get("/api/oauth/authorize").then().statusCode(400);

        Map<String, String> implicit = new HashMap<>(client.query());
        implicit.put("response_type", "token");
        given().cookie(OAuthFlow.COOKIE, cookie).queryParams(implicit)
                .when().get("/api/oauth/authorize").then().statusCode(400);
    }

    @Test
    void anAppOnThisMachineMayComeBackOnAnotherPort() {
        String cookie = signIn();
        OAuthFlow.Client registered = OAuthFlow.register("Claude Code", "http://localhost:3118/callback");
        // It listens on whichever port was free this time
        OAuthFlow.Client client = new OAuthFlow.Client(registered.id(), "http://localhost:45123/callback", registered.verifier());

        given().cookie(OAuthFlow.COOKIE, cookie).queryParams(client.query())
                .when().get("/api/oauth/authorize").then().statusCode(200)
                .body("redirectHost", is("localhost:45123"))
                .body("local", is(true));
        String redirect = given().cookie(OAuthFlow.COOKIE, cookie).queryParams(client.query())
                .contentType(ContentType.JSON).body("{\"approve\":true,\"write\":true}")
                .when().post("/api/oauth/authorize").then().statusCode(200)
                .extract().path("redirect");
        assertTrue(redirect.startsWith("http://localhost:45123/callback?code="), redirect);
        trade(client, OAuthFlow.param(redirect, "code"), client.verifier()).statusCode(200);

        // The port may move. The path and the host may not.
        Map<String, String> otherPath = new HashMap<>(client.query());
        otherPath.put("redirect_uri", "http://localhost:45123/elsewhere");
        given().cookie(OAuthFlow.COOKIE, cookie).queryParams(otherPath)
                .when().get("/api/oauth/authorize").then().statusCode(400);
        Map<String, String> otherHost = new HashMap<>(client.query());
        otherHost.put("redirect_uri", "http://127.0.0.1:45123/callback");
        given().cookie(OAuthFlow.COOKIE, cookie).queryParams(otherHost)
                .when().get("/api/oauth/authorize").then().statusCode(400);
    }

    @Test
    void sayingNoSendsTheAppAwayEmptyHanded() {
        String cookie = signIn();
        OAuthFlow.Client client = OAuthFlow.register("Refused", OAuthFlow.CLAUDE_CALLBACK);
        String redirect = given().cookie(OAuthFlow.COOKIE, cookie).queryParams(client.query())
                .contentType(ContentType.JSON).body("{\"approve\":false}")
                .when().post("/api/oauth/authorize").then().statusCode(200)
                .extract().path("redirect");
        assertEquals("access_denied", OAuthFlow.param(redirect, "error"));
        assertEquals(client.query().get("state"), OAuthFlow.param(redirect, "state"));
        assertNull(OAuthFlow.param(redirect, "code"));
        given().cookie(OAuthFlow.COOKIE, cookie).when().get("/api/oauth/connections").then()
                .body("app", not(hasItem("Refused")));
    }

    // --- which credential opens what -----------------------------------

    @Test
    void onlyTheSignedInOwnerCanAnswerTheConsentScreen() {
        String cookie = signIn();
        OAuthFlow.Client client = OAuthFlow.register("Sneaky", OAuthFlow.CLAUDE_CALLBACK);
        String access = OAuthFlow.connect(cookie, "Already in", true).access();

        // No session: nothing
        given().queryParams(client.query()).when().get("/api/oauth/authorize").then().statusCode(401);
        given().queryParams(client.query()).contentType(ContentType.JSON).body("{\"approve\":true,\"write\":true}")
                .when().post("/api/oauth/authorize").then().statusCode(401);

        // An access token is for /mcp. It cannot approve another app, list connections or read the API.
        given().header("Authorization", "Bearer " + access).queryParams(client.query())
                .contentType(ContentType.JSON).body("{\"approve\":true,\"write\":true}")
                .when().post("/api/oauth/authorize").then().statusCode(401);
        given().header("Authorization", "Bearer " + access)
                .when().get("/api/oauth/connections").then().statusCode(401);
        given().header("Authorization", "Bearer " + access)
                .when().get("/api/transactions").then().statusCode(401);

        // The decision is JSON, which a form on another site cannot send
        given().cookie(OAuthFlow.COOKIE, cookie).queryParams(client.query())
                .contentType(ContentType.URLENC).formParam("approve", "true")
                .when().post("/api/oauth/authorize").then().statusCode(415);
    }

    @Test
    void beingSignedInToTheAppOpensNothingAtMcp() {
        String cookie = signIn();
        given().cookie(OAuthFlow.COOKIE, cookie)
                .contentType(ContentType.JSON).accept("application/json, text/event-stream").body(INITIALIZE)
                .when().post("/mcp").then().statusCode(401);
        given().cookie(OAuthFlow.COOKIE, cookie)
                .when().get("/mcp/sse").then().statusCode(401);
    }

    // --- staying connected ----------------------------------------------

    @Test
    void refreshingHandsOutNewTokensAndRetiresTheOldOne() {
        String cookie = signIn();
        OAuthFlow.Tokens first = OAuthFlow.connect(cookie, "Refresher", true);

        var renewed = refresh(first.refresh()).statusCode(200)
                .header("Cache-Control", is("no-store"))
                .body("scope", is("read write"))
                .extract();
        String access = renewed.path("access_token");
        String next = renewed.path("refresh_token");
        assertNotEquals(first.access(), access);
        assertNotEquals(first.refresh(), next);
        mcp(access).statusCode(200);

        // A response that got lost on the way is not the end: for a moment the old one still works
        refresh(first.refresh()).statusCode(200);

        // Past that moment it is a copy in someone else's hands, and the connection ends for both
        expire(first.refresh(), Instant.now().minus(1, ChronoUnit.MINUTES));
        refresh(first.refresh()).statusCode(400).body("error", is("invalid_grant"));
        mcp(access).statusCode(401);
        refresh(next).statusCode(400).body("error", is("invalid_grant"));
        given().cookie(OAuthFlow.COOKIE, cookie).when().get("/api/oauth/connections").then()
                .body("app", not(hasItem("Refresher")));
    }

    @Test
    void anAccessTokenPastItsHourNeedsARefresh() {
        String cookie = signIn();
        OAuthFlow.Tokens tokens = OAuthFlow.connect(cookie, "Hourly", true);
        mcp(tokens.access()).statusCode(200);

        expire(tokens.access(), Instant.now().minus(1, ChronoUnit.SECONDS));
        mcp(tokens.access()).statusCode(401)
                .header("WWW-Authenticate", containsString("error=\"invalid_token\""));

        String renewed = refresh(tokens.refresh()).statusCode(200).extract().path("access_token");
        mcp(renewed).statusCode(200);
    }

    @Test
    void aRefreshTokenThatRanOutEndsTheConnection() {
        String cookie = signIn();
        OAuthFlow.Tokens tokens = OAuthFlow.connect(cookie, "Gone quiet", true);
        expire(tokens.refresh(), Instant.now().minus(1, ChronoUnit.DAYS));
        refresh(tokens.refresh()).statusCode(400).body("error", is("invalid_grant"));
        mcp(tokens.access()).statusCode(401);
    }

    @Test
    void signingInAgainReplacesTheEarlierConnection() {
        String cookie = signIn();
        OAuthFlow.Client client = OAuthFlow.register("Twice", OAuthFlow.CLAUDE_CALLBACK);
        OAuthFlow.Tokens first = OAuthFlow.trade(client, OAuthFlow.approve(cookie, client, true));
        OAuthFlow.Tokens second = OAuthFlow.trade(client, OAuthFlow.approve(cookie, client, false));

        mcp(first.access()).statusCode(401);
        mcp(second.access()).statusCode(200);
        assertEquals("read", second.scope());
        long listed = given().cookie(OAuthFlow.COOKIE, cookie).when().get("/api/oauth/connections").then()
                .extract().jsonPath().getList("app", String.class).stream().filter("Twice"::equals).count();
        assertEquals(1, listed);
    }

    // --- the owner's view -----------------------------------------------

    @Test
    void theOwnerSeesConnectedAppsAndCanCutOneOff() {
        String cookie = signIn();
        OAuthFlow.Tokens tokens = OAuthFlow.connect(cookie, "Claude Desktop", false);
        mcp(tokens.access()).statusCode(200);

        var listed = given().cookie(OAuthFlow.COOKIE, cookie).when().get("/api/oauth/connections").then()
                .statusCode(200)
                .body("find { it.app == 'Claude Desktop' }.writeAccess", is(false))
                .body("find { it.app == 'Claude Desktop' }.connectedAt", notNullValue())
                .body("find { it.app == 'Claude Desktop' }.lastUsedAt", notNullValue())
                .extract();
        Number id = listed.path("find { it.app == 'Claude Desktop' }.id");

        given().cookie(OAuthFlow.COOKIE, cookie).when().delete("/api/oauth/connections/" + id.longValue())
                .then().statusCode(204);

        mcp(tokens.access()).statusCode(401);
        refresh(tokens.refresh()).statusCode(400).body("error", is("invalid_grant"));
        given().cookie(OAuthFlow.COOKIE, cookie).when().get("/api/oauth/connections").then()
                .body("app", not(hasItem("Claude Desktop")));
        given().cookie(OAuthFlow.COOKIE, cookie).when().delete("/api/oauth/connections/" + id.longValue())
                .then().statusCode(404);
    }

    @Test
    void anAppCanHandItsTokenBack() {
        String cookie = signIn();
        OAuthFlow.Tokens tokens = OAuthFlow.connect(cookie, "Leaving", true);

        given().contentType(ContentType.URLENC).formParam("token", tokens.refresh())
                .when().post("/oauth/revoke").then().statusCode(200);
        mcp(tokens.access()).statusCode(401);

        // RFC 7009: a token nobody knows is not an error, or the endpoint would tell which ones exist
        given().contentType(ContentType.URLENC).formParam("token", "bfr_unknown")
                .when().post("/oauth/revoke").then().statusCode(200);
    }

    @Test
    void aFloodOfRegistrationsCannotPushOutAConnectedApp() {
        String cookie = signIn();
        OAuthFlow.Client client = OAuthFlow.register("Keeper", OAuthFlow.CLAUDE_CALLBACK);
        OAuthFlow.Tokens tokens = OAuthFlow.trade(client, OAuthFlow.approve(cookie, client, true));

        for (int i = 0; i < OAuthService.MAX_CLIENTS + 5; i++) {
            register(OAuthFlow.CLAUDE_CALLBACK).statusCode(201);
        }

        long clients = QuarkusTransaction.requiringNew().call(() -> OAuthClient.count());
        assertFalse(clients > OAuthService.MAX_CLIENTS, "the table stays under its ceiling, has " + clients);
        mcp(tokens.access()).statusCode(200);
        refresh(tokens.refresh()).statusCode(200);
        // And the app can still come back through the consent screen with the client it registered
        given().cookie(OAuthFlow.COOKIE, cookie).queryParams(client.query())
                .when().get("/api/oauth/authorize").then().statusCode(200).body("app", is("Keeper"));
    }

    @Test
    void redirectsKeepWhatTheAddressAlreadyCarries() {
        assertEquals("https://app.example/cb?code=a%2Bb&state=x+y",
                OAuthService.redirect("https://app.example/cb", "code", "a+b", "x y"));
        assertEquals("https://app.example/cb?tenant=1&error=access_denied",
                OAuthService.redirect("https://app.example/cb?tenant=1", "error", "access_denied", null));
        assertTrue(OAuthService.sameRedirect("http://localhost:1/cb", "http://localhost:2/cb"));
        assertFalse(OAuthService.sameRedirect("https://claude.ai/a", "https://claude.ai/b"));
        assertFalse(OAuthService.sameRedirect("https://claude.ai:1/a", "https://claude.ai:2/a"));
        assertNull(OAuthService.loopback("http://user@localhost/cb"));
        assertNull(OAuthService.loopback("http://localhost/cb#frag"));
    }

    /**
     * RFC 7636, appendix B, written as the octets it lists: 32 random ones whose
     * base64url form is the verifier, and the SHA-256 of that verifier, whose
     * base64url form is the challenge.
     */
    @Test
    void pkceMatchesTheExampleInTheRfc() {
        int[] random = {116, 24, 223, 180, 151, 153, 224, 37, 79, 250, 96, 125, 216, 173, 187, 186,
                22, 212, 37, 77, 105, 214, 191, 240, 91, 88, 5, 88, 83, 132, 141, 121};
        int[] hashed = {19, 211, 30, 150, 26, 26, 216, 236, 47, 22, 177, 12, 76, 152, 46, 8,
                118, 168, 120, 173, 109, 241, 68, 86, 110, 225, 137, 74, 203, 112, 249, 195};
        assertEquals(base64url(hashed), OAuthService.challenge(base64url(random)));
    }

    private static String base64url(int[] octets) {
        byte[] bytes = new byte[octets.length];
        for (int i = 0; i < octets.length; i++) {
            bytes[i] = (byte) octets[i];
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
