package com.myservers.backend.servers.services;

import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.encryption_decryption.CodeCipher;
import com.myservers.backend.servers.api.CodeStockRow;
import com.myservers.backend.servers.api.CustomerDtos;
import com.myservers.backend.servers.entities.Code;
import com.myservers.backend.servers.entities.CodeState;
import com.myservers.backend.servers.entities.Server;
import com.myservers.backend.servers.entities.ServerType;
import com.myservers.backend.servers.entities.Subscription;
import com.myservers.backend.servers.entities.SubscrptionState;
import com.myservers.backend.servers.repositories.CodeRepository;
import com.myservers.backend.servers.repositories.ServerRepository;
import com.myservers.backend.servers.repositories.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import com.myservers.backend.users.services.Money;
import java.math.BigDecimal;

/**
 * Customer catalog and checkout (API v2).
 *
 * <ul>
 *   <li>Prices and discounts are computed here, never trusted from the client.</li>
 *   <li>Checkout reserves an available code and pays it in one transaction: either the customer
 *       gets the code and is charged once, or nothing happens.</li>
 *   <li>Codes are decrypted server-side for their owner only, so the frontend needs no key.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CheckoutService {

    private final ServerRepository serverRepository;
    private final CodeRepository codeRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final UserRepository userRepository;
    private final CodesService codesService;
    private final DiscountsService discountsService;
    private final ServerAccessService serverAccessService;
    private final ServerAccessRestrictionService serverAccessRestrictionService;
    private final VerificationCodeService verificationCodeService;
    private final org.springframework.context.ApplicationEventPublisher events;
    private final CodeCipher codeCipher;

    // ------------------------------------------------------------------------------------------
    // Catalog
    // ------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public CustomerDtos.Catalog catalog(User user) {
        requireServerAccess(user);
        Map<Long, List<CodeStockRow>> stock = codeRepository.stockSummary().stream()
                .collect(Collectors.groupingBy(CodeStockRow::serverId));
        BigDecimal defaultDiscount = discountsService.computeDefaultGroupDiscount(user.getId()).filter(d -> d.signum() > 0).orElse(null);

        List<CustomerDtos.CatalogServer> servers = new ArrayList<>();
        for (Server server : serverRepository.findAll()) {
            if (!serverAccessRestrictionService.hasServerAccessForUser(user, server.getId())) {
                continue;
            }
            BigDecimal discount = discountFor(user, server.getId());
            boolean onDemand = server.getServerType() == ServerType.ONDEMAND;
            servers.add(new CustomerDtos.CatalogServer(
                    server.getId(),
                    server.getName_serv(),
                    server.getLogo(),
                    server.getDescription(),
                    onDemand ? "ONDEMAND" : "CODE_BASED",
                    server.isState() && !Boolean.FALSE.equals(server.getActive()),
                    server.getCategory() != null ? server.getCategory().getId() : null,
                    server.getCategory() != null ? server.getCategory().getName() : null,
                    onDemand ? server.getPrice() : null,
                    onDemand && server.getPrice() != null ? Money.discounted(server.getPrice(), discount) : null,
                    onDemand ? server.getDuration_months() : null,
                    onDemand ? null : offers(stock.getOrDefault(server.getId(), List.of()), discount)));
        }
        servers.sort(Comparator.comparing(CustomerDtos.CatalogServer::name, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)));
        return new CustomerDtos.Catalog(defaultDiscount, servers);
    }

    private List<CustomerDtos.Offer> offers(List<CodeStockRow> rows, BigDecimal discount) {
        Map<String, long[]> available = new LinkedHashMap<>();
        Map<String, CodeStockRow> keys = new LinkedHashMap<>();
        for (CodeStockRow row : rows) {
            if (row.price() == null || row.durationMonths() == null) {
                continue;
            }
            String key = row.durationMonths() + "|" + Money.of(row.price()).toPlainString();
            keys.putIfAbsent(key, row);
            available.computeIfAbsent(key, k -> new long[1])[0] += row.state() == CodeState.AVAILABLE ? row.count() : 0;
        }
        boolean anyInStock = available.values().stream().anyMatch(count -> count[0] > 0);
        return keys.entrySet().stream()
                // When something is in stock, hide stale price points that only exist on sold codes.
                .filter(entry -> !anyInStock || available.get(entry.getKey())[0] > 0)
                .map(entry -> {
                    CodeStockRow row = entry.getValue();
                    BigDecimal price = Money.of(row.price());
                    boolean discounted = discount.signum() > 0;
                    return new CustomerDtos.Offer(row.durationMonths(), price,
                            discounted ? Money.discounted(price, discount) : null,
                            discounted ? discount : null,
                            available.get(entry.getKey())[0]);
                })
                .sorted(Comparator.comparingInt(CustomerDtos.Offer::durationMonths).thenComparing(CustomerDtos.Offer::price))
                .toList();
    }

    // ------------------------------------------------------------------------------------------
    // Purchases
    // ------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<CustomerDtos.Purchase> purchases(User user) {
        return subscriptionRepository.findByPurchaser_IdAndStateIn(user.getId(),
                        List.of(SubscrptionState.COMPLETED, SubscrptionState.INPROCESS, SubscrptionState.CANCELED))
                .stream()
                .sorted(Comparator.comparing(Subscription::getDate_creation, Comparator.nullsLast(Comparator.reverseOrder())))
                .map(this::toPurchase)
                .toList();
    }

    /** Reserves an available code and pays it from the balance, atomically. */
    @Transactional
    public CustomerDtos.CheckoutResult checkout(User user, CustomerDtos.CheckoutRequest request) {
        if (request == null || request.serverId() == null || request.durationMonths() == null || request.price() == null) {
            throw new CustomerApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "serverId, durationMonths and price are required");
        }
        requireServerAccess(user);
        Server server = serverRepository.findById(request.serverId())
                .filter(s -> serverAccessRestrictionService.hasServerAccessForUser(user, s.getId()))
                .orElseThrow(() -> new CustomerApiException(HttpStatus.NOT_FOUND, "SERVER_NOT_FOUND", "Server not found"));
        if (server.getServerType() == ServerType.ONDEMAND) {
            throw new CustomerApiException(HttpStatus.BAD_REQUEST, "ON_DEMAND_SERVER", "This server is sold on demand");
        }

        Code code = codesService.reserveAvailableCode(server.getId(), request.durationMonths(), request.price())
                .orElseThrow(() -> new CustomerApiException(HttpStatus.CONFLICT, "OUT_OF_STOCK", "No code available for this offer"));

        BigDecimal basePrice = code.getPrice() != null ? code.getPrice() : Money.of(request.price());
        BigDecimal discount = discountFor(user, server.getId());
        boolean discounted = discount.signum() > 0;
        Subscription subscription = subscriptionRepository.save(Subscription.builder()
                .date_creation(new Date())
                .dateLatestUpdate(new Date())
                .state(SubscrptionState.INPROCESS)
                .relatedCode(code)
                .purchaser(user)
                .verificationCode(verificationCodeService.generateToken(code.getId()))
                .priceAfterDiscount(discounted ? Money.discounted(basePrice, discount) : null)
                .discountPercentage(discounted ? discount : null)
                .build());

        BigDecimal paid = pay(user, subscription.getIdSubscription());
        return new CustomerDtos.CheckoutResult(subscription.getIdSubscription(), paid, currentBalance(user));
    }

    /** Pays a purchase started with the e-mail confirmation flow. */
    @Transactional
    public CustomerDtos.CheckoutResult payPending(User user, Long purchaseId) {
        BigDecimal paid = pay(user, purchaseId);
        return new CustomerDtos.CheckoutResult(purchaseId, paid, currentBalance(user));
    }

    @Transactional(readOnly = true)
    public CustomerDtos.RevealedCode revealCode(User user, Long purchaseId) {
        Subscription subscription = ownedPurchase(user, purchaseId);
        if (subscription.getState() != SubscrptionState.COMPLETED) {
            throw new CustomerApiException(HttpStatus.CONFLICT, "NOT_PAID", "This purchase is not paid");
        }
        String stored = subscription.getRelatedCode().getCode_value();
        try {
            return new CustomerDtos.RevealedCode(purchaseId, codeCipher.decrypt(stored));
        } catch (CodeCipher.CodeDecryptionException e) {
            log.error("Cannot decrypt the code of purchase {}: {}", purchaseId, e.getMessage());
            throw new CustomerApiException(HttpStatus.INTERNAL_SERVER_ERROR, "DECRYPTION_FAILED", "The code cannot be displayed. Contact support.");
        }
    }

    /**
     * The purchase of a confirmation link (legacy e-mail flow), if it belongs to the customer. A paid
     * purchase is still shown as paid after the link expired; an unpaid one is not.
     */
    @Transactional(readOnly = true)
    public CustomerDtos.PurchaseLink resolveLink(User user, String code) {
        String token = code == null ? "" : code.trim();
        if (token.isEmpty() || token.length() > 2048) {
            throw new com.myservers.backend.exceptions.ApiErrorException(HttpStatus.GONE, "LINK_EXPIRED", "This link has expired");
        }
        Subscription subscription = subscriptionRepository
                .findByVerificationCodeAndPurchaser_IdAndState(token, user.getId(), SubscrptionState.COMPLETED)
                .or(() -> subscriptionRepository.findByVerificationCodeAndPurchaser_IdAndState(token, user.getId(), SubscrptionState.INPROCESS))
                .orElseThrow(() -> com.myservers.backend.exceptions.ApiErrorException.notFound("PURCHASE_NOT_FOUND", "Purchase not found"));
        if (subscription.getState() == SubscrptionState.INPROCESS && linkExpired(token)) {
            throw new com.myservers.backend.exceptions.ApiErrorException(HttpStatus.GONE, "LINK_EXPIRED", "This link has expired");
        }
        CustomerDtos.Purchase purchase = toPurchase(subscription);
        return new CustomerDtos.PurchaseLink(purchase.id(), purchase.state(), purchase.serverName(), purchase.serverLogo(),
                purchase.durationMonths(), purchase.price());
    }

    private boolean linkExpired(String token) {
        try {
            return verificationCodeService.isTokenExpired(token);
        } catch (RuntimeException e) {
            return true;
        }
    }

    // ------------------------------------------------------------------------------------------

    private BigDecimal pay(User user, Long purchaseId) {
        ownedPurchase(user, purchaseId);
        try {
            BigDecimal paid = codesService.payCode(user.getId(), purchaseId);
            notifyPurchase(user, purchaseId, paid);
            return paid;
        } catch (CodesService.PurchaseAlreadyCompletedException e) {
            throw new CustomerApiException(HttpStatus.CONFLICT, "ALREADY_PAID", "This purchase is already paid");
        } catch (CodesService.CodeNoLongerAvailableException e) {
            throw new CustomerApiException(HttpStatus.CONFLICT, "CODE_UNAVAILABLE", "This code is no longer available");
        } catch (com.myservers.backend.users.services.WalletService.InsufficientBalanceException e) {
            throw new CustomerApiException(HttpStatus.BAD_REQUEST, "INSUFFICIENT_BALANCE", e.getMessage());
        }
    }

    private Subscription ownedPurchase(User user, Long purchaseId) {
        return subscriptionRepository.findById(purchaseId)
                .filter(s -> s.getPurchaser() != null && Objects.equals(s.getPurchaser().getId(), user.getId()))
                .orElseThrow(() -> new CustomerApiException(HttpStatus.NOT_FOUND, "PURCHASE_NOT_FOUND", "Purchase not found"));
    }

    private void requireServerAccess(User user) {
        if (!serverAccessService.hasServerAccess(user)) {
            throw new CustomerApiException(HttpStatus.FORBIDDEN, "NO_SERVER_ACCESS", "Server access denied");
        }
    }

    /** The best discount the customer has on this server: per-server (own or group) or group-wide. */
    private BigDecimal discountFor(User user, Long serverId) {
        return discountsService.bestDiscount(user.getId(), serverId);
    }

    private BigDecimal currentBalance(User user) {
        return userRepository.findById(user.getId()).map(u -> Money.of(u.getBalance())).orElse(Money.ZERO);
    }

    private CustomerDtos.Purchase toPurchase(Subscription s) {
        Code code = s.getRelatedCode();
        Server server = code != null ? code.getOriginServer() : null;
        BigDecimal original = code != null ? code.getPrice() : null;
        BigDecimal paid = s.getPriceAfterDiscount() != null ? s.getPriceAfterDiscount() : Money.of(original);
        return new CustomerDtos.Purchase(
                s.getIdSubscription(),
                s.getState() != null ? s.getState().name() : null,
                server != null ? server.getId() : null,
                server != null ? server.getName_serv() : null,
                server != null ? server.getLogo() : null,
                code != null ? code.getSubscriptionDuration() : null,
                paid,
                original,
                s.getDiscountPercentage(),
                s.getDate_creation(),
                s.getDateLatestUpdate());
    }

    private void notifyPurchase(User user, Long purchaseId, BigDecimal amount) {
        // Delivered after commit by PurchaseNotificationListener, in its own transaction: a notification
        // problem can neither block nor roll back a payment.
        events.publishEvent(new PurchaseCompletedEvent(user.getId(), user.getEmail(), purchaseId, amount));
    }

    /** Error with an HTTP status and a stable machine-readable code. */
    public static class CustomerApiException extends RuntimeException {
        private final HttpStatus status;
        private final String code;

        public CustomerApiException(HttpStatus status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }

        public HttpStatus getStatus() {
            return status;
        }

        public String getCode() {
            return code;
        }
    }
}
