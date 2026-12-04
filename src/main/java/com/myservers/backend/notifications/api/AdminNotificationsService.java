package com.myservers.backend.notifications.api;

import com.myservers.backend.notifications.entities.Notification;
import com.myservers.backend.notifications.enums.NotificationDisplayType;
import com.myservers.backend.notifications.enums.NotificationTargetType;
import com.myservers.backend.notifications.enums.NotificationType;
import com.myservers.backend.notifications.repositories.NotificationRecipientRepository;
import com.myservers.backend.notifications.repositories.NotificationRepository;
import com.myservers.backend.notifications.services.NotificationAudience;
import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.users.entities.UserGroup;
import com.myservers.backend.users.repositories.UserGroupRepository;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Notification administration (API v2): validated input, delivery to the right accounts
 * (groups included) and read / click figures per notification.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminNotificationsService {

    static final int MAX_TITLE = 200;
    static final int MAX_CONTENT = 5000;
    static final int MAX_LINK = 500;
    static final int MAX_EXTEND_DAYS = 3650;
    /** Absolute http(s) URL or a path inside the app; anything else (javascript:, data:…) is refused. */
    private static final Pattern LINK = Pattern.compile("^(https?://[^\\s]+|/[^\\s]*|#/[^\\s]*)$", Pattern.CASE_INSENSITIVE);

    private final NotificationRepository notificationRepository;
    private final NotificationRecipientRepository recipientRepository;
    private final UserRepository userRepository;
    private final UserGroupRepository groupRepository;
    private final NotificationAudience audience;
    private final JwtService jwtService;

    public record AdminNotification(Long id, String title, String content, String link, NotificationDisplayType displayType,
                                    NotificationTargetType targetType, List<Integer> targetUserIds, List<Long> targetGroupIds,
                                    Date createdAt, Date expiresAt, boolean expired, long recipients, long read, long clicked) {
    }

    public record NotificationInput(String title, String content, String link, NotificationDisplayType displayType,
                                    NotificationTargetType targetType, List<Integer> targetUserIds, List<Long> targetGroupIds,
                                    Date expiresAt) {
    }

    @Transactional(readOnly = true)
    public List<AdminNotification> list(NotificationDisplayType displayType, boolean includeExpired) {
        Date now = new Date();
        Map<Long, long[]> stats = stats(now);
        return notificationRepository.findAll().stream()
                .filter(n -> displayType == null || n.getDisplayType() == displayType)
                .filter(n -> includeExpired || n.getExpiresAt().after(now))
                .sorted(Comparator.comparing(Notification::getCreatedAt).reversed())
                .map(n -> summary(n, stats, now))
                .toList();
    }

    @Transactional
    public AdminNotification create(NotificationInput input) {
        Notification notification = new Notification();
        notification.setType(NotificationType.MANUAL_NOTIFICATION);
        notification.setCreatedBy(currentAdmin());
        apply(notification, input, true);
        notification = notificationRepository.save(notification);
        audience.sync(notification.getId());
        log.info("Notification {} created", notification.getId());
        return one(notification.getId());
    }

    @Transactional
    public AdminNotification update(Long id, NotificationInput input) {
        Notification notification = find(id);
        apply(notification, input, false);
        notificationRepository.save(notification);
        audience.sync(id);
        return one(id);
    }

    /** Moves the expiry by {@code days}; an expired notification is extended from now. */
    @Transactional
    public AdminNotification extend(Long id, int days) {
        if (days == 0 || Math.abs(days) > MAX_EXTEND_DAYS) {
            throw new NotificationException(HttpStatus.BAD_REQUEST, "INVALID_DAYS", "Days must be between -3650 and 3650, not 0");
        }
        Notification notification = find(id);
        long now = System.currentTimeMillis();
        long base = notification.getExpiresAt().getTime();
        if (days > 0 && base < now) {
            base = now;
        }
        notification.setExpiresAt(new Date(base + days * 86_400_000L));
        notificationRepository.save(notification);
        return one(id);
    }

    @Transactional
    public void delete(Long id) {
        notificationRepository.delete(find(id));
        log.info("Notification {} deleted", id);
    }

    // ---- Helpers ---------------------------------------------------------------------------------

    private void apply(Notification n, NotificationInput input, boolean creating) {
        if (input == null) {
            throw new NotificationException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Missing body");
        }
        String title = trim(input.title());
        String content = trim(input.content());
        String link = trim(input.link());
        if (title == null) {
            throw new NotificationException(HttpStatus.BAD_REQUEST, "TITLE_REQUIRED", "A title is required");
        }
        if (content == null) {
            throw new NotificationException(HttpStatus.BAD_REQUEST, "CONTENT_REQUIRED", "A message is required");
        }
        if (title.length() > MAX_TITLE || content.length() > MAX_CONTENT || (link != null && link.length() > MAX_LINK)) {
            throw new NotificationException(HttpStatus.BAD_REQUEST, "TOO_LONG", "Title, message or link is too long");
        }
        if (link != null && !LINK.matcher(link).matches()) {
            throw new NotificationException(HttpStatus.BAD_REQUEST, "INVALID_LINK", "The link must start with http://, https:// or /");
        }
        if (input.displayType() == null || input.targetType() == null) {
            throw new NotificationException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Display type and target are required");
        }
        if (input.expiresAt() == null || (creating && !input.expiresAt().after(new Date()))) {
            throw new NotificationException(HttpStatus.BAD_REQUEST, "INVALID_EXPIRY", "The end date must be in the future");
        }
        Set<User> users = new HashSet<>();
        Set<Long> groups = new HashSet<>();
        if (input.targetType() == NotificationTargetType.SPECIFIC_USERS) {
            Set<Integer> ids = distinct(input.targetUserIds());
            if (ids.isEmpty()) {
                throw new NotificationException(HttpStatus.BAD_REQUEST, "NO_TARGET", "Choose at least one account");
            }
            users.addAll(userRepository.findAllById(ids));
            if (users.size() != ids.size()) {
                throw new NotificationException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "Account not found");
            }
        } else if (input.targetType() == NotificationTargetType.SPECIFIC_USER_GROUPS) {
            Set<Long> ids = distinct(input.targetGroupIds());
            if (ids.isEmpty()) {
                throw new NotificationException(HttpStatus.BAD_REQUEST, "NO_TARGET", "Choose at least one group");
            }
            List<UserGroup> found = groupRepository.findAllById(ids);
            if (found.size() != ids.size()) {
                throw new NotificationException(HttpStatus.NOT_FOUND, "GROUP_NOT_FOUND", "Group not found");
            }
            groups.addAll(ids);
        }
        n.setTitle(title);
        n.setContent(content);
        n.setLink(link);
        n.setDisplayType(input.displayType());
        n.setTargetType(input.targetType());
        n.setExpiresAt(input.expiresAt());
        n.setTargetUsers(users);
        n.setTargetUserGroups(groups);
        if (n.getCreatedAt() == null) {
            n.setCreatedAt(new Date());
        }
    }

    private AdminNotification one(Long id) {
        Date now = new Date();
        return summary(find(id), stats(now), now);
    }

    private AdminNotification summary(Notification n, Map<Long, long[]> stats, Date now) {
        long[] s = stats.getOrDefault(n.getId(), new long[3]);
        return new AdminNotification(n.getId(), n.getTitle(), n.getContent(), n.getLink(), n.getDisplayType(), n.getTargetType(),
                n.getTargetUsers().stream().map(User::getId).sorted().toList(),
                n.getTargetUserGroups().stream().sorted().toList(),
                n.getCreatedAt(), n.getExpiresAt(), !n.getExpiresAt().after(now), s[0], s[1], s[2]);
    }

    /**
     * {recipients, read, clicked} per notification. A running notification counts the accounts it
     * is aimed at now (they receive it when they next open the app); an ended one counts the
     * accounts that received it.
     */
    private Map<Long, long[]> stats(Date now) {
        Map<Long, long[]> stats = new HashMap<>();
        for (Object[] row : recipientRepository.recipientStats()) {
            stats.put(((Number) row[0]).longValue(), new long[]{number(row[1]), number(row[2]), number(row[3])});
        }
        for (Long id : notificationRepository.findRunningIdsAll(now)) {
            stats.put(id, new long[3]);
        }
        stats.putAll(audience.runningFigures(now));
        return stats;
    }

    private static long number(Object value) {
        return value == null ? 0 : ((Number) value).longValue();
    }

    private static <T> Set<T> distinct(List<T> values) {
        return values == null ? Set.of() : values.stream().filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static String trim(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private Notification find(Long id) {
        return notificationRepository.findById(id)
                .orElseThrow(() -> new NotificationException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Notification not found"));
    }

    private Admin currentAdmin() {
        try {
            return jwtService.getAdmin();
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Getter
    public static class NotificationException extends RuntimeException {
        private final HttpStatus status;
        private final String code;

        public NotificationException(HttpStatus status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
    }
}
