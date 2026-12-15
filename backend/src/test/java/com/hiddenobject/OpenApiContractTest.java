package com.hiddenobject;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class OpenApiContractTest {
    private static final Path CONTRACT = Path.of("../frontend/src/contracts/openapi.json"); // tests run from backend/
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Value("${local.server.port}")
    int port;

    @Test
    void committedOpenApiMatchesTheControllers() throws Exception {
        String current = currentContract();
        if (Boolean.getBoolean("contracts.write")) { // set only by ./gradlew generateOpenApi
            Files.createDirectories(CONTRACT.getParent());
            Files.writeString(CONTRACT, current);
            return;
        }
        assertThat(CONTRACT).as("Run ./gradlew generateOpenApi to create %s", CONTRACT).exists();
        assertThat(Files.readString(CONTRACT).replace("\r\n", "\n")) // Git on Windows may check out CRLF
                .as("%s is out of date. Run ./gradlew generateOpenApi and commit the result", CONTRACT)
                .isEqualTo(current);
    }

    private String currentContract() throws Exception {
        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v3/api-docs")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);

        ObjectNode spec = (ObjectNode) JSON.readTree(response.body());
        spec.remove("servers"); // holds the random test port, which isn't part of the contract
        return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(spec)
                .replace("\r\n", "\n") + "\n"; // Jackson indents with the platform's line ending
    }
}