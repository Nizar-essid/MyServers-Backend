package com.myservers.backend.security.encryption_decryption;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * The legacy code formats, kept for {@link CodeCipher}: reading the values written before the key ring, and
 * producing the format the legacy frontend decrypts in the browser. New values are written by
 * {@link CodeCipher#encrypt} (AES-GCM); do not call this class directly.
 */
public final class EncryptionUtil {

    private static final int IV_BYTES = 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    private EncryptionUtil() {
    }

    /** Base64(IV[16] + AES/CBC/PKCS5 ciphertext): the legacy format, also the one of the legacy frontend. */
    public static String encrypt1(String data, String key) throws Exception {
        byte[] iv = new byte[IV_BYTES];
        RANDOM.nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, legacyKey(key), new IvParameterSpec(iv));
        byte[] encrypted = cipher.doFinal(data.getBytes(StandardCharsets.UTF_8));
        byte[] encryptedWithIv = new byte[iv.length + encrypted.length];
        System.arraycopy(iv, 0, encryptedWithIv, 0, iv.length);
        System.arraycopy(encrypted, 0, encryptedWithIv, iv.length, encrypted.length);
        return Base64.getEncoder().encodeToString(encryptedWithIv);
    }

    /** Reads a value produced by {@link #encrypt1}. */
    public static String decrypt1(String encryptedWithIv, String key) throws Exception {
        byte[] all = Base64.getDecoder().decode(encryptedWithIv);
        byte[] iv = Arrays.copyOfRange(all, 0, IV_BYTES);
        byte[] cipherText = Arrays.copyOfRange(all, IV_BYTES, all.length);
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE, legacyKey(key), new IvParameterSpec(iv));
        return new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8);
    }

    /** Reads the oldest values, written with AES/ECB (the JCE default for "AES"). Nothing writes this format now. */
    public static String decrypt(String encryptedData, String key) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE, legacyKey(key));
        return new String(cipher.doFinal(Base64.getDecoder().decode(encryptedData)), StandardCharsets.UTF_8);
    }

    private static SecretKeySpec legacyKey(String key) {
        return new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "AES");
    }
}
