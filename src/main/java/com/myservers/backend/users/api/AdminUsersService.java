package com.myservers.backend.users.api;

import com.myservers.backend.exceptions.ApiErrorException;
import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.users.UserService.UserService;
import com.myservers.backend.security.passwords.PasswordLink;
import com.myservers.backend.security.passwords.PasswordLinks;
import com.myservers.backend.users.api.UserDtos.Created;
import com.myservers.backend.users.api.UserDtos.LinkSent;
import com.myservers.backend.users.api.UserDtos.NewUser;
import com.myservers.backend.users.api.UserDtos.PageOf;
import com.myservers.backend.users.api.UserDtos.UserChange;
import com.myservers.backend.users.api.UserDtos.UserRow;
import com.myservers.backend.users.entities.BalanceChangeHistory;
import com.myservers.backend.users.services.BalanceChangeHistoryService;
import com.myservers.backend.users.services.Money;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Accounts for administrators (API v2): search and pages instead of the whole table, real HTTP errors,
 * and the rules the legacy endpoints did not have (no one removes the last administrator or their own
 * access; a promoted customer becomes a real administrator; deleting is no longer the same as disabling).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminUsersService {

    static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_NAME = 100;
    private static final int MIN_PASSWORD = 8;
    private static final int MAX_PASSWORD = 128;
    private static final BigDecimal MAX_BALANCE = BigDecimal.valueOf(1_000_000);
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern PHONE = Pattern.compile("^[2345789]\\d{7}$");

    private final UserRepository userRepository;
    private final BalanceChangeHistoryService balanceChanges;
    private final PasswordEncoder passwordEncoder;
    private final com.myservers.backend.security.sessions.SignInSessionService sessions;
    private final PasswordLinks passwordLinks;

    @Transactional(readOnly = true)
    public PageOf<UserRow> list(String query, String status, String role, int page, int size) {
        int pageSize = Math.max(1, Math.min(size, MAX_PAGE_SIZE));
        String q = query == null || query.isBlank() ? null : "%" + query.trim().toLowerCase(Locale.ROOT) + "%";
        Boolean active = switch (status == null ? "all" : status) {
            case "active" -> Boolean.TRUE;
            case "disabled" -> Boolean.FALSE;
            default -> null;
        };
        Role wanted = role == null || role.isBlank() ? null : parseRole(role);
        Page<User> result = userRepository.search(q, wanted, active,
                PageRequest.of(Math.max(0, page), pageSize, Sort.by(Sort.Direction.DESC, "id")));
        return new PageOf<>(result.getContent().stream().map(AdminUsersService::row).toList(),
                result.getTotalElements(), result.getNumber(), pageSize);
    }

    @Transactional
    public Created create(NewUser input) {
        if (input == null) {
            throw ApiErrorException.badRequest("INVALID_REQUEST", "A body is required");
        }
        String firstname = requireName(input.firstname(), true);
        String lastname = requireName(input.lastname(), false);
        String email = requireEmail(input.email());
        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw ApiErrorException.conflict("EMAIL_TAKEN", "An account already uses this e-mail address");
        }
        Role role = input.role() == null || input.role().isBlank() ? Role.USER : parseRole(input.role());
        BigDecimal balance = input.balance() == null ? Money.ZERO : Money.of(input.balance());
        if (balance.signum() < 0 || balance.compareTo(MAX_BALANCE) > 0) {
            throw ApiErrorException.badRequest("INVALID_AMOUNT", "The starting balance must be between 0 and 1,000,000");
        }

        // Administrators are created as Admin entities: a User with the ADMIN role broke every screen
        // that needs the current administrator.
        User account = role == Role.ADMIN ? new Admin() : new User();
        account.setFirstname(firstname);
        account.setLastname(lastname);
        account.setEmail(email);
        // Nobody knows this password: the owner chooses theirs through the e-mailed link.
        account.setPassword(passwordEncoder.encode(UserService.unusablePassword()));
        account.setTelephone(parsePhone(input.telephone()));
        account.setRole(role);
        account.setState(true);
        account.setBalance(Money.ZERO);
        account.setDate_creation(new Date());
        User saved = userRepository.save(account);

        if (balance.signum() > 0) {
            balanceChanges.createBalanceChange(saved, currentAdmin(), balance, BalanceChangeHistory.ChangeType.ADD,
                    BalanceChangeHistory.PaymentStatus.PAID, null);
        }
        LocalDateTime linkExpiresAt = passwordLinks.issue(saved, PasswordLink.Purpose.SETUP);
        log.info("Account {} created by an administrator", saved.getId());
        return new Created(row(find(saved.getId())), linkExpiresAt);
    }

    @Transactional
    public UserRow update(Integer id, UserChange change) {
        User user = find(id);
        if (change == null) {
            return row(user);
        }
        User me = currentAdmin();
        if (change.firstname() != null) {
            user.setFirstname(requireName(change.firstname(), true));
        }
        if (change.lastname() != null) {
            user.setLastname(requireName(change.lastname(), false));
        }
        if (change.telephone() != null) {
            user.setTelephone(parsePhone(change.telephone()));
        }
        if (change.active() != null && change.active() != user.isState()) {
            if (!change.active()) {
                if (Objects.equals(user.getId(), me.getId())) {
                    throw ApiErrorException.conflict("CANNOT_CHANGE_SELF", "You cannot disable your own account");
                }
                if (user.getRole() == Role.ADMIN) {
                    // Disabling never stopped an administrator from signing in; deleting or changing the
                    // role does.
                    throw ApiErrorException.conflict("ADMIN_CANNOT_BE_DISABLED", "Change the role or delete the account instead");
                }
            }
            user.setState(change.active());
            if (!change.active()) {
                sessions.revokeAll(user.getId(), null, com.myservers.backend.security.sessions.SignInSessionService.REASON_ACCOUNT);
            }
        }
        user.setDate_latest_update(new Date());
        userRepository.saveAndFlush(user);

        if (change.role() != null) {
            Role role = parseRole(change.role());
            if (role != user.getRole()) {
                if (Objects.equals(user.getId(), me.getId())) {
                    throw ApiErrorException.conflict("CANNOT_CHANGE_SELF", "You cannot change your own role");
                }
                if (user.getRole() == Role.ADMIN && userRepository.countActiveAdmins() <= 1) {
                    throw ApiErrorException.conflict("LAST_ADMIN", "The last administrator cannot be demoted");
                }
                userRepository.setRoleAndType(user.getId(), role.name(), role == Role.ADMIN ? "ADMIN" : "");
                if (role != Role.ADMIN) {
                    sessions.revokeAudience(user.getId(), com.myservers.backend.security.sessions.SessionAudience.ADMIN,
                            com.myservers.backend.security.sessions.SignInSessionService.REASON_ACCOUNT);
                }
                log.info("Role of account {} set to {}", user.getId(), role);
            }
        }
        return row(find(id));
    }

    @Transactional
    public void setPassword(Integer id, String password) {
        User user = find(id);
        user.setPassword(passwordEncoder.encode(requirePassword(password)));
        user.setDate_latest_update(new Date());
        userRepository.save(user);
        sessions.revokeAll(user.getId(), null, com.myservers.backend.security.sessions.SignInSessionService.REASON_PASSWORD);
    }

    /** E-mails a new link to choose a password (lost welcome e-mail, forgotten password). */
    @Transactional
    public LinkSent sendPasswordLink(Integer id) {
        User user = find(id);
        if (user.getRole() == Role.USER && !user.isState()) {
            throw ApiErrorException.conflict("ACCOUNT_DISABLED", "Enable the account first");
        }
        return new LinkSent(passwordLinks.issue(user, PasswordLink.Purpose.SETUP));
    }

    /**
     * Turns two-factor authentication off, for an owner who lost their phone. They sign in with their
     * password alone and can turn it on again from their settings.
     */
    @Transactional
    public UserRow turnOffTwoFactor(Integer id) {
        User user = find(id);
        if (user.isMfaEnabled() || user.getSecret() != null) {
            user.setMfaEnabled(false);
            user.setSecret(null);
            user.setDate_latest_update(new Date());
            userRepository.save(user);
            log.info("Two-factor authentication of account {} turned off by administrator {}", user.getId(), currentAdmin().getId());
        }
        return row(user);
    }

    @Transactional
    public void delete(Integer id) {
        User user = find(id);
        if (Objects.equals(user.getId(), currentAdmin().getId())) {
            throw ApiErrorException.conflict("CANNOT_CHANGE_SELF", "You cannot delete your own account");
        }
        if (user.getRole() == Role.ADMIN && user.isState() && userRepository.countActiveAdmins() <= 1) {
            throw ApiErrorException.conflict("LAST_ADMIN", "The last administrator cannot be deleted");
        }
        userRepository.markDeleted(user.getId(), new Date());
        sessions.revokeAll(user.getId(), null, com.myservers.backend.security.sessions.SignInSessionService.REASON_ACCOUNT);
        log.info("Account {} deleted", user.getId());
    }

    // ---- Helpers ---------------------------------------------------------------------------------

    User find(Integer id) {
        return userRepository.findById(id)
                .filter(u -> u.getDeletedAt() == null)
                .orElseThrow(() -> ApiErrorException.notFound("USER_NOT_FOUND", "Account not found"));
    }

    Admin currentAdmin() {
        String email = SecurityContextHolder.getContext().getAuthentication().getName();
        return userRepository.findByEmail(email)
                .filter(Admin.class::isInstance)
                .map(Admin.class::cast)
                .orElseThrow(() -> new ApiErrorException(HttpStatus.FORBIDDEN, "NOT_AN_ADMIN", "Administrator account required"));
    }

    static UserRow row(User u) {
        return new UserRow(u.getId(), u.getFirstname(), u.getLastname(), u.getEmail(),
                u.getTelephone() > 0 ? String.valueOf(u.getTelephone()) : null,
                u.getRole() != null ? u.getRole().name() : null, u.isState(), Money.of(u.getBalance()),
                u.isMfaEnabled(), u.getDate_creation());
    }

    private static Role parseRole(String role) {
        try {
            return Role.valueOf(role.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiErrorException.badRequest("INVALID_ROLE", "The role must be USER or ADMIN");
        }
    }

    private static String requireName(String name, boolean required) {
        String value = name == null ? "" : name.trim();
        if (required && value.isEmpty()) {
            throw ApiErrorException.badRequest("NAME_REQUIRED", "A first name is required");
        }
        if (value.length() > MAX_NAME) {
            throw ApiErrorException.badRequest("TOO_LONG", "The name is too long");
        }
        return value.isEmpty() ? null : value;
    }

    private static String requireEmail(String email) {
        String value = email == null ? "" : email.trim();
        if (value.length() > 255 || !EMAIL.matcher(value).matches()) {
            throw ApiErrorException.badRequest("INVALID_EMAIL", "The e-mail address is not valid");
        }
        return value;
    }

    private static String requirePassword(String password) {
        if (password == null || password.length() < MIN_PASSWORD || password.length() > MAX_PASSWORD) {
            throw ApiErrorException.badRequest("PASSWORD_TOO_SHORT", "The password needs at least 8 characters");
        }
        return password;
    }

    /** Tunisian numbers (8 digits), as the legacy phone check; empty means none. */
    private static int parsePhone(String phone) {
        String digits = phone == null ? "" : phone.replaceAll("[\\s.-]", "");
        if (digits.isEmpty()) {
            return 0;
        }
        if (!PHONE.matcher(digits).matches()) {
            throw ApiErrorException.badRequest("INVALID_PHONE", "The phone number must have 8 digits");
        }
        return Integer.parseInt(digits);
    }
}
