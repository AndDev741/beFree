package org.beFree.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import io.quarkiverse.mcp.server.ToolManager;
import io.quarkus.test.junit.QuarkusTest;
import io.vertx.core.json.JsonArray;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.StreamSupport;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * openapi.json is the committed copy of the spec the code produces. The frontend's types are checked
 * against it and the server's API map reads it, so it has to be the current one. mcp-tools.json is the
 * same for the tools an outside agent is offered.
 */
@QuarkusTest
class OpenApiFileTest {

    private static final Path COMMITTED = Path.of("openapi.json");
    private static final Path TOOLS = Path.of("mcp-tools.json");

    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);

    @Inject
    ToolManager tools;

    @Test
    void theCommittedSpecIsTheOneTheCodeProduces() throws Exception {
        assertCurrent(COMMITTED, given().queryParam("format", "json")
                .when().get("/q/openapi").then().statusCode(200).extract().asString());
    }

    /** OpenAPI has no place for the tools behind /mcp, so they get a file of their own. */
    @Test
    void theCommittedToolListIsTheOneMcpOffers() throws Exception {
        JsonArray offered = new JsonArray();
        StreamSupport.stream(tools.spliterator(), false).sorted(Comparator.comparing(ToolManager.ToolInfo::name))
                .forEach(tool -> offered.add(tool.asJson()));
        assertCurrent(TOOLS, offered.encode());
    }

    private static void assertCurrent(Path file, String produced) throws Exception {
        String generated = JSON.writeValueAsString(JSON.readValue(produced, Object.class)) + "\n";
        if (Boolean.getBoolean("openapi.write")) {
            Files.writeString(file, generated);
        }
        assertEquals(generated, Files.readString(file),
                file + " is stale. Run: ./mvnw test -Dtest=OpenApiFileTest -Dopenapi.write=true");
    }
}
