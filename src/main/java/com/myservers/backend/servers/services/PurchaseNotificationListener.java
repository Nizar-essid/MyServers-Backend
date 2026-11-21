package com.myservers.backend.servers.services;

import com.myservers.backend.notifications.enums.NotificationDisplayType;
import com.myservers.backend.notifications.enums.NotificationTargetType;
import com.myservers.backend.notifications.enums.NotificationType;
import com.myservers.backend.notifications.services.NotificationService;
import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.servers.repositories.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;

/** Notifies the buyer and the administrators once a purchase is committed. */
@Slf4j
@Component
@RequiredArgsConstructor
public class PurchaseNotificationListener {

    private final NotificationService notificationService;
    private final SubscriptionRepository subscriptionRepository;
    private final UserRepository userRepository;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onPurchaseCompleted(PurchaseCompletedEvent event) {
        try {
            var subscription = subscriptionRepository.findById(event.purchaseId()).orElseThrow();
            var code = subscription.getRelatedCode();
            notificationService.createAutomaticNotification(
                    "Achat confirmé",
                    String.format("Votre achat a été confirmé. Un montant de %.2f DT a été déduit de votre solde.", event.amount()),
                    NotificationType.CODE_PURCHASED, "/client/purchases",
                    NotificationDisplayType.DROPDOWN_NOTIFICATION, NotificationTargetType.SPECIFIC_USERS,
                    List.of(event.userId()), null);
            List<Integer> adminIds = userRepository.findByRoleAndState(Role.ADMIN, true).stream().map(User::getId).toList();
            if (!adminIds.isEmpty()) {
                notificationService.createAutomaticNotification(
                        "Code acheté",
                        String.format("L'utilisateur %s a acheté un code sur le serveur %s (%d mois). Montant: %.2f DT.",
                                event.userEmail(), code.getOriginServer().getName_serv(), code.getSubscriptionDuration(), event.amount()),
                        NotificationType.CODE_PURCHASED, "/admin/purchases",
                        NotificationDisplayType.DROPDOWN_NOTIFICATION, NotificationTargetType.SPECIFIC_USERS,
                        adminIds, null);
            }
        } catch (RuntimeException e) {
            log.warn("Purchase notifications failed for purchase {}: {}", event.purchaseId(), e.getMessage());
        }
    }
}
