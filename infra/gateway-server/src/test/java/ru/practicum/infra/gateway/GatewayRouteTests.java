package ru.practicum.infra.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteLocator;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@SpringBootTest(
        classes = GatewayServerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.cloud.config.enabled=false",
                "spring.cloud.config.discovery.enabled=false",
                "eureka.client.enabled=false",
                "spring.cloud.gateway.discovery.locator.enabled=false",
                "spring.cloud.gateway.routes[0].id=ewm-main-api",
                "spring.cloud.gateway.routes[0].uri=lb://main-service",
                "spring.cloud.gateway.routes[0].predicates[0]=Path=/**"
        })
class GatewayRouteTests {
    @Autowired
    private RouteLocator routeLocator;

    @Test
    void mainServiceRouteUsesServiceDiscovery() {
        List<Route> routes = routeLocator.getRoutes().collectList().block(Duration.ofSeconds(10));
        assertNotNull(routes);
        Route route = routes.stream().filter(r -> "ewm-main-api".equals(r.getId()))
                .findFirst().orElseThrow();
        assertEquals("lb", route.getUri().getScheme());
        assertEquals("main-service", route.getUri().getHost());
    }
}
