package com.myservers.backend.users.services;

import com.myservers.backend.users.entities.UserBalance;
import com.myservers.backend.users.repositories.UserBalanceRepository;
import com.myservers.backend.security.auth.entities.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
    // balance (users.balance) did not move. They now go through WalletService under a row lock.

    @Transactional
    public UserBalance addBalance(Long userId, Double amount) {
        User user = walletService.lock(Math.toIntExact(userId));
        return walletService.setBalance(user, walletService.balanceOf(user) + amount, amount, 0.0);
    }

    @Transactional
    public UserBalance deductBalance(Long userId, Double amount) {
        User user = walletService.lock(Math.toIntExact(userId));
        double current = walletService.balanceOf(user);
        if (current + 1e-6 < amount) {
            throw new RuntimeException("Insufficient balance for user id: " + userId);
        }
        return walletService.setBalance(user, current - amount, 0.0, amount);
    }

    @Transactional
    public UserBalance updateBalance(Long userId, Double newBalance) {
        User user = walletService.lock(Math.toIntExact(userId));
        return walletService.setBalance(user, newBalance, 0.0, 0.0);
    }

    public boolean hasSufficientBalance(Long userId, Double amount) {
        Optional<UserBalance> balanceOpt = userBalanceRepository.findByUserId(userId);
        return balanceOpt.map(balance -> balance.getBalance() >= amount).orElse(false);
    }

    public Double getCurrentBalance(Long userId) {
        Optional<UserBalance> balanceOpt = userBalanceRepository.findByUserId(userId);
        return balanceOpt.map(UserBalance::getBalance).orElse(0.0);
    }
}
