package com.example.shoppos.user;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class TrustedBrowserLoginTest {

    private static final AtomicInteger COUNTER = new AtomicInteger();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordEncoder encoder;

    @Autowired
    private LoginAttemptService loginAttemptService;

    private User saveUser(String prefix, String password, Role role) {
        String username = prefix + "_" + COUNTER.incrementAndGet();
        User user = users.save(new User(username, encoder.encode(password), "User " + username, role));
        users.flush();
        return user;
    }

    private Cookie loginAndGetDeviceCookie(User user, String password) throws Exception {
        MvcResult result = mvc.perform(post("/login")
                        .with(csrf())
                        .param("username", user.getUsername())
                        .param("password", password))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/"))
                .andReturn();
        Cookie cookie = result.getResponse().getCookie("SHOPPOS_DEVICE_" + user.getId());
        assertThat(cookie).isNotNull();
        return cookie;
    }

    @Test
    void successfulLoginSetsHardenedDeviceCookieAndFailedLoginDoesNot() throws Exception {
        User user = saveUser("tb_cookie", "StrongPass123!", Role.CASHIER);

        MvcResult failed = mvc.perform(post("/login")
                        .with(csrf())
                        .param("username", user.getUsername())
                        .param("password", "WrongPass"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?error"))
                .andReturn();
        assertThat(failed.getResponse().getCookie("SHOPPOS_DEVICE_" + user.getId())).isNull();

        MvcResult ok = mvc.perform(post("/login")
                        .with(csrf())
                        .param("username", user.getUsername())
                        .param("password", "StrongPass123!"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/"))
                .andReturn();
        String setCookie = ok.getResponse().getHeader("Set-Cookie");
        assertThat(setCookie)
                .contains("SHOPPOS_DEVICE_" + user.getId() + "=")
                .contains("HttpOnly")
                .contains("SameSite=Lax")
                .contains("Path=/");
    }

    @Test
    void strangerFailuresDoNotLockKnownBrowserForAdminOrCashier() throws Exception {
        for (Role role : new Role[]{Role.ADMIN, Role.CASHIER}) {
            User user = saveUser("tb_iso_" + role.name().toLowerCase(), "StrongPass123!", role);
            Cookie deviceCookie = loginAndGetDeviceCookie(user, "StrongPass123!");

            // 6 wrong passwords without the cookie
            for (int i = 0; i < 6; i++) {
                mvc.perform(post("/login")
                                .with(csrf())
                                .param("username", user.getUsername())
                                .param("password", "WrongPass"))
                        .andExpect(status().is3xxRedirection())
                        .andExpect(redirectedUrl("/login?error"));
            }

            // Right password WITHOUT the cookie is refused
            mvc.perform(post("/login")
                            .with(csrf())
                            .param("username", user.getUsername())
                            .param("password", "StrongPass123!"))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/login?error"));

            // Right password WITH the cookie succeeds
            mvc.perform(post("/login")
                            .with(csrf())
                            .cookie(deviceCookie)
                            .param("username", user.getUsername())
                            .param("password", "StrongPass123!"))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/"));
        }
    }

    @Test
    void fiveWrongPasswordsWithCookieBlockThatBrowserToo() throws Exception {
        User user = saveUser("tb_self", "StrongPass123!", Role.CASHIER);
        Cookie deviceCookie = loginAndGetDeviceCookie(user, "StrongPass123!");

        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/login")
                            .with(csrf())
                            .cookie(deviceCookie)
                            .param("username", user.getUsername())
                            .param("password", "WrongPass"))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/login?error"));
        }

        mvc.perform(post("/login")
                        .with(csrf())
                        .cookie(deviceCookie)
                        .param("username", user.getUsername())
                        .param("password", "StrongPass123!"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?error"));
    }

    @Test
    void tamperedCookieAndOtherUsersCookieCountAsUnknown() throws Exception {
        User userX = saveUser("tb_x", "StrongPass123!", Role.CASHIER);
        User userY = saveUser("tb_y", "StrongPass123!", Role.CASHIER);
        Cookie cookieX = loginAndGetDeviceCookie(userX, "StrongPass123!");

        // Lock untrusted side for Y
        for (int i = 0; i < 5; i++) {
            loginAttemptService.loginFailed(userY.getUsername(), false);
        }

        // Tampered cookie for Y counts as unknown
        Cookie tampered = new Cookie("SHOPPOS_DEVICE_" + userY.getId(), "00".repeat(32));
        mvc.perform(post("/login")
                        .with(csrf())
                        .cookie(tampered)
                        .param("username", userY.getUsername())
                        .param("password", "StrongPass123!"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?error"));

        // User X's cookie value under user Y's cookie name counts as unknown
        Cookie borrowed = new Cookie("SHOPPOS_DEVICE_" + userY.getId(), cookieX.getValue());
        mvc.perform(post("/login")
                        .with(csrf())
                        .cookie(borrowed)
                        .param("username", userY.getUsername())
                        .param("password", "StrongPass123!"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?error"));
    }

    @Test
    void oldCookieCountsAsUnknownAfterPasswordHashChanges() throws Exception {
        User user = saveUser("tb_pwchg", "StrongPass123!", Role.CASHIER);
        Cookie oldCookie = loginAndGetDeviceCookie(user, "StrongPass123!");

        user.setPasswordHash(encoder.encode("NewStrongPass456!"));
        users.saveAndFlush(user);

        for (int i = 0; i < 5; i++) {
            loginAttemptService.loginFailed(user.getUsername(), false);
        }

        mvc.perform(post("/login")
                        .with(csrf())
                        .cookie(oldCookie)
                        .param("username", user.getUsername())
                        .param("password", "NewStrongPass456!"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?error"));
    }

    @Test
    void cookieAloneDoesNotAuthenticatePos() throws Exception {
        User user = saveUser("tb_noauth", "StrongPass123!", Role.CASHIER);
        Cookie deviceCookie = loginAndGetDeviceCookie(user, "StrongPass123!");

        mvc.perform(get("/pos").cookie(deviceCookie))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
    }

    @Test
    void savedRequestRedirectIsPreservedAndDirectLoginGoesToRoot() throws Exception {
        User user = saveUser("tb_redir", "StrongPass123!", Role.ADMIN);

        // Request /products first to save it in session
        MvcResult first = mvc.perform(get("/products"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"))
                .andReturn();

        mvc.perform(post("/login")
                        .session((org.springframework.mock.web.MockHttpSession) first.getRequest().getSession(false))
                        .with(csrf())
                        .param("username", user.getUsername())
                        .param("password", "StrongPass123!"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("http://localhost/products?continue"));

        // Direct login without saved page goes to /
        mvc.perform(post("/login")
                        .with(csrf())
                        .param("username", user.getUsername())
                        .param("password", "StrongPass123!"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/"));
    }

    @Test
    void ownPasswordChangeKeepsThisBrowserKnown() throws Exception {
        User user = saveUser("tb_ownchg", "StrongPass123!", Role.CASHIER);
        Cookie oldCookie = loginAndGetDeviceCookie(user, "StrongPass123!");

        // A refused change must not hand out a cookie
        MvcResult refused = mvc.perform(post("/account/password")
                        .with(user(new UserPrincipal(user)))
                        .with(csrf())
                        .param("currentPassword", "WrongPass")
                        .param("newPassword", "NewStrongPass456!")
                        .param("confirmPassword", "NewStrongPass456!"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(refused.getResponse().getCookie("SHOPPOS_DEVICE_" + user.getId())).isNull();

        MvcResult changed = mvc.perform(post("/account/password")
                        .with(user(new UserPrincipal(user)))
                        .with(csrf())
                        .cookie(oldCookie)
                        .param("currentPassword", "StrongPass123!")
                        .param("newPassword", "NewStrongPass456!")
                        .param("confirmPassword", "NewStrongPass456!"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/"))
                .andReturn();
        Cookie newCookie = changed.getResponse().getCookie("SHOPPOS_DEVICE_" + user.getId());
        assertThat(newCookie).isNotNull();
        assertThat(newCookie.getValue()).isNotEqualTo(oldCookie.getValue());

        // A stranger blocks unknown browsers
        for (int i = 0; i < 5; i++) {
            loginAttemptService.loginFailed(user.getUsername(), false);
        }

        mvc.perform(post("/login")
                        .with(csrf())
                        .cookie(oldCookie)
                        .param("username", user.getUsername())
                        .param("password", "NewStrongPass456!"))
                .andExpect(redirectedUrl("/login?error"));
        mvc.perform(post("/login")
                        .with(csrf())
                        .cookie(newCookie)
                        .param("username", user.getUsername())
                        .param("password", "NewStrongPass456!"))
                .andExpect(redirectedUrl("/"));
    }
}
