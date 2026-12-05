package com.myservers.backend.users.entities;

import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.entities.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.util.Date;

/**
 * One movement of a customer's balance. Entries are only ever added: the balance of an account is
 * the sum of its entries, and {@code users.balance} keeps that sum for fast reads.
 */
@Entity
@jakarta.persistence.EntityListeners(com.myservers.backend.notifications.live.LiveUpdateListener.class)
@Table(name = "wallet_entries", indexes = @Index(name = "idx_wallet_entries_user", columnList = "user_id, created_at"))
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WalletEntry {

    /** Why the balance moved. */
    public enum Kind {
        /** The balance the account had when the ledger started. */
        OPENING,
        /** Credit added by an administrator. */
        TOP_UP,
        /** Balance set or reduced by an administrator. */
        ADJUSTMENT,
        /** An administrator cancelled an unpaid top-up or adjustment. */
        CANCELLATION,
        /** A code bought from the balance. */
        PURCHASE,
        /** An on-demand server request paid from the balance. */
        ON_DEMAND,
        /** An on-demand request rejected or cancelled. */
        REFUND
    }

    /** What the entry refers to. */
    public enum Reference {
        BALANCE_CHANGE, SUBSCRIPTION, ON_DEMAND_REQUEST
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    /** Positive for a credit, negative for a debit. */
    @Column(nullable = false, precision = 14, scale = 3)
    private BigDecimal amount;

    @Column(name = "balance_after", nullable = false, precision = 14, scale = 3)
    private BigDecimal balanceAfter;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 30)
    private Kind kind;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "reference_type", length = 30)
    private Reference referenceType;

    @Column(name = "reference_id")
    private Long referenceId;

    @Column(length = 500)
    private String description;

    /** The administrator who made the change, when there is one. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "admin_id")
    private Admin admin;

    @Column(name = "created_at", nullable = false)
    private Date createdAt;
}
