package com.myservers.backend.users.api;


import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.List;

/** Users and top-ups for administrators (API v2). Only what the screens need: no hashes, secrets or tokens. */
public final class UserDtos {

    private UserDtos() {
    }

    public record UserRow(Integer id, String firstname, String lastname, String email, String telephone,
                          String role, boolean active, BigDecimal balance, boolean mfaEnabled, Date createdAt) {
    }

    public record PageOf<T>(List<T> items, long total, int page, int size) {
    }

    /** {@code password} may be empty: one is generated and returned once in {@link Created}. */
    /** No password: the account owner chooses it through the e-mailed link. */
    public record NewUser(String firstname, String lastname, String email, String telephone, String role,
                          BigDecimal balance) {
    }

    public record Created(UserRow user, LocalDateTime linkExpiresAt) {
    }

    /** A password link was e-mailed; it works until then. */
    public record LinkSent(LocalDateTime expiresAt) {
    }

    /** Partial update: a null field is left unchanged. */
    public record UserChange(String firstname, String lastname, String telephone, String role, Boolean active) {
    }

    public record PasswordChange(String password) {
    }

    public record BalanceChangeRow(Long id, Integer userId, String userEmail, String userName, String adminEmail,
                                   BigDecimal amount, BigDecimal previousBalance, BigDecimal newBalance,
                                   String changeType, String paymentStatus, String description,
                                   String cancellationReason, Date changeDate) {
    }

    public record NewBalanceChange(Integer userId, BigDecimal amount, String changeType, String paymentStatus,
                                   String description) {
    }

    public record PaymentStatusChange(String paymentStatus) {
    }

    public record Cancellation(String reason) {
    }

    /** Unpaid top-ups: how many and how much is still owed. */
    public record BalanceChangeTotals(long unpaid, BigDecimal unpaidAmount, long paid, BigDecimal paidAmount) {
    }
}
