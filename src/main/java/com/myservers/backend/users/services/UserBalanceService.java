package com.myservers.backend.users.services;

import com.myservers.backend.users.entities.UserBalance;
import com.myservers.backend.users.services.WalletService.Movement;
import com.myservers.backend.users.repositories.UserBalanceRepository;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import java.util.Optional;

@Service
public class UserBalanceService {

    @Autowired
    private WalletService walletService;

    @Autowired
    private UserBalanceRepository userBalanceRepository;

    @Autowired
    private UserRepository userRepository;

    public List<UserBalance> getAllActiveBalances() {
        return userBalanceRepository.findAllActiveBalances();
    }

    public List<UserBalance> getUsersWithPositiveBalance() {
        return userBalanceRepository.findUsersWithPositiveBalance();
    }

    public Optional<UserBalance> getBalanceByUser(User user) {
        return userBalanceRepository.findByUser(user);
    }

    public Optional<UserBalance> getBalanceByUserId(Long userId) {
        return userBalanceRepository.findByUserId(userId);
    }

    public UserBalance createBalance(User user) {
        UserBalance balance = UserBalance.builder()
                .user(user)
                .balance(Money.of(user.getBalance()))
                .totalDeposited(Money.ZERO)
                .totalSpent(Money.ZERO)
                .lastUpdated(new Date())
                .isActive(true)
                .build();
        return userBalanceRepository.save(balance);
    }

    // add / deduct / update used to change only the user_balances mirror, so the customer's spendable
    // balance (users.balance) did not move. They now go through WalletService under a row lock and are
    // recorded in the wallet ledger as adjustments.

    @Transactional
    public UserBalance addBalance(Long userId, BigDecimal amount) {
        User user = walletService.lock(Math.toIntExact(userId));
        BigDecimal value = Money.of(amount);
        if (value.signum() > 0) {
            walletService.credit(user, value, Movement.adjustment(null));
        } else if (value.signum() < 0) {
            walletService.debit(user, value.negate(), Movement.adjustment(null));
        }
        return mirrorOf(user);
    }

    @Transactional
    public UserBalance deductBalance(Long userId, BigDecimal amount) {
        User user = walletService.lock(Math.toIntExact(userId));
        BigDecimal value = Money.of(amount);
        if (value.signum() <= 0) {
            throw new IllegalArgumentException("Amount must be positive");
        }
        if (walletService.balanceOf(user).compareTo(value) < 0) {
            throw new RuntimeException("Insufficient balance for user id: " + userId);
        }
        walletService.debit(user, value, Movement.adjustment(null));
        return mirrorOf(user);
    }

    @Transactional
    public UserBalance updateBalance(Long userId, BigDecimal newBalance) {
        User user = walletService.lock(Math.toIntExact(userId));
        BigDecimal value = Money.of(newBalance);
        if (value.signum() < 0) {
            throw new IllegalArgumentException("The balance cannot be negative");
        }
        walletService.setBalance(user, value, Movement.adjustment(null));
        return mirrorOf(user);
    }

    private UserBalance mirrorOf(User user) {
        return userBalanceRepository.findByUser(user).orElseGet(() -> createBalance(user));
    }

    public boolean hasSufficientBalance(Long userId, BigDecimal amount) {
        return getCurrentBalance(userId).compareTo(Money.of(amount)) >= 0;
    }

    /** The balance the customer actually spends (users.balance), not the legacy mirror. */
    public BigDecimal getCurrentBalance(Long userId) {
        return userRepository.findById(Math.toIntExact(userId)).map(user -> Money.of(user.getBalance())).orElse(Money.ZERO);
    }
}
