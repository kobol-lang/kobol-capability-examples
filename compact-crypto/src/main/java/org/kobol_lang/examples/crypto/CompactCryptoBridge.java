package org.kobol_lang.examples.crypto;

import org.kobol_lang.crypto.KobolCrypto;
import org.kobol_lang.crypto.KobolSigning;
import org.kobol_lang.data.UnitOfWork;
import org.kobol_lang.data.jdbc.JdbcOperations;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

public final class CompactCryptoBridge {
    private static final String CLASS_NAME = "CompactCrypto";

    private CompactCryptoBridge() {
    }

    public static KobolCrypto crypto() {
        return invoke("createcrypto", KobolCrypto.class);
    }

    public static void createKey(KobolCrypto crypto, String keyName) {
        invoke("createkey", String.class, crypto, keyName);
    }

    public static String rotateKey(KobolCrypto crypto, String keyName) {
        return invoke("rotatekey", String.class, crypto, keyName);
    }

    public static String encryptNative(
        String keyName,
        String plaintext,
        String purpose
    ) {
        return invoke("encryptnative", String.class, keyName, plaintext, purpose);
    }

    public static String decryptNative(
        String keyName,
        String envelope,
        String purpose
    ) {
        return invoke("decryptnative", String.class, keyName, envelope, purpose);
    }

    public static String encryptClassical(
        String keyName,
        String plaintext,
        String purpose
    ) {
        return invoke("encryptclassical", String.class, keyName, plaintext, purpose);
    }

    public static String decryptClassical(
        String keyName,
        String envelope,
        String purpose
    ) {
        return invoke("decryptclassical", String.class, keyName, envelope, purpose);
    }

    public static String encryptPqcOnly(
        String keyName,
        String plaintext,
        String purpose
    ) {
        return invoke("encryptpqconly", String.class, keyName, plaintext, purpose);
    }

    public static String decryptPqcOnly(
        String keyName,
        String envelope,
        String purpose
    ) {
        return invoke("decryptpqconly", String.class, keyName, envelope, purpose);
    }

    public static KobolSigning signing() {
        return invoke("createsigning", KobolSigning.class);
    }

    public static String signDocument(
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

    public static boolean verifyDocument(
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

    public static byte[] encryptNativeBytes(
        String keyName,
        byte[] plaintext,
        String purpose
    ) {
        return invoke("encryptnativebytes", byte[].class, keyName, plaintext, purpose);
    }

    public static byte[] decryptNativeBytes(
        String keyName,
        byte[] envelope,
        String purpose
    ) {
        return invoke("decryptnativebytes", byte[].class, keyName, envelope, purpose);
    }

    public static void encryptNativeFile(
        String keyName,
        String inputPath,
        String outputPath,
        String purpose
    ) {
        invoke("encryptnativefile", Void.class, keyName, inputPath, outputPath, purpose);
    }

    public static void decryptNativeFile(
        String keyName,
        String inputPath,
        String outputPath,
        String purpose
    ) {
        invoke("decryptnativefile", Void.class, keyName, inputPath, outputPath, purpose);
    }

    public static Object sensitiveCustomer(String secret) {
        return invoke("createsensitivecustomer", Object.class, secret);
    }

    public static void writeSensitiveCustomer(Object customer) {
        invoke("writesensitivecustomer", Void.class, customer);
    }

    public static Object readSensitiveCustomer() {
        return invoke("readsensitivecustomer", Object.class);
    }

    public static void writeSensitiveCustomerDb(
        JdbcOperations operations,
        UnitOfWork unitOfWork,
        Object customer
    ) {
        invoke(
            "writesensitivecustomerdb",
            Void.class,
            operations,
            unitOfWork,
            customer
        );
    }

    private static <T> T invoke(String methodName, Class<T> resultType, Object... arguments) {
        try {
            Class<?> owner = Class.forName(CLASS_NAME);
            for (Method method : owner.getMethods()) {
                if (method.getName().equals(methodName)
                    && method.getParameterCount() == arguments.length) {
                    @SuppressWarnings("unchecked")
                    T result = (T) method.invoke(null, arguments);
                    return result;
                }
            }
            throw new NoSuchMethodException(methodName + "/" + arguments.length);
        } catch (ClassNotFoundException | NoSuchMethodException
            | IllegalAccessException failure) {
            throw new IllegalStateException(
                "Kobol Compact crypto bridge is not linked: " + methodName,
                failure
            );
        } catch (InvocationTargetException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw new IllegalStateException("Kobol Compact crypto call failed.", cause);
        }
    }
}
