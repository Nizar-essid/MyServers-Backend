package com.myservers.backend.servers.api;

import com.myservers.backend.exceptions.ApiErrorException;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.services.AttemptLimiter;
import com.myservers.backend.servers.entities.OnDemandRequest;
import com.myservers.backend.servers.entities.RequestStatus;
import com.myservers.backend.servers.entities.Server;
import com.myservers.backend.servers.entities.ServerType;
import com.myservers.backend.servers.repositories.OnDemandRequestRepository;
import com.myservers.backend.servers.repositories.ServerRepository;
import com.myservers.backend.servers.services.DiscountsService;
import com.myservers.backend.servers.services.ServerAccessRestrictionService;
import com.myservers.backend.servers.services.ServerAccessService;
import com.myservers.backend.users.services.Money;
import com.myservers.backend.users.services.WalletService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * On-demand servers for customers (API v2). Compared with the legacy endpoints:
 * <ul>
 *   <li>the duration is the server's own (it was taken from the request, so twelve months could be
 *       requested at the price of one);</li>
 *   <li>servers hidden from the customer's groups can no longer be requested, nor inactive ones;</li>
 *   <li>MAC address and device key are checked and normalised;</li>
 *   <li>administrators are notified after commit, and errors are real HTTP statuses.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CustomerOnDemandService {

    private static final Pattern MAC = Pattern.compile("^([0-9A-F]{2}[:-]){5}[0-9A-F]{2}$");
    private static final int MAX_DEVICE_KEY = 120;
    private static final int MAX_REASON = 500;

    public record OnDemandRow(Long id, Long serverId, String serverName, String serverLogo, String macAddress,
                              String deviceKey, BigDecimal price, BigDecimal priceAfterDiscount, Integer durationMonths,
                              String status, Date requestDate, Date processedDate, String adminNotes) {
    }

    public record NewRequest(Long serverId, String macAddress, String deviceKey) {
    }

    /** Delivered to the administrators after commit (servers.services.OnDemandNotificationListener). */
    public record OnDemandRequestedEvent(Long requestId, String customerEmail, String serverName, int durationMonths,
                                         boolean cancelled) {
    }

    private final OnDemandRequestRepository requests;
    private final ServerRepository servers;
    private final WalletService wallet;
    private final DiscountsService discounts;
    private final ServerAccessService serverAccess;
    private final ServerAccessRestrictionService restrictions;
    private final AttemptLimiter limiter;
    private final ApplicationEventPublisher events;

    @Transactional(readOnly = true)
    public List<OnDemandRow> mine(User user) {
        requireAccess(user);
        return requests.findByUser_IdOrderByRequestDateDesc(user.getId().longValue()).stream().map(CustomerOnDemandService::row).toList();
    }

    @Transactional
    public OnDemandRow create(User user, NewRequest input) {
        requireAccess(user);
        if (input == null || input.serverId() == null) {
            throw ApiErrorException.badRequest("INVALID_REQUEST", "serverId, macAddress and deviceKey are required");
        }
        String mac = normaliseMac(input.macAddress());
        String deviceKey = input.deviceKey() == null ? "" : input.deviceKey().trim();
        if (deviceKey.isEmpty() || deviceKey.length() > MAX_DEVICE_KEY || deviceKey.chars().anyMatch(Character::isISOControl)) {
            throw ApiErrorException.badRequest("INVALID_DEVICE_KEY", "The device key is not valid");
        }
        Server server = servers.findById(input.serverId())
                .filter(s -> restrictions.hasServerAccessForUser(user, s.getId()))
                .orElseThrow(() -> ApiErrorException.notFound("SERVER_NOT_FOUND", "Server not found"));
        if (server.getServerType() != ServerType.ONDEMAND) {
            throw ApiErrorException.badRequest("NOT_ON_DEMAND", "This server is sold with codes");
        }
        if (!server.isState() || Boolean.FALSE.equals(server.getActive())) {
            throw ApiErrorException.conflict("SERVER_INACTIVE", "This server is not available at the moment");
        }
        BigDecimal basePrice = server.getPrice();
        if (basePrice == null || basePrice.signum() <= 0) {
            throw ApiErrorException.conflict("PRICE_NOT_SET", "This server has no price yet");
        }
        if (!limiter.tryAcquire("on-demand:" + user.getId(), 10, Duration.ofHours(1))) {
            throw new ApiErrorException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS", "Too many requests, try again later");
        }

        User locked = wallet.lock(user.getId());
        // Checked under the account lock: two quick clicks cannot create the same request twice.
        if (requests.existsByServerIdAndMacAddress(server.getId(), mac)) {
            throw ApiErrorException.conflict("MAC_IN_USE", "This MAC address already has a request for this server");
        }
        BigDecimal discount = discounts.bestDiscount(user.getId(), server.getId());
        BigDecimal discounted = discount.signum() > 0 ? Money.discounted(basePrice, discount) : null;
        BigDecimal toPay = Money.of(discounted != null ? discounted : basePrice);
        if (wallet.balanceOf(locked).compareTo(toPay) < 0) {
            throw ApiErrorException.badRequest("INSUFFICIENT_BALANCE", "Insufficient balance");
        }
        int months = server.getDuration_months() != null && server.getDuration_months() > 0 ? server.getDuration_months() : 1;
        OnDemandRequest request = requests.save(new OnDemandRequest(locked, server, mac, deviceKey, basePrice, discounted, months));
        if (toPay.signum() > 0) {
            wallet.debit(locked, toPay, WalletService.Movement.onDemand(request.getId()));
        }
        events.publishEvent(new OnDemandRequestedEvent(request.getId(), user.getEmail(), server.getName_serv(), months, false));
        log.info("On-demand request {} created by account {}", request.getId(), user.getId());
        return row(request);
    }

    /** Cancels a pending request and refunds what was paid. */
    @Transactional
    public OnDemandRow cancel(User user, Long requestId, String reason) {
        requireAccess(user);
        String why = reason == null ? "" : reason.trim();
        if (why.isEmpty()) {
            throw ApiErrorException.badRequest("REASON_REQUIRED", "A reason is required");
        }
        if (why.length() > MAX_REASON) {
            throw ApiErrorException.badRequest("TOO_LONG", "The reason is too long");
        }
        OnDemandRequest request = requests.findByIdForUpdate(requestId)
                .filter(r -> r.getUser() != null && Objects.equals(r.getUser().getId(), user.getId()))
                .orElseThrow(() -> ApiErrorException.notFound("REQUEST_NOT_FOUND", "Request not found"));
        if (request.getStatus() != RequestStatus.PENDING) {
            throw ApiErrorException.conflict("NOT_PENDING", "Only pending requests can be cancelled");
        }
        BigDecimal refund = Money.of(request.getPriceAfterDiscount() != null ? request.getPriceAfterDiscount() : request.getPrice());
        if (refund.signum() > 0) {
            wallet.credit(wallet.lock(user.getId()), refund, WalletService.Movement.onDemandRefund(request.getId(), why, null));
        }
        request.setStatus(RequestStatus.CANCELLED);
        request.setAdminNotes("Cancelled by user: " + why);
        request.setProcessedDate(new Date());
        requests.save(request);
        events.publishEvent(new OnDemandRequestedEvent(request.getId(), user.getEmail(),
                request.getServer() != null ? request.getServer().getName_serv() : "", request.getDurationMonths() == null ? 0 : request.getDurationMonths(), true));
        return row(request);
    }

    private void requireAccess(User user) {
        if (!serverAccess.hasServerAccess(user)) {
            throw new ApiErrorException(HttpStatus.FORBIDDEN, "NO_SERVER_ACCESS", "Server access denied");
        }
    }

    static String normaliseMac(String value) {
        String mac = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        if (!MAC.matcher(mac).matches()) {
            throw ApiErrorException.badRequest("INVALID_MAC", "The MAC address must look like 00:1A:2B:3C:4D:5E");
        }
        return mac.replace('-', ':');
    }

    static OnDemandRow row(OnDemandRequest r) {
        Server server = r.getServer();
        return new OnDemandRow(r.getId(), server != null ? server.getId() : null, server != null ? server.getName_serv() : null,
                server != null ? server.getLogo() : null, r.getMacAddress(), r.getDeviceKey(), Money.of(r.getPrice()),
                r.getPriceAfterDiscount() != null ? Money.of(r.getPriceAfterDiscount()) : null, r.getDurationMonths(),
                r.getStatus() != null ? r.getStatus().name() : null, r.getRequestDate(), r.getProcessedDate(), r.getAdminNotes());
    }
}
