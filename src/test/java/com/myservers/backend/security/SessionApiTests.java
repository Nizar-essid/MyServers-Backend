package com.myservers.backend.security;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.AdminRepository;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.security.sessions.SignInSession;
import com.myservers.backend.security.sessions.SignInSessionRepository;
import dev.samstevens.totp.code.DefaultCodeGenerator;
import dev.samstevens.totp.code.HashingAlgorithm;
import dev.samstevens.totp.secret.DefaultSecretGenerator;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.event.AbstractAuthenticationEvent;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.Date;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Cookie sessions of the v2 app: sign-in, refresh with rotation, reuse detection, revocation. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@RecordApplicationEvents
class SessionApiTests {

    private static final String PASSWORD = "Correct-Horse-9";
    private static final String BASE = "/api/v1/auth/session";

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private UserRepository userRepository;
    @Autowired private AdminRepository adminRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JwtService jwtService;
    @Autowired private SignInSessionRepository sessionRepository;
    @Autowired private ApplicationEvents events;

    private User customer;

    @BeforeEach
    void setUp() {
        customer = userRepository.save(User.builder().email("session-" + UUID.randomUUID() + "@example.com").firstname("Lina")
                .password(passwordEncoder.encode(PASSWORD)).role(Role.USER).state(true).date_creation(new Date()).build());
    }

    private Admin admin() {
        Admin admin = new Admin();
        admin.setEmail("session-admin-" + UUID.randomUUID() + "@example.com");
        admin.setPassword(passwordEncoder.encode(PASSWORD));
        admin.setState(true);
        return adminRepository.save(admin);
    }

    private ResultActions call(String path, String body, Cookie... cookies) throws Exception {
        var request = post(BASE + path).contentType(MediaType.APPLICATION_JSON).content(body);
        if (cookies.length > 0) {
            request.cookie(cookies);
        }
        return mvc.perform(request);
    }

    private ResultActions login(String audience, String email, boolean remember) throws Exception {
        return call("/login", "{\"audience\":\"" + audience + "\",\"email\":\"" + email + "\",\"password\":\"" + PASSWORD
                + "\",\"rememberMe\":" + remember + "}");
    }

    private static Cookie cookie(MockHttpServletResponse response, String name) {
        Cookie cookie = response.getCookie(name);
        assertThat(cookie).as("cookie " + name).isNotNull();
        return new Cookie(name, cookie.getValue());
    }

    private String token(MockHttpServletResponse response) throws Exception {
        JsonNode body = json.readTree(response.getContentAsString());
        return "Bearer " + body.get("accessToken").asString();
    }

    @Test
    void signInGivesAShortAccessTokenAndAnHttpOnlyCookie() throws Exception {
        MockHttpServletResponse response = login("client", customer.getEmail(), false)
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.email").value(customer.getEmail()))
                .andExpect(jsonPath("$.audience").value("CLIENT"))
                .andReturn().getResponse();
        String setCookie = response.getHeader("Set-Cookie");
        assertThat(setCookie).startsWith("ms_session_client=").contains("HttpOnly", "SameSite=Strict", "Path=/api/v1/auth/session")
                .doesNotContain("Max-Age");
        long expiresAt = json.readTree(response.getContentAsString()).get("expiresAt").asLong();
        assertThat(expiresAt - System.currentTimeMillis()).isBetween(14 * 60_000L, 15 * 60_000L + 5_000);

        mvc.perform(get("/api/v1/auth/sessions").header("Authorization", token(response)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].current").value(true))
                .andExpect(jsonPath("$[0].audience").value("CLIENT"));

        assertThat(login("client", customer.getEmail(), true).andReturn().getResponse().getHeader("Set-Cookie")).contains("Max-Age=");
    }

    @Test
    void refreshReplacesTheToken_andAReplayedTokenEndsTheSignIn() throws Exception {
        MockHttpServletResponse signIn = login("client", customer.getEmail(), true).andReturn().getResponse();
        Cookie first = cookie(signIn, "ms_session_client");

        MockHttpServletResponse refreshed = call("/refresh", "{\"audience\":\"CLIENT\"}", first)
                .andExpect(status().isOk()).andReturn().getResponse();
        Cookie second = cookie(refreshed, "ms_session_client");
        assertThat(second.getValue()).isNotEqualTo(first.getValue());

        // A second tab refreshing with the same cookie right away: served, the cookie is left alone.
        MockHttpServletResponse sameMoment = call("/refresh", "{\"audience\":\"CLIENT\"}", first)
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(sameMoment.getHeader("Set-Cookie")).isNull();

        // Later, the replaced token comes back: someone copied it. The sign-in is over for everyone.
        SignInSession session = sessionRepository.findAll().stream()
                .filter(s -> s.getUser().getId().equals(customer.getId())).findFirst().orElseThrow();
        session.setRotatedAt(session.getRotatedAt().minusMinutes(5));
        sessionRepository.save(session);
        call("/refresh", "{\"audience\":\"CLIENT\"}", first)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("NO_SESSION"))
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("Max-Age=0")));
        call("/refresh", "{\"audience\":\"CLIENT\"}", second).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/sessions").header("Authorization", token(refreshed)))
                .andExpect(status().isUnauthorized());
        assertThat(sessionRepository.findById(session.getId()).orElseThrow().getRevokedReason()).isEqualTo("TOKEN_REUSED");
    }

    @Test
    void signOutEndsTheSignInAndItsAccessTokens() throws Exception {
        MockHttpServletResponse signIn = login("client", customer.getEmail(), false).andReturn().getResponse();
        Cookie cookie = cookie(signIn, "ms_session_client");
        String token = token(signIn);
        call("/logout", "{\"audience\":\"CLIENT\"}", cookie)
                .andExpect(status().isNoContent())
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("Max-Age=0")));
        call("/refresh", "{\"audience\":\"CLIENT\"}", cookie).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/sessions").header("Authorization", token)).andExpect(status().isUnauthorized());
    }

    @Test
    void theAdministrationNeedsAnAdministrator_andHasItsOwnCookie() throws Exception {
        login("admin", customer.getEmail(), false)
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("BAD_CREDENTIALS"));
        Admin admin = admin();
        MockHttpServletResponse response = login("admin", admin.getEmail(), false).andExpect(status().isOk()).andReturn().getResponse();
        Cookie cookie = cookie(response, "ms_session_admin");
        // The administration cookie does not open a customer sign-in, and the other way round.
        call("/refresh", "{\"audience\":\"CLIENT\"}", new Cookie("ms_session_client", cookie.getValue()))
                .andExpect(status().isUnauthorized());
        call("/login", "{\"audience\":\"admin\",\"email\":\"" + admin.getEmail() + "\",\"password\":\"wrong-password\"}")
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("BAD_CREDENTIALS"));
        call("/login", "{\"audience\":\"staff\",\"email\":\"x\",\"password\":\"y\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_AUDIENCE"));
    }

    @Test
    void twoFactorAccountsGiveTheirCodeBeforeGettingASession() throws Exception {
        String secret = new DefaultSecretGenerator().generate();
        customer.setSecret(secret);
        customer.setMfaEnabled(true);
        userRepository.save(customer);

        MockHttpServletResponse first = login("client", customer.getEmail(), false)
                .andExpect(status().isOk()).andExpect(jsonPath("$.mfaRequired").value(true))
                .andExpect(jsonPath("$.accessToken").doesNotExist())
                .andReturn().getResponse();
        assertThat(first.getHeader("Set-Cookie")).isNull();

        call("/mfa", "{\"audience\":\"client\",\"email\":\"" + customer.getEmail() + "\",\"code\":\"000000\"}")
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("INVALID_CODE"));
        String code = new DefaultCodeGenerator(HashingAlgorithm.SHA1, 6).generate(secret, System.currentTimeMillis() / 1000 / 30);
        call("/mfa", "{\"audience\":\"client\",\"email\":\"" + customer.getEmail() + "\",\"code\":\"" + code + "\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.accessToken").exists());
        // The challenge is used up.
        call("/mfa", "{\"audience\":\"client\",\"email\":\"" + customer.getEmail() + "\",\"code\":\"" + code + "\"}")
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("MFA_EXPIRED"));
    }

    @Test
    void aPasswordSetByAnAdministratorOrADisabledAccountEndsTheSignIns() throws Exception {
        MockHttpServletResponse signIn = login("client", customer.getEmail(), true).andReturn().getResponse();
        Cookie cookie = cookie(signIn, "ms_session_client");
        String adminToken = "Bearer " + jwtService.generateToken(admin());

        mvc.perform(put("/api/v1/users/admin/users/" + customer.getId() + "/password").header("Authorization", adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"Another-Horse-7\"}"))
                .andExpect(status().is2xxSuccessful());
        mvc.perform(get("/api/v1/auth/sessions").header("Authorization", token(signIn))).andExpect(status().isUnauthorized());
        call("/refresh", "{\"audience\":\"CLIENT\"}", cookie).andExpect(status().isUnauthorized());

        customer.setPassword(passwordEncoder.encode(PASSWORD));
        userRepository.save(customer);
        Cookie again = cookie(login("client", customer.getEmail(), true).andReturn().getResponse(), "ms_session_client");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/v1/users/admin/users/" + customer.getId())
                        .header("Authorization", adminToken).contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                .andExpect(status().isOk());
        call("/refresh", "{\"audience\":\"CLIENT\"}", again).andExpect(status().isUnauthorized());
    }

    @Test
    void otherDevicesCanBeSignedOut() throws Exception {
        MockHttpServletResponse here = login("client", customer.getEmail(), false).andReturn().getResponse();
        MockHttpServletResponse elsewhere = login("client", customer.getEmail(), true).andReturn().getResponse();
        String token = token(here);

        JsonNode list = json.readTree(mvc.perform(get("/api/v1/auth/sessions").header("Authorization", token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(list).hasSize(2);
        long other = 0;
        for (JsonNode s : list) {
            if (!s.get("current").asBoolean()) {
                other = s.get("id").asLong();
            }
        }
        mvc.perform(delete("/api/v1/auth/sessions/" + other).header("Authorization", token)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/auth/sessions").header("Authorization", token(elsewhere))).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/v1/auth/sessions/" + other).header("Authorization", token))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SESSION_NOT_FOUND"));

        login("client", customer.getEmail(), false);
        mvc.perform(post("/api/v1/auth/sessions/sign-out-others").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.revoked").value(1));
        mvc.perform(get("/api/v1/auth/sessions").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void pagesOfOtherSitesAreRefused() throws Exception {
        mvc.perform(post(BASE + "/login").header("Origin", "https://evil.example").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"audience\":\"client\",\"email\":\"" + customer.getEmail() + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/login").header("Origin", "http://localhost:4200").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"audience\":\"client\",\"email\":\"" + customer.getEmail() + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"));
        mvc.perform(post(BASE + "/login").contentType(MediaType.TEXT_PLAIN).content("audience=client"))
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test
    void unknownEmailsAndOtherAreaAccountsStillGoThroughThePasswordCheck() throws Exception {
        String unknown = "nobody-" + UUID.randomUUID() + "@example.com";
        call("/login", "{\"audience\":\"client\",\"email\":\"" + unknown + "\",\"password\":\"Wrong-pass-1\"}")
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("BAD_CREDENTIALS"));
        // A customer e-mail on the admin sign-in is refused like an unknown e-mail, after the same password check.
        login("admin", customer.getEmail(), false)
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("BAD_CREDENTIALS"));

        // Spring Security reports every password check it makes: both went through it (for the unknown e-mail,
        // against a dummy hash), so neither answer is quicker than a wrong password for a real account.
        assertThat(events.stream(AbstractAuthenticationEvent.class).map(event -> event.getAuthentication().getName()))
                .contains(unknown, customer.getEmail());
    }
}
