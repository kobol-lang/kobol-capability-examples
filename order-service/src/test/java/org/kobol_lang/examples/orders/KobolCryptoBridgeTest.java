package org.kobol_lang.examples.orders;

import org.junit.jupiter.api.Test;
import org.kobol_lang.crypto.KobolCrypto;
import org.kobol_lang.crypto.FileHybridKeyStore;
import org.kobol_lang.crypto.pqc.bc.KobolHybridPqc;
import org.kobol_lang.crypto.KobolClassical;
import org.kobol_lang.crypto.KobolSigning;
import org.kobol_lang.crypto.pqc.bc.KobolPqcOnly;
import org.kobol_lang.data.TransactionOptions;
import org.kobol_lang.data.jdbc.JdbcOperations;
import org.kobol_lang.data.jdbc.JdbcTransactionManager;
import org.h2.jdbcx.JdbcDataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.file.Files;
import java.nio.file.Path;

class KobolCryptoBridgeTest {
    @Test
    void kobolFacadeUsesNamedKeyWithoutExposingKeyMaterial() {
        KobolCrypto crypto = KobolAdapterBridge.crypto();
        assertEquals("orders-customer-key", KobolAdapterBridge.createCryptoKey(
            crypto,
            "orders-customer-key"
        ));

        String envelope = KobolAdapterBridge.encryptNative(
            "orders-customer-key",
            "customer-42",
            "orders:customer-id"
        );

        assertEquals(
            "customer-42",
            KobolAdapterBridge.decryptNative(
                "orders-customer-key",
                envelope,
                "orders:customer-id"
            )
        );
    }

    @Test
    void kobolFacadeReadsOldValueAfterNamedKeyRotation() {
        KobolCrypto crypto = KobolAdapterBridge.crypto();
        KobolAdapterBridge.createCryptoKey(crypto, "rotating-key");
        String oldEnvelope = KobolAdapterBridge.encryptNative(
            "rotating-key",
            "old-value",
            "orders:rotation"
        );

        assertEquals("2", KobolAdapterBridge.rotateCryptoKey(crypto, "rotating-key"));
        assertEquals(
            "old-value",
            KobolAdapterBridge.decryptNative(
                "rotating-key",
                oldEnvelope,
                "orders:rotation"
            )
        );
    }

    @Test
    void nativeCryptoExpressionsUseTypedMechanismAndPolicy() {
        KobolCrypto crypto = KobolAdapterBridge.crypto();
        KobolAdapterBridge.createCryptoKey(crypto, "native-key");
        String envelope = KobolAdapterBridge.encryptNative(
            "native-key",
            "customer-42",
            "orders:native"
        );

        assertEquals(
            "customer-42",
            KobolAdapterBridge.decryptNative("native-key", envelope, "orders:native")
        );
    }

    @Test
    void nativeCryptoExpressionsProtectBytesAndFiles() throws Exception {
        KobolCrypto crypto = KobolAdapterBridge.crypto();
        KobolAdapterBridge.createCryptoKey(crypto, "binary-native-key");
        byte[] input = new byte[] {0, 1, 2, 127};
        byte[] envelope = KobolAdapterBridge.encryptNativeBytes(
            "binary-native-key",
            input,
            "orders:binary"
        );
        assertArrayEquals(
            input,
            KobolAdapterBridge.decryptNativeBytes(
                "binary-native-key",
                envelope,
                "orders:binary"
            )
        );

        Path directory = Files.createTempDirectory("kobol-native-crypto-");
        Path source = directory.resolve("source.bin");
        Path encrypted = directory.resolve("source.kenc");
        Path opened = directory.resolve("opened.bin");
        Files.write(source, input);
        KobolAdapterBridge.encryptNativeFile(
            "binary-native-key",
            source.toString(),
            encrypted.toString(),
            "orders:file"
        );
        KobolAdapterBridge.decryptNativeFile(
            "binary-native-key",
            encrypted.toString(),
            opened.toString(),
            "orders:file"
        );
        assertArrayEquals(input, Files.readAllBytes(opened));
    }

    @Test
    void filePersistenceProtectsAndRestoresSensitiveRecordFields() throws Exception {
        KobolCrypto crypto = KobolAdapterBridge.crypto();
        KobolAdapterBridge.createCryptoKey(crypto, "orders-sensitive-key");
        Path dataDirectory = Files.createTempDirectory("kobol-sensitive-record-");
        System.setProperty("kobol.data.dir", dataDirectory.toString());
        try {
            Object customer = KobolAdapterBridge.sensitiveCustomer("customer-secret");
            KobolAdapterBridge.writeSensitiveCustomer(customer);
            Path raw = dataDirectory.resolve("SensitiveCustomerFile.txt");
            String stored = Files.readString(raw);
            org.junit.jupiter.api.Assertions.assertFalse(stored.contains("customer-secret"));

            Object restored = KobolAdapterBridge.readSensitiveCustomer();
            java.lang.reflect.Field secret = restored.getClass().getField("secret");
            assertEquals("customer-secret", secret.get(restored));
        } finally {
            System.clearProperty("kobol.data.dir");
        }
    }

    @Test
    void jdbcAutomaticallyProtectsAndOpensKobolRecord() throws Exception {
        KobolCrypto crypto = KobolAdapterBridge.crypto();
        KobolAdapterBridge.createCryptoKey(crypto, "orders-sensitive-key");

        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL(
            "jdbc:h2:mem:kobol-sensitive-" + System.nanoTime() + ";DB_CLOSE_DELAY=-1"
        );
        dataSource.setUser("sa");
        try (java.sql.Connection connection = dataSource.getConnection();
             java.sql.Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE sensitive_values(secret TEXT NOT NULL)");
        }
        JdbcTransactionManager transactions = new JdbcTransactionManager(dataSource);
        JdbcOperations operations = new JdbcOperations();
        Object record = KobolAdapterBridge.sensitiveCustomer("customer-secret");
        java.lang.reflect.Field secret = record.getClass().getField("secret");
        record.getClass().getDeclaredMethod("copy");

        secret.set(record, "customer-secret");
        transactions.execute(TransactionOptions.defaults(), unitOfWork -> {
            KobolAdapterBridge.writeSensitiveCustomerDb(
                operations,
                unitOfWork,
                record
            );
            return null;
        });

        String stored = transactions.execute(TransactionOptions.defaults(), unitOfWork ->
            operations.queryOne(
                unitOfWork,
                "SELECT secret FROM sensitive_values",
                rs -> rs.getString(1)
            )
        );
        assertFalse(stored.contains("customer-secret"));

        Object opened = transactions.execute(TransactionOptions.defaults(), unitOfWork ->
            operations.queryOne(
                unitOfWork,
                "SELECT secret FROM sensitive_values",
                rs -> KobolAdapterBridge.sensitiveCustomer(rs.getString(1))
            )
        );
        assertEquals("customer-secret", secret.get(opened));
    }

    @Test
    void jdbcRejectsLegacySensitiveRecordWithoutExplicitMechanism() throws Exception {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL(
            "jdbc:h2:mem:kobol-legacy-" + System.nanoTime() + ";DB_CLOSE_DELAY=-1"
        );
        dataSource.setUser("sa");
        try (java.sql.Connection connection = dataSource.getConnection();
             java.sql.Statement statement = connection.createStatement()) {
            statement.execute(
                "CREATE TABLE sensitive_values(secret TEXT NOT NULL)"
            );
        }
        JdbcTransactionManager transactions =
            new JdbcTransactionManager(dataSource);
        JdbcOperations operations = new JdbcOperations();
        Object record = KobolAdapterBridge.legacySensitiveCustomer("secret");

        org.junit.jupiter.api.Assertions.assertThrows(
            IllegalStateException.class,
            () -> transactions.execute(TransactionOptions.defaults(), unitOfWork ->
                operations.updateRecord(
                    unitOfWork,
                    "INSERT INTO sensitive_values(secret) VALUES (?)",
                    record
                )
            )
        );
    }

    @Test
    void nativeCryptoUsesManagedFileKeyStore() throws Exception {
        Path keyFile = Files.createTempDirectory("kobol-managed-keys-")
            .resolve("keys.dat");
        char[] password = "long managed-store password".toCharArray();
        KobolCrypto crypto = KobolHybridPqc.create(
            new FileHybridKeyStore(keyFile, password)
        );
        KobolAdapterBridge.createCryptoKey(crypto, "managed-key");
        String envelope = KobolAdapterBridge.encryptNative(
            "managed-key",
            "customer-42",
            "orders:managed"
        );

        KobolHybridPqc.create(new FileHybridKeyStore(keyFile, password));
        assertEquals(
            "customer-42",
            KobolAdapterBridge.decryptNative(
                "managed-key",
                envelope,
                "orders:managed"
            )
        );
    }

    @Test
    void nativeClassicalMechanismUsesManagedAesKey() {
        KobolCrypto crypto = KobolClassical.memory();
        KobolAdapterBridge.createCryptoKey(crypto, "classical-key");
        String envelope = KobolAdapterBridge.encryptClassical(
            "classical-key",
            "customer-42",
            "orders:classical"
        );

        assertEquals(
            "customer-42",
            KobolAdapterBridge.decryptClassical(
                "classical-key",
                envelope,
                "orders:classical"
            )
        );
    }

    @Test
    void nativeHybridSigningRequiresBothAlgorithms() {
        KobolSigning signing = KobolAdapterBridge.signing();
        String signature = KobolAdapterBridge.signDocument(
            signing,
            "contract-key",
            "contract-v1",
            "orders:contract"
        );

        org.junit.jupiter.api.Assertions.assertTrue(
            KobolAdapterBridge.verifyDocument(
                "contract-key",
                "contract-v1",
                signature,
                "orders:contract"
            )
        );
        org.junit.jupiter.api.Assertions.assertFalse(
            KobolAdapterBridge.verifyDocument(
                "contract-key",
                "contract-v2",
                signature,
                "orders:contract"
            )
        );
    }

    @Test
    void nativePqcOnlyMechanismUsesMlKem() {
        KobolCrypto crypto = KobolPqcOnly.memory();
        KobolAdapterBridge.createCryptoKey(crypto, "pqc-only-key");
        String envelope = KobolAdapterBridge.encryptPqcOnly(
            "pqc-only-key",
            "customer-42",
            "orders:pqc-only"
        );

        assertEquals(
            "customer-42",
            KobolAdapterBridge.decryptPqcOnly(
                "pqc-only-key",
                envelope,
                "orders:pqc-only"
            )
        );
    }
}
