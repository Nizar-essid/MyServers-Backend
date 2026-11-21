package com.myservers.backend.users.services;

import com.myservers.backend.users.entities.BalanceChangeHistory;
import com.myservers.backend.users.entities.UserBalance;
import com.myservers.backend.users.repositories.BalanceChangeHistoryRepository;
import com.myservers.backend.users.repositories.UserBalanceRepository;
import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.entities.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;

@Service
public class BalanceChangeHistoryService {

    @Autowired
    private WalletService walletService;

    @Autowired
    private BalanceChangeHistoryRepository balanceChangeHistoryRepository;

    @Autowired
    private UserBalanceRepository userBalanceRepository;

    @Autowired
    private com.myservers.backend.security.auth.repositories.UserRepository userRepository;

    public List<BalanceChangeHistory> getAllActiveHistory() {
        return balanceChangeHistoryRepository.findAll().stream()
                .sorted((a, b) -> b.getChangeDate().compareTo(a.getChangeDate()))
                .toList();
    }

    public Page<BalanceChangeHistory> getAllActiveHistoryPaginated(Pageable pageable) {
        return balanceChangeHistoryRepository.findAllOrderByChangeDateDesc(pageable);
    }

    public List<BalanceChangeHistory> getHistoryByUser(User user) {
        return balanceChangeHistoryRepository.findByUserAndIsActiveOrderByChangeDateDesc(user, true);
    }

    public List<BalanceChangeHistory> getHistoryByUserId(Integer userId) {
        return balanceChangeHistoryRepository.findByUserIdOrderByChangeDateDesc(userId);
    }

    public List<BalanceChangeHistory> getHistoryByAdmin(Admin admin) {
        return balanceChangeHistoryRepository.findByAdminIdOrderByChangeDateDesc(admin.getId());
    }

    public List<BalanceChangeHistory> getHistoryByPaymentStatus(BalanceChangeHistory.PaymentStatus paymentStatus) {
        return balanceChangeHistoryRepository.findByPaymentStatusOrderByChangeDateDesc(paymentStatus);
    }

    public List<BalanceChangeHistory> getHistoryByChangeType(BalanceChangeHistory.ChangeType changeType) {
        return balanceChangeHistoryRepository.findByChangeTypeOrderByChangeDateDesc(changeType);
    }

    public List<BalanceChangeHistory> getHistoryByDateRange(Date startDate, Date endDate) {
        return balanceChangeHistoryRepository.findByChangeDateBetweenOrderByChangeDateDesc(startDate, endDate);
    }

    public List<BalanceChangeHistory> searchHistoryByUser(String searchTerm) {
        return balanceChangeHistoryRepository.findByUserEmailOrNameContainingOrderByChangeDateDesc(searchTerm);
    }

    /**
     * Applies an admin (or system) balance change.
     *
     * <p>The previous balance is read from {@code users.balance}, the balance customers actually spend,
     * under a row lock. It used to be read from {@code user_balances}, which purchases never update, so
     * every top-up refunded what had been spent since the previous one.</p>
     */
    @Transactional
    public BalanceChangeHistory createBalanceChange(
            User user,
            Admin admin,
            Double amount,
            BalanceChangeHistory.ChangeType changeType,
            BalanceChangeHistory.PaymentStatus paymentStatus,
            String description
    ) {
        if (amount == null || amount.isNaN() || amount.isInfinite()) {
            throw new IllegalArgumentException("Invalid amount");
        }
        User lockedUser = walletService.lock(user.getId());
        double previousBalance = walletService.balanceOf(lockedUser);
        double newBalance = changeType == BalanceChangeHistory.ChangeType.SET ? amount : previousBalance + amount;
        if (newBalance < 0) {
            throw new IllegalArgumentException("The resulting balance cannot be negative");
        }
        double deposited = changeType == BalanceChangeHistory.ChangeType.ADD ? amount : 0.0;
        walletService.setBalance(lockedUser, newBalance, deposited, 0.0);

        BalanceChangeHistory history = BalanceChangeHistory.builder()
                .user(lockedUser)
                .admin(admin) // null for system-generated entries
                .amount(amount)
                .previousBalance(previousBalance)
                .newBalance(newBalance)
                .changeType(changeType)
                .paymentStatus(paymentStatus)
                .description(description)
                .changeDate(new Date())
                .isActive(true)
                .build();

        return balanceChangeHistoryRepository.save(history);
    }

    public BalanceChangeHistory updatePaymentStatus(Long historyId, BalanceChangeHistory.PaymentStatus newStatus) {
        Optional<BalanceChangeHistory> historyOpt = balanceChangeHistoryRepository.findById(historyId);
        if (historyOpt.isPresent()) {
            BalanceChangeHistory history = historyOpt.get();
            history.setPaymentStatus(newStatus);
            return balanceChangeHistoryRepository.save(history);
        }
        throw new RuntimeException("Balance change history not found with id: " + historyId);
    }

    @Transactional
    public BalanceChangeHistory cancelHistory(Long historyId, String cancellationReason) {
        Optional<BalanceChangeHistory> historyOpt = balanceChangeHistoryRepository.findById(historyId);
        if (historyOpt.isPresent()) {
            BalanceChangeHistory history = historyOpt.get();

            // Check if the payment is already paid - cannot cancel paid payments
            if (history.getPaymentStatus() == BalanceChangeHistory.PaymentStatus.PAID) {
                throw new RuntimeException("Cannot cancel a payment that is already paid");
            }

            // Check if already cancelled
            if (history.getPaymentStatus() == BalanceChangeHistory.PaymentStatus.CANCELLED) {
                throw new RuntimeException("Payment is already cancelled");
            }

            // Validate cancellation reason
            if (cancellationReason == null || cancellationReason.trim().isEmpty()) {
                throw new RuntimeException("Cancellation reason is required");
            }

            // Revert the balance change on the authoritative balance, under a row lock
            User user = walletService.lock(history.getUser().getId());
            double currentBalance = walletService.balanceOf(user);
            double amountToRevert = history.getAmount();
            double revertedBalance = history.getChangeType() == BalanceChangeHistory.ChangeType.SET
                    ? history.getPreviousBalance()
                    : currentBalance - amountToRevert;
            // A negative result is allowed: it records a debt when an unpaid top-up was already spent.
            double depositedDelta = history.getChangeType() == BalanceChangeHistory.ChangeType.ADD ? -amountToRevert : 0.0;
            walletService.setBalance(user, revertedBalance, depositedDelta, 0.0);

            // Update history with cancellation
            history.setPaymentStatus(BalanceChangeHistory.PaymentStatus.CANCELLED);
            history.setCancellationReason(cancellationReason);
            history.setIsActive(false);

            return balanceChangeHistoryRepository.save(history);
        }
        throw new RuntimeException("Balance change history not found with id: " + historyId);
    }

    public Long getUnpaidChangesCount() {
        return balanceChangeHistoryRepository.countUnpaidChanges();
    }

    public Long getPaidChangesCount() {
        return balanceChangeHistoryRepository.countPaidChanges();
    }

    public Double getUnpaidAmountsSum() {
        return balanceChangeHistoryRepository.sumUnpaidAmounts() != null ?
               balanceChangeHistoryRepository.sumUnpaidAmounts() : 0.0;
    }

    public Double getPaidAmountsSum() {
        return balanceChangeHistoryRepository.sumPaidAmounts() != null ?
               balanceChangeHistoryRepository.sumPaidAmounts() : 0.0;
    }

    /**
     * Get balance changes aggregated by month for the current year
     * Returns a list of cumulative balance changes for each month
     */
    public List<Double> getBalanceChangesByMonth() {
        List<Double> result = new ArrayList<>();
        LocalDate now = LocalDate.now();
        int year = now.getYear();

        for (int month = 1; month <= now.getMonthValue(); month++) {
            LocalDate startOfMonth = LocalDate.of(year, month, 1);
            LocalDate endOfMonth = LocalDate.of(year, month, YearMonth.of(year, month).lengthOfMonth());

            Date startDate = Date.from(startOfMonth.atStartOfDay(ZoneId.systemDefault()).toInstant());
            Date endDate = Date.from(endOfMonth.atTime(23, 59, 59).atZone(ZoneId.systemDefault()).toInstant());

            Double monthlyChange = balanceChangeHistoryRepository.sumBalanceChangesByDateRange(startDate, endDate);
            result.add(monthlyChange != null ? monthlyChange : 0.0);
        }

        // Make it cumulative
        double cumulative = 0.0;
        for (int i = 0; i < result.size(); i++) {
            cumulative += result.get(i);
            result.set(i, cumulative);
        }

        return result;
    }

    /**
     * Get balance changes aggregated by year
     * Returns a list of balance changes for each year
     */
    public List<Double> getBalanceChangesByYear(int startYear, int endYear) {
        List<Double> result = new ArrayList<>();

        for (int year = startYear; year <= endYear; year++) {
            LocalDate startOfYear = LocalDate.of(year, 1, 1);
            LocalDate endOfYear = LocalDate.of(year, 12, 31);

            Date startDate = Date.from(startOfYear.atStartOfDay(ZoneId.systemDefault()).toInstant());
            Date endDate = Date.from(endOfYear.atTime(23, 59, 59).atZone(ZoneId.systemDefault()).toInstant());

            Double yearlyChange = balanceChangeHistoryRepository.sumBalanceChangesByDateRange(startDate, endDate);
            result.add(yearlyChange != null ? yearlyChange : 0.0);
        }

        return result;
    }
}
