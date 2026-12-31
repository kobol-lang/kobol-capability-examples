package org.kobol_lang.examples.orders;

import org.junit.jupiter.api.Test;
import org.kobol_lang.api.security.AuthenticationMethod;
import org.kobol_lang.api.security.CorsDecision;
import org.kobol_lang.api.security.CorsPolicy;
import org.kobol_lang.api.security.CorsRequest;
import org.kobol_lang.api.security.SecurityPrincipal;
import org.kobol_lang.data.AggregateStore;
import org.kobol_lang.observe.AuditEvent;
import org.kobol_lang.observe.AuditOutcome;
import org.kobol_lang.observe.AuditSink;
import org.kobol_lang.observe.HealthCheck;
import org.kobol_lang.observe.HealthCheckResult;
import org.kobol_lang.observe.HealthRegistry;
import org.kobol_lang.observe.HealthReport;
import org.kobol_lang.resilience.Bulkhead;
import org.kobol_lang.resilience.BulkheadPolicy;
import org.kobol_lang.resilience.CircuitBreaker;
import org.kobol_lang.resilience.CircuitBreakerMetrics;
import org.kobol_lang.resilience.CircuitBreakerPolicy;
import org.kobol_lang.resilience.CircuitState;
import org.kobol_lang.resilience.Resilience;
import org.kobol_lang.resilience.ResilientCall;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class NativeCapabilityProofTest {
    @Test
    void executesNativeRecordSecurityObserveAndResilienceTerms() throws Exception {
        Class<?> program = Class.forName("NativeCapabilityProof");
        Class<?> storedOrder = Class.forName("NativeCapabilityProof$Storedorder");
        Object order = storedOrder.getDeclaredConstructor().newInstance();
        Field id = storedOrder.getField("id");
        id.setLong(order, 42L);

        TrackingStore store = new TrackingStore();
        Object saved = invoke(
            program,
            "storeorder",
            new Class<?>[] { AggregateStore.class, storedOrder, long.class },
            store,
            order,
            3L
        );
        assertEquals(42L, ((Number) id.get(saved)).longValue());
        assertEquals(42L, store.deletedId);
        assertEquals(3L, store.deletedVersion);

        SecurityPrincipal principal = SecurityPrincipal.builder(AuthenticationMethod.BEARER_TOKEN)
            .subject("developer")
            .scopes(Collections.singleton("orders:read"))
            .build();
        CorsRequest cors = CorsRequest.crossOrigin("https://app.example.test", "GET");
        CorsPolicy policy = CorsPolicy.builder()
            .allowOrigin("https://app.example.test")
            .allowMethod("GET")
            .build();
        CorsDecision decision = (CorsDecision) invoke(
            program,
            "protectorderrequest",
            new Class<?>[] {
                SecurityPrincipal.class,
                CorsRequest.class,
                CorsPolicy.class,
                CorsDecision.class
            },
            principal,
            cors,
            policy,
            null
        );
        assertTrue(decision.allowed());

        AtomicReference<AuditEvent> audited = new AtomicReference<AuditEvent>();
        HealthRegistry health = new HealthRegistry().register(
            HealthCheck.of("database", () -> HealthCheckResult.up())
        );
        AuditEvent event = AuditEvent.of("orders.read", "developer", AuditOutcome.SUCCESS);
        HealthReport report = (HealthReport) invoke(
            program,
            "observeorderservice",
            new Class<?>[] {
                HealthRegistry.class,
                AuditEvent.class,
                AuditSink.class,
                HealthReport.class
            },
            health,
            event,
            (AuditSink) audited::set,
            null
        );
        assertTrue(report.isHealthy());
        assertEquals(event, audited.get());

        TrackingResilience resilience = new TrackingResilience();
        invoke(
            program,
            "protectorderpayment",
            new Class<?>[] { Resilience.class, BulkheadPolicy.class, CircuitBreakerPolicy.class },
            resilience,
            BulkheadPolicy.ofDefaults(),
            CircuitBreakerPolicy.ofDefaults()
        );
        assertEquals(1, resilience.bulkheadCalls.get());
        assertEquals(1, resilience.circuitCalls.get());
    }

    private static Object invoke(
        Class<?> type,
        String name,
        Class<?>[] parameterTypes,
        Object... arguments
    ) throws Exception {
        Method method = type.getMethod(name, parameterTypes);
        return method.invoke(null, arguments);
    }

    private static final class TrackingStore implements AggregateStore<Object, Long> {
        private long deletedId = -1L;
        private long deletedVersion = -1L;
        private Object stored;

        @Override
        public Optional<Object> find(Long id) {
            return Optional.ofNullable(stored);
        }

        @Override
        public Object save(Object aggregate) {
            stored = aggregate;
            return aggregate;
        }

        @Override
        public void delete(Long id, long expectedVersion) {
            deletedId = id;
            deletedVersion = expectedVersion;
        }
    }

    private static final class TrackingResilience implements Resilience {
        private final AtomicInteger bulkheadCalls = new AtomicInteger();
        private final AtomicInteger circuitCalls = new AtomicInteger();

        @Override
        public <T> T retry(String name, org.kobol_lang.resilience.RetryPolicy policy, ResilientCall<T> action)
            throws Exception {
            return action.call();
        }

        @Override
        public <T> T timeout(String name, org.kobol_lang.resilience.TimeoutPolicy policy, ResilientCall<T> action)
            throws Exception {
            return action.call();
        }

        @Override
        public CircuitBreaker circuitBreaker(String name, CircuitBreakerPolicy policy) {
            return new CircuitBreaker() {
                @Override public String name() { return name; }
                @Override public <T> T execute(ResilientCall<T> action) throws Exception {
                    circuitCalls.incrementAndGet();
                    return action.call();
                }
                @Override public CircuitState state() { return CircuitState.CLOSED; }
                @Override public CircuitBreakerMetrics metrics() { return CircuitBreakerMetrics.empty(); }
                @Override public void reset() { }
            };
        }

        @Override
        public Bulkhead bulkhead(String name, BulkheadPolicy policy) {
            return new Bulkhead() {
                @Override public String name() { return name; }
                @Override public <T> T execute(ResilientCall<T> action) throws Exception {
                    bulkheadCalls.incrementAndGet();
                    return action.call();
                }
                @Override public int availableConcurrentCalls() { return 1; }
            };
        }
    }
}
