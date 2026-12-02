package org.beFree.api;

import io.quarkiverse.mcp.server.JsonRpcErrorCodes;
import io.quarkiverse.mcp.server.ToolResponse;
import io.quarkiverse.mcp.server.test.McpAssured;
import io.quarkiverse.mcp.server.test.McpAssured.McpStreamableTestClient;
import io.quarkus.test.junit.QuarkusIntegrationTest;
import io.quarkus.test.junit.TestProfile;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import org.beFree.oauth.OAuthFlow;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An outside agent against the packaged app (the native binary under
 * -Dnative), from the first knock on /mcp to a movement in the ledger.
 *
 * The JVM tests cover the rules. This is here for what only breaks in a
 * native image: the OAuth documents and errors leaving as JSON, the token
 * check and its roles, and MCP arguments arriving as a BigDecimal and an enum.
 */
@QuarkusIntegrationTest
@TestProfile(ApiIT.WithAPassword.class)
class McpIT {

    private static final String PASSWORD = "it-password";

    private static McpStreamableTestClient agent(String accessToken) {
        return McpAssured.newStreamableClient()
                .setBaseUri(URI.create(RestAssured.baseURI + ":" + RestAssured.port))
                .setBearerToken(accessToken)
                .build().connect();
    }

    /** One call, answered before the next is sent. */
    private static ToolResponse respond(McpStreamableTestClient client, String tool, Map<String, Object> arguments) {
        AtomicReference<ToolResponse> seen = new AtomicReference<>();
        client.when().toolsCall(tool, arguments, seen::set).thenAssertResults();
        assertNotNull(seen.get(), tool + " did not answer");
        return seen.get();
    }

    private static String call(McpStreamableTestClient client, String tool, Map<String, Object> arguments) {
        ToolResponse response = respond(client, tool, arguments);
        String text = response.firstContent().asText().text();
        assertFalse(response.isError(), tool + " failed: " + text);
        return text;
    }

    private static List<String> offered(McpStreamableTestClient client) {
        List<String> names = new ArrayList<>();
        client.when().toolsList(page -> page.tools().forEach(tool -> names.add(tool.name()))).thenAssertResults();
        return names;
    }

    @Test
    void anAgentIsToldWhereToSignInAndWhatWentWrong() {
        given().contentType(ContentType.JSON).accept("application/json, text/event-stream")
                .body("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}")
                .when().post("/mcp")
                .then().statusCode(401)
                .header("WWW-Authenticate", containsString("resource_metadata=\""))
                .header("WWW-Authenticate", containsString("/.well-known/oauth-protected-resource"));

        given().when().get("/.well-known/oauth-protected-resource/mcp").then().statusCode(200)
                .body("resource", endsWith("/mcp"))
                .body("authorization_servers", hasSize(1))
                .body("bearer_methods_supported", contains("header"));

        given().when().get("/.well-known/oauth-authorization-server").then().statusCode(200)
                .body("authorization_endpoint", endsWith("/oauth/authorize"))
                .body("token_endpoint", endsWith("/oauth/token"))
                .body("registration_endpoint", endsWith("/oauth/register"))
                .body("grant_types_supported", contains("authorization_code", "refresh_token"))
                .body("code_challenge_methods_supported", contains("S256"));

        // Errors leave through an exception mapper, where a native build cannot see the body type by itself
        given().contentType(ContentType.JSON)
                .body("{\"client_name\":\"Stranger\",\"redirect_uris\":[\"https://example.org/callback\"]}")
                .when().post("/oauth/register")
                .then().statusCode(400)
                .body("error", is("invalid_redirect_uri"))
                .body("error_description", notNullValue());

        given().contentType(ContentType.URLENC)
                .formParam("grant_type", "authorization_code")
                .formParam("code", "bfc_never-issued")
                .formParam("code_verifier", OAuthFlow.verifier())
                .when().post("/oauth/token")
                .then().statusCode(400)
                .body("error", is("invalid_grant"));
    }

    @Test
    void theOwnerLetsAnAgentInAndItKeepsTheBooks() {
        String cookie = OAuthFlow.signIn(PASSWORD);
        OAuthFlow.Client app = OAuthFlow.register("Native agent", OAuthFlow.CLAUDE_CALLBACK);

        // What the consent screen reads before it asks anything
        given().cookie(OAuthFlow.COOKIE, cookie).queryParams(app.query())
                .when().get("/api/oauth/authorize")
                .then().statusCode(200)
                .body("app", is("Native agent"))
                .body("redirectHost", is("claude.ai"))
                .body("local", is(false));

        OAuthFlow.Tokens tokens = OAuthFlow.trade(app, OAuthFlow.approve(cookie, app, true));
        assertEquals("read write", tokens.scope());

        McpStreamableTestClient client = agent(tokens.access());
        try {
            assertEquals("beFree", client.initResult().serverName());
            assertNotNull(client.initResult().instructions());
            assertEquals(29, offered(client).size());

            assertTrue(call(client, "today", Map.of()).startsWith("Today is "));
            call(client, "createCategory", Map.of("name", "Nativo MCP"));
            String recorded = call(client, "recordTransaction", Map.of(
                    "amount", 12.5, "type", "EXPENSE", "description", "teste nativo",
                    "categoryName", "Nativo MCP", "date", "2032-06-15"));
            assertTrue(recorded.contains("EXPENSE 12.50 EUR on 2032-06-15"), recorded);
            assertTrue(call(client, "listTransactions", Map.of("month", "2032-06", "limit", 20))
                    .contains("teste nativo"));
            assertTrue(call(client, "monthlySummary", Map.of("month", "2032-06")).contains("Nativo MCP: 12.50"));

            ToolResponse refused = respond(client, "recordTransaction",
                    Map.of("amount", 1, "type", "EXPENSE", "categoryName", "No such category"));
            assertTrue(refused.isError());
        } finally {
            client.disconnect();
        }

        // The app shows the movement and where it came from
        given().cookie(OAuthFlow.COOKIE, cookie)
                .when().get("/api/transactions?month=2032-06")
                .then().statusCode(200)
                .body("find { it.description == 'teste nativo' }.source", is("MCP"))
                .body("find { it.description == 'teste nativo' }.category", is("Nativo MCP"));

        Number connection = given().cookie(OAuthFlow.COOKIE, cookie)
                .when().get("/api/oauth/connections")
                .then().statusCode(200)
                .body("find { it.app == 'Native agent' }.writeAccess", is(true))
                .body("find { it.app == 'Native agent' }.connectedAt", notNullValue())
                .body("find { it.app == 'Native agent' }.lastUsedAt", notNullValue())
                .extract().path("find { it.app == 'Native agent' }.id");

        // Renewing hands out a pair that works
        String renewed = given().contentType(ContentType.URLENC)
                .formParam("grant_type", "refresh_token")
                .formParam("refresh_token", tokens.refresh())
                .formParam("client_id", app.id())
                .when().post("/oauth/token")
                .then().statusCode(200)
                .body("token_type", is("Bearer"))
                .body("refresh_token", notNullValue())
                .extract().path("access_token");
        McpStreamableTestClient again = agent(renewed);
        try {
            assertTrue(call(again, "listCategories", Map.of()).contains("Nativo MCP"));
        } finally {
            again.disconnect();
        }

        // Cut off from the app, the token opens nothing
        given().cookie(OAuthFlow.COOKIE, cookie)
                .when().delete("/api/oauth/connections/%d".formatted(connection.longValue()))
                .then().statusCode(204);
        given().header("Authorization", "Bearer " + renewed)
                .contentType(ContentType.JSON).accept("application/json, text/event-stream")
                .body("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}")
                .when().post("/mcp")
                .then().statusCode(401)
                .header("WWW-Authenticate", containsString("invalid_token"));
    }

    @Test
    void anAgentAllowedOnlyToLookCannotWrite() {
        String cookie = OAuthFlow.signIn(PASSWORD);
        OAuthFlow.Tokens tokens = OAuthFlow.connect(cookie, "Native onlooker", false);
        assertEquals("read", tokens.scope());

        McpStreamableTestClient client = agent(tokens.access());
        try {
            List<String> names = offered(client);
            assertEquals(8, names.size(), names.toString());
            assertFalse(names.contains("recordTransaction"));
            call(client, "monthlySummary", Map.of());

            client.when().toolsCall("recordTransaction")
                    .withArguments(Map.of("amount", 1, "type", "EXPENSE", "description", "intruso nativo"))
                    .withErrorAssert(error -> assertTrue(
                            error.code() == JsonRpcErrorCodes.SECURITY_ERROR || error.code() == JsonRpcErrorCodes.INVALID_PARAMS,
                            "expected a refusal, got " + error))
                    .send().thenAssertResults();
        } finally {
            client.disconnect();
        }

        // The token it holds is for /mcp and nothing else
        given().header("Authorization", "Bearer " + tokens.access())
                .when().get("/api/transactions")
                .then().statusCode(401);
    }
}
