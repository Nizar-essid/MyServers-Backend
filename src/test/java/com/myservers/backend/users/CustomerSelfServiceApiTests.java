package com.myservers.backend.users;

import com.myservers.backend.applications.entities.Application;
import com.myservers.backend.applications.repositories.ApplicationRepository;
import com.myservers.backend.notifications.repositories.NotificationRecipientRepository;
import com.myservers.backend.notifications.repositories.NotificationRepository;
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
import com.myservers.backend.servers.repositories.OnDemandRequestRepository;
import com.myservers.backend.servers.repositories.ServerRepository;
import com.myservers.backend.servers.repositories.SubscriptionRepository;
import com.myservers.backend.servers.services.VerificationCodeService;
import com.myservers.backend.shop.entities.Product;
import com.myservers.backend.shop.entities.ProductAccessGroup;
import com.myservers.backend.shop.repositories.ProductAccessGroupRepository;
import com.myservers.backend.shop.repositories.ProductRepository;
import dev.samstevens.totp.code.DefaultCodeGenerator;
import dev.samstevens.totp.code.HashingAlgorithm;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Customer API v2 that replaces the remaining legacy screens: profile and access, notifications,
 * password and two-factor settings, on-demand requests, purchase links, shop and applications.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CustomerSelfServiceApiTests {

    private static final String AUTH = "Authorization";
    private static final String PASSWORD = "Correct-Horse-9";
    private static final String ON_DEMAND = "/api/v1/servers/basic/on-demand-requests";

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private AdminRepository adminRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private NotificationRecipientRepository recipientRepository;
    @Autowired private ServerRepository serverRepository;
    @Autowired private CodeRepository codeRepository;
    @Autowired private SubscriptionRepository subscriptionRepository;
    @Autowired private OnDemandRequestRepository onDemandRequestRepository;
    @Autowired private VerificationCodeService verificationCodeService;
    @Autowired private ProductRepository productRepository;
    @Autowired private ProductAccessGroupRepository productAccessGroupRepository;
    @Autowired private ApplicationRepository applicationRepository;
    @Autowired private TransactionTemplate transactions;

    private Admin admin;
    private String adminToken;
    private User customer;
    private String customerToken;

    @BeforeEach
    void setUp() {
        admin = new Admin();
        admin.setEmail(unique("admin"));
        admin.setPassword(passwordEncoder.encode(PASSWORD));
        admin.setState(true);
        admin = adminRepository.save(admin);
        adminToken = "Bearer " + jwtService.generateToken(admin);
        customer = newCustomer("40");
        customerToken = "Bearer " + jwtService.generateToken(customer);
    }

    // ---- Profile ---------------------------------------------------------------------------------

    @Test
    void profileSaysWhatTheAccountMayUse_andNothingSecret() throws Exception {
        mvc.perform(get("/api/v1/me")).andExpect(status().isForbidden());

        mvc.perform(get("/api/v1/me").header(AUTH, customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(customer.getEmail()))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.balance").value(40.0))
                .andExpect(jsonPath("$.twoFactor").value(false))
                .andExpect(jsonPath("$.access.servers").value(false))
                .andExpect(jsonPath("$.access.shop").value(false))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.secret").doesNotExist());

        long group = groupWithAccess(customer);
        mvc.perform(get("/api/v1/me").header(AUTH, customerToken))
                .andExpect(jsonPath("$.access.servers").value(true))
                .andExpect(jsonPath("$.access.shop").value(true));
        assertThat(group).isPositive();
    }

    @Test
    void theWelcomeGuideIsShownUntilTheAccountHasSeenIt_customersAndAdminsAlike() throws Exception {
        mvc.perform(post("/api/v1/me/onboarding")).andExpect(status().isForbidden());

        for (String token : new String[] {customerToken, adminToken}) {
            mvc.perform(get("/api/v1/me").header(AUTH, token)).andExpect(jsonPath("$.onboarded").value(false));
            mvc.perform(post("/api/v1/me/onboarding").header(AUTH, token)).andExpect(status().isNoContent());
            mvc.perform(get("/api/v1/me").header(AUTH, token)).andExpect(jsonPath("$.onboarded").value(true));
        }

        // Seeing it again (another tab, another device) keeps the first date.
        Date first = userRepository.findById(customer.getId()).orElseThrow().getOnboardedAt();
        mvc.perform(post("/api/v1/me/onboarding").header(AUTH, customerToken)).andExpect(status().isNoContent());
        assertThat(userRepository.findById(customer.getId()).orElseThrow().getOnboardedAt()).isEqualTo(first);
    }

    // ---- Notifications ---------------------------------------------------------------------------

    @Test
    void theBellLeavesExpiredNotificationsOut_andClicksRecordTheNotificationsOwnLink() throws Exception {
        // Notifications other tests sent to everyone reach this account too: counts are relative.
        long before = unread("dropdown");
        long shown = notify("Shown", "DROPDOWN_NOTIFICATION", "https://example.com/promo");
        long expired = notify("Expired", "DROPDOWN_NOTIFICATION", null);
        transactions.executeWithoutResult(s -> notificationRepository.findById(expired).orElseThrow()
                .setExpiresAt(Date.from(Instant.now().minus(1, ChronoUnit.HOURS))));

        mvc.perform(get("/api/v1/me/notifications").header(AUTH, customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unread").value((int) before + 1))
                .andExpect(jsonPath("$.items[*].id").value(hasItem((int) shown)))
                .andExpect(jsonPath("$.items[*].id").value(not(hasItem((int) expired))))
                .andExpect(jsonPath("$.items[?(@.id == " + shown + ")].read").value(hasItem(false)));

        // Someone else cannot touch it.
        String otherToken = "Bearer " + jwtService.generateToken(newCustomer("0"));
        mvc.perform(post("/api/v1/me/notifications/" + shown + "/read").header(AUTH, otherToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOTIFICATION_NOT_FOUND"));

        mvc.perform(post("/api/v1/me/notifications/" + shown + "/click").header(AUTH, customerToken))
                .andExpect(status().isNoContent());
        transactions.executeWithoutResult(s -> {
            var recipient = recipientRepository.findByUserIdAndNotificationId(customer.getId(), shown).orElseThrow();
            assertThat(recipient.isRead()).isTrue();
            assertThat(recipient.getClickedLink()).isEqualTo("https://example.com/promo");
        });
        assertThat(unread("dropdown")).isEqualTo(before);
    }

    @Test
    void signInNoticesAreShownUntilRead_andReadAllClearsTheBell() throws Exception {
        long notices = unread("login");
        long bell = unread("dropdown");
        long notice = notify("Notice", "LOGIN_NOTIFICATION", null);
        notify("Bell 1", "DROPDOWN_NOTIFICATION", null);
        notify("Bell 2", "DROPDOWN_NOTIFICATION", null);

        mvc.perform(get("/api/v1/me/notifications").param("kind", "login").header(AUTH, customerToken))
                .andExpect(jsonPath("$.items[*].id").value(hasItem((int) notice)))
                .andExpect(jsonPath("$.unread").value((int) notices + 1));
        mvc.perform(post("/api/v1/me/notifications/" + notice + "/read").header(AUTH, customerToken))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/me/notifications").param("kind", "login").header(AUTH, customerToken))
                .andExpect(jsonPath("$.items[*].id").value(not(hasItem((int) notice))));

        assertThat(unread("dropdown")).isEqualTo(bell + 2);
        mvc.perform(post("/api/v1/me/notifications/read-all").header(AUTH, customerToken)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/me/notifications").header(AUTH, customerToken)).andExpect(jsonPath("$.unread").value(0));
    }

    // ---- Password and two-factor -----------------------------------------------------------------

    @Test
    void changingThePasswordSignsTheOtherDevicesOut_andKeepsThisOne() throws Exception {
        String here = signIn(customer);
        String elsewhere = signIn(customer);

        changePassword(here, "wrong-password", "Another-Horse-7")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("WRONG_PASSWORD"));
        changePassword(here, PASSWORD, "short")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PASSWORD_TOO_SHORT"));
        changePassword(here, PASSWORD, PASSWORD)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("SAME_PASSWORD"));
        changePassword(here, PASSWORD, "Another-Horse-7").andExpect(status().isNoContent());

        assertThat(passwordEncoder.matches("Another-Horse-7", userRepository.findById(customer.getId()).orElseThrow().getPassword())).isTrue();
        mvc.perform(get("/api/v1/me").header(AUTH, here)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/me").header(AUTH, elsewhere)).andExpect(status().is4xxClientError());
    }

    @Test
    void wrongCurrentPasswordsAreLimited() throws Exception {
        for (int i = 0; i < 5; i++) {
            changePassword(customerToken, "wrong-" + i, "Another-Horse-7").andExpect(status().isBadRequest());
        }
        changePassword(customerToken, PASSWORD, "Another-Horse-7")
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("TOO_MANY_ATTEMPTS"));
    }

    @Test
    void twoFactorIsTurnedOnWithAScannedCode_andOffWithACode() throws Exception {
        mvc.perform(get("/api/v1/auth/two-factor").header(AUTH, customerToken)).andExpect(jsonPath("$.enabled").value(false));
        mvc.perform(post("/api/v1/auth/two-factor/enable").header(AUTH, customerToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"123456\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SETUP_REQUIRED"));

        mvc.perform(post("/api/v1/auth/two-factor/setup").header(AUTH, customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.qrCodeDataUri").value(startsWith("data:image/")))
                .andExpect(jsonPath("$.secret").doesNotExist());
        String secret = userRepository.findById(customer.getId()).orElseThrow().getSecret();

        mvc.perform(post("/api/v1/auth/two-factor/enable").header(AUTH, customerToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + wrongCode(secret) + "\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_CODE"));
        mvc.perform(post("/api/v1/auth/two-factor/enable").header(AUTH, customerToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + currentCode(secret) + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(true));
        mvc.perform(get("/api/v1/me").header(AUTH, customerToken)).andExpect(jsonPath("$.twoFactor").value(true));
        mvc.perform(post("/api/v1/auth/two-factor/setup").header(AUTH, customerToken))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALREADY_ENABLED"));

        mvc.perform(post("/api/v1/auth/two-factor/disable").header(AUTH, customerToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_CODE"));
        mvc.perform(post("/api/v1/auth/two-factor/disable").header(AUTH, customerToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + currentCode(secret) + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false));
        User after = userRepository.findById(customer.getId()).orElseThrow();
        assertThat(after.isMfaEnabled()).isFalse();
        assertThat(after.getSecret()).isNull();
    }

    // ---- On-demand requests ----------------------------------------------------------------------

    @Test
    void onDemandNeedsServerAccess() throws Exception {
        mvc.perform(get(ON_DEMAND).header(AUTH, customerToken))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NO_SERVER_ACCESS"));
    }

    @Test
    void anOnDemandRequestUsesTheServersOwnDurationAndPrice_andTellsTheAdministrators() throws Exception {
        groupWithAccess(customer);
        Server server = onDemandServer("15", 3);

        // The requested duration is ignored: the server's own is used, at the server's own price.
        onDemand(customerToken, "{\"serverId\":" + server.getId() + ",\"macAddress\":\" aa-bb-cc-dd-ee-0f \",\"deviceKey\":\"key-1\",\"durationMonths\":12,\"price\":1}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.durationMonths").value(3))
                .andExpect(jsonPath("$.macAddress").value("AA:BB:CC:DD:EE:0F"))
                .andExpect(jsonPath("$.price").value(15.0));
        assertThat(balance(customer)).isEqualByComparingTo("25");
        Integer adminNotices = transactions.execute(s -> recipientRepository.findByUserId(admin.getId()).size());
        assertThat(adminNotices).isPositive();

        onDemand(customerToken, "{\"serverId\":" + server.getId() + ",\"macAddress\":\"AA:BB:CC:DD:EE:0F\",\"deviceKey\":\"key-2\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MAC_IN_USE"));
        mvc.perform(get(ON_DEMAND).header(AUTH, customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].serverName").value(server.getName_serv()));
        assertThat(balance(customer)).isEqualByComparingTo("25");
    }

    @Test
    void onDemandRequestsAreChecked() throws Exception {
        long group = groupWithAccess(customer);
        Server server = onDemandServer("15", 1);
        String mac = "\"macAddress\":\"AA:BB:CC:DD:EE:01\",\"deviceKey\":\"key\"";

        onDemand(customerToken, "{\"serverId\":" + server.getId() + ",\"macAddress\":\"AA:BB:CC\",\"deviceKey\":\"key\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_MAC"));
        onDemand(customerToken, "{\"serverId\":" + server.getId() + ",\"macAddress\":\"AA:BB:CC:DD:EE:01\",\"deviceKey\":\"  \"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_DEVICE_KEY"));
        onDemand(customerToken, "{}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));

        Server codes = serverRepository.save(Server.builder().name_serv("Codes " + UUID.randomUUID()).state(true).active(true)
                .date_creation(new Date()).serverType(ServerType.CODE_BASED).build());
        onDemand(customerToken, "{\"serverId\":" + codes.getId() + "," + mac + "}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("NOT_ON_DEMAND"));

        Server paused = onDemandServer("15", 1);
        paused.setActive(false);
        serverRepository.save(paused);
        onDemand(customerToken, "{\"serverId\":" + paused.getId() + "," + mac + "}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SERVER_INACTIVE"));

        Server hidden = onDemandServer("15", 1);
        admin(put("/api/v1/catalog/admin/restrictions/servers/" + hidden.getId() + "/groups/" + group), "{\"blocked\":true}")
                .andExpect(status().is2xxSuccessful());
        onDemand(customerToken, "{\"serverId\":" + hidden.getId() + "," + mac + "}")
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SERVER_NOT_FOUND"));

        Server dear = onDemandServer("100", 1);
        onDemand(customerToken, "{\"serverId\":" + dear.getId() + "," + mac + "}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INSUFFICIENT_BALANCE"));

        assertThat(onDemandRequestRepository.findByUser_IdOrderByRequestDateDesc(customer.getId().longValue())).isEmpty();
        assertThat(balance(customer)).isEqualByComparingTo("40");
    }

    @Test
    void aPendingRequestIsCancelledByItsOwnerWithARefund() throws Exception {
        long group = groupWithAccess(customer);
        Server server = onDemandServer("15", 1);
        long id = json.readTree(onDemand(customerToken, "{\"serverId\":" + server.getId() + ",\"macAddress\":\"AA:BB:CC:DD:EE:02\",\"deviceKey\":\"k\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asLong();
        assertThat(balance(customer)).isEqualByComparingTo("25");

        User other = newCustomer("0");
        addMember(group, customer, other);
        cancel("Bearer " + jwtService.generateToken(other), id, "mine now")
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("REQUEST_NOT_FOUND"));
        cancel(customerToken, id, "  ")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("REASON_REQUIRED"));

        cancel(customerToken, id, "Wrong device")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(balance(customer)).isEqualByComparingTo("40");
        cancel(customerToken, id, "Again")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOT_PENDING"));
        assertThat(balance(customer)).isEqualByComparingTo("40");
    }

    // ---- Purchase links --------------------------------------------------------------------------

    @Test
    void aPurchaseLinkOpensOnlyForItsBuyer_andAnUnpaidOneOnlyWhileValid() throws Exception {
        Server server = serverRepository.save(Server.builder().name_serv("Link " + UUID.randomUUID()).state(true).active(true)
                .date_creation(new Date()).serverType(ServerType.CODE_BASED).build());
        Code paidCode = code(server, CodeState.PURCHASED);
        String paidLink = "v-" + UUID.randomUUID();
        purchase(paidCode, SubscrptionState.COMPLETED, paidLink);
        Code pendingCode = code(server, CodeState.REQUESTED);
        String pendingLink = verificationCodeService.generateToken(pendingCode.getId());
        Subscription pending = purchase(pendingCode, SubscrptionState.INPROCESS, pendingLink);
        Code staleCode = code(server, CodeState.REQUESTED);
        String staleLink = "v-" + UUID.randomUUID(); // not a token the server issued: treated as expired
        purchase(staleCode, SubscrptionState.INPROCESS, staleLink);

        resolve(customerToken, paidLink)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("COMPLETED"))
                .andExpect(jsonPath("$.serverName").value(server.getName_serv()))
                .andExpect(jsonPath("$.durationMonths").value(12));
        resolve(customerToken, pendingLink)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.purchaseId").value(pending.getIdSubscription()))
                .andExpect(jsonPath("$.state").value("INPROCESS"))
                .andExpect(jsonPath("$.price").value(30.0));
        resolve(customerToken, staleLink)
                .andExpect(status().isGone()).andExpect(jsonPath("$.code").value("LINK_EXPIRED"));
        resolve(customerToken, " ")
                .andExpect(status().isGone()).andExpect(jsonPath("$.code").value("LINK_EXPIRED"));
        resolve("Bearer " + jwtService.generateToken(newCustomer("0")), paidLink)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PURCHASE_NOT_FOUND"));
    }

    // ---- Shop ------------------------------------------------------------------------------------

    @Test
    void theShopNeedsShopAccess() throws Exception {
        mvc.perform(get("/api/v1/shop/catalog").header(AUTH, customerToken))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NO_SHOP_ACCESS"));
        mvc.perform(post("/api/v1/shop/quotes").header(AUTH, customerToken).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void theCatalogListsOnlyWhatTheCustomerMayRequest() throws Exception {
        long group = groupWithAccess(customer);
        Product open = product(true);
        Product unavailable = product(false);
        Product blocked = product(true);
        Product limited = product(true);
        admin(put("/api/v1/catalog/admin/restrictions/products/" + blocked.getId() + "/groups/" + group), "{\"blocked\":true}")
                .andExpect(status().is2xxSuccessful());
        productAccessGroupRepository.save(ProductAccessGroup.builder().product(limited).name("VIP " + UUID.randomUUID())
                .dateCreation(new Date()).build());

        mvc.perform(get("/api/v1/shop/catalog").header(AUTH, customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id").value(hasItem(open.getId().intValue())))
                .andExpect(jsonPath("$[*].id").value(not(hasItem(unavailable.getId().intValue()))))
                .andExpect(jsonPath("$[*].id").value(not(hasItem(blocked.getId().intValue()))))
                .andExpect(jsonPath("$[*].id").value(not(hasItem(limited.getId().intValue()))))
                .andExpect(jsonPath("$[0].createdBy").doesNotExist())
                .andExpect(jsonPath("$[0].blockedGroups").doesNotExist());

        quote(blocked.getId(), "Salma", "salma@example.com", null)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
        quote(limited.getId(), "Salma", "salma@example.com", null)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
        quote(unavailable.getId(), "Salma", "salma@example.com", null)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PRODUCT_UNAVAILABLE"));
    }

    @Test
    void quoteRequestsAreChecked_andListedToTheirAuthor() throws Exception {
        groupWithAccess(customer);
        Product product = product(true);

        quote(product.getId(), " ", "salma@example.com", null)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("NAME_REQUIRED"));
        quote(product.getId(), "Salma", "not-an-address", null)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_EMAIL"));
        quote(product.getId(), "Salma", "salma@example.com", "<script>")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PHONE"));
        quote(null, "Salma", "salma@example.com", null)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));

        quote(product.getId(), "  Salma  ", "salma@example.com", "+216 22 123 456")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.contactName").value("Salma"))
                .andExpect(jsonPath("$.productName").value(product.getName()));
        mvc.perform(get("/api/v1/shop/quotes").header(AUTH, customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].contactPhone").value("+216 22 123 456"));
    }

    // ---- Applications ----------------------------------------------------------------------------

    @Test
    void onlyActiveApplicationsAreListed_andEachAccountCountsOnceAnHour() throws Exception {
        Application active = application(true);
        Application retired = application(false);

        mvc.perform(get("/api/v1/applications/available").header(AUTH, customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id").value(hasItem(active.getId().intValue())))
                .andExpect(jsonPath("$[*].id").value(not(hasItem(retired.getId().intValue()))))
                .andExpect(jsonPath("$[0].rating").doesNotExist());

        mvc.perform(post("/api/v1/applications/" + active.getId() + "/downloads").header(AUTH, customerToken))
                .andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/applications/" + active.getId() + "/downloads").header(AUTH, customerToken))
                .andExpect(status().isNoContent());
        assertThat(applicationRepository.findById(active.getId()).orElseThrow().getDownloadCount()).isEqualTo(1L);

        mvc.perform(post("/api/v1/applications/" + retired.getId() + "/downloads").header(AUTH, customerToken))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("APPLICATION_NOT_FOUND"));
        mvc.perform(post("/api/v1/applications/" + active.getId() + "/downloads")).andExpect(status().isForbidden());
    }

    // ---- Fixtures --------------------------------------------------------------------------------

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@example.com";
    }

    private User newCustomer(String balance) {
        return userRepository.save(User.builder().email(unique("customer")).firstname("Salma").lastname("Ben Ali")
                .password(passwordEncoder.encode(PASSWORD)).role(Role.USER).state(true).balance(new BigDecimal(balance))
                .date_creation(new Date()).build());
    }

    private BigDecimal balance(User user) {
        return userRepository.findById(user.getId()).orElseThrow().getBalance();
    }

    private ResultActions admin(MockHttpServletRequestBuilder request, String body) throws Exception {
        return mvc.perform(request.header(AUTH, adminToken).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    /** A group with server and shop access, the given accounts as members. */
    private long groupWithAccess(User... members) throws Exception {
        long id = json.readTree(admin(post("/api/v1/users/admin/groups"), "{\"name\":\"G " + UUID.randomUUID() + "\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asLong();
        admin(put("/api/v1/users/admin/groups/" + id + "/access"), "{\"servers\":true,\"shop\":true}").andExpect(status().isOk());
        addMember(id, members);
        return id;
    }

    private void addMember(long group, User... members) throws Exception {
        StringBuilder ids = new StringBuilder();
        for (User member : members) {
            ids.append(ids.isEmpty() ? "" : ",").append(member.getId());
        }
        admin(put("/api/v1/users/admin/groups/" + group + "/members"), "{\"userIds\":[" + ids + "]}").andExpect(status().isOk());
    }

    private long notify(String title, String displayType, String link) throws Exception {
        String body = "{\"title\":\"" + title + "\",\"content\":\"Hello\",\"displayType\":\"" + displayType + "\""
                + ",\"targetType\":\"SPECIFIC_USERS\",\"targetUserIds\":[" + customer.getId() + "]"
                + (link == null ? "" : ",\"link\":\"" + link + "\"")
                + ",\"expiresAt\":\"" + Instant.now().plus(3, ChronoUnit.DAYS) + "\"}";
        return json.readTree(admin(post("/api/v1/notifications/admin/messages"), body)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asLong();
    }

    private long unread(String kind) throws Exception {
        String response = mvc.perform(get("/api/v1/me/notifications").param("kind", kind).header(AUTH, customerToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).get("unread").asLong();
    }

    private String signIn(User user) throws Exception {
        String response = mvc.perform(post("/api/v1/auth/session/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"audience\":\"client\",\"email\":\"" + user.getEmail() + "\",\"password\":\"" + PASSWORD + "\",\"rememberMe\":false}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode body = json.readTree(response);
        return "Bearer " + body.get("accessToken").asString();
    }

    private ResultActions changePassword(String token, String current, String next) throws Exception {
        return mvc.perform(post("/api/v1/auth/account/password").header(AUTH, token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + current + "\",\"newPassword\":\"" + next + "\"}"));
    }

    private static String currentCode(String secret) throws Exception {
        long counter = Math.floorDiv(System.currentTimeMillis() / 1000, 30);
        return new DefaultCodeGenerator(HashingAlgorithm.SHA1, 6).generate(secret, counter);
    }

    /** A code valid in no window around now. */
    private static String wrongCode(String secret) throws Exception {
        long counter = Math.floorDiv(System.currentTimeMillis() / 1000, 30);
        DefaultCodeGenerator generator = new DefaultCodeGenerator(HashingAlgorithm.SHA1, 6);
        java.util.Set<String> valid = new java.util.HashSet<>();
        for (long c = counter - 2; c <= counter + 2; c++) {
            valid.add(generator.generate(secret, c));
        }
        for (int candidate = 100000; ; candidate++) {
            if (!valid.contains(String.valueOf(candidate))) {
                return String.valueOf(candidate);
            }
        }
    }

    private Server onDemandServer(String price, int months) {
        return serverRepository.save(Server.builder().name_serv("OD " + UUID.randomUUID()).state(true).active(true)
                .date_creation(new Date()).serverType(ServerType.ONDEMAND).price(new BigDecimal(price)).duration_months(months).build());
    }

    private ResultActions onDemand(String token, String body) throws Exception {
        return mvc.perform(post(ON_DEMAND).header(AUTH, token).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions cancel(String token, long id, String reason) throws Exception {
        return mvc.perform(post(ON_DEMAND + "/" + id + "/cancel").header(AUTH, token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"" + reason + "\"}"));
    }

    private Code code(Server server, CodeState state) {
        return codeRepository.save(Code.builder().code_value("enc").dateCreation(new Date()).state(state)
                .subscriptionDuration(12).price(new BigDecimal("30")).originServer(server).build());
    }

    private Subscription purchase(Code code, SubscrptionState state, String link) {
        return subscriptionRepository.save(Subscription.builder().date_creation(new Date()).dateLatestUpdate(new Date())
                .state(state).relatedCode(code).purchaser(customer).verificationCode(link).build());
    }

    private ResultActions resolve(String token, String link) throws Exception {
        return mvc.perform(post("/api/v1/servers/basic/purchase-links/resolve").header(AUTH, token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + link + "\"}"));
    }

    private Product product(boolean available) {
        return productRepository.save(Product.builder().name("Dish " + UUID.randomUUID()).description("A dish")
                .price(new BigDecimal("120")).image("data:image/png;base64,AAAA").isAvailable(available).isActive(true)
                .dateCreation(new Date()).build());
    }

    private ResultActions quote(Long productId, String name, String email, String phone) throws Exception {
        String body = "{\"productId\":" + productId + ",\"contactName\":\"" + name + "\",\"contactEmail\":\"" + email + "\""
                + (phone == null ? "" : ",\"contactPhone\":\"" + phone + "\"") + ",\"message\":\"Hello\"}";
        return mvc.perform(post("/api/v1/shop/quotes").header(AUTH, customerToken).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private Application application(boolean active) {
        Application app = new Application();
        app.setName("App " + UUID.randomUUID());
        app.setDescription("A player");
        app.setVersion("1.0");
        app.setSize("12 MB");
        app.setIcon("data:image/png;base64,AAAA");
        app.setDownloadUrl("https://example.com/app.apk");
        app.setCategory(Application.ApplicationCategory.STREAMING);
        app.setActive(active);
        app.setDownloadCount(0L);
        app.setRating(0.0);
        app.setCreatedAt(java.time.LocalDateTime.now());
        return applicationRepository.save(app);
    }
}
