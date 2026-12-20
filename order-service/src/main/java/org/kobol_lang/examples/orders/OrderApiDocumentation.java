package org.kobol_lang.examples.orders;

import org.kobol_lang.api.openapi.ApiEndpoint;
import org.kobol_lang.api.openapi.ApiParameter;
import org.kobol_lang.api.openapi.ApiRequestBody;
import org.kobol_lang.api.openapi.ApiResponse;
import org.kobol_lang.api.openapi.ApiSchema;
import org.kobol_lang.api.openapi.EndpointCatalog;
import org.kobol_lang.api.openapi.HttpMethod;
import org.kobol_lang.api.openapi.OpenApiMetadata;
import org.kobol_lang.api.openapi.SwaggerOpenApiGenerator;

import java.util.List;

/**
 * OpenAPI documentation for the order slice.
 *
 * <p>The catalog is validated before generation. The generated JSON is served
 * by the HTTP API so the reference application shows the OpenAPI module in use.
 */
public final class OrderApiDocumentation {
    private final String json;

    public OrderApiDocumentation() {
        EndpointCatalog catalog = EndpointCatalog.of(List.of(
            ApiEndpoint.builder(HttpMethod.POST, "/orders", "createOrder")
                .summary("Create an order")
                .description("Validates the request, stores the order, and appends an outbox event in one transaction.")
                .tag("orders")
                .requestBody(ApiRequestBody.json(true, ApiSchema.object()).describedAs("Order request"))
                .response(ApiResponse.json("201", "Order created", ApiSchema.object()))
                .response(ApiResponse.json("400", "Invalid request", ApiSchema.object()))
                .response(ApiResponse.json("401", "Authentication required", ApiSchema.object()))
                .response(ApiResponse.json("403", "Missing required scope", ApiSchema.object()))
                .response(ApiResponse.json("500", "Order processing failed", ApiSchema.object()))
                .secured(true)
                .securityScope("orders:write")
                .build(),
            ApiEndpoint.builder(HttpMethod.GET, "/orders/{id}", "getOrder")
                .summary("Get an order")
                .tag("orders")
                .parameter(ApiParameter.path("id", ApiSchema.string("uuid")).describedAs("Order identifier"))
                .response(ApiResponse.json("200", "Order found", ApiSchema.object()))
                .response(ApiResponse.json("400", "Invalid order id", ApiSchema.object()))
                .response(ApiResponse.json("401", "Authentication required", ApiSchema.object()))
                .response(ApiResponse.json("403", "Missing required scope", ApiSchema.object()))
                .response(ApiResponse.json("404", "Order not found", ApiSchema.object()))
                .secured(true)
                .securityScope("orders:read")
                .build(),
            ApiEndpoint.builder(HttpMethod.GET, "/health", "health")
                .summary("Health check")
                .tag("system")
                .response(ApiResponse.json("200", "Service is healthy", ApiSchema.object()))
                .response(ApiResponse.json("503", "Service is unavailable", ApiSchema.object()))
                .build(),
            ApiEndpoint.builder(HttpMethod.GET, "/openapi.json", "openApi")
                .summary("OpenAPI document")
                .tag("system")
                .response(ApiResponse.json("200", "OpenAPI 3.0 document", ApiSchema.object()))
                .build()
        ));
        OpenApiMetadata metadata = OpenApiMetadata.builder("Kobol Order Service", "0.1.0")
            .description("Reference slice for Kobol enterprise capabilities.")
            .bearerSecurity("bearerAuth", "JWT")
            .build();
        this.json = new SwaggerOpenApiGenerator().generate(metadata, catalog);
    }

    /** Returns the generated OpenAPI JSON document. */
    public String json() {
        return json;
    }
}
