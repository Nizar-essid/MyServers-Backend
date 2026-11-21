package com.myservers.backend.users.services;

import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.users.entities.UserBalance;
import com.myservers.backend.users.repositories.UserBalanceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;

/**
 * Single entry point for every change to a customer's spendable balance.
 *
 * <p>Interim fix until the ledger redesign (plan, Phase 4). Two tables held a balance:
 * {@code users.balance} (spent by purchases and on-demand requests) and {@code user_balances.balance}
 * (used by admin top-ups). Top-ups computed from the second table and overwrote the first, which
 * silently refunded everything spent since the previous top-up. Now {@code users.balance} is the
 * source of truth, every change happens under a row lock, and {@code user_balances} is kept as a
 * mirror for the screens that still read it.</p>
 */
@Service
@RequiredArgsConstructor
public class WalletService {

    private final UserRepository userRepository;
    private final UserBalanceRepository userBalanceRepository;

    /** Locks the user's row for the rest of the current transaction and returns the managed entity. */
    @Transactional(propagation = Propagation.MANDATORY)
    public User lock(Integer userId) {
        return userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + userId));
    }

    /** Current spendable balance of a locked user. */
    public double balanceOf(User lockedUser) {
        return lockedUser.getBalance();
    }

    /**
     * Writes {@code newBalance} to the locked user and mirrors it.
     *
     * @param deposited amount to add to the mirror's "total deposited" counter (0 when not a deposit)
     * @param spent     amount to add to the mirror's "total spent" counter (negative for a refund)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UserBalance setBalance(User lockedUser, double newBalance, double deposited, double spent) {
        lockedUser.setBalance((float) newBalance);
        userRepository.save(lockedUser);

        UserBalance mirror = userBalanceRepository.findByUser(lockedUser).orElseGet(() -> UserBalance.builder()
                .user(lockedUser)
                .balance(0.0)
                .totalDeposited(0.0)
                .totalSpent(0.0)
                .isActive(true)
                .build());
        mirror.setBalance((double) lockedUser.getBalance());
        mirror.setTotalDeposited(nullToZero(mirror.getTotalDeposited()) + deposited);
        mirror.setTotalSpent(Math.max(0.0, nullToZero(mirror.getTotalSpent()) + spent));
        mirror.setLastUpdated(new Date());
        return userBalanceRepository.save(mirror);
    }

    /** Debits a locked user; throws {@link InsufficientBalanceException} when the balance is too low. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void debit(User lockedUser, double amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("Amount must be positive");
        }
        double current = balanceOf(lockedUser);
        if (current + 1e-6 < amount) {
            throw new InsufficientBalanceException(current, amount);
        }
        setBalance(lockedUser, current - amount, 0.0, amount);
    }

    /** Refunds a locked user. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void refund(User lockedUser, double amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("Amount must be positive");
        }
        setBalance(lockedUser, balanceOf(lockedUser) + amount, 0.0, -amount);
    }

    private static double nullToZero(Double value) {
        return value == null ? 0.0 : value;
    }

    public static class InsufficientBalanceException extends RuntimeException {
        public InsufficientBalanceException(double available, double required) {
            super(String.format("Insufficient balance. Required: %.2f DT, Available: %.2f DT", required, available));
        }
    }
}
