package com.myservers.backend.security.encryption_decryption;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Encryption of activation codes at rest.
 *
 * <p>New values are sealed with AES-256-GCM under the active key of a key ring ({@code CODES_KEYS},
 * {@code CODES_ACTIVE_KEY}) and stored as {@code gcm:<keyId>:<base64(iv | ciphertext | tag)>}; the key id is
 * authenticated with the value, so a value cannot be replayed under another key. Values written before
 * (AES-CBC, or ECB for the oldest, under {@code AES_KEY}) are still read, and {@code CodeKeyRotation} rewrites
 * them, and values under retired keys, with the active key.
 *
 * <p>Without a key ring the legacy format is still written, so a deployment keeps working until the keys are
 * set. The legacy frontend decrypts codes in the browser with {@code AES_KEY}: {@link #toLegacy} hands it a value
 * in the old format whatever the stored one is, so rotating the keys does not break it.
 */
@Slf4j
@Component
public class CodeCipher {

    public static final String PREFIX = "gcm:";
    /** Letters, digits and dashes only: the id ends up in SQL LIKE patterns, where _ and % are wildcards. */
    private static final Pattern KEY_ID = Pattern.compile("^[A-Za-z0-9-]{1,16}$");
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int KEY_BYTES = 32;
    private static final int LEGACY_BLOCK = 16;

    private final SecureRandom random = new SecureRandom();
    private final Map<String, SecretKey> keys;
    private final String activeKeyId;
    private final String legacyKey;

    public CodeCipher(@Value("${security.codes.keys:}") String keyRing,
                      @Value("${security.codes.active-key:}") String activeKey,
                      @Value("${security.AESKEY}") String legacyKey) {
        this.keys = parse(keyRing);
        this.legacyKey = legacyKey;
        String active = activeKey == null ? "" : activeKey.trim();
        if (active.isEmpty()) {
            if (!keys.isEmpty()) {
                throw new IllegalStateException("CODES_ACTIVE_KEY must name the key of CODES_KEYS that encrypts new codes");
            }
            this.activeKeyId = null;
            log.warn("CODES_KEYS is not set: activation codes are still encrypted with the legacy AES_KEY (AES-CBC). "
                    + "See KEY_ROTATION.md.");
        } else {
            if (!keys.containsKey(active)) {
                throw new IllegalStateException("CODES_ACTIVE_KEY '" + active + "' is not one of the ids in CODES_KEYS");
            }
            this.activeKeyId = active;
        }
    }

    /** {@code "<id>:<base64 of 32 bytes>"} entries separated by commas. */
    static Map<String, SecretKey> parse(String ring) {
        Map<String, SecretKey> result = new LinkedHashMap<>();
        if (ring == null || ring.isBlank()) {
            return result;
        }
        for (String entry : ring.split(",")) {
            String item = entry.trim();
            if (item.isEmpty()) {
                continue;
            }
            int colon = item.indexOf(':');
            String id = colon < 0 ? "" : item.substring(0, colon).trim();
            if (!KEY_ID.matcher(id).matches()) {
                throw new IllegalStateException(
                        "CODES_KEYS: each entry is <id>:<base64 key>, the id made of 1 to 16 letters, digits or dashes");
            }
            byte[] key;
            try {
                key = Base64.getDecoder().decode(item.substring(colon + 1).trim());
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException("CODES_KEYS: the key '" + id + "' is not valid base64");
            }
            if (key.length != KEY_BYTES) {
                throw new IllegalStateException("CODES_KEYS: the key '" + id + "' must be 32 bytes (openssl rand -base64 32)");
            }
            if (result.put(id, new SecretKeySpec(key, "AES")) != null) {
                throw new IllegalStateException("CODES_KEYS: the id '" + id + "' is used twice");
            }
        }
        return result;
    }

    /** The id of the key that encrypts new values; empty while the legacy format is still written. */
    public Optional<String> activeKeyId() {
        return Optional.ofNullable(activeKeyId);
    }

    public Set<String> keyIds() {
        return Collections.unmodifiableSet(keys.keySet());
    }

    /** Start of every value encrypted with the active key. */
    public Optional<String> currentPrefix() {
        return activeKeyId().map(id -> PREFIX + id + ":");
    }

    /** True when the value is already encrypted with the active key. */
    public boolean isCurrent(String stored) {
        return stored != null && currentPrefix().map(stored::startsWith).orElse(false);
    }

    public String encrypt(String plain) {
        Objects.requireNonNull(plain, "plain");
        try {
            if (activeKeyId == null) {
                return EncryptionUtil.encrypt1(plain, legacyKey);
            }
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, keys.get(activeKeyId), new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(associatedData(activeKeyId));
            byte[] sealed = cipher.doFinal(plain.getBytes(UTF_8));
            byte[] value = new byte[iv.length + sealed.length];
            System.arraycopy(iv, 0, value, 0, iv.length);
            System.arraycopy(sealed, 0, value, iv.length, sealed.length);
            return PREFIX + activeKeyId + ":" + Base64.getEncoder().withoutPadding().encodeToString(value);
        } catch (Exception e) {
            throw new IllegalStateException("Code encryption failed", e);
        }
    }

    /**
     * @throws CodeDecryptionException when the value is damaged, was altered, or its key is no longer in the ring
     */
    public String decrypt(String stored) {
        if (stored == null) {
            return null;
        }
        if (stored.startsWith(PREFIX)) {
            int separator = stored.indexOf(':', PREFIX.length());
            String id = separator < 0 ? "" : stored.substring(PREFIX.length(), separator);
            SecretKey key = keys.get(id);
            if (key == null) {
                throw new CodeDecryptionException("The key '" + id + "' is not in CODES_KEYS", null);
            }
            try {
                byte[] value = Base64.getDecoder().decode(stored.substring(separator + 1));
                if (value.length < IV_BYTES + TAG_BITS / 8) {
                    throw new CodeDecryptionException("The value is too short", null);
                }
                Cipher cipher = Cipher.getInstance(TRANSFORMATION);
                cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, value, 0, IV_BYTES));
                cipher.updateAAD(associatedData(id));
                return new String(cipher.doFinal(value, IV_BYTES, value.length - IV_BYTES), UTF_8);
            } catch (GeneralSecurityException | IllegalArgumentException e) {
                throw new CodeDecryptionException("The value is damaged or was altered", e);
            }
        }
        // A CBC value is the IV plus at least one block: a single block can only be ECB. (Tried as CBC, the
        // block was taken for the IV and the code came out empty.)
        int length;
        try {
            length = Base64.getDecoder().decode(stored).length;
        } catch (IllegalArgumentException e) {
            throw new CodeDecryptionException("The legacy value is not base64", e);
        }
        if (length >= 2 * LEGACY_BLOCK) {
            try {
                return EncryptionUtil.decrypt1(stored, legacyKey);
            } catch (Exception cbc) {
                // Fall through: an ECB value of two blocks or more.
            }
        }
        try {
            return EncryptionUtil.decrypt(stored, legacyKey);
        } catch (Exception ecb) {
            throw new CodeDecryptionException("The legacy value cannot be decrypted with AES_KEY", ecb);
        }
    }

    /**
     * The value as the legacy frontend expects it (AES-CBC under {@code AES_KEY}, which its bundle contains):
     * legacy values are returned as they are, newer ones are decrypted and re-encrypted. A value that cannot be
     * read is returned unchanged (the legacy screen then shows it as unreadable, as before).
     */
    public String toLegacy(String stored) {
        if (stored == null || !stored.startsWith(PREFIX)) {
            return stored;
        }
        try {
            return EncryptionUtil.encrypt1(decrypt(stored), legacyKey);
        } catch (Exception e) {
            log.warn("A code could not be converted for the legacy screens: {}", e.getMessage());
            return stored;
        }
    }

    private static byte[] associatedData(String keyId) {
        return (PREFIX + keyId).getBytes(UTF_8);
    }

    /** A stored code that cannot be read back. */
    public static class CodeDecryptionException extends RuntimeException {
        public CodeDecryptionException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
