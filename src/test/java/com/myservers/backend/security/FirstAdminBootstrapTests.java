package com.myservers.backend.security;

import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.repositories.AdminRepository;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.bootstrap.FirstAdminBootstrap;
import com.myservers.backend.security.passwords.PasswordLink;
import com.myservers.backend.security.passwords.PasswordLinks;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The first administrator of an empty installation, and only then. */
class FirstAdminBootstrapTests {

    private static final String PASSWORD = "A-long-bootstrap-1";

    private UserRepository users;
    private AdminRepository admins;
    private PasswordLinks links;
    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);

    @BeforeEach
    void setUp() {
        users = mock(UserRepository.class);
        admins = mock(AdminRepository.class);
        links = mock(PasswordLinks.class);
        when(admins.save(any(Admin.class))).thenAnswer(call -> {
            Admin admin = call.getArgument(0);
            admin.setId(1);
            return admin;
        });
    }

    private void run(String email, String password) {
        new FirstAdminBootstrap(users, admins, encoder, links, email, password).run(null);
    }

    @Test
    void anEmptyInstallationGetsItsFirstAdministrator() {
        run(" Owner@Example.com ", PASSWORD);

        ArgumentCaptor<Admin> saved = ArgumentCaptor.forClass(Admin.class);
        verify(admins).save(saved.capture());
        assertThat(saved.getValue().getEmail()).isEqualTo("owner@example.com");
        assertThat(saved.getValue().getRole()).isEqualTo(Role.ADMIN);
        assertThat(saved.getValue().isState()).isTrue();
        assertThat(encoder.matches(PASSWORD, saved.getValue().getPassword())).isTrue();
        verify(links, never()).issue(any(), any());
    }

    @Test
    void withoutAPasswordALinkToChooseItIsSent() {
        run("owner@example.com", "");

        ArgumentCaptor<Admin> saved = ArgumentCaptor.forClass(Admin.class);
        verify(admins).save(saved.capture());
        verify(links).issue(saved.getValue(), PasswordLink.Purpose.SETUP);
    }

    @Test
    void nothingHappensOnceAnAdministratorExists() {
        when(users.countActiveAdmins()).thenReturn(1L);
        run("owner@example.com", PASSWORD);
        verify(admins, never()).save(any());
    }

    @Test
    void weakPasswordsTakenAddressesAndNoAddressCreateNothing() {
        run("owner@example.com", "short-pass");
        run("not-an-address", PASSWORD);
        run("", PASSWORD);
        when(users.existsByEmailIgnoreCase("taken@example.com")).thenReturn(true);
        run("taken@example.com", PASSWORD);
        verify(admins, never()).save(any());
    }
}
