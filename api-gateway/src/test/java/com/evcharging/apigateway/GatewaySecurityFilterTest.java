package com.evcharging.apigateway;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.util.Date;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for API Gateway security filter and circuit-breaker fallback controller
 * using JUnit 5 and AssertJ assertions.
 */
class GatewaySecurityFilterTest {

    private static final String SECRET = "ev_charging_soa_secret_key_super_secure_32_bytes_long_12345";

    private JwtAuthenticationFilter filter;
    private FallbackController fallbackController;

    @BeforeEach
    void setUp() {
        filter = new JwtAuthenticationFilter();
        ReflectionTestUtils.setField(filter, "jwtSecret", SECRET);
        fallbackController = new FallbackController();
    }

    private String mintToken(String username, String role, long userId, long ttlMs) {
        Key key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .setSubject(username)
                .claim("role", role)
                .claim("userId", userId)
                .setIssuedAt(new Date(now))
                .setExpiration(new Date(now + ttlMs))
                .signWith(key, SignatureAlgorithm.HS256)
                .compact();
    }

    @Test
    @DisplayName("JwtAuthenticationFilter — allows public endpoints including /users/send-otp without token")
    void filter_allowsPublicPathsWithoutToken() {
        for (String publicPath : new String[]{
                "/users/login", "/users/register", "/users/send-otp",
                "/actuator/health", "/swagger-ui.html", "/webjars/swagger-ui/index.html", "/v3/api-docs/user-service"
        }) {
            MockServerWebExchange exchange = MockServerWebExchange.from(
                    MockServerHttpRequest.post(publicPath).build()
            );
            AtomicReference<Boolean> chainInvoked = new AtomicReference<>(false);
            GatewayFilterChain chain = ex -> {
                chainInvoked.set(true);
                return Mono.empty();
            };

            filter.filter(exchange, chain).block();

            assertThat(chainInvoked.get()).isTrue();
            assertThat(exchange.getResponse().getStatusCode()).isNull();
        }
    }

    @Test
    @DisplayName("JwtAuthenticationFilter — allows OPTIONS preflight without token")
    void filter_allowsOptionsPreflight() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.method(HttpMethod.OPTIONS, "/stations").build()
        );
        AtomicReference<Boolean> chainInvoked = new AtomicReference<>(false);

        filter.filter(exchange, ex -> {
            chainInvoked.set(true);
            return Mono.empty();
        }).block();

        assertThat(chainInvoked.get()).isTrue();
    }

    @Test
    @DisplayName("JwtAuthenticationFilter — rejects protected routes without Bearer token with 401")
    void filter_rejectsMissingTokenWith401() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/stations").build()
        );
        AtomicReference<Boolean> chainInvoked = new AtomicReference<>(false);

        filter.filter(exchange, ex -> {
            chainInvoked.set(true);
            return Mono.empty();
        }).block();

        assertThat(chainInvoked.get()).isFalse();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("JwtAuthenticationFilter — rejects expired JWT with 401")
    void filter_rejectsExpiredTokenWith401() {
        String expired = mintToken("harsha", "ROLE_USER", 3L, -5_000L);
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/grid/zones")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expired)
                        .build()
        );

        filter.filter(exchange, ex -> Mono.empty()).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("JwtAuthenticationFilter — forwards X-User-Name, X-User-Role, X-User-Id on valid JWT")
    void filter_forwardsUserIdentityHeadersOnValidJwt() {
        String validToken = mintToken("harsha", "ROLE_ADMIN", 42L, 60_000L);
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/grid/zones")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken)
                        .build()
        );
        AtomicReference<ServerWebExchange> forwardedExchange = new AtomicReference<>();

        filter.filter(exchange, ex -> {
            forwardedExchange.set(ex);
            return Mono.empty();
        }).block();

        assertThat(forwardedExchange.get()).isNotNull();
        HttpHeaders downstreamHeaders = forwardedExchange.get().getRequest().getHeaders();
        assertThat(downstreamHeaders.getFirst("X-User-Name")).isEqualTo("harsha");
        assertThat(downstreamHeaders.getFirst("X-User-Role")).isEqualTo("ROLE_ADMIN");
        assertThat(downstreamHeaders.getFirst("X-User-Id")).isEqualTo("42");
    }

    @Test
    @DisplayName("FallbackController — returns structured 503 JSON payload when circuit opens")
    void fallbackController_returns503StructuredJson() {
        ResponseEntity<Map<String, Object>> resp = fallbackController.userServiceFallback();

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(resp.getBody())
                .isNotNull()
                .containsEntry("status", "SERVICE_UNAVAILABLE")
                .containsEntry("service", "user-service")
                .containsEntry("code", 503)
                .containsKey("message");
    }
}
