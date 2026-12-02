package ru.practicum.infra.gateway;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.cloud.config.enabled=false",
            "eureka.client.enabled=false",
            "spring.config.import=file:../config-repo/gateway/gateway-server.properties"
        })
@ActiveProfiles("test")
class GatewayRouteTests {

    private static final Map<String, HttpServer> BACKENDS = new LinkedHashMap<>();

    @LocalServerPort
    private int port;

    @DynamicPropertySource
    static void registerBackends(DynamicPropertyRegistry registry) {
        BACKENDS.forEach((name, backend) -> registry.add(
                "spring.cloud.discovery.client.simple.instances." + name + "[0].uri",
                () -> "http://localhost:" + backend.getAddress().getPort()));
    }

    @BeforeAll
    static void startBackends() throws IOException {
        for (String name : new String[]{"event-service", "request-service", "user-service"}) {
            HttpServer backend = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            backend.createContext("/", exchange -> {
                byte[] body = (name + " " + exchange.getRequestMethod() + " " + exchange.getRequestURI())
                        .getBytes(StandardCharsets.UTF_8);
                try (exchange) {
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                }
            });
            backend.start();
            BACKENDS.put(name, backend);
        }
    }

    @AfterAll
    static void stopBackends() {
        BACKENDS.values().forEach(server -> server.stop(0));
    }

    @Test
    void forwardsMethodPathAndQueryToTheDiscoveredInstance() {
        gateway().get().uri("/events/42?size=2").exchange().expectStatus().isOk()
                .expectBody(String.class).isEqualTo("event-service GET /events/42?size=2");
        gateway().post().uri("/admin/categories").exchange().expectStatus().isOk()
                .expectBody(String.class).isEqualTo("event-service POST /admin/categories");
        gateway().post().uri("/admin/users").exchange().expectStatus().isOk()
                .expectBody(String.class).isEqualTo("user-service POST /admin/users");
    }

    @Test
    void routesParticipationBeforeTheMoreGeneralEventPath() {
        gateway().post().uri("/users/7/events").exchange().expectStatus().isOk()
                .expectBody(String.class).isEqualTo("event-service POST /users/7/events");
        gateway().patch().uri("/users/7/events/42/requests").exchange().expectStatus().isOk()
                .expectBody(String.class).isEqualTo("request-service PATCH /users/7/events/42/requests");
        gateway().get().uri("/users/7/requests").exchange().expectStatus().isOk()
                .expectBody(String.class).isEqualTo("request-service GET /users/7/requests");
        gateway().patch().uri("/users/7/requests/5/cancel").exchange().expectStatus().isOk()
                .expectBody(String.class).isEqualTo("request-service PATCH /users/7/requests/5/cancel");
    }

    @Test
    void routesRecommendationApiAndDoesNotExposeRetiredStatisticsApi() {
        gateway().get().uri("/events/recommendations").exchange().expectStatus().isOk()
                .expectBody(String.class).isEqualTo("event-service GET /events/recommendations");
        gateway().put().uri("/events/42/like").exchange().expectStatus().isOk()
                .expectBody(String.class).isEqualTo("event-service PUT /events/42/like");
        gateway().post().uri("/hit").exchange().expectStatus().isNotFound();
        gateway().get().uri("/stats").exchange().expectStatus().isNotFound();
    }

    @Test
    void doesNotExposeInternalApis() {
        gateway().get().uri("/internal/users/7").exchange().expectStatus().isNotFound();
        gateway().get().uri("/internal/events/42").exchange().expectStatus().isNotFound();
        gateway().get().uri("/internal/requests/counts?eventIds=42").exchange().expectStatus().isNotFound();
    }

    private WebTestClient gateway() {
        return WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
    }
}
