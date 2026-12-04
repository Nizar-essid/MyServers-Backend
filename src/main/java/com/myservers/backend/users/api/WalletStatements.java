package com.myservers.backend.users.api;

import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.servers.entities.OnDemandRequest;
import com.myservers.backend.servers.entities.Subscription;
import com.myservers.backend.servers.repositories.OnDemandRequestRepository;
import com.myservers.backend.servers.repositories.SubscriptionRepository;
import com.myservers.backend.users.entities.WalletEntry;
import com.myservers.backend.users.entities.WalletEntry.Kind;
import com.myservers.backend.users.entities.WalletEntry.Reference;
import com.myservers.backend.users.repositories.WalletEntryRepository;
import com.myservers.backend.users.services.Money;
import com.myservers.backend.users.services.WalletService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** Wallet statements (API v2): the entries of an account, newest first, with what they refer to. */
@Service
@RequiredArgsConstructor
public class WalletStatements {

    static final int MAX_PAGE_SIZE = 100;
    /** Descriptions an administrator wrote for their own records are not shown to customers. */
    private static final Set<Kind> PRIVATE_DESCRIPTIONS = Set.of(Kind.TOP_UP, Kind.ADJUSTMENT, Kind.CANCELLATION);

    private final WalletEntryRepository entryRepository;
    private final UserRepository userRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final OnDemandRequestRepository onDemandRequestRepository;
    private final WalletService walletService;

    /**
     * @param label what the entry is about, e.g. the server of a purchase
     * @param admin e-mail of the administrator who made the change (administrators only)
     */
    public record Line(Long id, Date createdAt, Kind kind, BigDecimal amount, BigDecimal balanceAfter, String description,
                       Reference referenceType, Long referenceId, String label, String admin) {
    }

    public record Statement(Integer userId, String email, BigDecimal balance, List<Line> entries, int page, int size, long total) {
    }

    /** The account's own statement. */
    @Transactional(readOnly = true)
    public Statement forCustomer(User user, int page, int size) {
        return statement(reload(user.getId()), page, size, false);
    }

    /** Any account's statement, with the administrators involved and their notes. */
    @Transactional(readOnly = true)
    public Statement forAdmin(Integer userId, int page, int size) {
        return statement(reload(userId), page, size, true);
    }

    @Transactional(readOnly = true)
    public List<WalletService.Mismatch> mismatches() {
        return walletService.mismatches();
    }

    private User reload(Integer userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found"));
    }

    private Statement statement(User user, int page, int size, boolean admin) {
        int safeSize = Math.max(1, Math.min(size, MAX_PAGE_SIZE));
        Page<WalletEntry> entries = entryRepository.findByUserIdOrderByIdDesc(user.getId(), PageRequest.of(Math.max(0, page), safeSize));
        Map<String, String> labels = labels(entries.getContent());
        List<Line> lines = entries.getContent().stream()
                .map(e -> new Line(e.getId(), e.getCreatedAt(), e.getKind(), e.getAmount(), e.getBalanceAfter(),
                        admin || !PRIVATE_DESCRIPTIONS.contains(e.getKind()) ? e.getDescription() : null,
                        e.getReferenceType(), e.getReferenceId(),
                        labels.get(e.getReferenceType() + ":" + e.getReferenceId()),
                        admin && e.getAdmin() != null ? e.getAdmin().getEmail() : null))
                .toList();
        BigDecimal balance = user.getBalance() == null ? Money.ZERO : user.getBalance();
        return new Statement(user.getId(), user.getEmail(), balance, lines, entries.getNumber(), entries.getSize(), entries.getTotalElements());
    }

    /** Server names of the purchases and on-demand requests on the page, by "TYPE:id". */
    private Map<String, String> labels(List<WalletEntry> entries) {
        Map<String, String> labels = new HashMap<>();
        List<Long> purchases = ids(entries, Reference.SUBSCRIPTION);
        for (Subscription s : subscriptionRepository.findAllById(purchases)) {
            if (s.getRelatedCode() != null && s.getRelatedCode().getOriginServer() != null) {
                labels.put(Reference.SUBSCRIPTION + ":" + s.getIdSubscription(), s.getRelatedCode().getOriginServer().getName_serv());
            }
        }
        List<Long> requests = ids(entries, Reference.ON_DEMAND_REQUEST);
        for (OnDemandRequest r : onDemandRequestRepository.findAllById(requests)) {
            if (r.getServer() != null) {
                labels.put(Reference.ON_DEMAND_REQUEST + ":" + r.getId(), r.getServer().getName_serv());
            }
        }
        return labels;
    }

    private static List<Long> ids(List<WalletEntry> entries, Reference type) {
        return entries.stream().filter(e -> e.getReferenceType() == type).map(WalletEntry::getReferenceId)
                .filter(Objects::nonNull).collect(Collectors.toSet()).stream().toList();
    }
}
