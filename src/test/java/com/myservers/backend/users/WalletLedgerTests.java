package com.myservers.backend.users;

import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.AdminRepository;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.security.encryption_decryption.EncryptionUtil;
import com.myservers.backend.servers.classes.GeneralResponse;
import com.myservers.backend.servers.classes.ProcessOnDemandRequestRequest;
import com.myservers.backend.servers.entities.Code;
import com.myservers.backend.servers.entities.CodeState;
import com.myservers.backend.servers.entities.OnDemandRequest;
import com.myservers.backend.servers.entities.RequestStatus;
import com.myservers.backend.servers.entities.Server;
import com.myservers.backend.servers.entities.ServerType;
import com.myservers.backend.servers.repositories.CodeRepository;
import com.myservers.backend.servers.repositories.OnDemandRequestRepository;
import com.myservers.backend.servers.repositories.ServerRepository;
import com.myservers.backend.servers.services.OnDemandRequestService;
import com.myservers.backend.users.entities.BalanceChangeHistory;
import com.myservers.backend.users.entities.WalletEntry;
import com.myservers.backend.users.repositories.WalletEntryRepository;
import com.myservers.backend.users.services.BalanceChangeHistoryService;
import com.myservers.backend.users.services.WalletService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Wallet ledger: every balance movement is an entry, amounts are exact, and the balance is their sum. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class WalletLedgerTests {

    private static final String AUTH = "Authorization";

    @Autowired private MockMvc mvc;
    @Autowired private AdminRepository adminRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private ServerRepository serverRepository;
    @Autowired private CodeRepository codeRepository;
    @Autowired private OnDemandRequestRepository onDemandRequestRepository;
    @Autowired private WalletEntryRepository entryRepository;
    @Autowired private BalanceChangeHistoryService balanceChanges;
    @Autowired private OnDemandRequestService onDemandRequests;
    @Autowired private WalletService walletService;
    @Autowired private JwtService jwtService;

    private Admin admin;
    private String adminToken;
    private User customer;
    private String customerToken;

    @BeforeEach
    void setUp() throws Exception {
        admin = new Admin();
        admin.setEmail("admin-" + UUID.randomUUID() + "@example.com");
        admin.setPassword("x");
        admin.setState(true);
        admin = adminRepository.save(admin);
        adminToken = "Bearer " + jwtService.generateToken(admin);
        customer = userRepository.save(User.builder().email("c-" + UUID.randomUUID() + "@example.com").firstname("C").lastname("L")
                .password("x").role(Role.USER).state(true).date_creation(new Date()).build());
        customerToken = "Bearer " + jwtService.generateToken(customer);

        // A group that opens the catalog to the customer.
        String group = mvc.perform(post("/api/v1/users/admin/groups").header(AUTH, adminToken).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Wallet " + UUID.randomUUID() + "\"}")).andReturn().getResponse().getContentAsString();
        long groupId = Long.parseLong(group.replaceAll(".*\"id\":(\\d+).*", "$1"));
        mvc.perform(put("/api/v1/users/admin/groups/" + groupId + "/access").header(AUTH, adminToken)
                .contentType(MediaType.APPLICATION_JSON).content("{\"servers\":true,\"shop\":false}")).andExpect(status().isOk());
        mvc.perform(put("/api/v1/users/admin/groups/" + groupId + "/members").header(AUTH, adminToken)
                .contentType(MediaType.APPLICATION_JSON).content("{\"userIds\":[" + customer.getId() + "]}")).andExpect(status().isOk());
    }

    private BigDecimal balance() {
        return userRepository.findById(customer.getId()).orElseThrow().getBalance();
    }

    private List<WalletEntry> entries() {
        return entryRepository.findByUserIdOrderByIdDesc(customer.getId(), PageRequest.of(0, 50)).getContent();
    }

    private BigDecimal sumOfEntries() {
        return entries().stream().map(WalletEntry::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private BalanceChangeHistory topUp(double amount, BalanceChangeHistory.PaymentStatus status, String note) {
        return balanceChanges.createBalanceChange(customer, admin, BigDecimal.valueOf(amount), BalanceChangeHistory.ChangeType.ADD, status, note);
    }

    @Test
    void topUpAndPurchaseAreRecordedWithTheirReferences() throws Exception {
        Server server = serverRepository.save(Server.builder().name_serv("Ledger " + UUID.randomUUID()).state(true).active(true)
                .date_creation(new Date()).serverType(ServerType.CODE_BASED).build());
        codeRepository.save(Code.builder().code_value(EncryptionUtil.encrypt1("LEDGER-1", "0123456789abcdef")).dateCreation(new Date())
                .state(CodeState.AVAILABLE).subscriptionDuration(12).price(new java.math.BigDecimal("12.3")).originServer(server).build());
        topUp(50, BalanceChangeHistory.PaymentStatus.UNPAID, "Versement D17 attendu");

        mvc.perform(post("/api/v1/servers/basic/purchases").header(AUTH, customerToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"serverId\":" + server.getId() + ",\"durationMonths\":12,\"price\":12.3}"))
                .andExpect(status().isOk());

        assertThat(balance()).isEqualByComparingTo("37.7");
        assertThat(sumOfEntries()).isEqualByComparingTo(balance());

        mvc.perform(get("/api/v1/servers/basic/wallet").header(AUTH, customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(37.7))
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.entries[0].kind").value("PURCHASE"))
                .andExpect(jsonPath("$.entries[0].amount").value(-12.3))
                .andExpect(jsonPath("$.entries[0].label").value(server.getName_serv()))
                .andExpect(jsonPath("$.entries[1].kind").value("TOP_UP"))
                .andExpect(jsonPath("$.entries[1].amount").value(50.0))
                .andExpect(jsonPath("$.entries[1].description").value(nullValue()))
                .andExpect(jsonPath("$.entries[1].admin").value(nullValue()));

        mvc.perform(get("/api/v1/users/admin/users/" + customer.getId() + "/wallet").header(AUTH, adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entries[1].description").value("Versement D17 attendu"))
                .andExpect(jsonPath("$.entries[1].admin").value(admin.getEmail()))
                .andExpect(jsonPath("$.entries[1].referenceType").value("BALANCE_CHANGE"));

        assertThat(walletService.mismatches()).noneMatch(m -> m.userId().equals(customer.getId()));
    }

    @Test
    void cancellingAnUnpaidTopUpIsAnEntryToo() {
        BalanceChangeHistory change = topUp(20, BalanceChangeHistory.PaymentStatus.UNPAID, "à payer");
        balanceChanges.cancelHistory(change.getId(), "jamais payé");

        assertThat(balance()).isEqualByComparingTo("0");
        assertThat(entries()).extracting(WalletEntry::getKind)
                .containsExactly(WalletEntry.Kind.CANCELLATION, WalletEntry.Kind.TOP_UP);
        assertThat(entries().get(0).getAmount()).isEqualByComparingTo("-20");
        assertThat(entries().get(0).getDescription()).isEqualTo("jamais payé");
    }

    @Test
    void amountsAreExact() {
        topUp(0.1, BalanceChangeHistory.PaymentStatus.PAID, null);
        topUp(0.2, BalanceChangeHistory.PaymentStatus.PAID, null);
        assertThat(balance()).isEqualByComparingTo("0.3");
        assertThat(balance().scale()).isEqualTo(3);
        assertThat(entries().get(0).getBalanceAfter()).isEqualByComparingTo("0.3");
    }

    @Test
    void onDemandPaymentAndRefundAreRecorded_andOnlyApproveOrRejectIsAccepted() {
        Server server = serverRepository.save(Server.builder().name_serv("OnDemand " + UUID.randomUUID()).state(true).active(true)
                .date_creation(new Date()).serverType(ServerType.ONDEMAND).price(new java.math.BigDecimal("15.5")).build());
        topUp(40, BalanceChangeHistory.PaymentStatus.PAID, null);

        GeneralResponse created = onDemandRequests.createOnDemandRequest(customer, server.getId(), "AA:BB:CC:DD:EE:" + (10 + (int) (Math.random() * 89)),
                "key", 12);
        assertThat(created.getStatus()).isEqualTo(200L);
        assertThat(balance()).isEqualByComparingTo("24.5");
        OnDemandRequest request = onDemandRequestRepository.findAll().stream()
                .filter(r -> r.getUser().getId().equals(customer.getId())).findFirst().orElseThrow();

        GeneralResponse cancelled = onDemandRequests.processOnDemandRequest(admin,
                ProcessOnDemandRequestRequest.builder().requestId(request.getId()).status(RequestStatus.CANCELLED).build());
        assertThat(cancelled.getStatus()).isEqualTo(400L);
        assertThat(onDemandRequestRepository.findById(request.getId()).orElseThrow().getStatus()).isEqualTo(RequestStatus.PENDING);

        GeneralResponse rejected = onDemandRequests.processOnDemandRequest(admin,
                ProcessOnDemandRequestRequest.builder().requestId(request.getId()).status(RequestStatus.REJECTED).build());
        assertThat(rejected.getStatus()).isEqualTo(200L);
        assertThat(balance()).isEqualByComparingTo("40");
        assertThat(entries()).extracting(WalletEntry::getKind)
                .containsExactly(WalletEntry.Kind.REFUND, WalletEntry.Kind.ON_DEMAND, WalletEntry.Kind.TOP_UP);
        assertThat(entries().get(0).getReferenceId()).isEqualTo(request.getId());
        assertThat(sumOfEntries()).isEqualByComparingTo(balance());
    }

    @Test
    void customersCannotReadOtherWalletsOrTheCheck() throws Exception {
        mvc.perform(get("/api/v1/users/admin/users/" + customer.getId() + "/wallet").header(AUTH, customerToken))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/users/admin/wallet/check").header(AUTH, customerToken))
                .andExpect(status().isForbidden());
    }
}
