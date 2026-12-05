package com.myservers.backend.servers.entities;

import java.math.BigDecimal;
import com.myservers.backend.security.auth.entities.Admin;
import jakarta.persistence.*;
import lombok.*;

import java.util.Date;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Getter
@Setter
@Builder
@Entity
@Table(name = "code")
@NoArgsConstructor
@AllArgsConstructor
public class Code {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false)
    private Long id;
    /** Encrypted by CodeCipher: AES-GCM "gcm:<key>:<base64>", or the legacy AES-CBC base64. */
    @Column(name = "code_value", length = 8192)
    private String code_value;
    @Column(name = "date_creation", nullable = false)
    private Date dateCreation;
    @Column(name = "latest_update", nullable = true)
    private Date lastest_Update;
    @Column(name = "purchased_on", nullable = true)
    private Date purchasedOn;
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    private CodeState state;
    @Column(name = "subscription_duration", nullable = false)
    private Integer subscriptionDuration;
    @Column(precision = 14, scale = 3)
    private BigDecimal price;
    @Column(name = "cost", nullable = true, precision = 14, scale = 3)
    private BigDecimal cost;
    @ManyToOne
    @JoinColumn(name = "origin_server_id")
    private Server originServer;
    @ManyToOne
    @JoinColumn(name = "added_by_id_user")
    private Admin added_by;
    @ManyToOne
    @JoinColumn(name = "updated_by_id_user")
    private Admin updated_by;
//    private TypeCode type_subscription;
}
