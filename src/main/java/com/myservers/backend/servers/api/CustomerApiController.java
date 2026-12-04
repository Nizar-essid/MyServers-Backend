package com.myservers.backend.servers.api;

import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.servers.services.CheckoutService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Customer API v2: catalog and purchases. Uses real HTTP status codes and
 * `{ "code", "message" }` error bodies (the legacy endpoints answer 200 with a status field).
 */
@RestController
@RequestMapping("/api/v1/servers/basic")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class CustomerApiController {

    private final CheckoutService checkoutService;
    private final JwtService jwtService;
    private final com.myservers.backend.users.api.WalletStatements walletStatements;

    /** The customer's balance and its movements, newest first. */
    @GetMapping("/wallet")
    public com.myservers.backend.users.api.WalletStatements.Statement wallet(
            @org.springframework.web.bind.annotation.RequestParam(name = "page", defaultValue = "0") int page,
            @org.springframework.web.bind.annotation.RequestParam(name = "size", defaultValue = "20") int size) {
        return walletStatements.forCustomer(jwtService.getUser(), page, size);
    }

    @GetMapping("/catalog")
    public CustomerDtos.Catalog catalog() {
        return checkoutService.catalog(jwtService.getUser());
    }

    @GetMapping("/purchases")
    public List<CustomerDtos.Purchase> purchases() {
        return checkoutService.purchases(jwtService.getUser());
    }

    /** One-step checkout: reserve an available code and pay it from the balance. */
    @PostMapping("/purchases")
    public CustomerDtos.CheckoutResult checkout(@RequestBody CustomerDtos.CheckoutRequest request) {
        return checkoutService.checkout(jwtService.getUser(), request);
    }

    @PostMapping("/purchases/{id}/pay")
    public CustomerDtos.CheckoutResult pay(@PathVariable Long id) {
        return checkoutService.payPending(jwtService.getUser(), id);
    }

    @GetMapping("/purchases/{id}/code")
    public ResponseEntity<CustomerDtos.RevealedCode> code(@PathVariable Long id) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(checkoutService.revealCode(jwtService.getUser(), id));
    }

    @ExceptionHandler(CheckoutService.CustomerApiException.class)
    public ResponseEntity<CustomerDtos.ApiError> handle(CheckoutService.CustomerApiException e) {
        return ResponseEntity.status(e.getStatus()).body(new CustomerDtos.ApiError(e.getCode(), e.getMessage()));
    }
}
