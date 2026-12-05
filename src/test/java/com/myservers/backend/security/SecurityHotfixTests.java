package com.myservers.backend.security;

import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.AdminRepository;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.servers.entities.Code;
import com.myservers.backend.servers.entities.CodeState;
import com.myservers.backend.servers.entities.Server;
import com.myservers.backend.servers.entities.ServerType;
import com.myservers.backend.servers.entities.Subscription;
import com.myservers.backend.servers.entities.SubscrptionState;
import com.myservers.backend.servers.repositories.CodeRepository;
import com.myservers.backend.servers.repositories.ServerRepository;
import com.myservers.backend.servers.repositories.SubscriptionRepository;
import java.util.Date;
import dev.samstevens.totp.code.DefaultCodeGenerator;
import dev.samstevens.totp.code.HashingAlgorithm;
import dev.samstevens.totp.secret.DefaultSecretGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Regression tests for the Phase 0 security hotfixes (see docs/REBUILD_PLAN.md, section 4.1).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SecurityHotfixTests {

    private static final String AUTHORIZATION = "Authorization";
    private static final String CUSTOMER_PASSWORD = "Customer#2026";

    @Autowired private MockMvc mvc;
    @Autowired private UserRepository userRepository;
    @Autowired private AdminRepository adminRepository;
    @Autowired private JwtService jwtService;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private ServerRepository serverRepository;
    @Autowired private CodeRepository codeRepository;
    @Autowired private SubscriptionRepository subscriptionRepository;

    private User customer;
    private Admin admin;
    private String customerToken;
    private String adminToken;

    @BeforeEach
    void createAccounts() {
        customer = userRepository.save(User.builder()
                .email(unique("customer"))
                .firstname("Test")
                .lastname("Customer")
                .password(passwordEncoder.encode(CUSTOMER_PASSWORD))
                .role(Role.USER)
                .state(true)
                .balance(new java.math.BigDecimal("100"))
                .build());

        Admin newAdmin = new Admin();
        newAdmin.setEmail(unique("admin"));
        newAdmin.setFirstname("Test");
        newAdmin.setLastname("Admin");
        newAdmin.setPassword(passwordEncoder.encode("Admin#2026"));
        newAdmin.setState(true);
        admin = adminRepository.save(newAdmin);

        customerToken = "Bearer " + jwtService.generateToken(customer);
        adminToken = "Bearer " + jwtService.generateToken(admin);
    }

    @Test
    void publicRegistrationNoLongerCreatesAccounts() throws Exception {
        long admins = adminRepository.count();
        long users = userRepository.count();

        mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"intruder@example.com\",\"password\":\"Intruder#1\",\"firstname\":\"I\",\"lastName\":\"X\"}"))
                .andExpect(status().is4xxClientError());

        assertThat(adminRepository.count()).isEqualTo(admins);
        assertThat(userRepository.count()).isEqualTo(users);
    }

    @Test
    void repositoriesAreNotExportedAsRestEndpoints() throws Exception {
        for (String path : List.of("/users", "/codes", "/userBalances", "/admins")) {
            mvc.perform(get(path).header(AUTHORIZATION, customerToken)).andExpect(status().isNotFound());
        }
    }

    @Test
    void customersCannotCallAdministrationEndpoints() throws Exception {
        mvc.perform(post("/api/v1/users/basic/upadteRole_users/" + customer.getId())
                        .header(AUTHORIZATION, customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + customer.getId() + ",\"role\":\"ADMIN\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/users/balances/add/" + customer.getId())
                        .header(AUTHORIZATION, customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":1000}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/users/basic/upadtePasswd_users")
                        .header(AUTHORIZATION, customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + admin.getId() + ",\"password\":\"taken-over\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/statistics/admin/get_statistics")
                        .header(AUTHORIZATION, customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/user-group-assignments/all-users").header(AUTHORIZATION, customerToken))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/balance-history/all").header(AUTHORIZATION, customerToken))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/users/groups/all").header(AUTHORIZATION, customerToken))
                .andExpect(status().isForbidden());

        User reloaded = userRepository.findById(customer.getId()).orElseThrow();
        assertThat(reloaded.getRole()).isEqualTo(Role.USER);
        assertThat(reloaded.getBalance()).isEqualByComparingTo("100");
    }

    @Test
    void administratorsKeepTheirAccess() throws Exception {
        mvc.perform(get("/api/v1/users/basic/get_users").header(AUTHORIZATION, adminToken))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/users/balances/all").header(AUTHORIZATION, adminToken))
                .andExpect(status().isOk());
    }

    @Test
    void customersKeepTheirSelfServiceEndpoints() throws Exception {
        mvc.perform(get("/api/v1/users/basic/get_user_details").header(AUTHORIZATION, customerToken))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/applications/active").header(AUTHORIZATION, customerToken))
                .andExpect(status().isOk());
    }

    @Test
    void anonymousUploadsAreRejected() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "../../evil.jsp", "image/png", "<% evil %>".getBytes());
        mvc.perform(multipart("/api/v1/files/basic/upload").file(file)).andExpect(status().isForbidden());
    }

    @Test
    void uploadsMustBeRealImagesAndGetRandomNames() throws Exception {
        MockMultipartFile fake = new MockMultipartFile("file", "../../evil.jsp", "image/png", "<% evil %>".getBytes());
        mvc.perform(multipart("/api/v1/files/basic/upload").file(fake).header(AUTHORIZATION, adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(400));

        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D};
        MockMultipartFile image = new MockMultipartFile("file", "../../logo.png", "image/png", png);
        mvc.perform(multipart("/api/v1/files/basic/upload").file(image).header(AUTHORIZATION, adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(200))
                .andExpect(jsonPath("$.result", matchesPattern("[0-9a-f-]{36}\\.png")));
    }

    @Test
    void forgedAndNonSessionTokensAreRejected() throws Exception {
        mvc.perform(get("/api/v1/users/basic/get_user_details").header(AUTHORIZATION, "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized());

        // Correctly signed, but not an access token (as the former password-reset tokens).
        String otherType = io.jsonwebtoken.Jwts.builder()
                .claim(JwtService.TYPE_CLAIM, "pwd_reset")
                .subject(customer.getEmail())
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(jwtService.getSigningKey(), io.jsonwebtoken.Jwts.SIG.HS256)
                .compact();
        mvc.perform(get("/api/v1/users/basic/get_user_details").header(AUTHORIZATION, "Bearer " + otherType))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void deactivatedCustomersAreBlocked() throws Exception {
        customer.setState(false);
        userRepository.save(customer);

        mvc.perform(get("/api/v1/users/basic/get_user_details").header(AUTHORIZATION, customerToken))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/auth/login_mfa_user")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(credentials(customer.getEmail(), CUSTOMER_PASSWORD)))
                .andExpect(status().isForbidden());
    }

    @Test
    void wrongPasswordAndUnknownEmailGetTheSameAnswer() throws Exception {
        mvc.perform(post("/api/v1/auth/login_mfa_user")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(credentials(customer.getEmail(), "wrong-password")))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/auth/login_mfa_user")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(credentials("nobody-" + UUID.randomUUID() + "@example.com", "whatever")))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/auth/login_mfa_user")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(credentials(customer.getEmail(), CUSTOMER_PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mfaEnabled").value(false))
                .andExpect(jsonPath("$.token").isNotEmpty());
    }

    @Test
    void customersCannotSignInToTheAdminArea() throws Exception {
        mvc.perform(post("/api/v1/auth/login_mfa_admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(credentials(customer.getEmail(), CUSTOMER_PASSWORD)))
                .andExpect(status().isForbidden());
    }

    @Test
    void aOneTimeCodeAloneNoLongerSignsIn() throws Exception {
        String secret = new DefaultSecretGenerator().generate();
        customer.setSecret(secret);
        customer.setMfaEnabled(true);
        userRepository.save(customer);
        String verify = "{\"email\":\"" + customer.getEmail() + "\",\"code\":\"" + currentCode(secret) + "\"}";

        // Without the password step: refused.
        mvc.perform(post("/api/v1/auth/verify_mfa").contentType(MediaType.APPLICATION_JSON).content(verify))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.token").doesNotExist());

        // Password first, then the code: accepted.
        mvc.perform(post("/api/v1/auth/login_mfa_user")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(credentials(customer.getEmail(), CUSTOMER_PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mfaEnabled").value(true))
                .andExpect(jsonPath("$.token").doesNotExist());
        mvc.perform(post("/api/v1/auth/verify_mfa").contentType(MediaType.APPLICATION_JSON).content(verify))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(200))
                .andExpect(jsonPath("$.token").isNotEmpty());
    }

    @Test
    void repeatedPasswordGuessesAreThrottled() throws Exception {
        for (int attempt = 1; attempt <= 10; attempt++) {
            mvc.perform(post("/api/v1/auth/login_mfa_user")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(credentials(customer.getEmail(), "guess-" + attempt)))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(post("/api/v1/auth/login_mfa_user")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(credentials(customer.getEmail(), CUSTOMER_PASSWORD)))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void unpaidPurchasesDoNotRevealTheirCode() throws Exception {
        Server server = serverRepository.save(Server.builder().name_serv("S " + UUID.randomUUID()).state(true).active(true)
                .date_creation(new Date()).serverType(ServerType.CODE_BASED).build());
        for (SubscrptionState state : List.of(SubscrptionState.INPROCESS, SubscrptionState.COMPLETED)) {
            Code code = codeRepository.save(Code.builder().code_value("secret-" + state).dateCreation(new Date())
                    .state(state == SubscrptionState.COMPLETED ? CodeState.PURCHASED : CodeState.REQUESTED)
                    .subscriptionDuration(12).price(new java.math.BigDecimal("10")).originServer(server).build());
            subscriptionRepository.save(Subscription.builder().date_creation(new Date()).dateLatestUpdate(new Date())
                    .state(state).relatedCode(code).purchaser(customer).verificationCode("v-" + UUID.randomUUID()).build());
        }

        mvc.perform(get("/api/v1/servers/basic/getPurshasedCodes").header(AUTHORIZATION, customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.purchase_state == 'INPROCESS')].code_value", org.hamcrest.Matchers.contains(org.hamcrest.Matchers.nullValue())))
                .andExpect(jsonPath("$.data[?(@.purchase_state == 'COMPLETED')].code_value").isNotEmpty())
                .andExpect(jsonPath("$.data[0].checksum").doesNotExist());
    }

    @Test
    void userEntitiesNeverExposeSecrets() throws Exception {
        customer.setSecret("TOTPSECRET");
        userRepository.save(customer);
        String json = new tools.jackson.databind.ObjectMapper().writeValueAsString(userRepository.findById(customer.getId()).orElseThrow());
        assertThat(json).doesNotContain("password").doesNotContain("TOTPSECRET");
    }

    private static String credentials(String email, String password) {
        return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@example.com";
    }

    private static String currentCode(String secret) throws Exception {
        long counter = Math.floorDiv(System.currentTimeMillis() / 1000, 30);
        return new DefaultCodeGenerator(HashingAlgorithm.SHA1, 6).generate(secret, counter);
    }
}
