package com.myservers.backend.users;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.myservers.backend.notifications.entities.Notification;
import com.myservers.backend.notifications.enums.NotificationDisplayType;
import com.myservers.backend.notifications.enums.NotificationTargetType;
import com.myservers.backend.notifications.enums.NotificationType;
import com.myservers.backend.notifications.repositories.NotificationRepository;
import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.AdminRepository;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.servers.entities.Server;
import com.myservers.backend.servers.entities.ServerType;
import com.myservers.backend.servers.repositories.ServerRepository;
import com.myservers.backend.servers.services.DiscountsService;
import com.myservers.backend.servers.services.ServerAccessRestrictionService;
import com.myservers.backend.servers.services.ServerAccessService;
import com.myservers.backend.shop.services.ShopAccessService;
import com.myservers.backend.users.repositories.UserGroupRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.Date;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AdminGroupsTests {

    private static final String API = "/api/v1/users/admin/groups";

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private AdminRepository adminRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserGroupRepository groupRepository;
    @Autowired private ServerRepository serverRepository;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private ServerAccessService serverAccessService;
    @Autowired private ShopAccessService shopAccessService;
    @Autowired private ServerAccessRestrictionService restrictionService;
    @Autowired private DiscountsService discountsService;
    @Autowired private JwtService jwtService;

    private Admin admin;
    private String adminToken;
    private String customerToken;
    private User customer;

    @BeforeEach
    void setUp() {
        admin = new Admin();
        admin.setEmail("admin-" + UUID.randomUUID() + "@example.com");
        admin.setPassword("x");
        admin.setState(true);
        admin = adminRepository.save(admin);
        adminToken = "Bearer " + jwtService.generateToken(admin);
        customer = userRepository.save(User.builder().email("c-" + UUID.randomUUID() + "@example.com").firstname("Ada").lastname("Member")
                .password("x").role(Role.USER).state(true).balance(java.math.BigDecimal.ZERO).date_creation(new Date()).build());
        customerToken = "Bearer " + jwtService.generateToken(customer);
    }

    private ResultActions send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, String body) throws Exception {
        return mvc.perform(request.header("Authorization", adminToken).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private long createGroup(String name, Double discount) throws Exception {
        String body = json.writeValueAsString(new java.util.HashMap<>(java.util.Map.of("name", name, "discountPercentage", discount == null ? 0 : discount)));
        String response = send(post(API), body).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).get("id").asLong();
    }

    private JsonNode listed(long id) throws Exception {
        String response = mvc.perform(get(API).header("Authorization", adminToken)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        for (JsonNode group : json.readTree(response)) {
            if (group.get("id").asLong() == id) {
                return group;
            }
        }
        throw new AssertionError("group " + id + " not listed");
    }

    @Test
    void createValidatesNameAndDiscount() throws Exception {
        String name = "Resellers " + UUID.randomUUID();
        send(post(API), "{\"name\":\"  " + name + "  \",\"description\":\" \",\"discountPercentage\":10}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value(name))
                .andExpect(jsonPath("$.description").doesNotExist())
                .andExpect(jsonPath("$.discountPercentage").value(10.0))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.members").value(0));
        send(post(API), "{\"name\":\"" + name.toUpperCase() + "\"}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NAME_TAKEN"));
        send(post(API), "{\"name\":\"Other " + UUID.randomUUID() + "\",\"discountPercentage\":150}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_DISCOUNT"));
        send(post(API), "{\"name\":\"   \"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NAME_REQUIRED"));
    }

    @Test
    void removedMemberLosesServerAccess() throws Exception {
        long id = createGroup("Access " + UUID.randomUUID(), null);
        send(put(API + "/" + id + "/access"), "{\"servers\":true}").andExpect(status().isOk())
                .andExpect(jsonPath("$.serverAccess").value(true))
                .andExpect(jsonPath("$.shopAccess").value(false));
        assertThat(serverAccessService.hasServerAccess(customer)).isFalse();

        send(put(API + "/" + id + "/members"), "{\"userIds\":[" + customer.getId() + "]}").andExpect(status().isOk())
                .andExpect(jsonPath("$.added").value(1))
                .andExpect(jsonPath("$.members").value(1));
        assertThat(listed(id).get("members").asLong()).isEqualTo(1);
        assertThat(serverAccessService.hasServerAccess(customer)).isTrue();

        send(put(API + "/" + id + "/members"), "{\"userIds\":[]}").andExpect(status().isOk())
                .andExpect(jsonPath("$.removed").value(1))
                .andExpect(jsonPath("$.members").value(0));
        // The legacy check read every membership row, so removed members kept their access.
        assertThat(serverAccessService.hasServerAccess(customer)).isFalse();

        send(put(API + "/" + id + "/members"), "{\"userIds\":[2147480000]}").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("USER_NOT_FOUND"));
    }

    @Test
    void deactivatedGroupGivesNoAccessOrDiscount() throws Exception {
        String name = "Vip " + UUID.randomUUID();
        long id = createGroup(name, 20.0);
        send(put(API + "/" + id + "/access"), "{\"servers\":true,\"shop\":true}").andExpect(status().isOk());
        send(put(API + "/" + id + "/members"), "{\"userIds\":[" + customer.getId() + "]}").andExpect(status().isOk());
        assertThat(serverAccessService.hasServerAccess(customer)).isTrue();
        assertThat(shopAccessService.hasShopAccess(customer)).isTrue();
        assertThat(discountsService.computeDefaultGroupDiscount(customer.getId()))
                .hasValueSatisfying(d -> assertThat(d).isEqualByComparingTo("20"));

        send(put(API + "/" + id), "{\"name\":\"" + name + "\",\"discountPercentage\":20,\"active\":false}").andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));
        assertThat(serverAccessService.hasServerAccess(customer)).isFalse();
        assertThat(shopAccessService.hasShopAccess(customer)).isFalse();
        assertThat(discountsService.computeDefaultGroupDiscount(customer.getId())).isEmpty();
    }

    @Test
    void deleteRemovesTheGroupWithItsMembersAndRules() throws Exception {
        long id = createGroup("Doomed " + UUID.randomUUID(), 5.0);
        Server server = serverRepository.save(Server.builder().name_serv("S " + UUID.randomUUID()).state(true).active(true)
                .date_creation(new Date()).serverType(ServerType.CODE_BASED).build());
        send(put(API + "/" + id + "/access"), "{\"servers\":true,\"shop\":true}").andExpect(status().isOk());
        send(put(API + "/" + id + "/members"), "{\"userIds\":[" + customer.getId() + "]}").andExpect(status().isOk());
        restrictionService.blockGroupForServer(server.getId(), id);
        discountsService.setGroupServerDiscount(admin, server.getId(), id, new java.math.BigDecimal("7"));
        Notification notification = notificationRepository.save(Notification.builder().title("t").content("c")
                .type(NotificationType.values()[0]).displayType(NotificationDisplayType.DROPDOWN_NOTIFICATION)
                .createdAt(new Date()).expiresAt(new Date(System.currentTimeMillis() + 86_400_000L))
                .targetType(NotificationTargetType.SPECIFIC_USER_GROUPS).targetUserGroups(new java.util.HashSet<>(Set.of(id))).build());

        mvc.perform(delete(API + "/" + id).header("Authorization", adminToken)).andExpect(status().isNoContent());

        assertThat(groupRepository.findById(id)).isEmpty();
        mvc.perform(get("/api/v1/users/admin/users/" + customer.getId() + "/groups").header("Authorization", adminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.groupIds").isEmpty());
        assertThat(restrictionService.getBlockedGroupsForServer(server.getId())).isEmpty();
        assertThat(notificationRepository.findById(notification.getId())).isPresent();
        mvc.perform(delete(API + "/" + id).header("Authorization", adminToken)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("GROUP_NOT_FOUND"));
    }

    @Test
    void userGroupsCanBeSetFromTheUserSide() throws Exception {
        long first = createGroup("First " + UUID.randomUUID(), null);
        long second = createGroup("Second " + UUID.randomUUID(), null);
        String url = "/api/v1/users/admin/users/" + customer.getId() + "/groups";

        send(put(url), "{\"groupIds\":[" + second + "," + first + "]}").andExpect(status().isOk())
                .andExpect(jsonPath("$.groupIds[0]").value(first))
                .andExpect(jsonPath("$.groupIds[1]").value(second));
        send(put(url), "{\"groupIds\":[" + second + "]}").andExpect(status().isOk());
        mvc.perform(get(url).header("Authorization", adminToken)).andExpect(status().isOk())
                .andExpect(jsonPath("$.groupIds.length()").value(1))
                .andExpect(jsonPath("$.groupIds[0]").value(second));
        assertThat(listed(first).get("members").asLong()).isZero();
        send(put(url), "{\"groupIds\":[987654321]}").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("GROUP_NOT_FOUND"));
    }

    @Test
    void customersAreForbidden() throws Exception {
        mvc.perform(get(API).header("Authorization", customerToken)).andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/users/admin/users/" + customer.getId() + "/groups").header("Authorization", customerToken)
                .contentType(MediaType.APPLICATION_JSON).content("{\"groupIds\":[]}")).andExpect(status().isForbidden());
    }
}
