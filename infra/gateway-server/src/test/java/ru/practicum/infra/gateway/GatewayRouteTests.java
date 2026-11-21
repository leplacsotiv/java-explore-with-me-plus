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

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.cloud.config.enabled=false",
            "eureka.client.enabled=false",
            "spring.config.import=file:../config-repo/gateway/gateway-server.properties"
        })
@ActiveProfiles("test")
class GatewayRouteTests {

    private static HttpServer backend;

    @LocalServerPort
    private int port;

    @DynamicPropertySource
    static void registerBackend(DynamicPropertyRegistry registry) {
        registry.add("spring.cloud.discovery.client.simple.instances.main-service[0].uri",
                () -> "http://localhost:" + backend.getAddress().getPort());
    }

    @BeforeAll
    static void startBackend() throws IOException {
        backend = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        backend.createContext("/", exchange -> {
            byte[] body = (exchange.getRequestMethod() + " " + exchange.getRequestURI())
                    .getBytes(StandardCharsets.UTF_8);
            try (exchange) {
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        backend.start();
    }

    @AfterAll
    static void stopBackend() {
        backend.stop(0);
    }

    @Test
    void forwardsMethodPathAndQueryToTheDiscoveredInstance() {
        gateway().get().uri("/events/42?size=2").exchange()
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("GET /events/42?size=2");
        gateway().post().uri("/admin/categories").exchange()
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("POST /admin/categories");
    }

    @Test
    void onlyRoutesExploreWithMeApi() {
        gateway().get().uri("/stats").exchange().expectStatus().isNotFound();
    }

    private WebTestClient gateway() {
        return WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
    }
}
