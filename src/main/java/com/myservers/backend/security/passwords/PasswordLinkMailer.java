package com.myservers.backend.security.passwords;

import com.myservers.backend.email.EmailService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Sends password links once the transaction that created them has committed, on another thread: the
 * answer to "forgot password" takes the same time whether an e-mail goes out or not. A mail server
 * failure is logged (without the address) and never undoes the account change.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PasswordLinkMailer {

    private final EmailService emailService;

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void send(PasswordLinkIssued issued) {
        try {
            emailService.sendPasswordLinkEmail(issued.email(), issued.firstname(),
                    issued.purpose() == PasswordLink.Purpose.SETUP, issued.twoFactor(), issued.link(), issued.expiresAt());
        } catch (Exception e) {
            log.warn("{} password link e-mail not sent ({})", issued.purpose(), e.getClass().getSimpleName());
        }
    }
}
