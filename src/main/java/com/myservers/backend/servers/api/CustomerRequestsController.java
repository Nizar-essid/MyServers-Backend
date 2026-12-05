package com.myservers.backend.servers.api;

import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.servers.api.CustomerOnDemandService.NewRequest;
import com.myservers.backend.servers.api.CustomerOnDemandService.OnDemandRow;
import com.myservers.backend.servers.services.CheckoutService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Customer API v2: on-demand requests and the purchase links of the confirmation e-mails
 * (replaces create_on_demand_request, get_my_on_demand_requests, cancel_on_demand_request,
 * getCodeShortDetails, verifyPurchaseValidity and payServerCodeByAccount).
 */
@RestController
@RequestMapping("/api/v1/servers/basic")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class CustomerRequestsController {

    public record Cancellation(String reason) {
    }

    public record LinkRequest(String code) {
    }

    private final CustomerOnDemandService onDemand;
    private final CheckoutService checkout;
    private final JwtService jwtService;

    @GetMapping("/on-demand-requests")
    public List<OnDemandRow> myRequests() {
        return onDemand.mine(jwtService.getUser());
    }

    @PostMapping("/on-demand-requests")
    @ResponseStatus(HttpStatus.CREATED)
    public OnDemandRow create(@RequestBody(required = false) NewRequest request) {
        return onDemand.create(jwtService.getUser(), request);
    }

    @PostMapping("/on-demand-requests/{id}/cancel")
    public OnDemandRow cancel(@PathVariable Long id, @RequestBody(required = false) Cancellation cancellation) {
        return onDemand.cancel(jwtService.getUser(), id, cancellation == null ? null : cancellation.reason());
    }

    /**
     * The purchase a confirmation link points to (code in the body: it is a bearer secret). Pay it with
     * {@code POST /purchases/{id}/pay}. Errors: LINK_EXPIRED (410), PURCHASE_NOT_FOUND (404).
     */
    @PostMapping("/purchase-links/resolve")
    public CustomerDtos.PurchaseLink resolve(@RequestBody(required = false) LinkRequest request) {
        return checkout.resolveLink(jwtService.getUser(), request == null ? null : request.code());
    }
}
