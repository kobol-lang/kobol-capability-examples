package org.kobol_lang.examples.orders;

import org.kobol_lang.api.security.ApiSecurityException;
import org.kobol_lang.api.security.BearerTokens;
import org.kobol_lang.api.security.CorsDecision;
import org.kobol_lang.api.security.CorsPolicy;
import org.kobol_lang.api.security.CorsRequest;
import org.kobol_lang.api.security.JwtTokenValidator;
import org.kobol_lang.api.security.ScopeGuard;
import org.kobol_lang.api.security.SecurityPrincipal;
import org.kobol_lang.api.security.TokenValidator;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.kobol_lang.observe.CorrelationId;
import org.kobol_lang.resilience.Resilience;
import org.kobol_lang.resilience.ResilienceException;
import org.kobol_lang.resilience.TimeoutPolicy;
import org.kobol_lang.resilience.resilience4j.Resilience4jResilience;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Small JDK HTTP API for the reference slice.
 *
 * <p>The handler is deliberately thin: parse, validate, apply security and
 * resilience guards, call one service method, and map the result to a status
 * code. No framework owns the request lifecycle.
 */
public final class OrderHttpApi implements AutoCloseable {
    public static final String CORRELATION_HEADER = "X-Correlation-Id";
    public static final String REQUIRED_ORDER_READ_SCOPE = "orders:read";
    public static final String REQUIRED_ORDER_WRITE_SCOPE = "orders:write";

    private static final int MAX_BODY_BYTES = 64 * 1024;
    private static final TimeoutPolicy REQUEST_TIMEOUT = TimeoutPolicy.ofMillis(2_000L);

    private final HttpServer server;
    private final ExecutorService executor;
    private final ExecutorService timeoutExecutor;
    private final OrderService service;
    private final JsonCodec json;
    private final TokenValidator tokenValidator;
    private final CorsPolicy corsPolicy;
    private final Resilience resilience;
    private final OrderApiDocumentation openApi;

    private OrderHttpApi(
        HttpServer server,
        ExecutorService executor,
        ExecutorService timeoutExecutor,
        OrderService service,
        JsonCodec json,
        TokenValidator tokenValidator,
        CorsPolicy corsPolicy,
        Resilience resilience,
        OrderApiDocumentation openApi
    ) {
        this.server = server;
        this.executor = executor;
        this.timeoutExecutor = timeoutExecutor;
        this.service = service;
        this.json = json;
        this.tokenValidator = tokenValidator;
        this.corsPolicy = corsPolicy;
        this.resilience = resilience;
        this.openApi = openApi;
    }

    /** Starts the server on the requested port. Port {@code 0} selects an ephemeral port. */
    public static OrderHttpApi start(int port, OrderService service, JsonCodec json) throws IOException {
        return start(port, service, json, null, permissiveCorsPolicy(), new OrderApiDocumentation());
    }

    /** Starts the server with explicit security and documentation adapters. */
    public static OrderHttpApi start(
        int port,
        OrderService service,
        JsonCodec json,
        TokenValidator tokenValidator,
        CorsPolicy corsPolicy,
        OrderApiDocumentation openApi
    ) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        ExecutorService executor = Executors.newFixedThreadPool(4, runnable -> {
            Thread thread = new Thread(runnable, "orders-http");
            thread.setDaemon(true);
            return thread;
        });
        ExecutorService timeoutExecutor = Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "orders-timeout");
            thread.setDaemon(true);
            return thread;
        });
        OrderHttpApi api = new OrderHttpApi(
            server,
            executor,
            timeoutExecutor,
            service,
            json,
            tokenValidator,
            corsPolicy == null ? permissiveCorsPolicy() : corsPolicy,
            new Resilience4jResilience(timeoutExecutor),
            openApi == null ? new OrderApiDocumentation() : openApi
        );
        server.createContext("/", new Dispatcher(api));
        server.setExecutor(executor);
        server.start();
        return api;
    }

    /** Builds a JWT validator when the configuration includes JWT settings. */
    public static TokenValidator tokenValidator(OrderConfiguration configuration) {
        if (configuration.jwtIssuer() == null
            || configuration.jwtAudience() == null
            || configuration.jwksJson() == null) {
            return null;
        }
        return JwtTokenValidator.builder()
            .issuer(configuration.jwtIssuer())
            .audience(List.of(configuration.jwtAudience()))
            .jwksJson(configuration.jwksJson())
            .build();
    }

    /** Builds a CORS policy. Missing origin falls back to a local-development wildcard. */
    public static CorsPolicy corsPolicy(OrderConfiguration configuration) {
        if (configuration.allowedOrigin() == null) {
            return permissiveCorsPolicy();
        }
        return CorsPolicy.builder()
            .allowOrigin(configuration.allowedOrigin())
            .allowMethods(List.of("GET", "POST", "OPTIONS"))
            .allowHeaders(List.of("Authorization", "Content-Type", CORRELATION_HEADER))
            .maxAgeSeconds(300L)
            .build();
    }

    /** Actual bound port after start. */
    public int port() {
        return server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(1);
        executor.shutdownNow();
        timeoutExecutor.shutdownNow();
        try {
            timeoutExecutor.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void dispatch(HttpExchange exchange) throws IOException {
        try {
            if (!applyCors(exchange)) {
                return;
            }
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();
            if ("GET".equals(method) && "/health".equals(path)) {
                health(exchange);
            } else if ("GET".equals(method) && "/openapi.json".equals(path)) {
                writeText(exchange, 200, "application/json; charset=utf-8", openApi.json());
            } else if ("POST".equals(method) && "/orders".equals(path)) {
                createOrder(exchange);
            } else if ("GET".equals(method) && path.startsWith("/orders/")) {
                findOrder(exchange, path.substring("/orders/".length()));
            } else {
                writeError(exchange, 404, "not_found", List.of("No route matches this request."));
            }
        } catch (ApiSecurityException failure) {
            writeSecurityError(exchange, failure);
        } catch (InvalidOrderException failure) {
            writeError(exchange, 400, "invalid_order", failure.details());
        } catch (IllegalArgumentException failure) {
            writeError(exchange, 400, "invalid_request", List.of(failure.getMessage()));
        } catch (ResilienceException failure) {
            writeError(exchange, 503, "service_unavailable", List.of(failure.getMessage()));
        } catch (RuntimeException failure) {
            writeError(exchange, 500, "order_failed", List.of("Order processing failed."));
        } catch (Exception failure) {
            writeError(exchange, 500, "order_failed", List.of("Order processing failed."));
        } finally {
            exchange.close();
        }
    }

    private boolean applyCors(HttpExchange exchange) throws IOException {
        CorsDecision decision = corsPolicy.evaluate(request(exchange));
        if (!decision.allowed()) {
            decision.requireAllowed();
        }
        for (Map.Entry<String, String> header : decision.headers().entrySet()) {
            exchange.getResponseHeaders().set(header.getKey(), header.getValue());
        }
        if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod()) && decision.isCorsRequest()) {
            exchange.sendResponseHeaders(204, -1);
            return false;
        }
        return true;
    }

    private static CorsRequest request(HttpExchange exchange) {
        String origin = exchange.getRequestHeaders().getFirst("Origin");
        String method = exchange.getRequestMethod();
        if (origin == null || origin.isBlank()) {
            return CorsRequest.withoutOrigin(method);
        }
        if ("OPTIONS".equalsIgnoreCase(method)) {
            String requestedMethod = exchange.getRequestHeaders().getFirst("Access-Control-Request-Method");
            if (requestedMethod != null && !requestedMethod.isBlank()) {
                return CorsRequest.preflight(origin, requestedMethod, requestedHeaders(exchange));
            }
        }
        return CorsRequest.crossOrigin(origin, method);
    }

    private static List<String> requestedHeaders(HttpExchange exchange) {
        String raw = exchange.getRequestHeaders().getFirst("Access-Control-Request-Headers");
        List<String> headers = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return headers;
        }
        for (String value : raw.split(",")) {
            String trimmed = value.trim();
            if (!trimmed.isEmpty()) {
                headers.add(trimmed);
            }
        }
        return headers;
    }

    private void health(HttpExchange exchange) throws IOException {
        if (service.healthy()) {
            writeJson(exchange, 200, new HealthBody("UP"));
        } else {
            writeJson(exchange, 503, new HealthBody("DOWN"));
        }
    }

    private void createOrder(HttpExchange exchange) throws Exception {
        SecurityPrincipal principal = authenticate(exchange, REQUIRED_ORDER_WRITE_SCOPE);
        CorrelationId correlationId = correlationId(exchange);
        byte[] body = readBody(exchange);
        OrderRequest request = json.read(body, OrderRequest.class);
        Order order = resilience.timeout("orders.create", REQUEST_TIMEOUT, () -> service.create(request, correlationId));
        exchange.getResponseHeaders().set("Location", "/orders/" + order.id());
        if (principal != null) {
            exchange.getResponseHeaders().set("X-Principal", principal.subject());
        }
        writeJson(exchange, 201, order);
    }

    private void findOrder(HttpExchange exchange, String idText) throws Exception {
        SecurityPrincipal principal = authenticate(exchange, REQUIRED_ORDER_READ_SCOPE);
        UUID id;
        try {
            id = UUID.fromString(idText);
        } catch (IllegalArgumentException failure) {
            writeError(exchange, 400, "invalid_request", List.of("Order id must be a UUID."));
            return;
        }
        Optional<Order> order = resilience.timeout("orders.find", REQUEST_TIMEOUT, () -> service.find(id));
        if (order.isEmpty()) {
            writeError(exchange, 404, "not_found", List.of("Order was not found."));
            return;
        }
        if (principal != null) {
            exchange.getResponseHeaders().set("X-Principal", principal.subject());
        }
        writeJson(exchange, 200, order.get());
    }

    private SecurityPrincipal authenticate(HttpExchange exchange, String requiredScope) {
        if (tokenValidator == null) {
            return null;
        }
        String token = BearerTokens.extract(exchange.getRequestHeaders().getFirst("Authorization"));
        SecurityPrincipal principal = tokenValidator.validate(token);
        ScopeGuard.requireAll(principal, requiredScope);
        return principal;
    }

    private CorrelationId correlationId(HttpExchange exchange) {
        String value = exchange.getRequestHeaders().getFirst(CORRELATION_HEADER);
        CorrelationId correlationId = value == null || value.isBlank()
            ? CorrelationId.random()
            : CorrelationId.of(value);
        exchange.getResponseHeaders().set(CORRELATION_HEADER, correlationId.value());
        return correlationId;
    }

    private static byte[] readBody(HttpExchange exchange) throws IOException {
        String declaredLength = exchange.getRequestHeaders().getFirst("Content-Length");
        if (declaredLength != null) {
            try {
                if (Long.parseLong(declaredLength) > MAX_BODY_BYTES) {
                    throw new IllegalArgumentException("Request body must be at most 64 KiB.");
                }
            } catch (NumberFormatException failure) {
                throw new IllegalArgumentException("Content-Length must be a number.");
            }
        }
        try (InputStream input = exchange.getRequestBody()) {
            byte[] body = input.readNBytes(MAX_BODY_BYTES + 1);
            if (body.length > MAX_BODY_BYTES) {
                throw new IllegalArgumentException("Request body must be at most 64 KiB.");
            }
            if (body.length == 0) {
                throw new IllegalArgumentException("Request body is required.");
            }
            return body;
        }
    }

    private void writeSecurityError(HttpExchange exchange, ApiSecurityException failure) throws IOException {
        int status = switch (failure.getCategory()) {
            case AUTHENTICATION -> 401;
            case AUTHORIZATION -> 403;
            case REQUEST, CONFIGURATION -> 400;
        };
        writeError(exchange, status, failure.getCode(), List.of(failure.getRemediation()));
    }

    private void writeError(HttpExchange exchange, int status, String error, List<String> details)
        throws IOException {
        writeJson(exchange, status, new ErrorBody(error, details));
    }

    private void writeJson(HttpExchange exchange, int status, Object body) throws IOException {
        writeText(exchange, status, "application/json; charset=utf-8", json.text(body));
    }

    private static void writeText(HttpExchange exchange, int status, String contentType, String body)
        throws IOException {
        byte[] payload = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(status, payload.length);
        exchange.getResponseBody().write(payload);
    }

    private static CorsPolicy permissiveCorsPolicy() {
        return CorsPolicy.builder()
            .allowAnyOrigin()
            .allowMethods(List.of("GET", "POST", "OPTIONS"))
            .allowHeaders(List.of("Authorization", "Content-Type", CORRELATION_HEADER))
            .maxAgeSeconds(300L)
            .build();
    }

    private record ErrorBody(String error, List<String> details) {
    }

    private record HealthBody(String status) {
    }

    private record Dispatcher(OrderHttpApi api) implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            api.dispatch(exchange);
        }
    }
}
