package ru.practicum.infra.config;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"eureka.client.enabled=false", "EWM_CONFIG_REPO_PATH=../config-repo"})
@ActiveProfiles("native")
class NativeConfigServerTests {

    @Autowired
    private TestRestTemplate restTemplate;

    @ParameterizedTest
    @CsvSource({
        "event-service,0,grpc.client.collector.address,discovery:///collector",
        "request-service,0,spring.sql.init.mode,always",
        "user-service,0,spring.sql.init.mode,always",
        "collector,0,grpc.server.port,0",
        "aggregator,0,server.port,0",
        "analyzer,0,spring.sql.init.mode,always",
        "gateway-server,8080,spring.cloud.gateway.routes[0].uri,lb://user-service"
    })
    void servesApplicationSpecificConfiguration(String application, String port, String property, String value) {
        ResponseEntity<JsonNode> response = restTemplate.getForEntity("/" + application + "/default", JsonNode.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = response.getBody();
        assertThat(body).isNotNull();
        JsonNode source = body.path("propertySources").path(0).path("source");
        assertThat(source.path("server.port").asText()).isEqualTo(port);
        assertThat(source.path(property).asText()).isEqualTo(value);
    }

    @Test
    void rejectsApplicationWithoutConfiguration() {
        assertThat(restTemplate.getForEntity("/unknown-application/default", String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }
}
