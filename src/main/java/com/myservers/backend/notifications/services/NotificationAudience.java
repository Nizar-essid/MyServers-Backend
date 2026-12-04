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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.myservers.backend.notifications.enums.NotificationTargetType.ALL_USERS;
import static com.myservers.backend.notifications.enums.NotificationTargetType.SPECIFIC_USERS;
import static com.myservers.backend.notifications.enums.NotificationTargetType.SPECIFIC_USER_GROUPS;

/**
 * Who a notification is for, and the recipient rows that deliver it.
 * <p>
 * A notification is for its target as it is now: every enabled account, the chosen accounts, or
 * the active members of the chosen groups. Recipient rows hold each account's read and click
 * state. They are written when the notification is saved ({@link #sync}) and brought up to date
 * whenever an account loads its notifications ({@link #deliverTo}), so an account created,
 * enabled or added to a group later receives the notifications still running, and a member
 * removed from a group stops seeing its notifications.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationAudience {

    private final NotificationRepository notificationRepository;
    private final NotificationRecipientRepository recipientRepository;
    private final UserRepository userRepository;
    private final UserGroupAssignmentRepository assignmentRepository;
    private final PlatformTransactionManager transactionManager;

    /** One lock per account (striped): the bell and the unread count load at the same time. */
    private final Object[] stripes = newStripes(64);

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

    /**
     * Brings the account's rows in line with the notifications running now: a row for each one
     * aimed at the account, none for the others. Ended notifications are left as they are (they
     * are the account's history). Never throws: on failure the account sees the rows it had.
     */
    public void deliverTo(Integer userId) {
        if (userId == null) {
            return;
        }
        synchronized (stripes[Math.floorMod(userId, stripes.length)]) {
            try {
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> reconcile(userId));
            } catch (RuntimeException e) {
                log.warn("Could not update the notifications of account {}: {}", userId, e.getMessage());
            }
        }
    }

    private void reconcile(Integer userId) {
        User user = userRepository.findById(userId).orElse(null);
        if (user == null || !user.isState()) {
            return;
        }
        Date now = new Date();
        Set<Long> targeted = runningFor(userId, now);
        List<NotificationRecipient> stale = new ArrayList<>();
        for (NotificationRecipient row : recipientRepository.findRunningByUserId(userId, now)) {
            // A second row for the same notification is stale too.
            if (!targeted.remove(row.getNotification().getId())) {
                stale.add(row);
            }
        }
        recipientRepository.deleteAll(stale);
        List<NotificationRecipient> added = targeted.stream()
                .map(id -> NotificationRecipient.builder().notification(notificationRepository.getReferenceById(id)).user(user).build())
                .toList();
        recipientRepository.saveAll(added);
        if (!added.isEmpty() || !stale.isEmpty()) {
            log.info("Account {} notifications: {} delivered, {} withdrawn", userId, added.size(), stale.size());
        }
    }

    /** Ids of the running notifications aimed at the account now. */
    private Set<Long> runningFor(Integer userId, Date now) {
        Set<Long> ids = new HashSet<>(notificationRepository.findRunningIdsByTargetType(ALL_USERS, now));
        ids.addAll(notificationRepository.findRunningIdsForUser(SPECIFIC_USERS, userId, now));
        List<Long> groupIds = assignmentRepository.findActiveByUserId(userId).stream()
                .map(assignment -> assignment.getUserGroup().getId())
                .toList();
        if (!groupIds.isEmpty()) {
            ids.addAll(notificationRepository.findRunningIdsForGroups(SPECIFIC_USER_GROUPS, groupIds, now));
        }
        return ids;
    }

    /**
     * For each running notification: {audience now, read by it, link opened by it}. The audience
     * includes accounts that have not opened the app since they joined it.
     */
    @Transactional(readOnly = true)
    public Map<Long, long[]> runningFigures(Date now) {
        Map<Long, long[]> figures = new HashMap<>();
        long enabled = userRepository.countByState(true);
        for (Long id : notificationRepository.findRunningIdsByTargetType(ALL_USERS, now)) {
            figures.put(id, new long[]{enabled, 0, 0});
        }
        for (Object[] row : notificationRepository.countRunningTargetUsers(SPECIFIC_USERS, now)) {
            figures.put(number(row[0]), new long[]{number(row[1]), 0, 0});
        }
        for (Object[] row : notificationRepository.countRunningGroupAudience(SPECIFIC_USER_GROUPS, now)) {
            figures.put(number(row[0]), new long[]{number(row[1]), 0, 0});
        }
        for (Object[] row : recipientRepository.runningAudienceStats(ALL_USERS, SPECIFIC_USERS, SPECIFIC_USER_GROUPS, now)) {
            long[] f = figures.get(number(row[0]));
            if (f != null) {
                f[1] = number(row[1]);
                f[2] = number(row[2]);
            }
        }
        return figures;
    }

    private static long number(Object value) {
        return value == null ? 0 : ((Number) value).longValue();
    }

    private static Object[] newStripes(int count) {
        Object[] locks = new Object[count];
        for (int i = 0; i < count; i++) {
            locks[i] = new Object();
        }
        return locks;
    }
}
