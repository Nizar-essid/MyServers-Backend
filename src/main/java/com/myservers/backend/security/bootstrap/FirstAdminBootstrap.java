package com.myservers.backend.security.bootstrap;

import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.repositories.AdminRepository;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.passwords.PasswordLink;
import com.myservers.backend.security.passwords.PasswordLinks;
import com.myservers.backend.users.UserService.UserService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Creates the first administrator of an empty installation (a new server, staging, end-to-end tests).
 * Only administrators create accounts, so someone has to be first.
 *
 * <p>Set {@code BOOTSTRAP_ADMIN_EMAIL}, and {@code BOOTSTRAP_ADMIN_PASSWORD} to sign in at once (12
 * characters at least); without a password, a link to choose it is e-mailed. Nothing happens while any
 * active administrator exists, so a forgotten variable cannot add an account later: remove both once
 * the first sign-in worked.
 */
@Slf4j
@Component
public class FirstAdminBootstrap implements ApplicationRunner {

    static final int MIN_PASSWORD = 12;
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final UserRepository users;
    private final AdminRepository admins;
    private final PasswordEncoder passwordEncoder;
    private final PasswordLinks passwordLinks;
    private final String email;
    private final String password;

    public FirstAdminBootstrap(UserRepository users, AdminRepository admins, PasswordEncoder passwordEncoder,
                               PasswordLinks passwordLinks,
                               @Value("${security.bootstrap.admin-email:}") String email,
                               @Value("${security.bootstrap.admin-password:}") String password) {
        this.users = users;
        this.admins = admins;
        this.passwordEncoder = passwordEncoder;
        this.passwordLinks = passwordLinks;
        this.email = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        this.password = password == null ? "" : password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (email.isEmpty()) {
            return;
        }
        if (users.countActiveAdmins() > 0) {
            log.info("An administrator exists: BOOTSTRAP_ADMIN_* ignored (remove them from the environment)");
            return;
        }
        if (!EMAIL.matcher(email).matches()) {
            log.warn("BOOTSTRAP_ADMIN_EMAIL is not an e-mail address: no administrator created");
            return;
        }
        if (!password.isEmpty() && password.length() < MIN_PASSWORD) {
            log.warn("BOOTSTRAP_ADMIN_PASSWORD needs at least {} characters: no administrator created", MIN_PASSWORD);
            return;
        }
        if (users.existsByEmailIgnoreCase(email)) {
            log.warn("BOOTSTRAP_ADMIN_EMAIL belongs to an account that is not an active administrator: nothing changed");
            return;
        }
        Admin admin = new Admin();
        admin.setEmail(email);
        admin.setFirstname("Admin");
        admin.setLastname("");
        admin.setState(true);
        admin.setBalance(BigDecimal.ZERO);
        admin.setDate_creation(new Date());
        admin.setPassword(passwordEncoder.encode(password.isEmpty() ? UserService.unusablePassword() : password));
        admin = admins.save(admin);
        if (password.isEmpty()) {
            passwordLinks.issue(admin, PasswordLink.Purpose.SETUP);
            log.warn("First administrator (account {}) created: a link to choose the password was e-mailed. Remove BOOTSTRAP_ADMIN_EMAIL.", admin.getId());
        } else {
            log.warn("First administrator (account {}) created with the bootstrap password. Change it, then remove BOOTSTRAP_ADMIN_*.", admin.getId());
        }
    }
}
