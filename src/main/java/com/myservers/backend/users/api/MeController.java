package com.myservers.backend.users.api;

import com.myservers.backend.exceptions.ApiErrorException;
import com.myservers.backend.notifications.live.LiveUpdates;
import com.myservers.backend.notifications.entities.Notification;
import com.myservers.backend.notifications.entities.NotificationRecipient;
import com.myservers.backend.notifications.enums.NotificationDisplayType;
import com.myservers.backend.notifications.repositories.NotificationRecipientRepository;
import com.myservers.backend.notifications.services.NotificationAudience;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.servers.services.DiscountsService;
import com.myservers.backend.servers.services.ServerAccessService;
import com.myservers.backend.shop.services.ShopAccessService;
import com.myservers.backend.users.services.Money;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;

/**
 * The signed-in account (API v2): profile with what it may use, and its notifications. Replaces
 * users/basic/get_user_details, servers/basic/check-access, shop/check-access, auth/isMfaEnabled and
 * notifications/user/*.
 */
@RestController
@RequestMapping("/api/v1/me")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class MeController {

    private static final int MAX_NOTIFICATIONS = 50;

    public record Access(boolean servers, boolean shop) {
    }

    /** {@code onboarded}: false until the account has seen the welcome guide once. */
    public record Profile(Integer id, String firstname, String lastname, String email, String telephone, String role,
                          BigDecimal balance, BigDecimal discountPercentage, boolean twoFactor, Access access,
                          boolean onboarded) {
    }

    public record NotificationRow(Long id, String title, String content, String type, String link, Date createdAt,
                                  boolean read) {
    }

    public record Notifications(List<NotificationRow> items, long unread) {
    }

    private final JwtService jwtService;
    private final ServerAccessService serverAccess;
    private final ShopAccessService shopAccess;
    private final DiscountsService discounts;
    private final NotificationAudience audience;
    private final NotificationRecipientRepository recipients;
    private final LiveUpdates live;
    private final UserRepository users;

    @GetMapping
    public Profile profile() {
        User user = jwtService.getUser();
        BigDecimal discount = discounts.computeDefaultGroupDiscount(user.getId()).filter(d -> d.signum() > 0).orElse(null);
        return new Profile(user.getId(), user.getFirstname(), user.getLastname(), user.getEmail(),
                user.getTelephone() > 0 ? String.valueOf(user.getTelephone()) : null,
                user.getRole() != null ? user.getRole().name() : null, Money.of(user.getBalance()), discount,
                user.isMfaEnabled(), new Access(serverAccess.hasServerAccess(user), shopAccess.hasShopAccess(user)),
                user.getOnboardedAt() != null);
    }

    /** The welcome guide was seen, finished or skipped: it is not shown again. Repeating the call changes nothing. */
    @PostMapping("/onboarding")
    @Transactional
    public ResponseEntity<Void> onboarded() {
        users.findById(jwtService.getUser().getId()).ifPresent(user -> {
            if (user.getOnboardedAt() == null) {
                user.setOnboardedAt(new Date());
                users.save(user);
            }
        });
        return ResponseEntity.noContent().build();
    }

    /**
     * The bell ({@code kind=dropdown}, with the unread count) or the notices shown once after sign-in
     * ({@code kind=login}, unread only). Expired notifications are left out of both, and of the count.
     */
    @GetMapping("/notifications")
    public Notifications notifications(@RequestParam(defaultValue = "dropdown") String kind) {
        User user = jwtService.getUser();
        // Adds the account to notifications sent to its groups or to everyone since the last visit.
        audience.deliverTo(user.getId());
        boolean login = "login".equalsIgnoreCase(kind);
        NotificationDisplayType type = login ? NotificationDisplayType.LOGIN_NOTIFICATION : NotificationDisplayType.DROPDOWN_NOTIFICATION;
        List<NotificationRow> items = recipients.findByUserIdAndDisplayType(user.getId(), type).stream()
                .filter(r -> !login || !r.isRead())
                .limit(MAX_NOTIFICATIONS)
                .map(MeController::notificationRow)
                .toList();
        return new Notifications(items, login ? items.size() : recipients.countUnreadShown(user.getId(), type));
    }

    /**
     * Live updates for this account (server-sent events): {@code notifications} when the bell changed,
     * {@code balance} when the balance moved. No data travels on the stream; it closes after 15 minutes
     * and the app reconnects with a fresh token. Read with fetch (an EventSource cannot send the token).
     */
    @GetMapping(path = "/notifications/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> stream() {
        SseEmitter emitter = live.open(jwtService.getUser().getId());
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-cache, no-transform")
                // nginx: pass each event through at once instead of buffering the response.
                .header("X-Accel-Buffering", "no")
                .body(emitter);
    }

    @PostMapping("/notifications/{id}/read")
    @Transactional
    public ResponseEntity<Void> read(@PathVariable Long id) {
        NotificationRecipient recipient = own(id);
        if (!recipient.isRead()) {
            recipient.setRead(true);
            recipient.setReadAt(new Date());
            recipients.save(recipient);
        }
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/notifications/read-all")
    @Transactional
    public ResponseEntity<Void> readAll() {
        recipients.markAllAsRead(jwtService.getUser().getId(), new Date());
        return ResponseEntity.noContent().build();
    }

    /** Records that the notification's own link was followed (the client no longer says which link). */
    @PostMapping("/notifications/{id}/click")
    @Transactional
    public ResponseEntity<Void> click(@PathVariable Long id) {
        NotificationRecipient recipient = own(id);
        Date now = new Date();
        recipient.setClickedAt(now);
        recipient.setClickedLink(recipient.getNotification().getLink());
        if (!recipient.isRead()) {
            recipient.setRead(true);
            recipient.setReadAt(now);
        }
        recipients.save(recipient);
        return ResponseEntity.noContent().build();
    }

    private NotificationRecipient own(Long notificationId) {
        return recipients.findByUserIdAndNotificationId(jwtService.getUser().getId(), notificationId)
                .orElseThrow(() -> ApiErrorException.notFound("NOTIFICATION_NOT_FOUND", "Notification not found"));
    }

    static NotificationRow notificationRow(NotificationRecipient r) {
        Notification n = r.getNotification();
        return new NotificationRow(n.getId(), n.getTitle(), n.getContent(), n.getType() != null ? n.getType().name() : null,
                n.getLink(), n.getCreatedAt(), r.isRead());
    }
}
