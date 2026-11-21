package com.myservers.backend.security.auth.tfa;

import dev.samstevens.totp.code.CodeVerifier;
import dev.samstevens.totp.code.DefaultCodeGenerator;
import dev.samstevens.totp.code.DefaultCodeVerifier;
import dev.samstevens.totp.code.HashingAlgorithm;
import dev.samstevens.totp.exceptions.QrGenerationException;
import dev.samstevens.totp.qr.QrData;
import dev.samstevens.totp.qr.QrGenerator;
import dev.samstevens.totp.qr.ZxingPngQrGenerator;
import dev.samstevens.totp.secret.DefaultSecretGenerator;
import dev.samstevens.totp.time.SystemTimeProvider;
import dev.samstevens.totp.util.Utils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * TOTP (RFC 6238) helpers.
 *
 * <p>The QR code used to advertise SHA-512 with a 300-second period while the verifier checked
 * 30-second codes, and Google Authenticator ignores both settings (it always uses SHA-1 / 30 s).
 * New QR codes use the universal SHA-1 / 30 s / 6 digits profile. Verification accepts that profile
 * and the legacy SHA-512 / 30 s profile, so accounts enrolled before the fix keep working.</p>
 */
@Service
@Slf4j
public class TwoFactorAuthenticationService {

    private static final int PERIOD_SECONDS = 30;
    private static final int DIGITS = 6;

    private final List<CodeVerifier> verifiers = List.of(
            verifier(HashingAlgorithm.SHA1),
            verifier(HashingAlgorithm.SHA512));

    public String generateNewSecret() {
        return new DefaultSecretGenerator().generate();
    }

    public String generateQrCodeImageUri(String secret) {
        QrData data = new QrData.Builder()
                .label("e-satstore")
                .secret(secret)
                .issuer("IP Servers")
                .algorithm(HashingAlgorithm.SHA1)
                .digits(DIGITS)
                .period(PERIOD_SECONDS)
                .build();
        QrGenerator generator = new ZxingPngQrGenerator();
        byte[] imageData = new byte[0];
        try {
            imageData = generator.generate(data);
        } catch (QrGenerationException e) {
            log.error("Error while generating QR code", e);
        }
        return Utils.getDataUriForImage(imageData, generator.getImageMimeType());
    }

    public boolean isOtpValid(String secret, String code) {
        if (secret == null || code == null || !code.matches("\\d{" + DIGITS + "}")) {
            return false;
        }
        return verifiers.stream().anyMatch(verifier -> verifier.isValidCode(secret, code));
    }

    public boolean isOtpNotValid(String secret, String code) {
        return !isOtpValid(secret, code);
    }

    private static CodeVerifier verifier(HashingAlgorithm algorithm) {
        DefaultCodeVerifier verifier = new DefaultCodeVerifier(
                new DefaultCodeGenerator(algorithm, DIGITS), new SystemTimeProvider());
        verifier.setTimePeriod(PERIOD_SECONDS);
        verifier.setAllowedTimePeriodDiscrepancy(1);
        return verifier;
    }
}
