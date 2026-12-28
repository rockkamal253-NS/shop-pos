package com.example.shoppos.user;

import com.example.shoppos.AsAdmin;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class LoginThrottlingIntegrationTest {

    private static final AtomicInteger COUNTER = new AtomicInteger();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordEncoder encoder;

    @Autowired
    private LoginAttemptService loginAttemptService;

    @Autowired
    private UserAdminService userAdminService;

    @Autowired
    private MutableClock clock;

    @TestConfiguration
    static class TestClockConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(Instant.parse("2026-11-22T10:00:00Z"), ZoneId.of("UTC"));
        }
    }

    @Test
    void fiveFailedLoginsLockCashierAndCorrectPasswordFails() throws Exception {
        String username = "throttle_cashier_" + COUNTER.incrementAndGet();
        String password = "SecretPassword123";
        User user = users.save(new User(username, encoder.encode(password), "Test Cashier", Role.CASHIER));
        users.flush();
        String originalHash = user.getPassword();

        // 5 failed logins
        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/login")
                            .with(csrf())
                            .param("username", username)
                            .param("password", "WrongPass123"))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/login?error"));
        }

        assertThat(loginAttemptService.isLocked(username, Role.CASHIER)).isTrue();

        // 6th attempt with CORRECT password still fails
        mvc.perform(post("/login")
                        .with(csrf())
                        .param("username", username)
                        .param("password", password))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?error"));

        users.flush();
        User reloaded = users.findById(user.getId()).orElseThrow();
        assertThat(reloaded.getPassword()).isEqualTo(originalHash);
    }

    @Test
    void successfulLoginResetsFailureCount() throws Exception {
        String username = "throttle_reset_" + COUNTER.incrementAndGet();
        String password = "SecretPassword123";
        users.save(new User(username, encoder.encode(password), "Reset User", Role.CASHIER));

        // 4 failed logins
        for (int i = 0; i < 4; i++) {
            mvc.perform(post("/login")
                            .with(csrf())
                            .param("username", username)
                            .param("password", "WrongPass123"))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/login?error"));
        }

        assertThat(loginAttemptService.isLocked(username, Role.CASHIER)).isFalse();

        // 1 successful login resets counter
        mvc.perform(post("/login")
                        .with(csrf())
                        .param("username", username)
                        .param("password", password))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/"));

        assertThat(loginAttemptService.isLocked(username, Role.CASHIER)).isFalse();
    }

    @Test
    void failedCurrentPasswordAttemptsOnAccountPasswordCountTowardLock() throws Exception {
        String username = "throttle_acct_" + COUNTER.incrementAndGet();
        String password = "SecretPassword123";
        User user = users.save(new User(username, encoder.encode(password), "Account User", Role.CASHIER));

        // 5 wrong current password submissions on /account/password
        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/account/password")
                            .with(user(new UserPrincipal(user)))
                            .with(csrf())
                            .param("currentPassword", "WrongCurrent123")
                            .param("newPassword", "NewValidPass123")
                            .param("confirmPassword", "NewValidPass123"))
                    .andExpect(status().isOk())
                    .andExpect(model().attributeHasFieldErrors("form", "currentPassword"));
        }

        assertThat(loginAttemptService.isLocked(username, Role.CASHIER)).isTrue();

        // While locked, submitting correct password on /account/password is rejected as locked
        mvc.perform(post("/account/password")
                        .with(user(new UserPrincipal(user)))
                        .with(csrf())
                        .param("currentPassword", password)
                        .param("newPassword", "NewValidPass123")
                        .param("confirmPassword", "NewValidPass123"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrorCode("form", "currentPassword", "account.locked"));

        // Logging in is also locked
        mvc.perform(post("/login")
                        .with(csrf())
                        .param("username", username)
                        .param("password", password))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?error"));
    }

    @Test
    void loginPageShowsGenericErrorMessage() throws Exception {
        mvc.perform(get("/login").param("error", ""))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Invalid username or password, or too many attempts. Try again later.")));
    }

    @Test
    void cashierLocksAfterFiveFailuresAndCorrectPasswordIsRejected() throws Exception {
        String username = "throttle_cashier_" + COUNTER.incrementAndGet();
        String password = "SecretPassword123";
        users.save(new User(username, encoder.encode(password), "Test Cashier", Role.CASHIER));
        users.flush();

        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/login")
                            .with(csrf())
                            .param("username", username)
                            .param("password", "WrongPass123"))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/login?error"));
        }

        assertThat(loginAttemptService.isLocked(username, Role.CASHIER)).isTrue();

        mvc.perform(post("/login")
                        .with(csrf())
                        .param("username", username)
                        .param("password", password))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?error"));
    }

    @Test
    void adminIsNeverLockedAcrossFiftyFailuresSpacedAtTheCap() throws Exception {
        String username = "throttle_admin_50_" + COUNTER.incrementAndGet();
        String password = "SecretPassword123";
        users.save(new User(username, encoder.encode(password), "Test Admin", Role.ADMIN));
        users.flush();

        for (int i = 0; i < 50; i++) {
            mvc.perform(post("/login")
                            .with(csrf())
                            .param("username", username)
                            .param("password", "WrongPass123"))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/login?error"));
            clock.advance(Duration.ofSeconds(300));
        }

        assertThat(loginAttemptService.isLocked(username, Role.ADMIN)).isFalse();

        mvc.perform(post("/login")
                        .with(csrf())
                        .param("username", username)
                        .param("password", password))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/"));
    }

    @Test
    void adminThrottleRejectsWithinFiveSecondsWithoutCountingAndAllowsAfter() throws Exception {
        String username = "throttle_admin_delay_" + COUNTER.incrementAndGet();
        String password = "SecretPassword123";
        users.save(new User(username, encoder.encode(password), "Test Admin", Role.ADMIN));
        users.flush();

        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/login")
                            .with(csrf())
                            .param("username", username)
                            .param("password", "WrongPass123"))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/login?error"));
        }

        // Attempt 2 seconds later with correct password is rejected identically and does not reset the 5s window
        clock.advance(Duration.ofSeconds(2));
        mvc.perform(post("/login")
                        .with(csrf())
                        .param("username", username)
                        .param("password", password))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?error"));

        // 3 more seconds (total 5s since last failure) -> allowed and logs in
        clock.advance(Duration.ofSeconds(3));
        mvc.perform(post("/login")
                        .with(csrf())
                        .param("username", username)
                        .param("password", password))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/"));
    }

    @Test
    void unknownUsernameFollowsCashierRuleWithIdenticalErrorResponse() throws Exception {
        String username = "unknown_user_" + COUNTER.incrementAndGet();
        for (int i = 0; i < 6; i++) {
            mvc.perform(post("/login")
                            .with(csrf())
                            .param("username", username)
                            .param("password", "WrongPass123"))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/login?error"));
        }

        assertThat(loginAttemptService.isLocked(username, Role.CASHIER)).isTrue();
        mvc.perform(get("/login").param("error", ""))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Invalid username or password, or too many attempts. Try again later.")));
    }

    @Test
    void adminResetPasswordClearsLock() throws Exception {
        String username = "throttle_reset_pw_" + COUNTER.incrementAndGet();
        String oldPassword = "SecretPassword123";
        String newPassword = "NewSecretPassword123";
        User cashier = users.save(new User(username, encoder.encode(oldPassword), "Locked Cashier", Role.CASHIER));
        User admin = users.save(new User("reset_admin_" + COUNTER.incrementAndGet(), encoder.encode("AdminPass123"), "Admin", Role.ADMIN));
        users.flush();

        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/login")
                            .with(csrf())
                            .param("username", username)
                            .param("password", "WrongPass123"))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/login?error"));
        }
        assertThat(loginAttemptService.isLocked(username, Role.CASHIER)).isTrue();

        AsAdmin.run(() -> userAdminService.resetPassword(admin.getId(), cashier.getId(), newPassword));
        assertThat(loginAttemptService.isLocked(username, Role.CASHIER)).isFalse();

        mvc.perform(post("/login")
                        .with(csrf())
                        .param("username", username)
                        .param("password", newPassword))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/"));
    }

    @Test
    void adminFailedCurrentPasswordAttemptsAreThrottledNotLocked() throws Exception {
        String username = "throttle_acct_admin_" + COUNTER.incrementAndGet();
        String password = "AdminSecretPass123";
        String newPassword = "AdminNewSecretPass123";
        User admin = users.save(new User(username, encoder.encode(password), "Account Admin", Role.ADMIN));
        users.flush();

        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/account/password")
                            .with(user(new UserPrincipal(admin)))
                            .with(csrf())
                            .param("currentPassword", "WrongCurrent123")
                            .param("newPassword", newPassword)
                            .param("confirmPassword", newPassword))
                    .andExpect(status().isOk())
                    .andExpect(model().attributeHasFieldErrors("form", "currentPassword"));
        }

        assertThat(loginAttemptService.isLocked(username, Role.ADMIN)).isTrue();

        // 2 seconds later: still throttled
        clock.advance(Duration.ofSeconds(2));
        mvc.perform(post("/account/password")
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf())
                        .param("currentPassword", password)
                        .param("newPassword", newPassword)
                        .param("confirmPassword", newPassword))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrorCode("form", "currentPassword", "account.locked"));

        // 3 more seconds (5s total): throttle lifted and password change succeeds
        clock.advance(Duration.ofSeconds(3));
        mvc.perform(post("/account/password")
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf())
                        .param("currentPassword", password)
                        .param("newPassword", newPassword)
                        .param("confirmPassword", newPassword))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/"));

        User reloaded = users.findById(admin.getId()).orElseThrow();
        assertThat(encoder.matches(newPassword, reloaded.getPassword())).isTrue();
    }

    private static class MutableClock extends Clock {
        private Instant now;
        private final ZoneId zone;

        MutableClock(Instant start, ZoneId zone) {
            this.now = start;
            this.zone = zone;
        }

        void advance(Duration duration) {
            this.now = this.now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(now, zone);
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
