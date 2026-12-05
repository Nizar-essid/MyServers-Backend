package com.myservers.backend.security;

import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.AdminRepository;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.security.passwords.PasswordLink;
import com.myservers.backend.security.passwords.PasswordLinkIssued;
import com.myservers.backend.security.passwords.PasswordLinkRepository;
import com.myservers.backend.security.sessions.SessionAudience;
import com.myservers.backend.security.sessions.SignInSessionService;
import dev.samstevens.totp.code.DefaultCodeGenerator;
import dev.samstevens.totp.code.HashingAlgorithm;
import dev.samstevens.totp.secret.DefaultSecretGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Passwords chosen through e-mailed links: "forgot password", accounts created by an administrator. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@RecordApplicationEvents
class PasswordLinkTests {

    private static final String AUTH = "Authorization";
    private static final String OLD_PASSWORD = "Old-Password-1";
    private static final String NEW_PASSWORD = "New-Password-2";

    @Autowired private MockMvc mvc;
    @Autowired private ApplicationEvents events;
    @Autowired private UserRepository userRepository;
    @Autowired private AdminRepository adminRepository;
    @Autowired private PasswordLinkRepository linkRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JwtService jwtService;
    @Autowired private SignInSessionService sessions;

    private User customer;

    @BeforeEach
    void createCustomer() {
        customer = userRepository.save(User.builder().email(unique("customer")).firstname("Salma").lastname("B")
                .password(passwordEncoder.encode(OLD_PASSWORD)).role(Role.USER).state(true).build());
    }

    // ---- Forgot password -------------------------------------------------------------------------

    @Test
    void forgotAlwaysGivesTheSameAnswer_andOnlyActiveAccountsGetALink() throws Exception {
        forgot(unique("nobody")).andExpect(status().isAccepted());
        User disabled = userRepository.save(User.builder().email(unique("disabled")).firstname("D")
                .password(passwordEncoder.encode(OLD_PASSWORD)).role(Role.USER).state(false).build());
        forgot(disabled.getEmail()).andExpect(status().isAccepted());
        assertThat(events.stream(PasswordLinkIssued.class)).isEmpty();

        forgot("  " + customer.getEmail().toUpperCase() + " ").andExpect(status().isAccepted());
        List<PasswordLinkIssued> issued = events.stream(PasswordLinkIssued.class).toList();
        assertThat(issued).singleElement().satisfies(event -> {
            assertThat(event.email()).isEqualTo(customer.getEmail());
            assertThat(event.purpose()).isEqualTo(PasswordLink.Purpose.RESET);
            assertThat(event.link()).startsWith("http://localhost/#/password/");
            assertThat(event.expiresAt()).isBetween(LocalDateTime.now().plusMinutes(55), LocalDateTime.now().plusMinutes(61));
        });

        mvc.perform(post("/api/v1/auth/password/forgot").contentType(MediaType.APPLICATION_JSON).content("{\"email\":\" \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EMAIL_REQUIRED"));
    }

    @Test
    void forgotIsLimitedPerAddress() throws Exception {
        String email = unique("limited");
        for (int i = 0; i < 5; i++) {
            forgot(email).andExpect(status().isAccepted());
        }
        forgot(email).andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("TOO_MANY_ATTEMPTS"));
    }

    @Test
    void aLinkShowsWhoItIsFor_worksOnce_andSignsTheAccountOutEverywhere() throws Exception {
        sessions.start(customer, SessionAudience.CLIENT, false, "test");
        String token = token(forgotAndGetLink(customer));

        mvc.perform(post("/api/v1/auth/password/link").contentType(MediaType.APPLICATION_JSON).content(json("token", token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.purpose").value("RESET"))
                .andExpect(jsonPath("$.email").value(customer.getEmail()))
                .andExpect(jsonPath("$.firstname").value("Salma"))
                .andExpect(jsonPath("$.twoFactor").value(false))
                .andExpect(jsonPath("$.audience").value("client"))
                .andExpect(jsonPath("$.expiresAt").value(notNullValue()));

        set(token, "short", null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PASSWORD_TOO_SHORT"));
        set(token, "x".repeat(129), null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PASSWORD_TOO_LONG"));

        set(token, NEW_PASSWORD, null).andExpect(status().isOk()).andExpect(jsonPath("$.audience").value("client"));
        User updated = userRepository.findById(customer.getId()).orElseThrow();
        assertThat(passwordEncoder.matches(NEW_PASSWORD, updated.getPassword())).isTrue();
        assertThat(sessions.live(customer.getId())).isEmpty();

        set(token, "Another-Password-3", null).andExpect(status().isGone()).andExpect(jsonPath("$.code").value("LINK_EXPIRED"));
        mvc.perform(post("/api/v1/auth/password/link").contentType(MediaType.APPLICATION_JSON).content(json("token", token)))
                .andExpect(status().isGone());
        assertThat(passwordEncoder.matches(NEW_PASSWORD, userRepository.findById(customer.getId()).orElseThrow().getPassword())).isTrue();
    }

    @Test
    void onlyTheHashOfTheTokenIsStored_andANewLinkEndsTheEarlierOnes() throws Exception {
        String first = token(forgotAndGetLink(customer));
        String second = token(forgotAndGetLink(customer));

        PasswordLink stored = linkRepository.findByTokenHash(sha256(second)).orElseThrow();
        assertThat(stored.getTokenHash()).isNotEqualTo(second).hasSize(64);
        assertThat(linkRepository.findAll()).noneMatch(l -> l.getTokenHash().equals(first) || l.getTokenHash().equals(second));

        set(first, NEW_PASSWORD, null).andExpect(status().isGone());
        set(second, NEW_PASSWORD, null).andExpect(status().isOk());
    }

    @Test
    void expiredLinksAndLinksOfDisabledAccountsAreRefused() throws Exception {
        String token = token(forgotAndGetLink(customer));
        PasswordLink link = linkRepository.findByTokenHash(sha256(token)).orElseThrow();
        link.setExpiresAt(LocalDateTime.now().minusSeconds(1));
        linkRepository.save(link);
        set(token, NEW_PASSWORD, null).andExpect(status().isGone());

        String again = token(forgotAndGetLink(customer));
        customer.setState(false);
        userRepository.save(customer);
        set(again, NEW_PASSWORD, null).andExpect(status().isGone());
        set("not-a-token", NEW_PASSWORD, null).andExpect(status().isGone());
        assertThat(passwordEncoder.matches(OLD_PASSWORD, userRepository.findById(customer.getId()).orElseThrow().getPassword())).isTrue();
    }

    // ---- Two-factor accounts ---------------------------------------------------------------------

    @Test
    void twoFactorAccountsAlsoNeedACode_andFiveWrongCodesEndTheLink() throws Exception {
        String secret = new DefaultSecretGenerator().generate();
        customer.setSecret(secret);
        customer.setMfaEnabled(true);
        userRepository.save(customer);

        String token = token(forgotAndGetLink(customer));
        mvc.perform(post("/api/v1/auth/password/link").contentType(MediaType.APPLICATION_JSON).content(json("token", token)))
                .andExpect(jsonPath("$.twoFactor").value(true));

        set(token, NEW_PASSWORD, null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CODE_REQUIRED"));
        String wrong = currentCode(secret).equals("000000") ? "111111" : "000000";
        for (int i = 0; i < 5; i++) {
            set(token, NEW_PASSWORD, wrong).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_CODE"));
        }
        set(token, NEW_PASSWORD, currentCode(secret)).andExpect(status().isGone());
        assertThat(passwordEncoder.matches(OLD_PASSWORD, userRepository.findById(customer.getId()).orElseThrow().getPassword())).isTrue();

        String next = token(forgotAndGetLink(customer));
        set(next, NEW_PASSWORD, currentCode(secret)).andExpect(status().isOk());
        assertThat(passwordEncoder.matches(NEW_PASSWORD, userRepository.findById(customer.getId()).orElseThrow().getPassword())).isTrue();
    }

    // ---- Administrators --------------------------------------------------------------------------

    @Test
    void administratorsSendSetupLinks_andTurnOffTwoFactorForALostPhone() throws Exception {
        Admin admin = new Admin();
        admin.setEmail(unique("admin"));
        admin.setPassword(passwordEncoder.encode(OLD_PASSWORD));
        admin.setState(true);
        admin = adminRepository.save(admin);
        String adminToken = "Bearer " + jwtService.generateToken(admin);
        String customerToken = "Bearer " + jwtService.generateToken(customer);

        mvc.perform(post("/api/v1/users/admin/users/" + customer.getId() + "/password-link").header(AUTH, customerToken))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/users/admin/users/" + customer.getId() + "/password-link").header(AUTH, adminToken))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.expiresAt").value(notNullValue()));
        PasswordLinkIssued issued = events.stream(PasswordLinkIssued.class).reduce((a, b) -> b).orElseThrow();
        assertThat(issued.purpose()).isEqualTo(PasswordLink.Purpose.SETUP);
        assertThat(issued.expiresAt()).isAfter(LocalDateTime.now().plusDays(6));
        mvc.perform(post("/api/v1/auth/password/link").contentType(MediaType.APPLICATION_JSON).content(json("token", token(issued.link()))))
                .andExpect(jsonPath("$.purpose").value("SETUP"));

        customer.setSecret(new DefaultSecretGenerator().generate());
        customer.setMfaEnabled(true);
        userRepository.save(customer);
        mvc.perform(delete("/api/v1/users/admin/users/" + customer.getId() + "/two-factor").header(AUTH, adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mfaEnabled").value(false));
        User updated = userRepository.findById(customer.getId()).orElseThrow();
        assertThat(updated.isMfaEnabled()).isFalse();
        assertThat(updated.getSecret()).isNull();

        customer.setState(false);
        userRepository.save(customer);
        mvc.perform(post("/api/v1/users/admin/users/" + customer.getId() + "/password-link").header(AUTH, adminToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"));
    }

    @Test
    void theOldResetEndpointsAreGone() throws Exception {
        for (String path : List.of("/api/v1/auth/reset_password", "/api/v1/auth/changePassword", "/api/v1/auth/verify_mfa_password_change")) {
            int status = mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json("email", customer.getEmail())))
                    .andReturn().getResponse().getStatus();
            assertThat(status).as(path).isBetween(400, 499);
        }
        assertThat(events.stream(PasswordLinkIssued.class)).isEmpty();
    }

    // ---- Helpers ---------------------------------------------------------------------------------

    private ResultActions forgot(String email) throws Exception {
        return mvc.perform(post("/api/v1/auth/password/forgot").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"recaptchaToken\":\"t\"}"));
    }

    private String forgotAndGetLink(User user) throws Exception {
        long before = events.stream(PasswordLinkIssued.class).count();
        forgot(user.getEmail()).andExpect(status().isAccepted());
        List<PasswordLinkIssued> issued = events.stream(PasswordLinkIssued.class).toList();
        assertThat(issued).hasSize((int) before + 1);
        return issued.get(issued.size() - 1).link();
    }

    private ResultActions set(String token, String password, String code) throws Exception {
        String body = "{\"token\":\"" + token + "\",\"password\":\"" + password + "\""
                + (code == null ? "" : ",\"code\":\"" + code + "\"") + "}";
        return mvc.perform(post("/api/v1/auth/password/set").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String token(String link) {
        return link.substring(link.lastIndexOf('/') + 1);
    }

    private static String json(String key, String value) {
        return "{\"" + key + "\":\"" + value + "\"}";
    }

    private static String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@example.com";
    }

    private static String currentCode(String secret) throws Exception {
        long counter = Math.floorDiv(System.currentTimeMillis() / 1000, 30);
        return new DefaultCodeGenerator(HashingAlgorithm.SHA1, 6).generate(secret, counter);
    }
}
