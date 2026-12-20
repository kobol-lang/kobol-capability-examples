package org.kobol_lang.examples.orders;

import java.util.Map;

/**
 * Runtime configuration for the order service.
 *
 * <p>Every value comes from an environment variable so the reference
 * application stays free of framework configuration files and Spring.
 */
public record OrderConfiguration(
    String jdbcUrl,
    String jdbcUser,
    String jdbcPassword,
    String amqpUri,
    int httpPort,
    String jwtIssuer,
    String jwtAudience,
    String jwksJson,
    String allowedOrigin
) {

    /** Reads configuration from environment variables with explicit defaults only for the HTTP port. */
    public static OrderConfiguration fromEnvironment(Map<String, String> environment) {
        String jdbcUrl = required(environment, "KOBOL_DB_URL");
        String jdbcUser = required(environment, "KOBOL_DB_USER");
        String jdbcPassword = required(environment, "KOBOL_DB_PASSWORD");
        String amqpUri = required(environment, "KOBOL_AMQP_URI");
        int httpPort = port(environment.getOrDefault("KOBOL_HTTP_PORT", "8080"));
        String jwtIssuer = optional(environment, "KOBOL_JWT_ISSUER");
        String jwtAudience = optional(environment, "KOBOL_JWT_AUDIENCE");
        String jwksJson = optional(environment, "KOBOL_JWKS_JSON");
        String allowedOrigin = optional(environment, "KOBOL_CORS_ORIGIN");
        return new OrderConfiguration(
            jdbcUrl,
            jdbcUser,
            jdbcPassword,
            amqpUri,
            httpPort,
            jwtIssuer,
            jwtAudience,
            jwksJson,
            allowedOrigin
        );
    }

    private static String required(Map<String, String> environment, String name) {
        String value = environment.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(
                "Missing environment variable " + name
                    + ". Set it before starting the order service."
            );
        }
        return value;
    }

    private static String optional(Map<String, String> environment, String name) {
        String value = environment.get(name);
        if (value == null || value.isBlank()) {
            return null;
        }
        return value;
    }

    private static int port(String value) {
        try {
            int port = Integer.parseInt(value);
            if (port < 1 || port > 65535) {
                throw new IllegalArgumentException(
                    "KOBOL_HTTP_PORT must be between 1 and 65535, but was " + value
                );
            }
            return port;
        } catch (NumberFormatException failure) {
            throw new IllegalArgumentException(
                "KOBOL_HTTP_PORT must be a number, but was " + value,
                failure
            );
        }
    }
}
