package com.myservers.backend.security;

import com.myservers.backend.security.encryption_decryption.CodeCipher;
import com.myservers.backend.security.encryption_decryption.CodeCipher.CodeDecryptionException;
import com.myservers.backend.security.encryption_decryption.EncryptionUtil;
import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** AES-GCM key ring for the stored codes, reading of the legacy formats, and the format of the legacy frontend. */
class CodeCipherTests {

    private static final String LEGACY_KEY = "0123456789abcdef";
    private static final String K1 = Base64.getEncoder().encodeToString("11111111111111111111111111111111".getBytes(StandardCharsets.UTF_8));
    private static final String K2 = Base64.getEncoder().encodeToString("22222222222222222222222222222222".getBytes(StandardCharsets.UTF_8));
    private static final String RING = "k1:" + K1 + ", k2:" + K2;

    private final CodeCipher cipher = new CodeCipher(RING, "k2", LEGACY_KEY);

    @Test
    void newValuesAreGcmUnderTheActiveKey_withAFreshIvEachTime() {
        String first = cipher.encrypt("CODE-ÉTÉ-1");
        String second = cipher.encrypt("CODE-ÉTÉ-1");
        assertThat(first).startsWith("gcm:k2:").isNotEqualTo(second);
        assertThat(cipher.decrypt(first)).isEqualTo("CODE-ÉTÉ-1");
        assertThat(cipher.isCurrent(first)).isTrue();
    }

    @Test
    void legacyCbcAndEcbValuesAndRetiredKeysAreStillRead() throws Exception {
        assertThat(cipher.decrypt(EncryptionUtil.encrypt1("OLD-CBC", LEGACY_KEY))).isEqualTo("OLD-CBC");
        Cipher ecb = Cipher.getInstance("AES/ECB/PKCS5Padding");
        ecb.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(LEGACY_KEY.getBytes(StandardCharsets.UTF_8), "AES"));
        assertThat(cipher.decrypt(Base64.getEncoder().encodeToString(ecb.doFinal("OLDEST".getBytes(StandardCharsets.UTF_8)))))
                .isEqualTo("OLDEST");

        String underK1 = new CodeCipher(RING, "k1", LEGACY_KEY).encrypt("RETIRED");
        assertThat(cipher.decrypt(underK1)).isEqualTo("RETIRED");
        assertThat(cipher.isCurrent(underK1)).isFalse();
        assertThat(cipher.isCurrent(EncryptionUtil.encrypt1("OLD-CBC", LEGACY_KEY))).isFalse();
    }

    @Test
    void alteredValuesAndForgottenKeysAreRefused() {
        String value = cipher.encrypt("SECRET-CODE");
        String body = value.substring("gcm:k2:".length());
        char last = body.charAt(body.length() - 2);
        String altered = "gcm:k2:" + body.substring(0, body.length() - 2) + (last == 'A' ? 'B' : 'A') + body.charAt(body.length() - 1);
        assertThatThrownBy(() -> cipher.decrypt(altered)).isInstanceOf(CodeDecryptionException.class);
        // The key id is authenticated: the same bytes announced under the other key do not open.
        assertThatThrownBy(() -> cipher.decrypt("gcm:k1:" + body)).isInstanceOf(CodeDecryptionException.class);
        assertThatThrownBy(() -> new CodeCipher("k2:" + K2, "k2", LEGACY_KEY).decrypt(new CodeCipher(RING, "k1", LEGACY_KEY).encrypt("X")))
                .isInstanceOf(CodeDecryptionException.class).hasMessageContaining("k1");
        assertThatThrownBy(() -> cipher.decrypt("not base64 at all")).isInstanceOf(CodeDecryptionException.class);
    }

    @Test
    void theLegacyFrontendGetsTheOldFormat() throws Exception {
        String stored = cipher.encrypt("FOR-OLD-SCREENS");
        String legacy = cipher.toLegacy(stored);
        assertThat(legacy).doesNotStartWith("gcm:");
        assertThat(EncryptionUtil.decrypt1(legacy, LEGACY_KEY)).isEqualTo("FOR-OLD-SCREENS");
        String alreadyLegacy = EncryptionUtil.encrypt1("AS-IS", LEGACY_KEY);
        assertThat(cipher.toLegacy(alreadyLegacy)).isEqualTo(alreadyLegacy);
    }

    @Test
    void withoutAKeyRingTheLegacyFormatIsStillWritten() throws Exception {
        CodeCipher legacyOnly = new CodeCipher("", "", LEGACY_KEY);
        String value = legacyOnly.encrypt("NO-RING");
        assertThat(value).doesNotStartWith("gcm:");
        assertThat(EncryptionUtil.decrypt1(value, LEGACY_KEY)).isEqualTo("NO-RING");
        assertThat(legacyOnly.activeKeyId()).isEmpty();
        assertThat(legacyOnly.isCurrent(value)).isFalse();
    }

    @Test
    void aWrongConfigurationStopsTheStartup() {
        assertThatThrownBy(() -> new CodeCipher(RING, "", LEGACY_KEY)).hasMessageContaining("CODES_ACTIVE_KEY");
        assertThatThrownBy(() -> new CodeCipher(RING, "k3", LEGACY_KEY)).hasMessageContaining("k3");
        assertThatThrownBy(() -> new CodeCipher("", "k1", LEGACY_KEY)).hasMessageContaining("k1");
        assertThatThrownBy(() -> new CodeCipher("k1:" + Base64.getEncoder().encodeToString(new byte[16]), "k1", LEGACY_KEY))
                .hasMessageContaining("32 bytes");
        assertThatThrownBy(() -> new CodeCipher("k1:%%%", "k1", LEGACY_KEY)).hasMessageContaining("base64");
        assertThatThrownBy(() -> new CodeCipher("k_1:" + K1, "k_1", LEGACY_KEY)).hasMessageContaining("letters, digits or dashes");
        assertThatThrownBy(() -> new CodeCipher("k1:" + K1 + ",k1:" + K2, "k1", LEGACY_KEY)).hasMessageContaining("twice");
    }
}
