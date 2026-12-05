package com.myservers.backend.users.services;

import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.users.entities.BalanceChangeHistory;
import com.myservers.backend.users.entities.UserBalance;
import com.myservers.backend.users.entities.WalletEntry;
import com.myservers.backend.users.entities.WalletEntry.Kind;
import com.myservers.backend.users.entities.WalletEntry.Reference;
import com.myservers.backend.users.repositories.UserBalanceRepository;
import com.myservers.backend.users.repositories.WalletEntryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;

/**
 * Single entry point for every change to a customer's balance.
 *
 * <p>Every change writes a {@link WalletEntry} (what moved, why, what it refers to, who did it) and
 * updates {@code users.balance}, which is always the sum of the account's entries. Amounts are exact
 * (3 decimals). Changes happen under a row lock on the account, taken with {@link #lock}.</p>
 *
 * <p>{@code user_balances} is still kept as a mirror for the legacy balance screens.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WalletService {

    private final UserRepository userRepository;
    private final UserBalanceRepository userBalanceRepository;
    private final WalletEntryRepository entryRepository;

    /**
     * Why a balance changes and what it refers to. The description is free text from a person (an
     * administrator's note, a customer's reason); the kind says the rest, in the reader's language.
     */
    public record Movement(Kind kind, Reference reference, Long referenceId, String description, Admin admin) {

        public static Movement purchase(Long subscriptionId) {
            return new Movement(Kind.PURCHASE, Reference.SUBSCRIPTION, subscriptionId, null, null);
        }

        public static Movement onDemand(Long requestId) {
            return new Movement(Kind.ON_DEMAND, Reference.ON_DEMAND_REQUEST, requestId, null, null);
        }

        public static Movement onDemandRefund(Long requestId, String reason, Admin admin) {
            return new Movement(Kind.REFUND, Reference.ON_DEMAND_REQUEST, requestId, reason, admin);
        }

        /** A top-up (positive addition) or an adjustment (balance set, or reduced). */
        public static Movement balanceChange(BalanceChangeHistory change) {
            boolean topUp = change.getChangeType() == BalanceChangeHistory.ChangeType.ADD && change.getAmount() > 0;
            return new Movement(topUp ? Kind.TOP_UP : Kind.ADJUSTMENT, Reference.BALANCE_CHANGE, change.getId(),
                    change.getDescription(), change.getAdmin());
        }

        public static Movement balanceChangeCancelled(BalanceChangeHistory change, String reason) {
            return new Movement(Kind.CANCELLATION, Reference.BALANCE_CHANGE, change.getId(), reason, null);
        }

        public static Movement adjustment(String description) {
            return new Movement(Kind.ADJUSTMENT, null, null, description, null);
        }
    }

    /** An account whose balance is not the sum of its entries. */
    public record Mismatch(Integer userId, String email, BigDecimal balance, BigDecimal entries) {
    }

    /** Locks the user's row for the rest of the current transaction and returns the managed entity. */
    @Transactional(propagation = Propagation.MANDATORY)
    public User lock(Integer userId) {
        return userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + userId));
    }

    /** Current balance of a locked user. */
    public BigDecimal balanceOf(User lockedUser) {
        return lockedUser.getBalance() == null ? Money.ZERO : lockedUser.getBalance();
    }

    /** Adds a positive amount. */
    @Transactional(propagation = Propagation.MANDATORY)
    public WalletEntry credit(User lockedUser, BigDecimal amount, Movement movement) {
        requirePositive(amount);
        return apply(lockedUser, amount, movement);
    }

    /** Takes a positive amount; throws {@link InsufficientBalanceException} when the balance is too low. */
    @Transactional(propagation = Propagation.MANDATORY)
    public WalletEntry debit(User lockedUser, BigDecimal amount, Movement movement) {
        requirePositive(amount);
        BigDecimal current = balanceOf(lockedUser);
        if (current.compareTo(amount) < 0) {
            throw new InsufficientBalanceException(current, amount);
        }
        return apply(lockedUser, amount.negate(), movement);
    }

    /**
     * Sets the balance to {@code newBalance}, recording the difference. A negative result is allowed
     * (callers decide); no entry is written when nothing changes.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public WalletEntry setBalance(User lockedUser, BigDecimal newBalance, Movement movement) {
        BigDecimal delta = Money.of(newBalance).subtract(balanceOf(lockedUser));
        return delta.signum() == 0 ? null : apply(lockedUser, delta, movement);
    }

    /** Accounts whose balance differs from the sum of their entries (should always be empty). */
    @Transactional(readOnly = true)
    public List<Mismatch> mismatches() {
        return entryRepository.findMismatches().stream()
                .map(row -> new Mismatch((Integer) row[0], (String) row[1], Money.of((Number) row[2]), Money.of((Number) row[3])))
                .toList();
    }

    private WalletEntry apply(User lockedUser, BigDecimal delta, Movement movement) {
        BigDecimal change = Money.of(delta);
        BigDecimal balance = balanceOf(lockedUser).add(change);
        lockedUser.setBalance(balance);
        userRepository.save(lockedUser);
        mirror(lockedUser, change, movement.kind());
        WalletEntry entry = entryRepository.save(WalletEntry.builder()
                .user(lockedUser)
                .amount(change)
                .balanceAfter(balance)
                .kind(movement.kind())
                .referenceType(movement.reference())
                .referenceId(movement.referenceId())
                .description(truncate(movement.description()))
                .admin(movement.admin())
                .createdAt(new Date())
                .build());
        log.info("Wallet of account {}: {} {} (balance {})", lockedUser.getId(), movement.kind(), change, balance);
        return entry;
    }

    /** Keeps the legacy {@code user_balances} row in step (balance, total deposited, total spent). */
    private void mirror(User lockedUser, BigDecimal change, Kind kind) {
        UserBalance mirror = userBalanceRepository.findByUser(lockedUser).orElseGet(() -> UserBalance.builder()
                .user(lockedUser)
                .balance(0.0)
                .totalDeposited(0.0)
                .totalSpent(0.0)
                .isActive(true)
                .build());
        double amount = change.doubleValue();
        mirror.setBalance(lockedUser.getBalance().doubleValue());
        switch (kind) {
            case TOP_UP, CANCELLATION -> mirror.setTotalDeposited(Math.max(0.0, nullToZero(mirror.getTotalDeposited()) + amount));
            case PURCHASE, ON_DEMAND, REFUND -> mirror.setTotalSpent(Math.max(0.0, nullToZero(mirror.getTotalSpent()) - amount));
            default -> {
            }
        }
        mirror.setLastUpdated(new Date());
        userBalanceRepository.save(mirror);
    }

    private static void requirePositive(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("Amount must be positive");
        }
    }

    private static String truncate(String text) {
        return text == null || text.length() <= 500 ? text : text.substring(0, 500);
    }

    private static double nullToZero(Double value) {
        return value == null ? 0.0 : value;
    }

    public static class InsufficientBalanceException extends RuntimeException {
        public InsufficientBalanceException(BigDecimal available, BigDecimal required) {
            super(String.format("Insufficient balance. Required: %s DT, Available: %s DT", required.toPlainString(), available.toPlainString()));
        }
    }
}
