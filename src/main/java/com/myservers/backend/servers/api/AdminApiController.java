package com.myservers.backend.servers.api;

import java.math.BigDecimal;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.myservers.backend.security.encryption_decryption.CodeCipher;
import com.myservers.backend.servers.entities.Code;
import com.myservers.backend.servers.entities.Server;
import com.myservers.backend.servers.entities.Subscription;
import com.myservers.backend.servers.repositories.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.stream.StreamSupport;
import com.myservers.backend.users.services.Money;

/** Administration API v2: dashboard figures and purchase records. */
@RestController
@RequestMapping("/api/v1/servers/admin")
@PreAuthorize("hasAuthority('ADMIN')")
@RequiredArgsConstructor
public class AdminApiController {

    private final AdminDashboardService dashboardService;
    private final SubscriptionRepository subscriptionRepository;
    private final CodeCipher codeCipher;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AdminPurchase(Long id, String state, Integer customerId, String customerEmail, String customerName,
                                Long serverId, String serverName, Integer durationMonths, BigDecimal price, BigDecimal originalPrice,
                                BigDecimal discountPercentage, BigDecimal cost, Date createdAt, Date updatedAt) {
    }

    @GetMapping("/dashboard")
    public AdminDashboardService.Dashboard dashboard(@RequestParam(defaultValue = "30") int days) {
        return dashboardService.build(days);
    }

    /** Only the work queues: the administration polls this for the counters in its menu. */
    @GetMapping("/dashboard/queues")
    public AdminDashboardService.Queues queues() {
        return dashboardService.queues();
    }

    @GetMapping("/purchases")
    @Transactional(readOnly = true)
    public List<AdminPurchase> purchases() {
        return StreamSupport.stream(subscriptionRepository.findAll().spliterator(), false)
                .sorted(Comparator.comparing(Subscription::getDate_creation, Comparator.nullsLast(Comparator.reverseOrder())))
                .map(AdminApiController::toAdminPurchase)
                .toList();
    }

    /** Support: lets an administrator read the code of a paid purchase. */
    @GetMapping("/purchases/{id}/code")
    @Transactional(readOnly = true)
    public ResponseEntity<CustomerDtos.RevealedCode> code(@PathVariable Long id) {
        Subscription subscription = subscriptionRepository.findById(id).orElse(null);
        if (subscription == null || subscription.getRelatedCode() == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        String stored = subscription.getRelatedCode().getCode_value();
        String plain;
        try {
            plain = codeCipher.decrypt(stored);
        } catch (CodeCipher.CodeDecryptionException e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(new CustomerDtos.RevealedCode(id, plain));
    }

    private static AdminPurchase toAdminPurchase(Subscription s) {
        Code code = s.getRelatedCode();
        Server server = code != null ? code.getOriginServer() : null;
        BigDecimal original = code != null ? code.getPrice() : null;
        BigDecimal paid = s.getPriceAfterDiscount() != null ? s.getPriceAfterDiscount() : Money.of(original);
        var purchaser = s.getPurchaser();
        return new AdminPurchase(
                s.getIdSubscription(),
                s.getState() != null ? s.getState().name() : null,
                purchaser != null ? purchaser.getId() : null,
                purchaser != null ? purchaser.getEmail() : null,
                purchaser != null ? (String.valueOf(purchaser.getFirstname()) + " " + String.valueOf(purchaser.getLastname())).replace("null", "").trim() : null,
                server != null ? server.getId() : null,
                server != null ? server.getName_serv() : null,
                code != null ? code.getSubscriptionDuration() : null,
                paid,
                original,
                s.getDiscountPercentage(),
                code != null ? code.getCost() : null,
                s.getDate_creation(),
                s.getDateLatestUpdate());
    }
}
