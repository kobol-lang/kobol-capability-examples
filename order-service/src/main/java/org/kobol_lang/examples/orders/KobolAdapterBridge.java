package org.kobol_lang.examples.orders;

import org.kobol_lang.crypto.KobolCrypto;
import org.kobol_lang.crypto.KobolSigning;
import org.kobol_lang.data.UnitOfWork;
import org.kobol_lang.data.jdbc.JdbcOperations;
import org.kobol_lang.data.TransactionRuntime;
import org.kobol_lang.data.jdbc.JdbcInboxStore;
import org.kobol_lang.data.jdbc.JdbcOutboxRelay;
import org.kobol_lang.data.jdbc.JdbcOutboxStore;
import org.kobol_lang.data.pool.HikariDataSourceProvider;
import org.kobol_lang.messaging.rabbitmq.RabbitMqConsumer;
import org.kobol_lang.messaging.rabbitmq.RabbitMqPublisher;
import org.kobol_lang.messaging.rabbitmq.RabbitMqSettings;

import java.lang.reflect.InvocationTargetException;

/** Thin JVM boundary for adapter construction compiled from Kobol. */
final class KobolAdapterBridge {
    private static final String CLASS_NAME = "AdapterFactory";

    private KobolAdapterBridge() {
    }

    static HikariDataSourceProvider pool(OrderConfiguration configuration) {
        return invoke(
            "createpool",
            HikariDataSourceProvider.class,
            configuration.jdbcUrl(),
            configuration.jdbcUser(),
            configuration.jdbcPassword(),
            "orders-service",
            10L
        );
    }

    static TransactionRuntime transactions(HikariDataSourceProvider provider) {
        return invoke("createtransactions", TransactionRuntime.class, provider);
    }

    static JdbcOutboxStore outbox() {
        return invoke("createoutbox", JdbcOutboxStore.class);
    }

    static JdbcInboxStore inbox() {
        return invoke("createinbox", JdbcInboxStore.class);
    }

    static RabbitMqSettings rabbit(OrderConfiguration configuration) {
        return invoke(
            "createrabbitsettings",
            RabbitMqSettings.class,
            configuration.amqpUri(),
            OrderMessaging.QUEUE,
            OrderMessaging.EXCHANGE,
            OrderMessaging.ROUTING_KEY,
            20L,
            2L
        );
    }

    static RabbitMqPublisher publisher(RabbitMqSettings settings) {
        return invoke("createrabbitpublisher", RabbitMqPublisher.class, settings);
    }

    static RabbitMqConsumer consumer(RabbitMqSettings settings) {
        return invoke("createrabbitconsumer", RabbitMqConsumer.class, settings);
    }

    static JdbcOutboxRelay relay(
        TransactionRuntime transactions,
        JdbcOutboxStore outbox,
        RabbitMqPublisher publisher
    ) {
        return invoke("createoutboxrelay", JdbcOutboxRelay.class, transactions, outbox, publisher);
    }

    static KobolCrypto crypto() {
        return invoke("createcrypto", KobolCrypto.class);
    }

    static String createCryptoKey(KobolCrypto crypto, String keyName) {
        return invoke("createcryptokey", String.class, crypto, keyName);
    }

    static String rotateCryptoKey(KobolCrypto crypto, String keyName) {
        return invoke("rotatecryptokey", String.class, crypto, keyName);
    }

    static String encryptNative(String keyName, String plaintext, String purpose) {
        return invoke("encryptnative", String.class, keyName, plaintext, purpose);
    }

    static String decryptNative(String keyName, String envelope, String purpose) {
        return invoke("decryptnative", String.class, keyName, envelope, purpose);
    }

    static String encryptClassical(String keyName, String plaintext, String purpose) {
        return invoke("encryptclassical", String.class, keyName, plaintext, purpose);
    }

    static String decryptClassical(String keyName, String envelope, String purpose) {
        return invoke("decryptclassical", String.class, keyName, envelope, purpose);
    }

    static String encryptPqcOnly(String keyName, String plaintext, String purpose) {
        return invoke("encryptpqconly", String.class, keyName, plaintext, purpose);
    }

    static String decryptPqcOnly(String keyName, String envelope, String purpose) {
        return invoke("decryptpqconly", String.class, keyName, envelope, purpose);
    }

    static byte[] encryptNativeBytes(
        String keyName,
        byte[] plaintext,
        String purpose
    ) {
        return invoke("encryptnativebytes", byte[].class, keyName, plaintext, purpose);
    }

    static byte[] decryptNativeBytes(
        String keyName,
        byte[] envelope,
        String purpose
    ) {
        return invoke("decryptnativebytes", byte[].class, keyName, envelope, purpose);
    }

    static void encryptNativeFile(
        String keyName,
        String inputPath,
        String outputPath,
        String purpose
    ) {
        invokeVoid("encryptnativefile", keyName, inputPath, outputPath, purpose);
    }

    static void decryptNativeFile(
        String keyName,
        String inputPath,
        String outputPath,
        String purpose
    ) {
        invokeVoid("decryptnativefile", keyName, inputPath, outputPath, purpose);
    }

    static Object sensitiveCustomer(String secret) {
        return invoke("createsensitivecustomer", Object.class, secret);
    }

    static void writeSensitiveCustomer(Object customer) {
        invokeVoid("writesensitivecustomer", customer);
    }

    static Object readSensitiveCustomer() {
        return invoke("readsensitivecustomer", Object.class);
    }

    static void writeSensitiveCustomerDb(
        JdbcOperations operations,
        UnitOfWork unitOfWork,
        Object customer
    ) {
        invokeVoid(
            "writesensitivecustomerdb",
            operations,
            unitOfWork,
            customer
        );
    }

    static Object legacySensitiveCustomer(String secret) {
        return invoke("createlegacysensitivecustomer", Object.class, secret);
    }

    static KobolSigning signing() {
        return invoke("createsigning", KobolSigning.class);
    }

    static String signDocument(
        KobolSigning signing,
        String keyName,
        String content,
        String purpose
    ) {
        return invoke(
            "signdocument",
            String.class,
            signing,
            keyName,
            content,
            purpose
        );
    }

    static boolean verifyDocument(
        String keyName,
        String content,
        String signature,
        String purpose
    ) {
        return invoke(
            "verifydocument",
            Boolean.class,
            keyName,
            content,
            signature,
            purpose
        );
    }

    private static void invokeVoid(String methodName, Object... arguments) {
        invoke(methodName, Void.class, arguments);
    }

    @SuppressWarnings("unchecked")
    private static <T> T invoke(String methodName, Class<T> resultType, Object... arguments) {
        try {
            Class<?> factory = Class.forName(CLASS_NAME);
            Object value = java.util.Arrays.stream(factory.getMethods())
                .filter(method -> method.getName().equals(methodName))
                .filter(method -> method.getParameterCount() == arguments.length)
                .findFirst()
                .orElseThrow(() -> new NoSuchMethodException(methodName + "/" + arguments.length))
                .invoke(null, arguments);
            return (T) value;
        } catch (ClassNotFoundException | NoSuchMethodException | IllegalAccessException failure) {
            throw new IllegalStateException("Kobol adapter factory is not linked: " + methodName, failure);
        } catch (InvocationTargetException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException("Kobol adapter creation failed.", cause);
        }
    }
}
