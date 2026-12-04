package com.myservers.backend.notifications.services;

import com.myservers.backend.notifications.entities.Notification;
import com.myservers.backend.notifications.entities.NotificationRecipient;
import com.myservers.backend.notifications.repositories.NotificationRecipientRepository;
import com.myservers.backend.notifications.repositories.NotificationRepository;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.users.entities.UserGroupAssignment;
import com.myservers.backend.users.repositories.UserGroupAssignmentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Who a notification is for, and the recipient rows that deliver it. Users read their
 * notifications through these rows, so they must follow the target: the legacy code never
 * resolved group targets (group notifications reached nobody) and left the rows untouched
 * when an administrator changed the target.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationAudience {

    private final NotificationRepository notificationRepository;
    private final NotificationRecipientRepository recipientRepository;
    private final UserRepository userRepository;
    private final UserGroupAssignmentRepository assignmentRepository;

    /** Enabled accounts targeted by the notification, by id. */
    @Transactional(readOnly = true)
    public Map<Integer, User> resolve(Notification notification) {
        Map<Integer, User> users = new LinkedHashMap<>();
        if (notification.getTargetType() == null) {
            return users;
        }
        switch (notification.getTargetType()) {
            case ALL_USERS -> userRepository.findByState(true).forEach(u -> users.put(u.getId(), u));
            case SPECIFIC_USERS -> notification.getTargetUsers().stream().filter(User::isState).forEach(u -> users.put(u.getId(), u));
            case SPECIFIC_USER_GROUPS -> {
                for (Long groupId : notification.getTargetUserGroups()) {
                    for (UserGroupAssignment assignment : assignmentRepository.findActiveByGroupId(groupId)) {
                        User user = assignment.getUser();
                        if (user.isState()) {
                            users.put(user.getId(), user);
                        }
                    }
                }
            }
        }
        return users;
    }

    /**
     * Adds a row for each targeted account that has none and removes the rows of accounts no
     * longer targeted. Rows that stay keep their read and click state. Returns the recipient count.
     */
    @Transactional
    public int sync(Long notificationId) {
        Notification notification = notificationRepository.findById(notificationId).orElseThrow();
        Map<Integer, User> targets = resolve(notification);
        List<NotificationRecipient> stale = new ArrayList<>();
        for (NotificationRecipient recipient : recipientRepository.findByNotificationId(notificationId)) {
            if (targets.remove(recipient.getUser().getId()) == null) {
                stale.add(recipient);
            }
        }
        recipientRepository.deleteAll(stale);
        List<NotificationRecipient> added = targets.values().stream()
                .map(user -> NotificationRecipient.builder().notification(notification).user(user).build())
                .toList();
        recipientRepository.saveAll(added);
        log.info("Notification {} recipients: {} added, {} removed", notificationId, added.size(), stale.size());
        return recipientRepository.findByNotificationId(notificationId).size();
    }
}
