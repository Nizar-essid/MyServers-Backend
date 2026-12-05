package com.myservers.backend.users;

import com.myservers.backend.notifications.repositories.NotificationRecipientRepository;
import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.AdminRepository;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.servers.entities.Code;
import com.myservers.backend.servers.entities.CodeState;
import com.myservers.backend.servers.entities.OnDemandRequest;
import com.myservers.backend.servers.entities.RequestStatus;
import com.myservers.backend.servers.entities.Server;
import com.myservers.backend.servers.entities.ServerType;
import com.myservers.backend.servers.entities.Subscription;
import com.myservers.backend.servers.entities.SubscrptionState;
import com.myservers.backend.servers.repositories.CodeRepository;
import com.myservers.backend.servers.repositories.OnDemandRequestRepository;
import com.myservers.backend.servers.repositories.ServerRepository;
import com.myservers.backend.servers.repositories.SubscriptionRepository;
import com.myservers.backend.users.entities.BalanceChangeHistory;
import com.myservers.backend.users.repositories.BalanceChangeHistoryRepository;
import com.myservers.backend.users.services.BalanceChangeHistoryService;
import com.myservers.backend.users.services.UserBalanceService;
import com.myservers.backend.users.services.WalletService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.Date;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** API v2 for accounts, top-ups, on-demand requests, purchase cancellation and quotes. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@org.springframework.test.context.event.RecordApplicationEvents
class AdminUsersApiTests {

    private static final String AUTH = "Authorization";
    private static final String PASSWORD = "Correct-Horse-9";

    @Autowired private MockMvc mvc;
    @Autowired private org.springframework.test.context.event.ApplicationEvents events;
    @Autowired private AdminRepository adminRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private BalanceChangeHistoryService balanceChanges;
    @Autowired private BalanceChangeHistoryRepository balanceChangeRepository;
    @Autowired private UserBalanceService userBalanceService;
    @Autowired private WalletService walletService;
    @Autowired private ServerRepository serverRepository;
    @Autowired private CodeRepository codeRepository;
    @Autowired private SubscriptionRepository subscriptionRepository;
    @Autowired private OnDemandRequestRepository onDemandRequestRepository;
    @Autowired private NotificationRecipientRepository recipientRepository;
    @Autowired private org.springframework.transaction.support.TransactionTemplate transactions;

    private Admin admin;
    private String adminToken;
    private User customer;

    @BeforeEach
    void setUp() {
        admin = new Admin();
        admin.setEmail(unique("admin"));
        admin.setPassword(passwordEncoder.encode(PASSWORD));
        admin.setState(true);
        admin = adminRepository.save(admin);
        adminToken = "Bearer " + jwtService.generateToken(admin);
        customer = userRepository.save(User.builder().email(unique("customer")).firstname("Salma").lastname("Ben Ali")
                .password(passwordEncoder.encode(PASSWORD)).role(Role.USER).state(true).date_creation(new Date()).build());
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@example.com";
    }

    private BigDecimal balance(User user) {
        return userRepository.findById(user.getId()).orElseThrow().getBalance();
    }

    // ---- Accounts --------------------------------------------------------------------------------

    @Test
    void accountsAreSearchedAndPaged_disabledOnesStayListed() throws Exception {
        mvc.perform(get("/api/v1/users/admin/users").param("q", customer.getEmail().substring(0, 20)).header(AUTH, adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].email").value(customer.getEmail()))
                .andExpect(jsonPath("$.items[0].active").value(true))
                .andExpect(jsonPath("$.items[0].password").doesNotExist());

        mvc.perform(patch("/api/v1/users/admin/users/" + customer.getId()).header(AUTH, adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));
        mvc.perform(get("/api/v1/users/admin/users").param("q", "salma ben").param("status", "disabled").param("size", "100")
                        .header(AUTH, adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id == " + customer.getId() + ")]").exists());
        mvc.perform(get("/api/v1/users/admin/users").param("q", customer.getEmail()).param("status", "active").header(AUTH, adminToken))
                .andExpect(jsonPath("$.total").value(0));
    }

    @Test
    void creatingAnAccountRecordsItsStartingBalance_andEmailsALinkToChooseThePassword() throws Exception {
        String email = unique("new");
        // A password in the request is ignored: only the owner chooses it, through the link.
        mvc.perform(post("/api/v1/users/admin/users").header(AUTH, adminToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firstname\":\"Nour\",\"lastname\":\"T\",\"email\":\"" + email + "\",\"telephone\":\"22 123 456\",\"role\":\"USER\",\"balance\":12.5,\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.user.email").value(email))
                .andExpect(jsonPath("$.user.telephone").value("22123456"))
                .andExpect(jsonPath("$.user.balance").value(12.5))
                .andExpect(jsonPath("$.user.createdAt").value(notNullValue()))
                .andExpect(jsonPath("$.linkExpiresAt").value(notNullValue()))
                .andExpect(jsonPath("$.generatedPassword").doesNotExist());
        User created = userRepository.findByEmail(email).orElseThrow();
        assertThat(passwordEncoder.matches(PASSWORD, created.getPassword())).isFalse();
        assertThat(events.stream(com.myservers.backend.security.passwords.PasswordLinkIssued.class)).singleElement()
                .satisfies(e -> {
                    assertThat(e.email()).isEqualTo(email);
                    assertThat(e.purpose()).isEqualTo(com.myservers.backend.security.passwords.PasswordLink.Purpose.SETUP);
                });
        assertThat(balanceChangeRepository.findByUserOrderByChangeDateDesc(created)).singleElement()
                .satisfies(c -> assertThat(c.getAdmin().getId()).isEqualTo(admin.getId()));
        assertThat(walletService.mismatches()).noneMatch(m -> m.userId().equals(created.getId()));

        mvc.perform(post("/api/v1/users/admin/users").header(AUTH, adminToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firstname\":\"Nour\",\"email\":\"" + email.toUpperCase() + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_TAKEN"));
    }

    @Test
    void aPromotedCustomerBecomesARealAdministrator() throws Exception {
        mvc.perform(patch("/api/v1/users/admin/users/" + customer.getId()).header(AUTH, adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ADMIN"));
        assertThat(userRepository.findById(customer.getId()).orElseThrow()).isInstanceOf(Admin.class);

        // The promoted administrator can use screens that need the current Admin (they failed before).
        String promotedToken = "Bearer " + jwtService.generateToken(userRepository.findById(customer.getId()).orElseThrow());
        mvc.perform(post("/api/v1/users/admin/groups").header(AUTH, promotedToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Promoted " + UUID.randomUUID() + "\"}"))
                .andExpect(status().isCreated());

        mvc.perform(patch("/api/v1/users/admin/users/" + customer.getId()).header(AUTH, adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ADMIN_CANNOT_BE_DISABLED"));
    }

    @Test
    void administratorsCannotRemoveTheirOwnAccess() throws Exception {
        mvc.perform(patch("/api/v1/users/admin/users/" + admin.getId()).header(AUTH, adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"USER\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CANNOT_CHANGE_SELF"));
        mvc.perform(delete("/api/v1/users/admin/users/" + admin.getId()).header(AUTH, adminToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CANNOT_CHANGE_SELF"));
    }

    @Test
    void aDeletedAccountCannotSignIn_evenAnAdministrator() throws Exception {
        Admin other = new Admin();
        other.setEmail(unique("other-admin"));
        other.setPassword(passwordEncoder.encode(PASSWORD));
        other.setState(true);
        other = adminRepository.save(other);

        mvc.perform(delete("/api/v1/users/admin/users/" + customer.getId()).header(AUTH, adminToken))
                .andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/users/admin/users/" + other.getId()).header(AUTH, adminToken))
                .andExpect(status().isNoContent());

        mvc.perform(post("/api/v1/auth/login_mfa_user").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + customer.getEmail() + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/auth/login_mfa_admin").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + other.getEmail() + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/users/admin/groups").header(AUTH, "Bearer " + jwtService.generateToken(other)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/users/admin/users").param("q", customer.getEmail()).header(AUTH, adminToken))
                .andExpect(jsonPath("$.total").value(0));
        mvc.perform(patch("/api/v1/users/admin/users/" + customer.getId()).header(AUTH, adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"active\":true}"))
                .andExpect(status().isNotFound());
    }

    // ---- Top-ups ---------------------------------------------------------------------------------

    @Test
    void topUpsArePaidOrCancelled_andOnlyTheCancellationTakesTheMoneyBack() throws Exception {
        String created = mvc.perform(post("/api/v1/users/admin/balance-changes").header(AUTH, adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":" + customer.getId() + ",\"amount\":30,\"changeType\":\"ADD\",\"paymentStatus\":\"UNPAID\",\"description\":\"D17\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.paymentStatus").value("UNPAID"))
                .andExpect(jsonPath("$.adminEmail").value(admin.getEmail()))
                .andReturn().getResponse().getContentAsString();
        long id = Long.parseLong(created.replaceAll(".*\"id\":(\\d+).*", "$1"));
        assertThat(balance(customer)).isEqualByComparingTo("30");

        mvc.perform(get("/api/v1/users/admin/balance-changes").param("userId", String.valueOf(customer.getId())).header(AUTH, adminToken))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].userName").value("Salma Ben Ali"));

        mvc.perform(put("/api/v1/users/admin/balance-changes/" + id + "/payment-status").header(AUTH, adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"paymentStatus\":\"CANCELLED\"}"))
                .andExpect(status().isBadRequest());
        // The legacy endpoint refuses it too: it closed the top-up and left the money on the account.
        mvc.perform(put("/api/v1/balance-history/" + id + "/payment-status").header(AUTH, adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"paymentStatus\":\"CANCELLED\"}"))
                .andExpect(status().is4xxClientError());
        assertThat(balanceChangeRepository.findById(id).orElseThrow().getPaymentStatus()).isEqualTo(BalanceChangeHistory.PaymentStatus.UNPAID);

        mvc.perform(post("/api/v1/users/admin/balance-changes/" + id + "/cancel").header(AUTH, adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REASON_REQUIRED"));
        mvc.perform(post("/api/v1/users/admin/balance-changes/" + id + "/cancel").header(AUTH, adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"jamais payé\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paymentStatus").value("CANCELLED"));
        assertThat(balance(customer)).isEqualByComparingTo("0");
        mvc.perform(put("/api/v1/users/admin/balance-changes/" + id + "/payment-status").header(AUTH, adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"paymentStatus\":\"PAID\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_CANCELLED"));
    }

    @Test
    void cancellingAnUnpaidBalanceSettingKeepsPurchasesMadeSince() {
        balanceChanges.createBalanceChange(customer, admin, new BigDecimal("10"), BalanceChangeHistory.ChangeType.ADD,
                BalanceChangeHistory.PaymentStatus.PAID, null);
        BalanceChangeHistory set = balanceChanges.createBalanceChange(customer, admin, new BigDecimal("50"),
                BalanceChangeHistory.ChangeType.SET, BalanceChangeHistory.PaymentStatus.UNPAID, null);
        userBalanceService.deductBalance(Long.valueOf(customer.getId()), new BigDecimal("20"));

        balanceChanges.cancelHistory(set.getId(), "pas payé");

        // 30 left, minus the 40 the setting added: the 20 spent stays spent (it used to come back: 10).
        assertThat(balance(customer)).isEqualByComparingTo("-10");
    }

    // ---- On-demand requests, purchases, quotes ----------------------------------------------------

    @Test
    void aDecisionIsRecorded_refundsARejection_andTellsTheCustomer() throws Exception {
        Server server = serverRepository.save(Server.builder().name_serv("OD " + UUID.randomUUID()).state(true).active(true)
                .date_creation(new Date()).serverType(ServerType.ONDEMAND).price(new BigDecimal("15")).build());
        balanceChanges.createBalanceChange(customer, admin, new BigDecimal("40"), BalanceChangeHistory.ChangeType.ADD,
                BalanceChangeHistory.PaymentStatus.PAID, null);
        OnDemandRequest approved = request(server, "AA:00:00:00:00:01");
        OnDemandRequest rejected = request(server, "AA:00:00:00:00:02");

        mvc.perform(post("/api/v1/servers/admin/on-demand-requests/" + approved.getId() + "/decision").header(AUTH, adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"APPROVED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.processedBy").value(admin.getEmail()))
                .andExpect(jsonPath("$.adminNotes").doesNotExist());
        mvc.perform(post("/api/v1/servers/admin/on-demand-requests/" + approved.getId() + "/decision").header(AUTH, adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"REJECTED\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NOT_PENDING"));
        mvc.perform(post("/api/v1/servers/admin/on-demand-requests/" + rejected.getId() + "/decision").header(AUTH, adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"CANCELLED\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/servers/admin/on-demand-requests/" + rejected.getId() + "/decision").header(AUTH, adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"REJECTED\",\"notes\":\"Adresse MAC invalide\"}"))
                .andExpect(status().isOk());

        assertThat(balance(customer)).isEqualByComparingTo("55");
        java.util.List<String> titles = transactions.execute(s -> recipientRepository.findByUserId(customer.getId()).stream()
                .map(r -> r.getNotification().getTitle()).toList());
        assertThat(titles).contains("Demande acceptée", "Demande refusée");
        mvc.perform(get("/api/v1/servers/admin/on-demand-requests").param("status", "PENDING").header(AUTH, adminToken))
                .andExpect(jsonPath("$[?(@.id == " + rejected.getId() + ")]").isEmpty());
    }

    private OnDemandRequest request(Server server, String mac) {
        OnDemandRequest request = new OnDemandRequest(customer, server, mac, "key", new BigDecimal("15"), null, 12);
        return onDemandRequestRepository.save(request);
    }

    @Test
    void onlyAPurchaseWaitingForConfirmationCanBeCancelled() throws Exception {
        Server server = serverRepository.save(Server.builder().name_serv("Cancel " + UUID.randomUUID()).state(true).active(true)
                .date_creation(new Date()).serverType(ServerType.CODE_BASED).build());
        Code code = codeRepository.save(Code.builder().code_value("enc").dateCreation(new Date()).state(CodeState.REQUESTED)
                .subscriptionDuration(12).price(new BigDecimal("20")).originServer(server).build());
        Subscription purchase = subscriptionRepository.save(Subscription.builder().date_creation(new Date()).dateLatestUpdate(new Date())
                .state(SubscrptionState.INPROCESS).relatedCode(code).purchaser(customer).verificationCode("v-" + UUID.randomUUID()).build());

        mvc.perform(post("/api/v1/servers/admin/purchases/" + purchase.getIdSubscription() + "/cancel").header(AUTH, adminToken))
                .andExpect(status().isNoContent());
        assertThat(codeRepository.findById(code.getId()).orElseThrow().getState()).isEqualTo(CodeState.AVAILABLE);
        mvc.perform(post("/api/v1/servers/admin/purchases/" + purchase.getIdSubscription() + "/cancel").header(AUTH, adminToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_CANCELLED"));
        mvc.perform(post("/api/v1/servers/admin/purchases/999999/cancel").header(AUTH, adminToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void quoteStatusesAreValidated() throws Exception {
        mvc.perform(get("/api/v1/shop/admin/quotes").header(AUTH, adminToken)).andExpect(status().isOk());
        mvc.perform(put("/api/v1/shop/admin/quotes/999999/status").header(AUTH, adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"COMPLETED\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("QUOTE_NOT_FOUND"));
    }

    @Test
    void customersCannotUseTheseEndpoints() throws Exception {
        String customerToken = "Bearer " + jwtService.generateToken(customer);
        mvc.perform(get("/api/v1/users/admin/users").header(AUTH, customerToken)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/users/admin/balance-changes").header(AUTH, customerToken)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/servers/admin/on-demand-requests").header(AUTH, customerToken)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/shop/admin/quotes").header(AUTH, customerToken)).andExpect(status().isForbidden());
    }
}
