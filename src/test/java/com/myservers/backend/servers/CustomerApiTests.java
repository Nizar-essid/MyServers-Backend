package com.myservers.backend.servers;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.repositories.AdminRepository;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.security.encryption_decryption.EncryptionUtil;
import com.myservers.backend.servers.entities.Code;
import com.myservers.backend.servers.entities.CodeState;
import com.myservers.backend.servers.entities.Server;
import com.myservers.backend.servers.entities.ServerType;
import com.myservers.backend.servers.repositories.CodeRepository;
import com.myservers.backend.servers.repositories.ServerRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Date;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Customer API v2: catalog, one-step checkout and server-side code reveal. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CustomerApiTests {

    private static final String AES_KEY = "0123456789abcdef"; // test profile key
    private static final String AUTH = "Authorization";

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private ServerRepository serverRepository;
    @Autowired private CodeRepository codeRepository;
    @Autowired private AdminRepository adminRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;

    private Server server;
    private Admin buyer;
    private String token;

    @BeforeEach
    void setUp() throws Exception {
        server = serverRepository.save(Server.builder().name_serv("Catalog " + UUID.randomUUID()).state(true).active(true)
                .date_creation(new Date()).serverType(ServerType.CODE_BASED).build());
        for (String value : new String[]{"ABC-111", "ABC-222"}) {
            codeRepository.save(Code.builder().code_value(EncryptionUtil.encrypt1(value, AES_KEY)).dateCreation(new Date())
                    .state(CodeState.AVAILABLE).subscriptionDuration(12).price(new java.math.BigDecimal("30")).originServer(server).build());
        }
        buyer = newBuyer(100f);
        token = "Bearer " + jwtService.generateToken(buyer);
    }

    @Test
    void catalogShowsStockPerOffer() throws Exception {
        JsonNode catalog = json.readTree(mvc.perform(get("/api/v1/servers/basic/catalog").header(AUTH, token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode mine = null;
        for (JsonNode node : catalog.get("servers")) {
            if (node.get("id").asLong() == server.getId()) {
                mine = node;
            }
        }
        assertThat(mine).isNotNull();
        assertThat(mine.get("offers")).hasSize(1);
        assertThat(mine.get("offers").get(0).get("inStock").asLong()).isEqualTo(2);
        assertThat(mine.get("offers").get(0).get("price").asDouble()).isEqualTo(30.0);
    }

    @Test
    void checkoutChargesOnceAndRevealsTheCodeToItsOwnerOnly() throws Exception {
        JsonNode result = json.readTree(mvc.perform(post("/api/v1/servers/basic/purchases").header(AUTH, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"serverId\":" + server.getId() + ",\"durationMonths\":12,\"price\":30}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amountPaid").value(30.0))
                .andExpect(jsonPath("$.balance").value(70.0))
                .andReturn().getResponse().getContentAsString());
        long purchaseId = result.get("purchaseId").asLong();

        mvc.perform(get("/api/v1/servers/basic/purchases/" + purchaseId + "/code").header(AUTH, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(org.hamcrest.Matchers.anyOf(
                        org.hamcrest.Matchers.is("ABC-111"), org.hamcrest.Matchers.is("ABC-222"))));

        mvc.perform(post("/api/v1/servers/basic/purchases/" + purchaseId + "/pay").header(AUTH, token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_PAID"));

        String otherToken = "Bearer " + jwtService.generateToken(newBuyer(100f));
        mvc.perform(get("/api/v1/servers/basic/purchases/" + purchaseId + "/code").header(AUTH, otherToken))
                .andExpect(status().isNotFound());

        assertThat(userRepository.findById(buyer.getId()).orElseThrow().getBalance()).isEqualByComparingTo("70");
    }

    @Test
    void insufficientBalanceRollsTheWholePurchaseBack() throws Exception {
        String poorToken = "Bearer " + jwtService.generateToken(newBuyer(10f));

        mvc.perform(post("/api/v1/servers/basic/purchases").header(AUTH, poorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"serverId\":" + server.getId() + ",\"durationMonths\":12,\"price\":30}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_BALANCE"));

        long available = codeRepository.findByOriginServer_IdAndState(server.getId(), CodeState.AVAILABLE).size();
        assertThat(available).isEqualTo(2);
    }

    @Test
    void unknownOffersAreOutOfStock() throws Exception {
        mvc.perform(post("/api/v1/servers/basic/purchases").header(AUTH, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"serverId\":" + server.getId() + ",\"durationMonths\":6,\"price\":30}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUT_OF_STOCK"));
    }

    private Admin newBuyer(float balance) {
        // Administrators always have catalog access, which keeps the fixture free of group setup.
        Admin admin = new Admin();
        admin.setEmail("buyer-" + UUID.randomUUID() + "@example.com");
        admin.setFirstname("Test");
        admin.setLastname("Buyer");
        admin.setPassword("not-used");
        admin.setState(true);
        admin.setBalance(new java.math.BigDecimal(Float.toString(balance)));
        return adminRepository.save(admin);
    }
}
