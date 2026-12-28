package com.example.shoppos.common.web;

import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** After the login has expired, the register must open the login page, not show it inside the product list. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ExpiredLoginTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordEncoder passwords;

    @Autowired
    private SessionRegistry sessions;

    private User cashier;

    @BeforeEach
    void setUp() {
        cashier = users.saveAndFlush(new User("expired_test", passwords.encode("right-pass-1"), "Exp", Role.CASHIER));
    }

    private static MockHttpServletRequestBuilder htmx(MockHttpServletRequestBuilder request) {
        return request.header("HX-Request", "true");
    }

    private ResultActions login(MockHttpSession session) throws Exception {
        return mvc.perform(post("/login").session(session).with(csrf())
                .param("username", "expired_test").param("password", "right-pass-1"));
    }

    private static void assertOpensLoginPage(ResultActions result) throws Exception {
        result.andExpect(status().isUnauthorized())
                .andExpect(header().string("HX-Redirect", "/login?expired"))
                .andExpect(content().string(""));
    }

    @Test
    void searchOpensTheLoginPage() throws Exception {
        assertOpensLoginPage(mvc.perform(htmx(get("/pos/search")).param("q", "tea")));
    }

    @Test
    void theLoginPageSaysWhy() throws Exception {
        mvc.perform(get("/login").param("expired", "")).andExpect(status().isOk())
                .andExpect(content().string(containsString("You are no longer signed in. Please sign in again.")));
        mvc.perform(get("/login")).andExpect(content().string(not(containsString("no longer signed in"))));
    }

    /** The CSRF token was in the expired session too, so this request fails one step earlier. */
    @Test
    void addToCartOpensTheLoginPage() throws Exception {
        assertOpensLoginPage(mvc.perform(htmx(post("/pos/cart/add/1"))));
        assertOpensLoginPage(mvc.perform(htmx(post("/pos/checkout")).with(csrf().useInvalidToken())));
    }

    @Test
    void normalFormWithExpiredLoginGoesToTheLoginPage() throws Exception {
        mvc.perform(post("/pos/cart/clear")).andExpect(redirectedUrl("/login?expired"));
        mvc.perform(post("/login").param("username", "expired_test").param("password", "right-pass-1"))
                .andExpect(redirectedUrl("/login?expired"));
    }

    @Test
    void signedInUserWithAWrongTokenIsStillRefused() throws Exception {
        mvc.perform(post("/pos/cart/clear").with(user("sara").roles("CASHIER"))).andExpect(status().isForbidden());
        mvc.perform(htmx(post("/pos/cart/clear")).with(csrf().useInvalidToken())
                .with(user("sara").roles("CASHIER"))).andExpect(status().isForbidden());
    }

    @Test
    void userWhoseSessionWasEndedByAnAdminOpensTheLoginPage() throws Exception {
        MockHttpSession session = new MockHttpSession();
        login(session).andExpect(status().is3xxRedirection());
        sessions.getSessionInformation(session.getId()).expireNow();
        assertOpensLoginPage(mvc.perform(htmx(get("/pos/search")).session(session)));
    }

    @Test
    void userWhoWasDisabledOpensTheLoginPage() throws Exception {
        MockHttpSession session = new MockHttpSession();
        login(session).andExpect(status().is3xxRedirection());
        cashier.setEnabled(false);
        users.saveAndFlush(cashier);
        assertOpensLoginPage(mvc.perform(htmx(get("/pos/search")).session(session)));
    }

    @Test
    void afterLoginTheWholePageOpensNotThePartOfIt() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(htmx(get("/pos/search")).session(session).param("q", "tea"));
        login(session).andExpect(redirectedUrl("/"));
    }

    @Test
    void afterLoginANormalPageIsStillRemembered() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(get("/products?q=tea").session(session)).andExpect(redirectedUrl("/login"));
        mvc.perform(htmx(get("/pos/search")).session(session));
        mvc.perform(get("/favicon.ico").session(session));
        login(session).andExpect(redirectedUrl("http://localhost/products?q=tea&continue"));
    }
}
