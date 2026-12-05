package com.myservers.backend.security.passwords;

import java.time.LocalDateTime;

/**
 * A password link was issued: {@link PasswordLinkMailer} e-mails it once the transaction has committed.
 * Holds the only copy of the link; never log it.
 */
public record PasswordLinkIssued(String email, String firstname, PasswordLink.Purpose purpose, boolean twoFactor, String link,
                                 LocalDateTime expiresAt) {

    @Override
    public String toString() {
        return "PasswordLinkIssued[" + purpose + "]";
    }
}
