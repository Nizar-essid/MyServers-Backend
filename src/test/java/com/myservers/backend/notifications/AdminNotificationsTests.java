package com.myservers.backend.notifications;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.myservers.backend.notifications.repositories.NotificationRecipientRepository;
import com.myservers.backend.notifications.repositories.NotificationRepository;
import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.AdminRepository;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.config.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AdminNotificationsTests {

    private static final String API = "/api/v1/notifications/admin/messages";

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private AdminRepository adminRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private NotificationRecipientRepository recipientRepository;
    @Autowired private JwtService jwtService;

    private String adminToken;
    private User ada;
    private User bob;
    private User disabled;

    @BeforeEach
    void setUp() {
        Admin admin = new Admin();
        admin.setEmail("admin-" + UUID.randomUUID() + "@example.com");
        admin.setPassword("x");
        admin.setState(true);
        adminToken = "Bearer " + jwtService.generateToken(adminRepository.save(admin));
        ada = user(true);
        bob = user(true);
        disabled = user(false);
    }

    private User user(boolean enabled) {
        return userRepository.save(User.builder().email("u-" + UUID.randomUUID() + "@example.com").firstname("F").lastname("L")
                .password("x").role(Role.USER).state(enabled).balance(java.math.BigDecimal.ZERO).date_creation(new Date()).build());
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String body) throws Exception {
        return mvc.perform(request.header("Authorization", adminToken).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String future(int days) {
        return Instant.now().plus(days, ChronoUnit.DAYS).toString();
    }

    private String body(String title, String target, String ids, String link, String expiresAt) {
        String targets = switch (target) {
            case "SPECIFIC_USERS" -> ",\"targetUserIds\":[" + ids + "]";
            case "SPECIFIC_USER_GROUPS" -> ",\"targetGroupIds\":[" + ids + "]";
            default -> "";
        };
        return "{\"title\":\"" + title + "\",\"content\":\"Hello\",\"displayType\":\"LOGIN_NOTIFICATION\",\"targetType\":\"" + target + "\""
                + targets + (link == null ? "" : ",\"link\":\"" + link + "\"") + ",\"expiresAt\":\"" + expiresAt + "\"}";
    }

    private long create(String body) throws Exception {
        String response = send(post(API), body).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).get("id").asLong();
    }

    private ResultActions loginNotificationsOf(User user) throws Exception {
        return mvc.perform(get("/api/v1/notifications/user/login").header("Authorization", "Bearer " + jwtService.generateToken(user)));
    }

    private long groupWith(User... members) throws Exception {
        String response = send(post("/api/v1/users/admin/groups"), "{\"name\":\"N " + UUID.randomUUID() + "\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long id = json.readTree(response).get("id").asLong();
        StringBuilder ids = new StringBuilder();
        for (User member : members) {
            ids.append(ids.isEmpty() ? "" : ",").append(member.getId());
        }
        send(put("/api/v1/users/admin/groups/" + id + "/members"), "{\"userIds\":[" + ids + "]}").andExpect(status().isOk());
        return id;
    }

    @Test
    void groupNotificationReachesEnabledMembersOnly() throws Exception {
        long group = groupWith(ada, disabled);
        String title = "Group " + UUID.randomUUID();
        send(post(API), body(title, "SPECIFIC_USER_GROUPS", String.valueOf(group), "https://example.com/promo", future(3)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.recipients").value(1))
                .andExpect(jsonPath("$.targetGroupIds[0]").value(group))
                .andExpect(jsonPath("$.expired").value(false));
        loginNotificationsOf(ada).andExpect(jsonPath("$.data[*].title", hasItem(title)));
        loginNotificationsOf(bob).andExpect(jsonPath("$.data[*].title", not(hasItem(title))));
    }

    @Test
    void legacyCreateAlsoDeliversToGroups() throws Exception {
        long group = groupWith(bob);
        String title = "Legacy " + UUID.randomUUID();
        send(post("/api/v1/notifications/admin/create"), "{\"title\":\"" + title + "\",\"content\":\"c\",\"displayType\":\"LOGIN_NOTIFICATION\"," +
                "\"targetType\":\"SPECIFIC_USER_GROUPS\",\"targetUserGroupIds\":[" + group + "],\"expiresAt\":\"" + future(2) + "\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(200));
        loginNotificationsOf(bob).andExpect(jsonPath("$.data[*].title", hasItem(title)));
    }

    @Test
    void changingTheTargetMovesRecipientsAndKeepsReadState() throws Exception {
        String title = "Target " + UUID.randomUUID();
        long id = create(body(title, "SPECIFIC_USERS", String.valueOf(ada.getId()), null, future(5)));
        mvc.perform(post("/api/v1/notifications/user/mark-read").header("Authorization", "Bearer " + jwtService.generateToken(ada))
                .contentType(MediaType.APPLICATION_JSON).content("{\"notificationId\":" + id + "}")).andExpect(status().isOk());

        send(put(API + "/" + id), body(title, "SPECIFIC_USERS", ada.getId() + "," + bob.getId(), null, future(5)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recipients").value(2))
                .andExpect(jsonPath("$.read").value(1));

        send(put(API + "/" + id), body(title, "SPECIFIC_USERS", String.valueOf(bob.getId()), null, future(5)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recipients").value(1))
                .andExpect(jsonPath("$.read").value(0))
                .andExpect(jsonPath("$.targetUserIds[0]").value(bob.getId()));
        loginNotificationsOf(ada).andExpect(jsonPath("$.data[*].title", not(hasItem(title))));
        loginNotificationsOf(bob).andExpect(jsonPath("$.data[*].title", hasItem(title)));
    }

    @Test
    void inputIsValidated() throws Exception {
        send(post(API), body("Bad link", "ALL_USERS", "", "javascript:alert(1)", future(1)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_LINK"));
        send(post(API), body("Past", "ALL_USERS", "", null, Instant.now().minus(1, ChronoUnit.DAYS).toString()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_EXPIRY"));
        send(post(API), body("Nobody", "SPECIFIC_USERS", "", null, future(1)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("NO_TARGET"));
        send(post(API), body("  ", "ALL_USERS", "", null, future(1)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("TITLE_REQUIRED"));
        send(post(API), body("Unknown group", "SPECIFIC_USER_GROUPS", "987654321", null, future(1)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("GROUP_NOT_FOUND"));
    }

    @Test
    void extendRestartsAnExpiredNotificationFromNow() throws Exception {
        long id = create(body("Extend " + UUID.randomUUID(), "SPECIFIC_USERS", String.valueOf(ada.getId()), "/store", future(1)));
        var notification = notificationRepository.findById(id).orElseThrow();
        notification.setExpiresAt(Date.from(Instant.now().minus(10, ChronoUnit.DAYS)));
        notificationRepository.save(notification);
        send(get(API + "?displayType=LOGIN_NOTIFICATION&includeExpired=false"), "")
                .andExpect(jsonPath("$[*].id", not(hasItem((int) id))));

        String response = send(put(API + "/" + id + "/extend?days=7"), "").andExpect(status().isOk())
                .andExpect(jsonPath("$.expired").value(false)).andReturn().getResponse().getContentAsString();
        JsonNode extended = json.readTree(response);
        Instant expiresAt = json.convertValue(extended.get("expiresAt"), Date.class).toInstant();
        assertThat(expiresAt).isBetween(Instant.now().plus(6, ChronoUnit.DAYS), Instant.now().plus(8, ChronoUnit.DAYS));
        send(put(API + "/" + id + "/extend?days=0"), "").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_DAYS"));
    }

    @Test
    void deleteRemovesTheNotificationAndItsRecipients() throws Exception {
        long id = create(body("Delete " + UUID.randomUUID(), "SPECIFIC_USERS", ada.getId() + "," + bob.getId(), null, future(1)));
        assertThat(recipientRepository.findByNotificationId(id)).hasSize(2);
        mvc.perform(delete(API + "/" + id).header("Authorization", adminToken)).andExpect(status().isNoContent());
        assertThat(notificationRepository.findById(id)).isEmpty();
        assertThat(recipientRepository.findByNotificationId(id)).isEmpty();
        mvc.perform(delete(API + "/" + id).header("Authorization", adminToken)).andExpect(status().isNotFound());
    }

    @Test
    void notificationForEveryoneReachesAccountsCreatedLater() throws Exception {
        String title = "Everyone " + UUID.randomUUID();
        long id = create(body(title, "ALL_USERS", "", null, future(2)));
        User late = user(true);
        loginNotificationsOf(late).andExpect(jsonPath("$.data[*].title", hasItem(title)));
        send(get(API), "").andExpect(jsonPath("$[?(@.id == " + id + ")].recipients").value((int) userRepository.countByState(true)));
    }

    @Test
    void groupNotificationFollowsMembershipWhileRunning() throws Exception {
        long group = groupWith(ada);
        String title = "Members " + UUID.randomUUID();
        long id = create(body(title, "SPECIFIC_USER_GROUPS", String.valueOf(group), null, future(2)));

        send(put("/api/v1/users/admin/groups/" + group + "/members"), "{\"userIds\":[" + ada.getId() + "," + bob.getId() + "]}").andExpect(status().isOk());
        send(get(API), "").andExpect(jsonPath("$[?(@.id == " + id + ")].recipients").value(2));
        loginNotificationsOf(bob).andExpect(jsonPath("$.data[*].title", hasItem(title)));
        mvc.perform(post("/api/v1/notifications/user/mark-read").header("Authorization", "Bearer " + jwtService.generateToken(bob))
                .contentType(MediaType.APPLICATION_JSON).content("{\"notificationId\":" + id + "}")).andExpect(status().isOk());

        send(put("/api/v1/users/admin/groups/" + group + "/members"), "{\"userIds\":[" + bob.getId() + "]}").andExpect(status().isOk());
        loginNotificationsOf(ada).andExpect(jsonPath("$.data[*].title", not(hasItem(title))));
        send(get(API), "")
                .andExpect(jsonPath("$[?(@.id == " + id + ")].recipients").value(1))
                .andExpect(jsonPath("$[?(@.id == " + id + ")].read").value(1));
    }

    @Test
    void endedNotificationKeepsTheFiguresOfWhoReceivedIt() throws Exception {
        long id = create(body("Ended " + UUID.randomUUID(), "SPECIFIC_USERS", ada.getId() + "," + bob.getId(), null, future(1)));
        mvc.perform(post("/api/v1/notifications/user/mark-read").header("Authorization", "Bearer " + jwtService.generateToken(ada))
                .contentType(MediaType.APPLICATION_JSON).content("{\"notificationId\":" + id + "}")).andExpect(status().isOk());
        var notification = notificationRepository.findById(id).orElseThrow();
        notification.setExpiresAt(Date.from(Instant.now().minus(1, ChronoUnit.HOURS)));
        notificationRepository.save(notification);
        bob.setState(false);
        userRepository.save(bob);
        send(get(API + "?includeExpired=true"), "")
                .andExpect(jsonPath("$[?(@.id == " + id + ")].expired").value(true))
                .andExpect(jsonPath("$[?(@.id == " + id + ")].recipients").value(2))
                .andExpect(jsonPath("$[?(@.id == " + id + ")].read").value(1));
    }

    @Test
    void customersAreForbidden() throws Exception {
        mvc.perform(get(API).header("Authorization", "Bearer " + jwtService.generateToken(ada))).andExpect(status().isForbidden());
    }
}
