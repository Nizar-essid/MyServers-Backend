package com.myservers.backend.notifications.live;

import com.myservers.backend.notifications.entities.NotificationRecipient;
import com.myservers.backend.users.entities.WalletEntry;
import jakarta.persistence.PostPersist;
import jakarta.persistence.PostRemove;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Turns the rows that matter to an open app into live updates, whatever code wrote them: a notification
 * delivered to or withdrawn from an account, and every movement of a balance (top-ups, purchases,
 * refunds). Registered on those entities with {@code @EntityListeners}; Hibernate takes it from Spring.
 */
@Component
@RequiredArgsConstructor
public class LiveUpdateListener {

    private final LiveUpdates live;

    @PostPersist
    @PostRemove
    void changed(Object entity) {
        if (entity instanceof NotificationRecipient recipient && recipient.getUser() != null) {
            live.changed(recipient.getUser().getId(), LiveUpdates.Topic.NOTIFICATIONS);
        } else if (entity instanceof WalletEntry entry && entry.getUser() != null) {
            live.changed(entry.getUser().getId(), LiveUpdates.Topic.BALANCE);
        }
    }
}
