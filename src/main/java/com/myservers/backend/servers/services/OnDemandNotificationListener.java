package com.myservers.backend.servers.services;

import com.myservers.backend.notifications.enums.NotificationDisplayType;
import com.myservers.backend.notifications.enums.NotificationTargetType;
import com.myservers.backend.notifications.enums.NotificationType;
import com.myservers.backend.notifications.services.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;

/**
 * Tells the customer that their on-demand request was approved or rejected (they used to find out only
 * by opening their requests). Runs after commit in its own transaction: a notification problem cannot
 * undo the decision or the refund.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OnDemandNotificationListener {

    private final NotificationService notificationService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onDecided(OnDemandDecidedEvent event) {
        try {
            String content = event.approved()
                    ? String.format("Votre demande pour le serveur %s a été acceptée.", event.serverName())
                    : String.format("Votre demande pour le serveur %s a été refusée. Le montant de %s DT a été remboursé sur votre solde.",
                            event.serverName(), event.refunded().toPlainString());
            if (event.notes() != null && !event.notes().isBlank()) {
                content += " " + event.notes().trim();
            }
            notificationService.createAutomaticNotification(
                    event.approved() ? "Demande acceptée" : "Demande refusée",
                    content.length() > 1000 ? content.substring(0, 1000) : content,
                    event.approved() ? NotificationType.REQUEST_APPROVED : NotificationType.REQUEST_REJECTED,
                    "/client/my-on-demand-requests",
                    NotificationDisplayType.DROPDOWN_NOTIFICATION,
                    NotificationTargetType.SPECIFIC_USERS,
                    List.of(event.customerId()),
                    null);
        } catch (RuntimeException e) {
            log.warn("Could not notify the customer of on-demand request {}", event.requestId(), e);
        }
    }
}
