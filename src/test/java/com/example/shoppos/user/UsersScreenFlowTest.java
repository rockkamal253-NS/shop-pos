package com.example.shoppos.user;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class UsersScreenFlowTest {

    private static final String REFERER_ADMIN_USERS = "http://localhost/admin/users";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordEncoder encoder;

    private final List<Long> createdUserIds = new ArrayList<>();

    @AfterEach
    void tearDown() {
        try {
            for (Long userId : createdUserIds) {
                users.findById(userId).ifPresent(users::delete);
            }
        } finally {
            createdUserIds.clear();
        }
    }

    private String suffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    private User createUser(String prefix, String rawPassword, Role role) {
        String s = suffix();
        User u = users.save(new User(prefix + "_" + s, encoder.encode(rawPassword), "User_" + s, role));
        createdUserIds.add(u.getId());
        return u;
    }

    @Test
    void adminCreatesCashier_newCashierCanLogIn() throws Exception {
        User admin = createUser("usf_admin", "AdminPass123", Role.ADMIN);
        String newUsername = "usf_c_" + suffix();

        mvc.perform(post("/admin/users")
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf())
                        .header("Referer", REFERER_ADMIN_USERS)
                        .param("username", newUsername)
                        .param("displayName", "CashierFlow_" + suffix())
                        .param("password", "CashierPass123")
                        .param("confirmPassword", "CashierPass123")
                        .param("role", "CASHIER"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attributeExists("toastSuccess"));

        User created = users.findByUsername(newUsername).orElseThrow();
        createdUserIds.add(created.getId());

        mvc.perform(formLogin().user(newUsername).password("CashierPass123"))
                .andExpect(authenticated());
    }

    @Test
    void duplicateUsername_errorAndUserCountUnchanged() throws Exception {
        User admin = createUser("usf_admin", "AdminPass123", Role.ADMIN);
        User existing = createUser("usf_dup", "CashierPass123", Role.CASHIER);
        long countBefore = users.count();

        mvc.perform(post("/admin/users")
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf())
                        .header("Referer", REFERER_ADMIN_USERS)
                        .param("username", existing.getUsername())
                        .param("displayName", "Duplicate_" + suffix())
                        .param("password", "CashierPass123")
                        .param("confirmPassword", "CashierPass123")
                        .param("role", "CASHIER"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attributeExists("toastError"));

        assertThat(users.count()).isEqualTo(countBefore);
    }

    @Test
    void invalidPasswordLengthsAndBlankDisplayName_errorAndNoUserCreated() throws Exception {
        User admin = createUser("usf_admin", "AdminPass123", Role.ADMIN);
        long countBefore = users.count();

        // 7-char password
        mvc.perform(post("/admin/users")
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf())
                        .header("Referer", REFERER_ADMIN_USERS)
                        .param("username", "usf_short_" + suffix())
                        .param("displayName", "ShortPass_" + suffix())
                        .param("password", "1234567")
                        .param("confirmPassword", "1234567")
                        .param("role", "CASHIER"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attributeExists("toastError"));

        // 73-char password
        String pass73 = "a".repeat(73);
        mvc.perform(post("/admin/users")
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf())
                        .header("Referer", REFERER_ADMIN_USERS)
                        .param("username", "usf_long_" + suffix())
                        .param("displayName", "LongPass_" + suffix())
                        .param("password", pass73)
                        .param("confirmPassword", pass73)
                        .param("role", "CASHIER"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attributeExists("toastError"));

        // blank display name
        mvc.perform(post("/admin/users")
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf())
                        .header("Referer", REFERER_ADMIN_USERS)
                        .param("username", "usf_blank_" + suffix())
                        .param("displayName", "   ")
                        .param("password", "ValidPass123")
                        .param("confirmPassword", "ValidPass123")
                        .param("role", "CASHIER"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attributeExists("toastError"));

        assertThat(users.count()).isEqualTo(countBefore);
    }

    @Test
    void invalidUsernames_errorAndNoUserCreated() throws Exception {
        User admin = createUser("usf_admin", "AdminPass123", Role.ADMIN);
        long countBefore = users.count();
        List<String> invalidUsernames = List.of(
                "UPPER_" + suffix(),
                "has space_" + suffix(),
                "ab",
                "a".repeat(51)
        );

        for (String badUsername : invalidUsernames) {
            mvc.perform(post("/admin/users")
                            .with(user(new UserPrincipal(admin)))
                            .with(csrf())
                            .header("Referer", REFERER_ADMIN_USERS)
                            .param("username", badUsername)
                            .param("displayName", "InvalidUser_" + suffix())
                            .param("password", "ValidPass123")
                            .param("confirmPassword", "ValidPass123")
                            .param("role", "CASHIER"))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/admin/users"))
                    .andExpect(flash().attributeExists("toastError"));
        }

        assertThat(users.count()).isEqualTo(countBefore);
    }

    @Test
    void missingOrInvalidRole_not500AndNoUserCreated() throws Exception {
        User admin = createUser("usf_admin", "AdminPass123", Role.ADMIN);
        long countBefore = users.count();

        mvc.perform(post("/admin/users")
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf())
                        .header("Referer", REFERER_ADMIN_USERS)
                        .param("username", "usf_norole_" + suffix())
                        .param("displayName", "NoRole_" + suffix())
                        .param("password", "ValidPass123")
                        .param("confirmPassword", "ValidPass123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attributeExists("toastError"));

        MvcResult invalidRoleResult = mvc.perform(post("/admin/users")
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf())
                        .header("Referer", REFERER_ADMIN_USERS)
                        .param("username", "usf_badrole_" + suffix())
                        .param("displayName", "BadRole_" + suffix())
                        .param("password", "ValidPass123")
                        .param("confirmPassword", "ValidPass123")
                        .param("role", "SUPERUSER"))
                .andReturn();

        int statusCode = invalidRoleResult.getResponse().getStatus();
        assertThat(statusCode).isNotEqualTo(500);
        assertThat(statusCode == 400 || (statusCode >= 300 && statusCode < 400)).isTrue();
        assertThat(users.count()).isEqualTo(countBefore);
    }

    @Test
    void resetPasswordThroughScreen_oldPasswordFails_newPasswordWorks() throws Exception {
        User admin = createUser("usf_admin", "AdminPass123", Role.ADMIN);
        User cashier = createUser("usf_reset", "OldPass12345", Role.CASHIER);

        mvc.perform(post("/admin/users/{id}/password", cashier.getId())
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf())
                        .header("Referer", REFERER_ADMIN_USERS)
                        .param("newPassword", "NewPass12345")
                        .param("confirmPassword", "NewPass12345"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attributeExists("toastSuccess"));

        mvc.perform(formLogin().user(cashier.getUsername()).password("OldPass12345"))
                .andExpect(unauthenticated());

        mvc.perform(formLogin().user(cashier.getUsername()).password("NewPass12345"))
                .andExpect(authenticated());
    }

    @Test
    void disableAndReEnableCashier_affectsLogin() throws Exception {
        User admin = createUser("usf_admin", "AdminPass123", Role.ADMIN);
        User cashier = createUser("usf_toggle", "CashierPass123", Role.CASHIER);

        mvc.perform(post("/admin/users/{id}/enabled", cashier.getId())
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf())
                        .header("Referer", REFERER_ADMIN_USERS)
                        .param("enabled", "false"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attributeExists("toastSuccess"));

        mvc.perform(formLogin().user(cashier.getUsername()).password("CashierPass123"))
                .andExpect(unauthenticated());

        mvc.perform(post("/admin/users/{id}/enabled", cashier.getId())
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf())
                        .header("Referer", REFERER_ADMIN_USERS)
                        .param("enabled", "true"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attributeExists("toastSuccess"));

        mvc.perform(formLogin().user(cashier.getUsername()).password("CashierPass123"))
                .andExpect(authenticated());
    }

    @Test
    void secondEnabledAdmin_canBeDisabledThroughScreen() throws Exception {
        User adminA = createUser("usf_admin_a", "AdminPass123", Role.ADMIN);
        User adminB = createUser("usf_admin_b", "AdminPass123", Role.ADMIN);

        mvc.perform(post("/admin/users/{id}/enabled", adminB.getId())
                        .with(user(new UserPrincipal(adminA)))
                        .with(csrf())
                        .header("Referer", REFERER_ADMIN_USERS)
                        .param("enabled", "false"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attributeExists("toastSuccess"));

        assertThat(users.findById(adminB.getId()).orElseThrow().isEnabled()).isFalse();
    }

    @Test
    void utf8Password80BytesResetAndCreate_rejected_72BytesSucceeds() throws Exception {
        User admin = createUser("usf_admin", "AdminPass123", Role.ADMIN);
        User cashier = createUser("usf_utf8", "InitialPass123", Role.CASHIER);
        String originalHash = cashier.getPassword();
        String arabic40 = "\u0628".repeat(40);
        String arabic36 = "\u0628".repeat(36);
        assertThat(arabic40.getBytes(StandardCharsets.UTF_8)).hasSize(80);
        assertThat(arabic36.getBytes(StandardCharsets.UTF_8)).hasSize(72);

        // Reset to 80 bytes -> rejected with toastError, hash unchanged
        mvc.perform(post("/admin/users/{id}/password", cashier.getId())
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf())
                        .header("Referer", REFERER_ADMIN_USERS)
                        .param("newPassword", arabic40)
                        .param("confirmPassword", arabic40))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attributeExists("toastError"));

        assertThat(users.findById(cashier.getId()).orElseThrow().getPassword()).isEqualTo(originalHash);

        // Create user with 80 bytes -> rejected with toastError, no user created
        long countBefore = users.count();
        mvc.perform(post("/admin/users")
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf())
                        .header("Referer", REFERER_ADMIN_USERS)
                        .param("username", "usf_utf8_c_" + suffix())
                        .param("displayName", "Utf8Create_" + suffix())
                        .param("password", arabic40)
                        .param("confirmPassword", arabic40)
                        .param("role", "CASHIER"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attributeExists("toastError"));
        assertThat(users.count()).isEqualTo(countBefore);

        // Reset to 36 Arabic letters (72 bytes) -> succeeds and logs in
        mvc.perform(post("/admin/users/{id}/password", cashier.getId())
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf())
                        .header("Referer", REFERER_ADMIN_USERS)
                        .param("newPassword", arabic36)
                        .param("confirmPassword", arabic36))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attributeExists("toastSuccess"));

        String storedHash = users.findById(cashier.getId()).orElseThrow().getPassword();
        assertThat(encoder.matches(arabic36, storedHash)).isTrue();

        mvc.perform(formLogin().user(cashier.getUsername()).password(arabic36))
                .andExpect(authenticated());
    }

    @Test
    void changePasswordWith80ByteNewPassword_showsFormErrorAndHashUnchanged() throws Exception {
        User cashier = createUser("usf_chg80", "InitialPass123", Role.CASHIER);
        String originalHash = cashier.getPassword();
        String arabic40 = "\u0628".repeat(40);

        mvc.perform(post("/account/password")
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf())
                        .param("currentPassword", "InitialPass123")
                        .param("newPassword", arabic40)
                        .param("confirmPassword", arabic40))
                .andExpect(status().isOk())
                .andExpect(view().name("account/password"))
                .andExpect(model().attributeHasFieldErrors("form", "newPassword"));

        assertThat(users.findById(cashier.getId()).orElseThrow().getPassword()).isEqualTo(originalHash);
    }

    @Test
    void loginWith80BytePassword_redirectsToLoginError() throws Exception {
        User cashier = createUser("usf_login80", "InitialPass123", Role.CASHIER);
        String arabic40 = "\u0628".repeat(40);

        mvc.perform(formLogin().user(cashier.getUsername()).password(arabic40))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?error"));
    }

    @Test
    void anonymousPostToCreateResetAndEnabled_redirectedToLoginAndNothingChanged() throws Exception {
        User cashier = createUser("usf_anon_target", "CashierPass123", Role.CASHIER);
        String originalHash = cashier.getPassword();
        long countBefore = users.count();

        mvc.perform(post("/admin/users")
                        .with(csrf())
                        .param("username", "usf_anon_" + suffix())
                        .param("displayName", "Anon_" + suffix())
                        .param("password", "ValidPass123")
                        .param("confirmPassword", "ValidPass123")
                        .param("role", "CASHIER"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/login"));

        mvc.perform(post("/admin/users/{id}/password", cashier.getId())
                        .with(csrf())
                        .param("newPassword", "NewPass12345")
                        .param("confirmPassword", "NewPass12345"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/login"));

        mvc.perform(post("/admin/users/{id}/enabled", cashier.getId())
                        .with(csrf())
                        .param("enabled", "false"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/login"));

        assertThat(users.count()).isEqualTo(countBefore);
        User reloaded = users.findById(cashier.getId()).orElseThrow();
        assertThat(reloaded.getPassword()).isEqualTo(originalHash);
        assertThat(reloaded.isEnabled()).isTrue();
    }

    @Test
    void adminPostCreateWithoutCsrf_returns403AndNothingCreated() throws Exception {
        User admin = createUser("usf_admin", "AdminPass123", Role.ADMIN);
        long countBefore = users.count();

        mvc.perform(post("/admin/users")
                        .with(user(new UserPrincipal(admin)))
                        .param("username", "usf_nocsrf_" + suffix())
                        .param("displayName", "NoCsrf_" + suffix())
                        .param("password", "ValidPass123")
                        .param("confirmPassword", "ValidPass123")
                        .param("role", "CASHIER"))
                .andExpect(status().isForbidden());

        assertThat(users.count()).isEqualTo(countBefore);
    }
}
