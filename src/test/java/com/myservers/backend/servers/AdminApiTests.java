package com.myservers.backend.servers;

import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.AdminRepository;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.security.encryption_decryption.EncryptionUtil;
import com.myservers.backend.servers.entities.Code;
import com.myservers.backend.servers.entities.CodeState;
import com.myservers.backend.servers.entities.Server;
import com.myservers.backend.servers.entities.ServerType;
import com.myservers.backend.servers.entities.Subscription;
import com.myservers.backend.servers.entities.SubscrptionState;
import com.myservers.backend.servers.repositories.CodeRepository;
import com.myservers.backend.servers.repositories.ServerRepository;
import com.myservers.backend.servers.repositories.SubscriptionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Date;
import java.util.UUID;

import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AdminApiTests {

    @Autowired private MockMvc mvc;
    @Autowired private AdminRepository adminRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private ServerRepository serverRepository;
    @Autowired private CodeRepository codeRepository;
    @Autowired private SubscriptionRepository subscriptionRepository;
    @Autowired private JwtService jwtService;

    private String adminToken;
    private String customerToken;
    private User customer;
    private Subscription sale;

    @BeforeEach
    void setUp() throws Exception {
        Admin admin = new Admin();
        admin.setEmail("admin-" + UUID.randomUUID() + "@example.com");
        admin.setPassword("x");
        admin.setState(true);
        adminToken = "Bearer " + jwtService.generateToken(adminRepository.save(admin));

        customer = userRepository.save(User.builder().email("c-" + UUID.randomUUID() + "@example.com").firstname("Sam").lastname("Buyer")
                .password("x").role(Role.USER).state(true).balance(java.math.BigDecimal.ZERO).date_creation(new Date()).build());
        customerToken = "Bearer " + jwtService.generateToken(customer);

        Server server = serverRepository.save(Server.builder().name_serv("Dash " + UUID.randomUUID()).state(true).active(true)
                .date_creation(new Date()).serverType(ServerType.CODE_BASED).build());
        Code code = codeRepository.save(Code.builder().code_value(EncryptionUtil.encrypt1("SUPPORT-42", "0123456789abcdef"))
                .dateCreation(new Date()).state(CodeState.PURCHASED).subscriptionDuration(12).price(new java.math.BigDecimal("50")).cost(new java.math.BigDecimal("30"))
                .originServer(server).build());
        sale = subscriptionRepository.save(Subscription.builder().date_creation(new Date()).dateLatestUpdate(new Date())
                .state(SubscrptionState.COMPLETED).relatedCode(code).purchaser(customer).priceAfterDiscount(new java.math.BigDecimal("45.0"))
                .verificationCode("v-" + UUID.randomUUID()).build());
    }

    @Test
    void dashboardReportsRealRevenueAndProfit() throws Exception {
        mvc.perform(get("/api/v1/servers/admin/dashboard?days=7").header("Authorization", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.current.revenue").value(greaterThanOrEqualTo(45.0)))
                .andExpect(jsonPath("$.current.profit").value(greaterThanOrEqualTo(15.0)))
                .andExpect(jsonPath("$.salesByDay.length()").value(7))
                .andExpect(jsonPath("$.customers.total").value(greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.queues.outOfStock").value(greaterThanOrEqualTo(1)));
    }

    @Test
    void queuesAreServedAloneForTheMenuCounters() throws Exception {
        // The test server's only code is sold: it counts as out of stock, not as low.
        mvc.perform(get("/api/v1/servers/admin/dashboard/queues").header("Authorization", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outOfStock").value(greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.lowStock").isNumber())
                .andExpect(jsonPath("$.onDemandPending").isNumber())
                .andExpect(jsonPath("$.quotesPending").isNumber());
        mvc.perform(get("/api/v1/servers/admin/dashboard/queues").header("Authorization", customerToken)).andExpect(status().isForbidden());
    }

    @Test
    void purchasesListIncludesCustomerAndMargin() throws Exception {
        mvc.perform(get("/api/v1/servers/admin/purchases").header("Authorization", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].customerEmail", hasItem(customer.getEmail())))
                .andExpect(jsonPath("$[?(@.id == " + sale.getIdSubscription() + ")].cost", hasItem(30.0)));
        mvc.perform(get("/api/v1/servers/admin/purchases/" + sale.getIdSubscription() + "/code").header("Authorization", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("SUPPORT-42"));
    }

    @Test
    void customersCannotReadAdminFigures() throws Exception {
        mvc.perform(get("/api/v1/servers/admin/dashboard").header("Authorization", customerToken)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/servers/admin/purchases").header("Authorization", customerToken)).andExpect(status().isForbidden());
    }
}
