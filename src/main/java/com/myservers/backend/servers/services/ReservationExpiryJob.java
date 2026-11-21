package com.myservers.backend.servers.services;

import com.myservers.backend.servers.entities.Code;
import com.myservers.backend.servers.entities.CodeState;
import com.myservers.backend.servers.entities.Subscription;
import com.myservers.backend.servers.entities.SubscrptionState;
import com.myservers.backend.servers.repositories.CodeRepository;
import com.myservers.backend.servers.repositories.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.Date;

/**
 * Gives reserved codes back to the shop when the buyer never confirmed the purchase.
 *
 * <p>A purchase reserves a code ({@code REQUESTED}) until the e-mailed verification link is used.
 * Nothing ever released abandoned reservations, so every abandoned purchase removed a code from
 * sale for good. This job cancels purchases whose verification link has expired and releases their
 * codes. Codes that a completed purchase already owns (left in {@code REQUESTED} by the old
 * selection bug) are repaired to {@code PURCHASED} instead of being put back on sale.</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReservationExpiryJob {

    /** Never touch a reservation younger than this: its purchase may still be in flight. */
    private static final Duration GRACE = Duration.ofMinutes(5);

    private final SubscriptionRepository subscriptionRepository;
    private final CodeRepository codeRepository;
    private final VerificationCodeService verificationCodeService;

    @Scheduled(initialDelayString = "${app.purchase.reservation-sweep-initial-delay:PT1M}", fixedDelayString = "${app.purchase.reservation-sweep-interval:PT10M}")
    @Transactional
    public void releaseExpiredReservations() {
        Date now = new Date();
        Date expiredBefore = new Date(now.getTime() - verificationCodeService.getPurchaseVerificationTtl().toMillis());

        int cancelled = 0;
        for (Subscription subscription : subscriptionRepository.findStaleByState(SubscrptionState.INPROCESS, expiredBefore)) {
            // Conditional update: a payment committing at the same moment wins and is never overwritten.
            cancelled += subscriptionRepository.compareAndSetState(subscription.getIdSubscription(),
                    SubscrptionState.INPROCESS, SubscrptionState.CANCELED, now);
        }

        int released = 0;
        int repaired = 0;
        Date graceCutoff = new Date(now.getTime() - GRACE.toMillis());
        for (Code code : codeRepository.findReservedWithoutPendingPurchase(CodeState.REQUESTED, SubscrptionState.INPROCESS, graceCutoff)) {
            boolean alreadySold = subscriptionRepository.existsByRelatedCode_IdAndState(code.getId(), SubscrptionState.COMPLETED);
            CodeState target = alreadySold ? CodeState.PURCHASED : CodeState.AVAILABLE;
            if (codeRepository.compareAndSetState(code.getId(), CodeState.REQUESTED, target, now) == 1) {
                if (alreadySold) {
                    repaired++;
                } else {
                    released++;
                }
            }
        }

        if (cancelled + released + repaired > 0) {
            log.info("Reservation sweep: {} expired purchases cancelled, {} codes released, {} sold codes repaired",
                    cancelled, released, repaired);
        }
    }
}
