package com.example.shoppos.user;

import com.example.shoppos.audit.AuditAction;
import com.example.shoppos.audit.AuditRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** The whole way with real logins: turning the code on, signing in with it, losing the phone, guessing. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:logincode;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LoginCodeTest {

    private static final String PASSWORD = "Strong-Pass-123!";
    private static final String CODE_PAGE = "/login/code";

    static class TestClock extends Clock {
        private volatile Duration later = Duration.ZERO;

        void add(Duration time) {
            later = later.plus(time);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("Africa/Cairo");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.now().plus(later);
        }
    }

    @TestConfiguration
    static class ClockConfig {
        @Bean
        @Primary
        TestClock testClock() {
            return new TestClock();
        }
    }

    @Autowired
    private MockMvc mvc;
    @Autowired
    private UserRepository users;
    @Autowired
    private PasswordEncoder encoder;
    @Autowired
    private AuditRepository audit;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private TestClock clock;
    @Autowired
    private LoginCodeCheck check;

    private User admin;
    private String secret;
    private List<String> backupCodes;

    @BeforeEach
    void setUp() {
        admin = newUser(Role.ADMIN);
    }

    private User newUser(Role role) {
        return users.save(new User("code_" + System.nanoTime(), encoder.encode(PASSWORD), "Code", role));
    }

    private MvcResult send(MockHttpServletRequestBuilder request, MockHttpSession session) throws Exception {
        return mvc.perform(request.session(session).with(csrf()).with(r -> {
            // As with a real browser cookie. Without it Spring Security does not change the session id at the sign-in.
            r.setRequestedSessionId(session.getId());
            r.setRequestedSessionIdValid(true);
            return r;
        })).andReturn();
    }

    private String postTo(String url, MockHttpSession session, String... field) throws Exception {
        MockHttpServletRequestBuilder request = post(url);
        for (int i = 0; i < field.length; i += 2) {
            request.param(field[i], field[i + 1]);
        }
        return send(request, session).getResponse().getRedirectedUrl();
    }

    private String password(User who, MockHttpSession session) throws Exception {
        return postTo("/login", session, "username", who.getUsername(), "password", PASSWORD);
    }

    /** The code of the moment. Moves the time first, because each code works once. */
    private String nextCode() {
        clock.add(Duration.ofSeconds(Totp.SECONDS));
        return Totp.code(secret, Totp.step(clock.instant()));
    }

    private String page(String url, MockHttpSession session) throws Exception {
        return send(get(url), session).getResponse().getContentAsString();
    }

    private boolean signedIn(MockHttpSession session) throws Exception {
        return send(get("/account/password"), session).getResponse().getStatus() == 200;
    }

    private List<AuditAction> auditOf(User who) {
        return audit.findAll().stream().filter(e -> who.getUsername().equals(e.getActorUsername())).map(e -> e.getAction()).toList();
    }

    /** Turns the code on through the pages and returns the signed-in session. */
    private MockHttpSession turnOn(User who) throws Exception {
        MockHttpSession session = new MockHttpSession();
        assertThat(password(who, session)).isEqualTo("/");
        assertThat(postTo("/account/code/start", session, "password", PASSWORD)).isEqualTo("/account/code");
        Matcher shown = Pattern.compile("id=\"secret\">([A-Z2-7 ]+)<").matcher(page("/account/code", session));
        assertThat(shown.find()).isTrue();
        secret = shown.group(1).replace(" ", "");
        MvcResult result = send(post("/account/code/on").param("code", nextCode()), session);
        @SuppressWarnings("unchecked")
        List<String> codes = (List<String>) result.getFlashMap().get("backupCodes");
        backupCodes = codes;
        assertThat(backupCodes).hasSize(10).doesNotHaveDuplicates();
        return session;
    }

    @Test
    void withoutALoginCodeThePasswordIsEnough() throws Exception {
        for (User who : new User[]{admin, newUser(Role.CASHIER)}) {
            MockHttpSession session = new MockHttpSession();
            assertThat(password(who, session)).isEqualTo("/");
            assertThat(signedIn(session)).isTrue();
        }
    }

    @Test
    void afterThePasswordNothingIsOpenUntilTheCodeIsRight() throws Exception {
        turnOn(admin);
        MockHttpSession session = new MockHttpSession();

        MvcResult step1 = send(post("/login").param("username", admin.getUsername()).param("password", PASSWORD), session);
        assertThat(step1.getResponse().getRedirectedUrl()).isEqualTo(CODE_PAGE);
        assertThat(step1.getResponse().getCookies()).as("no known-browser cookie yet").isEmpty();
        for (String url : new String[]{"/", "/pos", "/admin/users", "/account/password", "/account/code", "/sales"}) {
            assertThat(send(get(url), session).getResponse().getRedirectedUrl()).as(url).endsWith("/login");
        }
        assertThat(postTo("/account/code/off", session, "code", nextCode())).endsWith("/login");
        assertThat(page(CODE_PAGE, session)).contains("Login code", "one-time-code", "</html>");
        assertThat(auditOf(admin)).filteredOn(a -> a == AuditAction.LOGIN_SUCCESS).as("only the first login").hasSize(1);

        assertThat(postTo(CODE_PAGE, session, "code", "000000")).isEqualTo("/login/code?error");
        assertThat(page("/login/code?error=", session)).contains("That code is not right");
        assertThat(signedIn(session)).isFalse();

        String before = session.getId();
        String code = nextCode();
        // Some apps show the code in two groups.
        assertThat(postTo(CODE_PAGE, session, "code", code.substring(0, 3) + " " + code.substring(3))).endsWith("/account/password?continue");
        assertThat(session.getId()).as("new session id after the sign-in").isNotEqualTo(before);
        assertThat(signedIn(session)).isTrue();
        assertThat(auditOf(admin)).contains(AuditAction.LOGIN_CODE_ON, AuditAction.LOGIN_CODE_FAILED)
                .filteredOn(a -> a == AuditAction.LOGIN_SUCCESS).hasSize(2);
    }

    @Test
    void wrongPasswordDoesNotTellThatACodeExists() throws Exception {
        turnOn(admin);
        assertThat(postTo("/login", new MockHttpSession(), "username", admin.getUsername(), "password", "wrong")).isEqualTo("/login?error");
    }

    @Test
    void eachCodeWorksOnce_alsoAtTheSameMoment() throws Exception {
        turnOn(admin);
        UserPrincipal principal = new UserPrincipal(admin);
        for (String code : new String[]{nextCode(), backupCodes.get(0)}) {
            try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
                List<Future<LoginCodeCheck.Result>> results = new ArrayList<>();
                for (int i = 0; i < 4; i++) {
                    results.add(pool.submit(() -> check.check(principal, code)));
                }
                int right = 0;
                for (Future<LoginCodeCheck.Result> result : results) {
                    right += result.get() == LoginCodeCheck.Result.RIGHT ? 1 : 0;
                }
                assertThat(right).as(code.length() == 6 ? "phone code" : "backup code").isEqualTo(1);
            }
            clock.add(Duration.ofDays(1));
        }
    }

    @Test
    void backupCodeSignsInAndTheDatabaseHoldsNoReadableSecrets() throws Exception {
        turnOn(admin);
        MockHttpSession session = new MockHttpSession();
        password(admin, session);
        assertThat(postTo(CODE_PAGE, session, "code", backupCodes.get(3).toLowerCase())).isEqualTo("/");
        assertThat(page("/account/code", session)).contains("Backup codes left: 9", "</html>");
        assertThat(auditOf(admin)).contains(AuditAction.LOGIN_BACKUP_CODE_USED);

        String saved = jdbc.queryForList("select secret from login_codes where user_id = ?", String.class, admin.getId())
                + " " + jdbc.queryForList("select code_hash from login_backup_codes where user_id = ?", String.class, admin.getId());
        assertThat(saved).doesNotContain(secret).doesNotContain(backupCodes.get(5).replace("-", ""));
    }

    @Test
    void guessingStopsAfterFiveWrongCodes_butNotInTheBrowserTheUserKnows() throws Exception {
        turnOn(admin);
        MockHttpSession known = new MockHttpSession();
        password(admin, known);
        MvcResult login = send(post(CODE_PAGE).param("code", nextCode()), known);
        Cookie device = login.getResponse().getCookie("SHOPPOS_DEVICE_" + admin.getId());
        assertThat(device).isNotNull();

        MockHttpSession stranger = new MockHttpSession();
        password(admin, stranger);
        for (int i = 0; i < 5; i++) {
            assertThat(postTo(CODE_PAGE, stranger, "code", "00000" + i)).isEqualTo("/login/code?error");
        }
        assertThat(postTo(CODE_PAGE, stranger, "code", nextCode())).as("even the right code").isEqualTo("/login/code?wait");
        assertThat(page("/login/code?wait=", stranger)).contains("Too many wrong codes");
        assertThat(auditOf(admin)).contains(AuditAction.LOGIN_LIMIT_REACHED);

        MockHttpSession again = new MockHttpSession();
        send(post("/login").param("username", admin.getUsername()).param("password", PASSWORD).cookie(device), again);
        assertThat(send(post(CODE_PAGE).param("code", nextCode()).cookie(device), again).getResponse().getRedirectedUrl()).isEqualTo("/");

        // The second wait is twice as long.
        clock.add(Duration.ofMinutes(11));
        password(admin, stranger);
        for (int i = 0; i < 5; i++) {
            assertThat(postTo(CODE_PAGE, stranger, "code", "00000" + i)).isEqualTo("/login/code?error");
        }
        clock.add(Duration.ofMinutes(11));
        password(admin, stranger);
        assertThat(postTo(CODE_PAGE, stranger, "code", nextCode())).isEqualTo("/login/code?wait");
        clock.add(Duration.ofMinutes(10));
        password(admin, stranger);
        assertThat(postTo(CODE_PAGE, stranger, "code", nextCode())).isEqualTo("/");
    }

    @Test
    void passwordStepEndsAfterFiveMinutesAndWhenTheAccountChanges() throws Exception {
        turnOn(admin);
        assertThat(send(get(CODE_PAGE), new MockHttpSession()).getResponse().getRedirectedUrl()).as("without a password").isEqualTo("/login");
        assertThat(postTo(CODE_PAGE, new MockHttpSession(), "code", nextCode())).isEqualTo("/login?expired");

        MockHttpSession late = new MockHttpSession();
        password(admin, late);
        clock.add(Duration.ofMinutes(6));
        assertThat(postTo(CODE_PAGE, late, "code", nextCode())).isEqualTo("/login?expired");

        for (String change : new String[]{"update users set enabled = false where id = ?", "update users set enabled = true, password_hash = 'x' where id = ?"}) {
            jdbc.update("update users set enabled = true, password_hash = ? where id = ?", admin.getPassword(), admin.getId());
            MockHttpSession session = new MockHttpSession();
            assertThat(password(admin, session)).isEqualTo(CODE_PAGE);
            jdbc.update(change, admin.getId());
            assertThat(postTo(CODE_PAGE, session, "code", nextCode())).as(change).isEqualTo("/login?expired");
            assertThat(signedIn(session)).isFalse();
        }
    }

    @Test
    void turningOnNeedsThePasswordAndARightCode() throws Exception {
        MockHttpSession session = new MockHttpSession();
        password(admin, session);
        MockHttpSession other = new MockHttpSession();
        password(admin, other);
        postTo("/account/code/start", session, "password", "wrong");
        assertThat(page("/account/code", session)).contains("The login code is off").doesNotContain("id=\"secret\"");

        postTo("/account/code/start", session, "password", PASSWORD);
        assertThat(page("/account/code", session)).contains("id=\"secret\"", "</html>");
        postTo("/account/code/on", session, "code", "12345");
        assertThat(check.isOn(admin.getId())).isFalse();
        postTo("/account/code/cancel", session);
        assertThat(page("/account/code", session)).doesNotContain("id=\"secret\"");
        assertThat(signedIn(other)).isTrue();
    }

    @Test
    void newBackupCodesAndTurningOffNeedACode() throws Exception {
        MockHttpSession session = turnOn(admin);
        List<String> old = backupCodes;
        postTo("/account/code/backup", session, "code", "000000");
        postTo("/account/code/off", session, "code", "000000");
        assertThat(check.isOn(admin.getId())).isTrue();

        postTo("/account/code/backup", session, "code", nextCode());
        assertThat(check.check(new UserPrincipal(admin), old.get(0))).as("an old backup code").isEqualTo(LoginCodeCheck.Result.WRONG);
        assertThat(page("/account/code", session)).contains("Backup codes left: 10");

        postTo("/account/code/off", session, "code", nextCode());
        assertThat(check.isOn(admin.getId())).isFalse();
        assertThat(password(admin, new MockHttpSession())).isEqualTo("/");
        assertThat(auditOf(admin)).contains(AuditAction.LOGIN_BACKUP_CODES_RENEWED, AuditAction.LOGIN_CODE_OFF);
    }

    @Test
    void anotherAdminCanHelp_aCashierCannot() throws Exception {
        MockHttpSession own = turnOn(admin);
        User cashier = newUser(Role.CASHIER);
        String url = "/admin/users/" + admin.getId() + "/code-off";
        assertThat(mvc.perform(post(url).with(csrf()).with(user(new UserPrincipal(cashier)))).andReturn().getResponse().getStatus()).isEqualTo(403);
        assertThat(mvc.perform(get("/account/code").with(user(new UserPrincipal(cashier)))).andReturn().getResponse().getStatus()).isEqualTo(403);
        postTo(url, own);
        assertThat(check.isOn(admin.getId())).as("the own code needs the own page").isTrue();

        MockHttpSession helper = new MockHttpSession();
        password(newUser(Role.ADMIN), helper);
        assertThat(page("/admin/users", helper)).contains("Turn off login code", url);
        postTo(url, helper);
        assertThat(check.isOn(admin.getId())).isFalse();
        assertThat(password(admin, new MockHttpSession())).isEqualTo("/");
    }

    @Test
    void dashboardRemindsUntilTheCodeIsOn() throws Exception {
        MockHttpSession session = new MockHttpSession();
        password(admin, session);
        assertThat(page("/admin/dashboard", session)).contains("protected by a password only");
        session = turnOn(admin);
        assertThat(page("/admin/dashboard", session)).doesNotContain("protected by a password only", "backup codes left");
        for (int i = 0; i < 7; i++) {
            check.check(new UserPrincipal(admin), backupCodes.get(i));
        }
        assertThat(page("/admin/dashboard", session)).contains("You have 3 backup codes left.");
    }
}
