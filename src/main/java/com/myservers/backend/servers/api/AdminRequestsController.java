package com.myservers.backend.servers.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.myservers.backend.exceptions.ApiErrorException;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.servers.entities.OnDemandRequest;
import com.myservers.backend.servers.entities.RequestStatus;
import com.myservers.backend.servers.entities.SubscrptionState;
import com.myservers.backend.servers.repositories.OnDemandRequestRepository;
import com.myservers.backend.servers.repositories.SubscriptionRepository;
import com.myservers.backend.servers.services.OnDemandRequestService;
import com.myservers.backend.servers.services.SubscriptionService;
import com.myservers.backend.users.services.Money;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** On-demand requests and purchase cancellation for administrators (API v2). */
@RestController
@RequestMapping("/api/v1/servers/admin")
@PreAuthorize("hasAuthority('ADMIN')")
@RequiredArgsConstructor
public class AdminRequestsController {

    private final OnDemandRequestRepository onDemandRequestRepository;
    private final OnDemandRequestService onDemandRequestService;
    private final SubscriptionRepository subscriptionRepository;
    private final SubscriptionService subscriptionService;
    private final JwtService jwtService;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record OnDemandRow(Long id, String status, Integer customerId, String customerEmail, String customerName,
                              Long serverId, String serverName, String serverLogo, String macAddress, String deviceKey,
                              Integer durationMonths, BigDecimal price, BigDecimal priceAfterDiscount,
                              Date requestDate, Date processedDate, String adminNotes, String processedBy) {
    }

    public record Decision(String status, String notes) {
    }

    @GetMapping("/on-demand-requests")
    @Transactional(readOnly = true)
    public List<OnDemandRow> onDemandRequests(@RequestParam(required = false) String status) {
        List<OnDemandRequest> requests = status == null || status.isBlank()
                ? onDemandRequestRepository.findAll(Sort.by(Sort.Direction.DESC, "requestDate"))
                : onDemandRequestRepository.findByStatusOrderByRequestDateDesc(parseStatus(status));
        return requests.stream().map(AdminRequestsController::row).toList();
    }

    @PostMapping("/on-demand-requests/{id}/decision")
    @Transactional
    public OnDemandRow decide(@PathVariable Long id, @RequestBody Decision decision) {
        if (decision == null || decision.status() == null) {
            throw ApiErrorException.badRequest("INVALID_STATUS", "Status must be APPROVED or REJECTED");
        }
        return row(onDemandRequestService.decide(jwtService.getAdmin(), id, parseStatus(decision.status()), decision.notes()));
    }

    /** Cancels a purchase waiting for its e-mail confirmation; its reserved code goes back on sale. */
    @PostMapping("/purchases/{id}/cancel")
    public ResponseEntity<Void> cancelPurchase(@PathVariable Long id) {
        var purchase = subscriptionRepository.findById(id)
                .orElseThrow(() -> ApiErrorException.notFound("PURCHASE_NOT_FOUND", "Purchase not found"));
        if (purchase.getState() == SubscrptionState.CANCELED) {
            throw ApiErrorException.conflict("ALREADY_CANCELLED", "This purchase is already cancelled");
        }
        if (purchase.getState() == SubscrptionState.COMPLETED) {
            throw ApiErrorException.conflict("ALREADY_PAID", "A paid purchase cannot be cancelled");
        }
        subscriptionService.cancelSubscription(Math.toIntExact(id));
        return ResponseEntity.noContent().build();
    }

    static OnDemandRow row(OnDemandRequest r) {
        User u = r.getUser();
        String name = u == null ? null : ((u.getFirstname() == null ? "" : u.getFirstname()) + " "
                + (u.getLastname() == null ? "" : u.getLastname())).trim();
        return new OnDemandRow(r.getId(), r.getStatus() != null ? r.getStatus().name() : null,
                u != null ? u.getId() : null, u != null ? u.getEmail() : null, name == null || name.isEmpty() ? null : name,
                r.getServer() != null ? r.getServer().getId() : null, r.getServer() != null ? r.getServer().getName_serv() : null,
                r.getServer() != null ? r.getServer().getLogo() : null, r.getMacAddress(), r.getDeviceKey(),
                r.getDurationMonths(), Money.ofNullable(r.getPrice()), Money.ofNullable(r.getPriceAfterDiscount()),
                r.getRequestDate(), r.getProcessedDate(), r.getAdminNotes(),
                r.getProcessedBy() != null ? r.getProcessedBy().getEmail() : null);
    }

    private static RequestStatus parseStatus(String status) {
        try {
            return RequestStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiErrorException.badRequest("INVALID_STATUS", "Unknown status: " + status);
        }
    }
}
