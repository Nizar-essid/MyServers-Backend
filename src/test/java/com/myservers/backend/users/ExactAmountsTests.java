package com.myservers.backend.users;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.AdminRepository;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.security.encryption_decryption.EncryptionUtil;
import com.myservers.backend.servers.classes.addCodeDetails;
import com.myservers.backend.servers.entities.Code;
import com.myservers.backend.servers.entities.CodeState;
import com.myservers.backend.servers.entities.Server;
import com.myservers.backend.servers.entities.ServerType;
import com.myservers.backend.servers.repositories.CodeRepository;
import com.myservers.backend.servers.repositories.ServerRepository;
import com.myservers.backend.servers.services.DiscountsService;
import com.myservers.backend.users.entities.BalanceChangeHistory;
import com.myservers.backend.users.entities.WalletEntry;
import com.myservers.backend.users.repositories.WalletEntryRepository;
import com.myservers.backend.users.services.BalanceChangeHistoryService;
import com.myservers.backend.users.services.Money;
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
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Prices, discounts and balance edits are exact decimals, and every balance edit is in the ledger. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ExactAmountsTests {

    private static final String AUTH = "Authorization";

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private AdminRepository adminRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private ServerRepository serverRepository;
    @Autowired private CodeRepository codeRepository;
    @Autowired private WalletEntryRepository entryRepository;
    @Autowired private BalanceChangeHistoryService balanceChanges;
    @Autowired private DiscountsService discountsService;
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

        String group = mvc.perform(post("/api/v1/users/admin/groups").header(AUTH, adminToken).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Exact " + UUID.randomUUID() + "\"}")).andReturn().getResponse().getContentAsString();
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

    @Test
    void discountsAreRoundedHalfUpToTheCentimeExactly() {
        // 12.3 x 85% = 10.455: floating point computed 10.454999... and charged 10.45.
        assertThat(Money.discounted(new BigDecimal("12.3"), new BigDecimal("15"))).isEqualByComparingTo("10.46");
        assertThat(Money.discounted(new BigDecimal("20"), new BigDecimal("33.333"))).isEqualByComparingTo("13.33");
        assertThat(Money.discounted(new BigDecimal("20"), null)).isEqualByComparingTo("20");
        assertThat(Money.discounted(new BigDecimal("20"), new BigDecimal("150"))).isEqualByComparingTo("0");
        assertThat(Money.of(12.3f)).isEqualByComparingTo("12.3");
    }

    @Test
    void aDiscountedPurchaseChargesTheExactDiscountedPrice() throws Exception {
        Server server = serverRepository.save(Server.builder().name_serv("Exact " + UUID.randomUUID()).state(true).active(true)
                .date_creation(new Date()).serverType(ServerType.CODE_BASED).build());
        codeRepository.save(Code.builder().code_value(EncryptionUtil.encrypt1("EXACT-1", "0123456789abcdef")).dateCreation(new Date())
                .state(CodeState.AVAILABLE).subscriptionDuration(12).price(new BigDecimal("12.3")).originServer(server).build());
        discountsService.setUserServerDiscount(admin, server.getId(), customer.getId(), new BigDecimal("15"));
        balanceChanges.createBalanceChange(customer, admin, new BigDecimal("20"), BalanceChangeHistory.ChangeType.ADD,
                BalanceChangeHistory.PaymentStatus.PAID, null);

        mvc.perform(get("/api/v1/servers/basic/catalog").header(AUTH, customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.servers[?(@.id == " + server.getId() + ")].offers[0].discountedPrice").value(hasItem(10.46)));

        mvc.perform(post("/api/v1/servers/basic/purchases").header(AUTH, customerToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"serverId\":" + server.getId() + ",\"durationMonths\":12,\"price\":12.3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amountPaid").value(10.46))
                .andExpect(jsonPath("$.balance").value(9.54));

        assertThat(balance()).isEqualByComparingTo("9.54");
        assertThat(entries().get(0).getAmount()).isEqualByComparingTo("-10.46");
    }

    @Test
    void theLegacyUsersScreenBalanceEditIsRecordedInTheLedger() throws Exception {
        // This endpoint used to UPDATE users.balance directly, outside the ledger.
        mvc.perform(post("/api/v1/users/basic/upadteBalance_users").header(AUTH, adminToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + customer.getId() + ",\"balance\":25.4}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(200));
        mvc.perform(post("/api/v1/users/basic/upadteBalance_users").header(AUTH, adminToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + customer.getId() + ",\"balance\":10}"))
                .andExpect(jsonPath("$.status").value(200));

        assertThat(balance()).isEqualByComparingTo("10");
        // Setting a balance is an adjustment (top-ups are additions).
        assertThat(entries()).extracting(WalletEntry::getKind).containsExactly(WalletEntry.Kind.ADJUSTMENT, WalletEntry.Kind.ADJUSTMENT);
        assertThat(entries().get(0).getAmount()).isEqualByComparingTo("-15.4");
        assertThat(entries().get(0).getAdmin().getId()).isEqualTo(admin.getId());
        assertThat(walletService.mismatches()).noneMatch(m -> m.userId().equals(customer.getId()));

        // A negative balance is refused and changes nothing.
        mvc.perform(post("/api/v1/users/basic/upadteBalance_users").header(AUTH, adminToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + customer.getId() + ",\"balance\":-1}"))
                .andExpect(jsonPath("$.status").value(400));
        assertThat(balance()).isEqualByComparingTo("10");
    }

    @Test
    void codesAddedWithANewServerKeepTheirDecimals() throws Exception {
        // The price was a long: 12.5 became 12.
        addCodeDetails details = objectMapper.readValue("{\"price\":12.5,\"cost\":7.25}", addCodeDetails.class);
        assertThat(details.getPrice()).isEqualByComparingTo("12.5");
        assertThat(details.getCost()).isEqualByComparingTo("7.25");
    }
}
