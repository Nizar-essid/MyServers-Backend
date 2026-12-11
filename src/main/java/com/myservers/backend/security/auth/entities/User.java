package com.myservers.backend.security.auth.entities;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import com.myservers.backend.users.entities.UserGroup;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
@Table(name="users")
@DiscriminatorValue("")

public class User implements UserDetails {
    @Id
    @GeneratedValue
    private  Integer id;
    private  String firstname;
    private  String lastname;
    private String email;
    @JsonIgnore // never serialized: entities reach JSON through balance history and other endpoints
    private String password;
    private int telephone;
    private boolean state;
    private Date date_creation;
    private Date date_latest_update;
    /** Set when an administrator deletes the account: kept for the history, never signs in again. */
    @Column(name = "deleted_at")
    private Date deletedAt;
    /** When the account saw (or skipped) the welcome guide shown on its first sign-in; null until then. */
    @Column(name = "onboarded_at")
    private Date onboardedAt;
    /** Sum of the account's wallet entries, in dinars with millimes; changed only by WalletService. */
    @Column(nullable = false, precision = 14, scale = 3)
    @Builder.Default
    private BigDecimal balance = BigDecimal.ZERO;
    @JsonIgnore
    private  String verification_code;
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    private Role role;
    private boolean mfaEnabled;
    @JsonIgnore // TOTP secret
    private String secret;

    @JsonIgnore
    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
        name = "user_group_assignments",
        joinColumns = @JoinColumn(name = "user_id"),
        inverseJoinColumns = @JoinColumn(name = "user_group_id")
    )
    private List<UserGroup> userGroups;
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority(role.name()));
    }

    @Override
    public String getPassword() {
        return this.password;
    }

    @Override
    public String getUsername() {
        return this.email;
    }

    @Override
    public boolean isAccountNonExpired() {
        return UserDetails.super.isAccountNonExpired();
    }

    @Override
    public boolean isAccountNonLocked() {
        return UserDetails.super.isAccountNonLocked();
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return UserDetails.super.isCredentialsNonExpired();
    }

    @Override
    public boolean isEnabled() {
        return UserDetails.super.isEnabled();
    }
}
