package com.myservers.backend.users.services;

import com.myservers.backend.users.entities.UserBalance;
import com.myservers.backend.users.services.WalletService.Movement;
import com.myservers.backend.users.repositories.UserBalanceRepository;
import com.myservers.backend.security.auth.entities.User;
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
                .balance(0.0)
                .totalDeposited(0.0)
                .totalSpent(0.0)
                .lastUpdated(new Date())
                .isActive(true)
                .build();
        return userBalanceRepository.save(balance);
    }

    // add / deduct / update used to change only the user_balances mirror, so the customer's spendable
    // balance (users.balance) did not move. They now go through WalletService under a row lock and are
    // recorded in the wallet ledger as adjustments.

    @Transactional
    public UserBalance addBalance(Long userId, Double amount) {
        User user = walletService.lock(Math.toIntExact(userId));
        BigDecimal value = Money.of(amount);
        if (value.signum() > 0) {
            walletService.credit(user, value, Movement.adjustment("Ajout (écran des soldes)"));
        } else if (value.signum() < 0) {
            walletService.debit(user, value.negate(), Movement.adjustment("Retrait (écran des soldes)"));
        }
        return mirrorOf(user);
    }

    @Transactional
    public UserBalance deductBalance(Long userId, Double amount) {
        User user = walletService.lock(Math.toIntExact(userId));
        BigDecimal value = Money.of(amount);
        if (value.signum() <= 0) {
            throw new IllegalArgumentException("Amount must be positive");
        }
        if (walletService.balanceOf(user).compareTo(value) < 0) {
            throw new RuntimeException("Insufficient balance for user id: " + userId);
        }
        walletService.debit(user, value, Movement.adjustment("Retrait (écran des soldes)"));
        return mirrorOf(user);
    }

    @Transactional
    public UserBalance updateBalance(Long userId, Double newBalance) {
        User user = walletService.lock(Math.toIntExact(userId));
        BigDecimal value = Money.of(newBalance);
        if (value.signum() < 0) {
            throw new IllegalArgumentException("The balance cannot be negative");
        }
        walletService.setBalance(user, value, Movement.adjustment("Solde défini (écran des soldes)"));
        return mirrorOf(user);
    }

    private UserBalance mirrorOf(User user) {
        return userBalanceRepository.findByUser(user).orElseGet(() -> createBalance(user));
    }

    public boolean hasSufficientBalance(Long userId, Double amount) {
        return getCurrentBalance(userId) >= amount;
    }

    /** The balance the customer actually spends (users.balance), not the legacy mirror. */
    public Double getCurrentBalance(Long userId) {
        Optional<UserBalance> balanceOpt = userBalanceRepository.findByUserId(userId);
        return balanceOpt.map(balance -> balance.getUser().getBalance().doubleValue()).orElse(0.0);
    }
}
