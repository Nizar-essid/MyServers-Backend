package com.myservers.backend.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.AdminRepository;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.servers.entities.Code;
import com.myservers.backend.servers.entities.CodeState;
import com.myservers.backend.servers.entities.OnDemandRequest;
import com.myservers.backend.servers.entities.Server;
import com.myservers.backend.servers.entities.ServerType;
import com.myservers.backend.servers.repositories.CodeRepository;
import com.myservers.backend.servers.repositories.OnDemandRequestRepository;
import com.myservers.backend.servers.repositories.ServerRepository;
import com.myservers.backend.shop.entities.Product;
import com.myservers.backend.shop.repositories.ProductRepository;
import com.myservers.backend.users.entities.UserGroup;
import com.myservers.backend.users.repositories.UserGroupRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.util.Date;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** API v2 for the catalog: servers, codes, categories, products, images, restrictions, discounts, group members. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AdminCatalogApiTests {

    private static final String AUTH = "Authorization";
    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;
    /** The smallest valid PNG signature and header: enough for the content check. */
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13, 'I', 'H', 'D', 'R'};

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private AdminRepository adminRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private ServerRepository serverRepository;
    @Autowired private CodeRepository codeRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private OnDemandRequestRepository onDemandRequestRepository;
    @Autowired private UserGroupRepository groupRepository;

    private Admin admin;
    private String adminToken;
    private User customer;

    @BeforeEach
    void setUp() {
        admin = new Admin();
        admin.setEmail(unique("admin") + "@example.com");
        admin.setPassword(passwordEncoder.encode("Correct-Horse-9"));
        admin.setState(true);
        admin = adminRepository.save(admin);
        adminToken = "Bearer " + jwtService.generateToken(admin);
        customer = userRepository.save(User.builder().email(unique("customer") + "@example.com").firstname("Salma")
                .password(passwordEncoder.encode("Correct-Horse-9")).role(Role.USER).state(true).date_creation(new Date()).build());
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private ResultActions send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, String body) throws Exception {
        return mvc.perform(request.header(AUTH, adminToken).contentType(JSON).content(body));
    }

    private long id(ResultActions result) throws Exception {
        JsonNode node = json.readTree(result.andReturn().getResponse().getContentAsString());
        return node.get("id").asLong();
    }

    private long category(String type, String name, Long parentId) throws Exception {
        return id(send(post("/api/v1/catalog/admin/categories"),
                "{\"type\":\"" + type + "\",\"name\":\"" + name + "\",\"parentId\":" + parentId + "}").andExpect(status().isCreated()));
    }

    private Server codeServer(String name) {
        return serverRepository.save(Server.builder().name_serv(name).state(true).active(true).date_creation(new Date())
                .serverType(ServerType.CODE_BASED).build());
    }

    private Code code(Server server, CodeState state) {
        return codeRepository.save(Code.builder().code_value("x").state(state).originServer(server).subscriptionDuration(1)
                .price(new BigDecimal("10")).dateCreation(new Date()).build());
    }

    private UserGroup group() {
        return groupRepository.save(UserGroup.builder().name(unique("Group")).isActive(true).dateCreation(new Date()).build());
    }

    // ---- Categories ------------------------------------------------------------------------------

    @Test
    void categoriesFormATreeWithItemCounts_andOnlyLeavesHoldItems() throws Exception {
        String rootName = unique("Root");
        long root = category("SERVER", rootName, null);
        long leaf = category("SERVER", "Leaf", root);
        send(post("/api/v1/catalog/admin/categories"), "{\"type\":\"SERVER\",\"name\":\" leaf \",\"parentId\":" + root + "}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NAME_TAKEN"));
        send(post("/api/v1/catalog/admin/categories"), "{\"type\":\"SERVER\",\"name\":\"  \"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("NAME_REQUIRED"));

        Server server = codeServer(unique("In leaf"));
        send(put("/api/v1/servers/admin/servers/" + server.getId()), "{\"name\":\"" + server.getName_serv() + "\",\"categoryId\":" + root + "}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CATEGORY_NOT_LEAF"));
        send(put("/api/v1/servers/admin/servers/" + server.getId()), "{\"name\":\"" + server.getName_serv() + "\",\"categoryId\":" + leaf + "}")
                .andExpect(status().isOk());

        mvc.perform(get("/api/v1/catalog/admin/categories").param("type", "SERVER").header(AUTH, adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == " + root + ")].children[0].id").value(hasItem((int) leaf)))
                .andExpect(jsonPath("$[?(@.id == " + root + ")].children[0].itemCount").value(hasItem(1)));

        // A category holding a server cannot get sub-categories, and cannot go under itself.
        send(post("/api/v1/catalog/admin/categories"), "{\"type\":\"SERVER\",\"name\":\"Deeper\",\"parentId\":" + leaf + "}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PARENT_HAS_ITEMS"));
        send(put("/api/v1/catalog/admin/categories/" + root), "{\"name\":\"" + rootName + "\",\"parentId\":" + leaf + "}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PARENT"));

        // The legacy screen could not move a category back to the root.
        send(put("/api/v1/catalog/admin/categories/" + leaf), "{\"name\":\"" + unique("Moved") + "\",\"parentId\":null}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.parentId").doesNotExist());

        mvc.perform(delete("/api/v1/catalog/admin/categories/" + leaf).header(AUTH, adminToken))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("HAS_ITEMS"));
        mvc.perform(delete("/api/v1/servers/admin/servers/" + server.getId()).header(AUTH, adminToken)).andExpect(status().isNoContent());
        // A deleted server no longer blocks the deletion of its category.
        mvc.perform(delete("/api/v1/catalog/admin/categories/" + leaf).header(AUTH, adminToken)).andExpect(status().isNoContent());
        assertThat(serverRepository.findById(server.getId()).orElseThrow().getCategory()).isNull();
    }

    @Test
    void aCategoryWithChildrenCannotBeDeleted() throws Exception {
        long parent = category("SHOP", unique("Parent"), null);
        category("SHOP", "Child", parent);
        mvc.perform(delete("/api/v1/catalog/admin/categories/" + parent).header(AUTH, adminToken))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("HAS_CHILDREN"));
    }

    // ---- Products and images ---------------------------------------------------------------------

    @Test
    void productsAreCheckedAndDeletedProductsLeaveTheList() throws Exception {
        long shop = category("SHOP", unique("Boxes"), null);
        send(post("/api/v1/catalog/admin/products"), "{\"name\":\"Box\",\"price\":-1}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PRICE"));
        send(post("/api/v1/catalog/admin/products"), "{\"name\":\"Box\",\"price\":10,\"image\":\"../../etc/passwd\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_IMAGE"));
        long server = category("SERVER", unique("Servers"), null);
        send(post("/api/v1/catalog/admin/products"), "{\"name\":\"Box\",\"price\":10,\"categoryId\":" + server + "}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_CATEGORY"));

        long product = id(send(post("/api/v1/catalog/admin/products"),
                "{\"name\":\"Box 4K\",\"price\":129.5,\"image\":\"a1b2.png\",\"categoryId\":" + shop + "}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.price").value(129.5))
                .andExpect(jsonPath("$.available").value(true)));

        send(put("/api/v1/catalog/admin/products/" + product), "{\"name\":\"Box 4K\",\"price\":120,\"image\":\"a1b2.png\",\"categoryId\":" + shop + ",\"available\":false}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.available").value(false));

        mvc.perform(delete("/api/v1/catalog/admin/products/" + product).header(AUTH, adminToken)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/catalog/admin/products").header(AUTH, adminToken))
                .andExpect(jsonPath("$[*].id").value(not(hasItem((int) product))));
        mvc.perform(delete("/api/v1/catalog/admin/products/" + product).header(AUTH, adminToken))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
    }

    @Test
    void anImageStoredByTheLegacyScreenCanBeKeptOnEdit() throws Exception {
        Product legacy = productRepository.save(Product.builder().name("Old").price(new BigDecimal("5")).image("data:image/png;base64,AAAA")
                .isAvailable(true).isActive(true).dateCreation(new Date()).build());
        send(put("/api/v1/catalog/admin/products/" + legacy.getId()), "{\"name\":\"Old\",\"price\":6,\"image\":\"data:image/png;base64,AAAA\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.image").value("data:image/png;base64,AAAA"));
        send(put("/api/v1/catalog/admin/products/" + legacy.getId()), "{\"name\":\"Old\",\"price\":6,\"image\":\"data:image/png;base64,BBBB\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_IMAGE"));
    }

    @Test
    void imagesAreCheckedByContent() throws Exception {
        mvc.perform(multipart("/api/v1/catalog/admin/images").file(new MockMultipartFile("file", "logo.png", "image/png", PNG)).header(AUTH, adminToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value(org.hamcrest.Matchers.matchesPattern("^[0-9a-f-]{36}\\.png$")));
        mvc.perform(multipart("/api/v1/catalog/admin/images").file(new MockMultipartFile("file", "logo.png", "image/png", "<svg/>".getBytes())).header(AUTH, adminToken))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("UNSUPPORTED_IMAGE"));
        mvc.perform(multipart("/api/v1/catalog/admin/images").file(new MockMultipartFile("file", "empty.png", "image/png", new byte[0])).header(AUTH, adminToken))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("EMPTY_FILE"));
    }

    @Test
    void customersCannotUseTheCatalogAdministration() throws Exception {
        String customerToken = "Bearer " + jwtService.generateToken(customer);
        mvc.perform(get("/api/v1/catalog/admin/products").header(AUTH, customerToken)).andExpect(status().isForbidden());
        mvc.perform(multipart("/api/v1/catalog/admin/images").file(new MockMultipartFile("file", "logo.png", "image/png", PNG)).header(AUTH, customerToken))
                .andExpect(status().isForbidden());
    }

    // ---- Servers and codes -----------------------------------------------------------------------

    @Test
    void serversAreChecked_andOnDemandOnesNeedAPriceAndDuration() throws Exception {
        String name = unique("IPTV");
        long server = id(send(post("/api/v1/servers/admin/servers"), "{\"name\":\"" + name + "\",\"logo\":\"https://cdn.example.com/l.png\"}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.type").value("CODE_BASED")));
        send(post("/api/v1/servers/admin/servers"), "{\"name\":\"" + name.toUpperCase() + "\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NAME_TAKEN"));
        send(post("/api/v1/servers/admin/servers"), "{\"type\":\"ONDEMAND\",\"name\":\"" + unique("OD") + "\",\"durationMonths\":12}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PRICE"));
        send(post("/api/v1/servers/admin/servers"), "{\"type\":\"ONDEMAND\",\"name\":\"" + unique("OD") + "\",\"price\":15,\"durationMonths\":0}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_DURATION"));
        send(post("/api/v1/servers/admin/servers"), "{\"name\":\"" + unique("JS") + "\",\"logo\":\"javascript:alert(1)\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_IMAGE"));

        long onDemand = id(send(post("/api/v1/servers/admin/servers"),
                "{\"type\":\"ONDEMAND\",\"name\":\"" + unique("OD") + "\",\"price\":15.5,\"durationMonths\":12,\"description\":\"Flex\"}")
                .andExpect(status().isCreated()));
        Server saved = serverRepository.findById(onDemand).orElseThrow();
        assertThat(saved.getPrice()).isEqualByComparingTo("15.5");
        assertThat(saved.getAdded_by().getId()).isEqualTo(admin.getId());

        send(put("/api/v1/servers/admin/servers/" + server), "{\"name\":\"" + name + " 2\",\"logo\":\"https://cdn.example.com/l.png\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value(name + " 2"));
    }

    @Test
    void aServerWithSoldCodesOrWaitingRequestsIsKept_andOnlyCodesOnSaleAreDeleted() throws Exception {
        Server server = codeServer(unique("Sold"));
        Code available = code(server, CodeState.AVAILABLE);
        Code sold = code(server, CodeState.PURCHASED);
        mvc.perform(delete("/api/v1/servers/admin/servers/" + server.getId()).header(AUTH, adminToken))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SERVER_IN_USE"));
        mvc.perform(delete("/api/v1/servers/admin/codes/" + sold.getId()).header(AUTH, adminToken))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CODE_IN_USE"));
        mvc.perform(delete("/api/v1/servers/admin/codes/" + available.getId()).header(AUTH, adminToken)).andExpect(status().isNoContent());
        assertThat(codeRepository.findById(available.getId()).orElseThrow().getState()).isEqualTo(CodeState.DELETED);
        mvc.perform(delete("/api/v1/servers/admin/codes/" + available.getId()).header(AUTH, adminToken))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("CODE_NOT_FOUND"));

        Server onDemand = serverRepository.save(Server.builder().name_serv(unique("OD")).state(true).active(true).date_creation(new Date())
                .serverType(ServerType.ONDEMAND).price(new BigDecimal("15")).duration_months(1).build());
        onDemandRequestRepository.save(new OnDemandRequest(customer, onDemand, "AA:00:00:00:00:09", "key", new BigDecimal("15"), null, 1));
        mvc.perform(delete("/api/v1/servers/admin/servers/" + onDemand.getId()).header(AUTH, adminToken))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REQUESTS_PENDING"));
    }

    // ---- Discounts, restrictions, members --------------------------------------------------------

    @Test
    void perServerDiscountsAreSetAndRemoved() throws Exception {
        Server server = codeServer(unique("Discounted"));
        UserGroup group = group();
        String base = "/api/v1/servers/admin/servers/" + server.getId() + "/discounts";
        send(put(base + "/users/" + customer.getId()), "{\"discountPercentage\":150}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_DISCOUNT"));
        send(put(base + "/users/999999"), "{\"discountPercentage\":10}")
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("USER_NOT_FOUND"));
        send(put(base + "/users/" + customer.getId()), "{\"discountPercentage\":12.5}").andExpect(status().isNoContent());
        send(put(base + "/users/" + customer.getId()), "{\"discountPercentage\":15}").andExpect(status().isNoContent());
        send(put(base + "/groups/" + group.getId()), "{\"discountPercentage\":20}").andExpect(status().isNoContent());

        mvc.perform(get(base).header(AUTH, adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userDiscounts.length()").value(1))
                .andExpect(jsonPath("$.userDiscounts[0].discountPercentage").value(15))
                .andExpect(jsonPath("$.groupDiscounts[0].groupId").value(group.getId()));

        mvc.perform(delete(base + "/users/" + customer.getId()).header(AUTH, adminToken)).andExpect(status().isNoContent());
        mvc.perform(get(base).header(AUTH, adminToken)).andExpect(jsonPath("$.userDiscounts.length()").value(0));
    }

    @Test
    void groupsAreBlockedPerServer_andMembersAreListed() throws Exception {
        Server server = codeServer(unique("Restricted"));
        UserGroup group = group();
        String url = "/api/v1/catalog/admin/restrictions/servers/" + server.getId() + "/groups/" + group.getId();
        send(put(url), "{\"blocked\":true}").andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/catalog/admin/restrictions/servers").header(AUTH, adminToken))
                .andExpect(jsonPath("$[?(@.id == " + server.getId() + ")].blockedGroupIds[0]").value(hasItem(group.getId().intValue())));
        send(put(url), "{\"blocked\":false}").andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/catalog/admin/restrictions/servers").header(AUTH, adminToken))
                .andExpect(jsonPath("$[?(@.id == " + server.getId() + ")].blockedGroupIds[0]").isEmpty());
        send(put("/api/v1/catalog/admin/restrictions/servers/" + server.getId() + "/groups/999999"), "{\"blocked\":true}")
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("GROUP_NOT_FOUND"));

        send(put("/api/v1/users/admin/groups/" + group.getId() + "/members"), "{\"userIds\":[" + customer.getId() + "]}").andExpect(status().isOk());
        mvc.perform(get("/api/v1/users/admin/groups/" + group.getId() + "/members").header(AUTH, adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userIds[0]").value(customer.getId()));
    }

    // ---- Applications ----------------------------------------------------------------------------

    private String app(String name, String url, String icon) {
        return "{\"name\":\"" + name + "\",\"version\":\"1.2.0\",\"size\":\"25 MB\",\"category\":\"streaming\","
                + "\"downloadUrl\":" + (url == null ? "null" : "\"" + url + "\"") + ","
                + "\"icon\":" + (icon == null ? "null" : "\"" + icon + "\"") + "}";
    }

    @Test
    void applicationsAreChecked_andTheDownloadCountCannotBeSet() throws Exception {
        String base = "/api/v1/catalog/admin/applications";
        String name = unique("Player");
        long id = id(send(post(base), app(name, "https://downloads.example.com/player.apk", "icon.png").replace("{", "{\"downloadCount\":999,"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.category").value("STREAMING"))
                .andExpect(jsonPath("$.downloadCount").value(0))
                .andExpect(jsonPath("$.active").value(true)));

        send(post(base), app(name.toUpperCase(), "https://example.com/a.apk", "icon.png"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NAME_TAKEN"));
        for (String url : new String[] {"javascript:alert(1)", "http://example.com/a.apk", "https:///a.apk", "https://a b"}) {
            send(post(base), app(unique("Bad"), url, "icon.png"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_URL"));
        }
        send(post(base), app(unique("NoIcon"), "https://example.com/a.apk", null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("ICON_REQUIRED"));
        send(post(base), app(unique("BadIcon"), "https://example.com/a.apk", "../secret.png"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_IMAGE"));
        send(post(base), app(unique("NoVersion"), "https://example.com/a.apk", "icon.png").replace("1.2.0", " "))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VERSION_REQUIRED"));
        send(post(base), app(unique("Rated"), "https://example.com/a.apk", "icon.png").replace("{", "{\"rating\":6,"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_RATING"));
        send(post(base), app(unique("Kind"), "https://example.com/a.apk", "icon.png").replace("streaming", "music"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_TYPE"));

        send(put(base + "/" + id), app(name, "https://downloads.example.com/player-2.apk", "icon.png").replace("{", "{\"active\":false,"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.downloadUrl").value("https://downloads.example.com/player-2.apk"))
                .andExpect(jsonPath("$.active").value(false));
        send(put(base + "/999999"), app(unique("Gone"), "https://example.com/a.apk", "icon.png"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("APPLICATION_NOT_FOUND"));
        mvc.perform(get(base).header(AUTH, adminToken))
                .andExpect(jsonPath("$[?(@.id == " + id + ")].active").value(hasItem(false)));
    }

    @Test
    void applicationIcons_areCheckedByContent_andServedWithTheirType() throws Exception {
        String body = mvc.perform(multipart("/api/v1/catalog/admin/applications/icons")
                        .file(new MockMultipartFile("file", "icon.jpg", "image/jpeg", PNG)).header(AUTH, adminToken))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String name = json.readTree(body).get("name").asText();
        assertThat(name).endsWith(".png");
        mvc.perform(get("/api/v1/applications/icons/" + name))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().contentType("image/png"));
        mvc.perform(multipart("/api/v1/catalog/admin/applications/icons")
                        .file(new MockMultipartFile("file", "icon.png", "image/png", "<svg/>".getBytes())).header(AUTH, adminToken))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("UNSUPPORTED_IMAGE"));
    }

    @Test
    void legacyApplicationEndpoint_refusesScriptLinks() throws Exception {
        send(post("/api/v1/applications"), app(unique("Legacy"), "javascript:alert(1)", "icon.png").replace("streaming", "STREAMING"))
                .andExpect(status().isBadRequest());
    }
}
