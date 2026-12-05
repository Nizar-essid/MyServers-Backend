package com.myservers.backend.notifications;

import com.myservers.backend.notifications.live.LiveUpdates;
import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.AdminRepository;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.config.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Live updates stream (server-sent events) of the signed-in account. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LiveUpdatesTests {

    private static final String STREAM = "/api/v1/me/notifications/stream";

    @Autowired private MockMvc mvc;
    @Autowired private AdminRepository adminRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;
    @Autowired private LiveUpdates live;
    @Autowired private TransactionTemplate transactions;

    private String adminToken;
    private User ada;
    private User bob;

    @BeforeEach
    void setUp() {
        Admin admin = new Admin();
        admin.setEmail("admin-" + UUID.randomUUID() + "@example.com");
        admin.setPassword("x");
        admin.setState(true);
        adminToken = "Bearer " + jwtService.generateToken(adminRepository.save(admin));
        ada = customer();
        bob = customer();
    }

    @Test
    void anAccountHearsItsOwnNotificationsAndBalance_andNothingElse() throws Exception {
        MvcResult adaStream = listen(ada);
        MvcResult bobStream = listen(bob);
        assertThat(events(adaStream)).contains("event:ready");

        mvc.perform(post("/api/v1/notifications/admin/messages").header("Authorization", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Maintenance\",\"content\":\"Tonight\",\"displayType\":\"DROPDOWN_NOTIFICATION\","
                                + "\"targetType\":\"SPECIFIC_USERS\",\"targetUserIds\":[" + ada.getId() + "],"
                                + "\"expiresAt\":\"" + Instant.now().plus(2, ChronoUnit.DAYS) + "\"}"))
                .andExpect(status().isCreated());

        assertThat(events(adaStream)).contains("event:notifications");
        assertThat(events(bobStream)).doesNotContain("event:notifications");

        mvc.perform(post("/api/v1/users/admin/balance-changes").header("Authorization", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":" + ada.getId() + ",\"amount\":25,\"changeType\":\"ADD\",\"paymentStatus\":\"PAID\"}"))
                .andExpect(status().isCreated());

        assertThat(events(adaStream)).contains("event:balance");
        assertThat(events(bobStream)).doesNotContain("event:balance");
        // Signals only: no amount, title or other data on the stream.
        assertThat(events(adaStream)).doesNotContain("Maintenance").doesNotContain("25");
    }

    @Test
    void nothingIsSentForAChangeThatWasRolledBack() throws Exception {
        MvcResult stream = listen(ada);

        transactions.executeWithoutResult(status -> {
            live.changed(ada.getId(), LiveUpdates.Topic.BALANCE);
            status.setRollbackOnly();
        });
        assertThat(events(stream)).doesNotContain("event:balance");

        transactions.executeWithoutResult(status -> live.changed(ada.getId(), LiveUpdates.Topic.BALANCE));
        assertThat(events(stream)).contains("event:balance");
    }

    @Test
    void anAccountKeepsAtMostFiveStreams() throws Exception {
        int before = live.openStreams();
        for (int i = 0; i < 7; i++) {
            listen(ada);
        }
        assertThat(live.openStreams() - before).isEqualTo(5);
    }

    @Test
    void openStreamsDoNotHoldDatabaseConnections() throws Exception {
        // More streams than the connection pool has connections (10 in tests)...
        for (int i = 0; i < 12; i++) {
            listen(customer());
        }
        // ...and the API still answers at once.
        mvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + jwtService.generateToken(bob)))
                .andExpect(status().isOk());
    }

    @Test
    void theStreamNeedsASignIn() throws Exception {
        mvc.perform(get(STREAM)).andExpect(status().isForbidden());
    }

    private MvcResult listen(User user) throws Exception {
        return mvc.perform(get(STREAM).header("Authorization", "Bearer " + jwtService.generateToken(user)))
                .andExpect(request().asyncStarted())
                .andExpect(header().string("X-Accel-Buffering", "no"))
                .andReturn();
    }

    private static String events(MvcResult stream) throws Exception {
        return stream.getResponse().getContentAsString();
    }

    private User customer() {
        return userRepository.save(User.builder().email("live-" + UUID.randomUUID() + "@example.com").firstname("F").lastname("L")
                .password("x").role(Role.USER).state(true).balance(BigDecimal.ZERO).date_creation(new Date()).build());
    }
}
