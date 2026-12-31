package org.kobol_lang.examples.crypto;

import org.junit.jupiter.api.Test;
import org.kobol_lang.crypto.KobolCrypto;
import org.kobol_lang.crypto.KobolClassical;
import org.kobol_lang.crypto.KobolSigning;
import org.kobol_lang.crypto.pqc.bc.KobolPqcOnly;
import org.kobol_lang.data.TransactionOptions;
import org.kobol_lang.data.jdbc.JdbcOperations;
import org.kobol_lang.data.jdbc.JdbcTransactionManager;
import org.h2.jdbcx.JdbcDataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import java.nio.file.Files;
import java.nio.file.Path;

class CompactCryptoTest {
    @Test
    void compactProtectsAndOpensAcrossKeyRotation() {
        KobolCrypto crypto = CompactCryptoBridge.crypto();
        CompactCryptoBridge.createKey(crypto, "compact-key");
        String envelope = CompactCryptoBridge.encryptNative(
            "compact-key",
            "customer-42",
            "compact:customer"
        );

        assertEquals("2", CompactCryptoBridge.rotateKey(crypto, "compact-key"));
        assertEquals(
            "customer-42",
            CompactCryptoBridge.decryptNative(
                "compact-key",
                envelope,
                "compact:customer"
            )
        );
    }

    @Test
    void compactNativeExpressionsUseTypedMechanismAndPolicy() {
        KobolCrypto crypto = CompactCryptoBridge.crypto();
        CompactCryptoBridge.createKey(crypto, "native-key");
        String envelope = CompactCryptoBridge.encryptNative(
            "native-key",
            "customer-42",
            "compact:native"
        );

        assertEquals(
            "customer-42",
            CompactCryptoBridge.decryptNative(
                "native-key",
                envelope,
                "compact:native"
            )
        );
    }

    @Test
    void compactNativeExpressionsProtectBytesAndFiles() throws Exception {
        KobolCrypto crypto = CompactCryptoBridge.crypto();
        CompactCryptoBridge.createKey(crypto, "binary-key");
        byte[] input = new byte[] {0, 1, 2, 127};
        byte[] envelope = CompactCryptoBridge.encryptNativeBytes(
            "binary-key",
            input,
            "compact:binary"
        );
        assertArrayEquals(
            input,
            CompactCryptoBridge.decryptNativeBytes(
                "binary-key",
                envelope,
                "compact:binary"
            )
        );

        Path directory = Files.createTempDirectory("kobol-compact-crypto-");
        Path source = directory.resolve("source.bin");
        Path encrypted = directory.resolve("source.kenc");
        Path opened = directory.resolve("opened.bin");
        Files.write(source, input);
        CompactCryptoBridge.encryptNativeFile(
            "binary-key",
            source.toString(),
            encrypted.toString(),
            "compact:file"
        );
        CompactCryptoBridge.decryptNativeFile(
            "binary-key",
            encrypted.toString(),
            opened.toString(),
            "compact:file"
        );
        assertArrayEquals(input, Files.readAllBytes(opened));
    }

    @Test
    void compactFilePersistenceProtectsSensitiveRecordFields() throws Exception {
        KobolCrypto crypto = CompactCryptoBridge.crypto();
        CompactCryptoBridge.createKey(crypto, "compact-sensitive-key");
        Path directory = Files.createTempDirectory("kobol-compact-sensitive-record-");
        System.setProperty("kobol.data.dir", directory.toString());
        try {
            Object customer = CompactCryptoBridge.sensitiveCustomer("customer-secret");
            CompactCryptoBridge.writeSensitiveCustomer(customer);
            String stored = new String(
                Files.readAllBytes(directory.resolve("SensitiveCustomerFile.txt"))
            );
            org.junit.jupiter.api.Assertions.assertFalse(
                stored.contains("customer-secret")
            );

            Object restored = CompactCryptoBridge.readSensitiveCustomer();
            java.lang.reflect.Field secret = restored.getClass().getField("secret");
            assertEquals("customer-secret", secret.get(restored));
        } finally {
            System.clearProperty("kobol.data.dir");
        }
    }

    @Test
    void compactNativeClassicalMechanismUsesManagedAesKey() {
        KobolCrypto crypto = KobolClassical.memory();
        CompactCryptoBridge.createKey(crypto, "classical-key");
        String envelope = CompactCryptoBridge.encryptClassical(
            "classical-key",
            "customer-42",
            "compact:classical"
        );

        assertEquals(
            "customer-42",
            CompactCryptoBridge.decryptClassical(
                "classical-key",
                envelope,
                "compact:classical"
            )
        );
    }

    @Test
    void compactNativePqcOnlyAndSigningWork() {
        KobolCrypto pqc = KobolPqcOnly.memory();
        CompactCryptoBridge.createKey(pqc, "pqc-only-key");
        String envelope = CompactCryptoBridge.encryptPqcOnly(
            "pqc-only-key",
            "customer-42",
            "compact:pqc-only"
        );
        assertEquals(
            "customer-42",
            CompactCryptoBridge.decryptPqcOnly(
                "pqc-only-key",
                envelope,
                "compact:pqc-only"
            )
        );

        KobolSigning signing = CompactCryptoBridge.signing();
        String signature = CompactCryptoBridge.signDocument(
            signing,
            "signing-key",
            "contract-v1",
            "compact:contract"
        );
        org.junit.jupiter.api.Assertions.assertTrue(
            CompactCryptoBridge.verifyDocument(
                "signing-key",
                "contract-v1",
                signature,
                "compact:contract"
            )
        );
    }

    @Test
    void compactJdbcAutomaticallyProtectsSensitiveRecordFields() throws Exception {
        KobolCrypto crypto = CompactCryptoBridge.crypto();
        CompactCryptoBridge.createKey(crypto, "compact-sensitive-key");
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL(
            "jdbc:h2:mem:compact-sensitive-" + System.nanoTime()
                + ";DB_CLOSE_DELAY=-1"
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
        Object record = CompactCryptoBridge.sensitiveCustomer(
            "customer-secret"
        );

        transactions.execute(TransactionOptions.defaults(), unit -> {
            CompactCryptoBridge.writeSensitiveCustomerDb(
                operations,
                unit,
                record
            );
            return null;
        });
        String stored = transactions.execute(
            TransactionOptions.defaults(),
            unit -> operations.queryOne(
                unit,
                "SELECT secret FROM sensitive_values",
                rs -> rs.getString(1)
            )
        );
        org.junit.jupiter.api.Assertions.assertFalse(
            stored.contains("customer-secret")
        );
    }
}
