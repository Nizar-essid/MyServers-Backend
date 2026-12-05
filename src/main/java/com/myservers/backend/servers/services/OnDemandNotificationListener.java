package com.myservers.backend.servers.services;

import com.myservers.backend.notifications.enums.NotificationDisplayType;
import com.myservers.backend.notifications.enums.NotificationTargetType;
import com.myservers.backend.notifications.enums.NotificationType;
import com.myservers.backend.notifications.services.NotificationService;
import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.servers.api.CustomerOnDemandService.OnDemandRequestedEvent;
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
 * by opening their requests), and the administrators about new and cancelled requests. Runs after
 * commit in its own transaction: a notification problem cannot undo the request, the decision or the refund.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OnDemandNotificationListener {

    private final NotificationService notificationService;
    private final UserRepository userRepository;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onRequest(OnDemandRequestedEvent event) {
        try {
            List<Integer> adminIds = userRepository.findByRoleAndState(Role.ADMIN, true).stream().map(User::getId).toList();
            if (adminIds.isEmpty()) {
                return;
            }
            String title = event.cancelled() ? "Demande à la demande annulée" : "Nouvelle demande à la demande";
            String content = event.cancelled()
                    ? String.format("L'utilisateur %s a annulé sa demande #%d (%s).", event.customerEmail(), event.requestId(), event.serverName())
                    : String.format("L'utilisateur %s a demandé le serveur %s (%d mois).", event.customerEmail(), event.serverName(), event.durationMonths());
            notificationService.createAutomaticNotification(title, content, NotificationType.SYSTEM_ANNOUNCEMENT,
                    "/admin/on-demand-requests", NotificationDisplayType.DROPDOWN_NOTIFICATION,
                    NotificationTargetType.SPECIFIC_USERS, adminIds, null);
        } catch (RuntimeException e) {
            log.warn("Could not notify the administrators of on-demand request {}", event.requestId(), e);
        }
    }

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
