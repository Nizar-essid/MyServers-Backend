package com.myservers.backend.servers;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.AdminRepository;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.security.encryption_decryption.CodeCipher;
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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Re-encryption of the stored codes under the active key (the test profile has keys t1 and t2, t2 active). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CodeKeyRotationTests {

    private static final String AUTH = "Authorization";

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private AdminRepository adminRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private ServerRepository serverRepository;
    @Autowired private CodeRepository codeRepository;
    @Autowired private CodeCipher cipher;
    @Value("${security.codes.keys}") private String ring;
    @Value("${security.AESKEY}") private String legacyKey;

    private String adminToken;
    private Server server;

    @BeforeEach
    void setUp() {
        Admin admin = new Admin();
        admin.setEmail("rotation-" + UUID.randomUUID() + "@example.com");
        admin.setPassword(passwordEncoder.encode("Correct-Horse-9"));
        admin.setState(true);
        adminToken = "Bearer " + jwtService.generateToken(adminRepository.save(admin));
        server = serverRepository.save(Server.builder().name_serv("Rotation " + UUID.randomUUID()).state(true).active(true)
                .date_creation(new Date()).serverType(ServerType.CODE_BASED).build());
    }

    private Code code(String storedValue, CodeState state) {
        return codeRepository.save(Code.builder().code_value(storedValue).dateCreation(new Date()).state(state)
                .originServer(server).subscriptionDuration(12).price(new BigDecimal("10")).build());
    }

    @Test
    void everyReadableValueEndsUnderTheActiveKey_andUnreadableOnesAreReported() throws Exception {
        Code legacy = code(EncryptionUtil.encrypt1("LEGACY-0001", legacyKey), CodeState.AVAILABLE);
        Code sold = code(EncryptionUtil.encrypt1("SOLD-00001", legacyKey), CodeState.PURCHASED);
        Code retired = code(new CodeCipher(ring, "t1", legacyKey).encrypt("RETIRED-01"), CodeState.AVAILABLE);
        String currentValue = cipher.encrypt("CURRENT-01");
        Code current = code(currentValue, CodeState.AVAILABLE);
        Code broken = code("gcm:t1:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", CodeState.AVAILABLE);

        mvc.perform(get("/api/v1/servers/admin/code-encryption").header(AUTH, adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeKey").value("t2"))
                .andExpect(jsonPath("$.keys[0]").value("t1"));

        String body = mvc.perform(post("/api/v1/servers/admin/code-encryption/re-encrypt").header(AUTH, adminToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode result = json.readTree(body);
        assertThat(result.get("reEncrypted").asInt()).isGreaterThanOrEqualTo(3);
        List<Long> unreadable = new ArrayList<>();
        result.get("unreadableIds").forEach(id -> unreadable.add(id.asLong()));
        assertThat(unreadable).contains(broken.getId()).doesNotContain(legacy.getId(), retired.getId());

        for (Code code : List.of(legacy, sold, retired, current)) {
            String stored = codeRepository.findById(code.getId()).orElseThrow().getCode_value();
            assertThat(stored).startsWith("gcm:t2:");
        }
        assertThat(cipher.decrypt(codeRepository.findById(legacy.getId()).orElseThrow().getCode_value())).isEqualTo("LEGACY-0001");
        assertThat(cipher.decrypt(codeRepository.findById(sold.getId()).orElseThrow().getCode_value())).isEqualTo("SOLD-00001");
        assertThat(cipher.decrypt(codeRepository.findById(retired.getId()).orElseThrow().getCode_value())).isEqualTo("RETIRED-01");
        // Already under the active key: left exactly as it was.
        assertThat(codeRepository.findById(current.getId()).orElseThrow().getCode_value()).isEqualTo(currentValue);
        assertThat(codeRepository.findById(broken.getId()).orElseThrow().getCode_value()).startsWith("gcm:t1:AAAA");

        // Running it again only finds the unreadable values.
        mvc.perform(post("/api/v1/servers/admin/code-encryption/re-encrypt").header(AUTH, adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reEncrypted").value(0));
    }

    @Test
    void aValueChangedMeanwhileIsNotOverwritten() throws Exception {
        String before = EncryptionUtil.encrypt1("RACE-00001", legacyKey);
        Code code = code(before, CodeState.AVAILABLE);
        String changed = cipher.encrypt("EDITED-001");
        codeRepository.save(withValue(code, changed));
        assertThat(codeRepository.replaceValue(code.getId(), before, cipher.encrypt("RACE-00001"))).isZero();
        assertThat(codeRepository.findById(code.getId()).orElseThrow().getCode_value()).isEqualTo(changed);
    }

    @Test
    void importedCodesAreWrittenUnderTheActiveKey() throws Exception {
        mvc.perform(post("/api/v1/servers/admin/servers/" + server.getId() + "/codes/import").header(AUTH, adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"durationMonths\":1,\"price\":5,\"codes\":[\"IMPORTED-01\"]}"))
                .andExpect(status().isOk());
        List<Code> stored = codeRepository.findByOriginServer_IdAndState(server.getId(), CodeState.AVAILABLE);
        assertThat(stored).singleElement().satisfies(c -> {
            assertThat(c.getCode_value()).startsWith("gcm:t2:");
            assertThat(cipher.decrypt(c.getCode_value())).isEqualTo("IMPORTED-01");
        });
    }

    @Test
    void customersCannotSeeOrRunTheRotation() throws Exception {
        User customer = userRepository.save(User.builder().email("rot-" + UUID.randomUUID() + "@example.com").firstname("C")
                .password(passwordEncoder.encode("Correct-Horse-9")).role(Role.USER).state(true).date_creation(new Date()).build());
        String token = "Bearer " + jwtService.generateToken(customer);
        mvc.perform(get("/api/v1/servers/admin/code-encryption").header(AUTH, token)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/servers/admin/code-encryption/re-encrypt").header(AUTH, token)).andExpect(status().isForbidden());
    }

    private static Code withValue(Code code, String value) {
        code.setCode_value(value);
        return code;
    }
}
