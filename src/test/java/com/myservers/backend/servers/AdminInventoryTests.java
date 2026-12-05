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
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AdminInventoryTests {

    private static final String KEY = "0123456789abcdef";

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
    private Server server;
    private Code available;
    private Code reserved;
    private Code sold;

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

        server = serverRepository.save(Server.builder().name_serv("Stock " + UUID.randomUUID()).state(true).active(true)
                .date_creation(new Date()).serverType(ServerType.CODE_BASED).build());
        available = code("AVAIL-0001", CodeState.AVAILABLE, 12.3f, 8f);
        code("AVAIL-0002", CodeState.AVAILABLE, 12.3f, 9f);
        reserved = code("RESERVED-01", CodeState.REQUESTED, 12.3f, 8f);
        sold = code("SOLD-000001", CodeState.PURCHASED, 12.3f, 8f);
        code("DELETED-0001", CodeState.DELETED, 12.3f, 8f);
        subscriptionRepository.save(Subscription.builder().date_creation(new Date()).dateLatestUpdate(new Date())
                .state(SubscrptionState.COMPLETED).relatedCode(sold).purchaser(customer)
                .verificationCode("v-" + UUID.randomUUID()).build());
    }

    private Code code(String value, CodeState state, float price, float cost) throws Exception {
        return codeRepository.save(Code.builder().code_value(EncryptionUtil.encrypt1(value, KEY)).dateCreation(new Date())
                .state(state).subscriptionDuration(6).price(com.myservers.backend.users.services.Money.of(price)).cost(com.myservers.backend.users.services.Money.of(cost)).originServer(server).build());
    }

    @Test
    void inventoryReportsStockPerPricePoint() throws Exception {
        String group = "$[?(@.id == " + server.getId() + ")].groups[0]";
        mvc.perform(get("/api/v1/servers/admin/inventory").header("Authorization", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath(group + ".available", contains(2)))
                .andExpect(jsonPath(group + ".reserved", contains(1)))
                .andExpect(jsonPath(group + ".sold", contains(1)))
                .andExpect(jsonPath(group + ".costMin", contains(8.0)))
                .andExpect(jsonPath(group + ".costMax", contains(9.0)))
                .andExpect(jsonPath("$[?(@.id == " + server.getId() + ")].lowStock", contains(true)));
    }

    @Test
    void codeListShowsStatesAndBuyerButNeverValues() throws Exception {
        mvc.perform(get("/api/v1/servers/admin/servers/" + server.getId() + "/codes").header("Authorization", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(5))
                .andExpect(jsonPath("$[?(@.id == " + sold.getId() + ")].customerEmail", hasItem(customer.getEmail())))
                .andExpect(jsonPath("$[*].code").doesNotExist())
                .andExpect(jsonPath("$[*].code_value").doesNotExist());
    }

    @Test
    void revealDecryptsOnTheServerWithoutCaching() throws Exception {
        mvc.perform(get("/api/v1/servers/admin/codes/" + available.getId() + "/value").header("Authorization", adminToken))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value("AVAIL-0001"));
    }

    @Test
    void importDryRunReportsProblemsAndSavesNothing() throws Exception {
        String body = """
                {"durationMonths": 3, "price": 20, "cost": 11,
                 "codes": ["NEW-CODE-1", "  NEW-CODE-1 ", "abc", "SOLD-000001", "AVAIL-0002", "DELETED-0001", "", "NEW-CODE-2"]}""";
        long before = codeRepository.count();
        mvc.perform(post("/api/v1/servers/admin/servers/" + server.getId() + "/codes/import?dryRun=true")
                        .header("Authorization", adminToken).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.received").value(7))
                .andExpect(jsonPath("$.toAdd").value(3))
                .andExpect(jsonPath("$.added").value(0))
                .andExpect(jsonPath("$.invalid", contains("abc")))
                .andExpect(jsonPath("$.duplicatesInBatch", contains("NEW-CODE-1")))
                .andExpect(jsonPath("$.alreadyInStock", contains("SOLD-000001", "AVAIL-0002")));
        assertThat(codeRepository.count()).isEqualTo(before);

        mvc.perform(post("/api/v1/servers/admin/servers/" + server.getId() + "/codes/import")
                        .header("Authorization", adminToken).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.added").value(3));
        List<Code> added = codeRepository.findByOriginServer_Id(server.getId()).stream()
                .filter(c -> c.getSubscriptionDuration() == 3).toList();
        assertThat(added).hasSize(3).allSatisfy(c -> {
            assertThat(c.getState()).isEqualTo(CodeState.AVAILABLE);
            assertThat(c.getPrice()).isEqualByComparingTo("20");
            assertThat(c.getCost()).isEqualByComparingTo("11");
        });
    }

    @Test
    void importRejectsOnDemandServersAndBadPrices() throws Exception {
        Server onDemand = serverRepository.save(Server.builder().name_serv("OD " + UUID.randomUUID()).state(true)
                .date_creation(new Date()).serverType(ServerType.ONDEMAND).price(new java.math.BigDecimal("10.0")).build());
        mvc.perform(post("/api/v1/servers/admin/servers/" + onDemand.getId() + "/codes/import")
                        .header("Authorization", adminToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"durationMonths\":1,\"price\":5,\"codes\":[\"ABCDEF\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NOT_CODE_BASED"));
        mvc.perform(post("/api/v1/servers/admin/servers/" + server.getId() + "/codes/import")
                        .header("Authorization", adminToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"durationMonths\":1,\"price\":0,\"codes\":[\"ABCDEF\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void groupUpdateOnlyMovesAvailableCodes() throws Exception {
        mvc.perform(put("/api/v1/servers/admin/servers/" + server.getId() + "/code-groups")
                        .header("Authorization", adminToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fromDurationMonths\":6,\"fromPrice\":12.3,\"durationMonths\":12,\"price\":25,\"cost\":15}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updated").value(2))
                .andExpect(jsonPath("$.untouchedReserved").value(1))
                .andExpect(jsonPath("$.untouchedSold").value(1));

        assertThat(codeRepository.findById(available.getId()).orElseThrow())
                .satisfies(c -> {
                    assertThat(c.getState()).isEqualTo(CodeState.AVAILABLE);
                    assertThat(c.getSubscriptionDuration()).isEqualTo(12);
                    assertThat(c.getPrice()).isEqualByComparingTo("25");
                    assertThat(c.getCost()).isEqualByComparingTo("15");
                });
        assertThat(codeRepository.findById(sold.getId()).orElseThrow().getPrice()).isEqualByComparingTo("12.3");
        assertThat(codeRepository.findById(reserved.getId()).orElseThrow().getState()).isEqualTo(CodeState.REQUESTED);
    }

    @Test
    void groupUpdateWithoutCostKeepsEachCodesCost() throws Exception {
        mvc.perform(put("/api/v1/servers/admin/servers/" + server.getId() + "/code-groups")
                        .header("Authorization", adminToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fromDurationMonths\":6,\"fromPrice\":12.3,\"durationMonths\":6,\"price\":14,\"cost\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updated").value(2));
        assertThat(codeRepository.findByOriginServer_Id(server.getId()).stream()
                .filter(c -> c.getState() == CodeState.AVAILABLE).map(c -> c.getCost().doubleValue()).toList())
                .containsExactlyInAnyOrder(8.0, 9.0);
    }

    @Test
    void visibilityHidesTheServerFromTheCatalog() throws Exception {
        mvc.perform(put("/api/v1/servers/admin/servers/" + server.getId() + "/visibility")
                        .header("Authorization", adminToken).contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                .andExpect(status().isNoContent());
        assertThat(serverRepository.findById(server.getId()).orElseThrow().getActive()).isFalse();
    }

    @Test
    void customersCannotUseTheInventory() throws Exception {
        mvc.perform(get("/api/v1/servers/admin/inventory").header("Authorization", customerToken)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/servers/admin/codes/" + available.getId() + "/value").header("Authorization", customerToken))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/servers/admin/servers/" + server.getId() + "/codes/import")
                        .header("Authorization", customerToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"durationMonths\":1,\"price\":5,\"codes\":[\"ABCDEF\"]}"))
                .andExpect(status().isForbidden());
    }
}
