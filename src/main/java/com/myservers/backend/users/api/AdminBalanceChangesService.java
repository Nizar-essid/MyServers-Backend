package com.myservers.backend.users.api;

import com.myservers.backend.exceptions.ApiErrorException;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.users.api.UserDtos.BalanceChangeRow;
import com.myservers.backend.users.api.UserDtos.BalanceChangeTotals;
import com.myservers.backend.users.api.UserDtos.NewBalanceChange;
import com.myservers.backend.users.api.UserDtos.PageOf;
import com.myservers.backend.users.entities.BalanceChangeHistory;
import com.myservers.backend.users.entities.BalanceChangeHistory.ChangeType;
import com.myservers.backend.users.entities.BalanceChangeHistory.PaymentStatus;
import com.myservers.backend.users.repositories.BalanceChangeHistoryRepository;
import com.myservers.backend.users.services.BalanceChangeHistoryService;
import com.myservers.backend.users.services.Money;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Locale;

/** Top-ups and balance settings for administrators (API v2), recorded in the wallet ledger. */
@Service
@RequiredArgsConstructor
public class AdminBalanceChangesService {

    private static final int MAX_NOTE = 500;
    private static final BigDecimal MAX_AMOUNT = BigDecimal.valueOf(1_000_000);

    private final BalanceChangeHistoryRepository repository;
    private final BalanceChangeHistoryService balanceChanges;
    private final AdminUsersService users;

    @Transactional(readOnly = true)
    public PageOf<BalanceChangeRow> list(Integer userId, String status, String query, int page, int size) {
        int pageSize = Math.max(1, Math.min(size, AdminUsersService.MAX_PAGE_SIZE));
        PaymentStatus wanted = status == null || status.isBlank() ? null : parse(PaymentStatus.class, status, "INVALID_STATUS");
        String q = query == null || query.isBlank() ? null : "%" + query.trim().toLowerCase(Locale.ROOT) + "%";
        Page<BalanceChangeHistory> result = repository.search(userId, wanted, q, PageRequest.of(Math.max(0, page), pageSize));
        return new PageOf<>(result.getContent().stream().map(AdminBalanceChangesService::row).toList(),
                result.getTotalElements(), result.getNumber(), pageSize);
    }

    @Transactional(readOnly = true)
    public BalanceChangeTotals totals() {
        return new BalanceChangeTotals(
                orZero(repository.countUnpaidChanges()), Money.of(repository.sumUnpaidAmounts()),
                orZero(repository.countPaidChanges()), Money.of(repository.sumPaidAmounts()));
    }

    @Transactional
    public BalanceChangeRow create(NewBalanceChange input) {
        if (input == null || input.userId() == null || input.amount() == null) {
            throw ApiErrorException.badRequest("INVALID_REQUEST", "userId and amount are required");
        }
        User user = users.find(input.userId());
        ChangeType type = input.changeType() == null ? ChangeType.ADD : parse(ChangeType.class, input.changeType(), "INVALID_TYPE");
        PaymentStatus status = input.paymentStatus() == null ? PaymentStatus.PAID : parse(PaymentStatus.class, input.paymentStatus(), "INVALID_STATUS");
        if (status == PaymentStatus.CANCELLED) {
            throw ApiErrorException.badRequest("INVALID_STATUS", "A new top-up is paid or unpaid");
        }
        BigDecimal amount = Money.of(input.amount());
        if (amount.abs().compareTo(MAX_AMOUNT) > 0 || (type == ChangeType.ADD && amount.signum() == 0)
                || (type == ChangeType.SET && amount.signum() < 0)) {
            throw ApiErrorException.badRequest("INVALID_AMOUNT", "The amount is not valid");
        }
        try {
            return row(balanceChanges.createBalanceChange(user, users.currentAdmin(), amount, type, status, note(input.description(), false)));
        } catch (IllegalArgumentException e) {
            throw ApiErrorException.badRequest("NEGATIVE_BALANCE", "The balance cannot become negative");
        }
    }

    @Transactional
    public BalanceChangeRow setPaymentStatus(Long id, String status) {
        BalanceChangeHistory change = find(id);
        PaymentStatus wanted = status == null ? null : parse(PaymentStatus.class, status, "INVALID_STATUS");
        if (wanted == null || wanted == PaymentStatus.CANCELLED) {
            throw ApiErrorException.badRequest("INVALID_STATUS", "Use the cancellation to cancel a top-up");
        }
        if (change.getPaymentStatus() == PaymentStatus.CANCELLED) {
            throw ApiErrorException.conflict("ALREADY_CANCELLED", "This top-up is cancelled");
        }
        return row(balanceChanges.updatePaymentStatus(id, wanted));
    }

    @Transactional
    public BalanceChangeRow cancel(Long id, String reason) {
        BalanceChangeHistory change = find(id);
        if (change.getPaymentStatus() == PaymentStatus.CANCELLED) {
            throw ApiErrorException.conflict("ALREADY_CANCELLED", "This top-up is already cancelled");
        }
        if (change.getPaymentStatus() == PaymentStatus.PAID) {
            throw ApiErrorException.conflict("ALREADY_PAID", "A paid top-up cannot be cancelled");
        }
        return row(balanceChanges.cancelHistory(id, note(reason, true)));
    }

    // ---- Helpers ---------------------------------------------------------------------------------

    private BalanceChangeHistory find(Long id) {
        return repository.findById(id).orElseThrow(() -> ApiErrorException.notFound("TOP_UP_NOT_FOUND", "Top-up not found"));
    }

    static BalanceChangeRow row(BalanceChangeHistory c) {
        User u = c.getUser();
        String name = u == null ? null : ((u.getFirstname() == null ? "" : u.getFirstname()) + " "
                + (u.getLastname() == null ? "" : u.getLastname())).trim();
        return new BalanceChangeRow(c.getId(), u != null ? u.getId() : null, u != null ? u.getEmail() : null,
                name == null || name.isEmpty() ? null : name, c.getAdmin() != null ? c.getAdmin().getEmail() : null,
                Money.of(c.getAmount()), Money.of(c.getPreviousBalance()), Money.of(c.getNewBalance()),
                c.getChangeType() != null ? c.getChangeType().name() : null,
                c.getPaymentStatus() != null ? c.getPaymentStatus().name() : null,
                c.getDescription(), c.getCancellationReason(), c.getChangeDate());
    }

    private static String note(String text, boolean required) {
        String value = text == null ? "" : text.trim();
        if (required && value.isEmpty()) {
            throw ApiErrorException.badRequest("REASON_REQUIRED", "A reason is required");
        }
        if (value.length() > MAX_NOTE) {
            throw ApiErrorException.badRequest("TOO_LONG", "The note is too long");
        }
        return value.isEmpty() ? null : value;
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String value, String code) {
        try {
            return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiErrorException.badRequest(code, "Unknown value: " + value);
        }
    }

    private static long orZero(Long value) {
        return value == null ? 0 : value;
    }
}
