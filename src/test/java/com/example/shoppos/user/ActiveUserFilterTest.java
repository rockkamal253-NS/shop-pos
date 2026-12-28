package com.example.shoppos.user;

import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
import com.example.shoppos.sale.Cart;
import com.example.shoppos.sale.SaleRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The user is changed directly in the database, not through UserAdminService. So the session
 * registry knows nothing about it, exactly like after a restart, and only the filter can help.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ActiveUserFilterTest {

    private static final String PASSWORD = "KnownPassword123";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepository users;

    @Autowired
    private CategoryRepository categories;

    @Autowired
    private ProductRepository products;

    @Autowired
    private SaleRepository sales;

    @Autowired
    private PasswordEncoder encoder;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoSpyBean
    private CurrentUserService currentUser;

    private User cashier;

    @BeforeEach
    void createCashier() {
        cashier = users.save(new User("active_" + suffix(), encoder.encode(PASSWORD), "Active Cashier", Role.CASHIER));
    }

    @AfterEach
    void deleteCashier() {
        jdbc.update("delete from users where id = ?", cashier.getId());
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private MockHttpSession signIn() throws Exception {
        MockHttpSession session = (MockHttpSession) mvc.perform(formLogin().user(cashier.getUsername()).password(PASSWORD))
                .andExpect(status().is3xxRedirection())
                .andReturn().getRequest().getSession(false);
        mvc.perform(get("/pos").session(session)).andExpect(status().isOk());
        return session;
    }

    private void assertSignedOut(MockHttpSession session) throws Exception {
        mvc.perform(get("/pos").session(session)).andExpect(redirectedUrl("/login?expired"));
        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void unchangedUserStaysSignedIn() throws Exception {
        MockHttpSession session = signIn();

        mvc.perform(get("/pos").session(session)).andExpect(status().isOk());
    }

    @Test
    void disabledUserIsSignedOut() throws Exception {
        MockHttpSession session = signIn();

        jdbc.update("update users set enabled = false where id = ?", cashier.getId());

        assertSignedOut(session);
    }

    @Test
    void userWithNewPasswordIsSignedOut() throws Exception {
        MockHttpSession session = signIn();

        jdbc.update("update users set password_hash = ? where id = ?", encoder.encode("OtherPassword456"), cashier.getId());

        assertSignedOut(session);
    }

    @Test
    void userWithOtherRoleIsSignedOut() throws Exception {
        MockHttpSession session = signIn();

        jdbc.update("update users set role = 'ADMIN' where id = ?", cashier.getId());

        assertSignedOut(session);
    }

    @Test
    void deletedUserIsSignedOut() throws Exception {
        MockHttpSession session = signIn();

        jdbc.update("delete from users where id = ?", cashier.getId());

        assertSignedOut(session);
    }

    @Test
    void disabledUserCannotFinishASale() throws Exception {
        String s = suffix();
        Category category = categories.save(new Category("Active_" + s));
        Product product = products.save(new Product("Active Tea " + s, "AS-" + s, "AB-" + s, category,
                new BigDecimal("5.00"), new BigDecimal("10.00"), 9, 1, true));
        try {
            MockHttpSession session = signIn();
            mvc.perform(post("/pos/cart/add/{id}", product.getId()).session(session).with(csrf()))
                    .andExpect(status().isOk());
            mvc.perform(post("/pos/cart/payment/CARD").session(session).with(csrf()))
                    .andExpect(status().isOk());
            String checkoutKey = String.valueOf(((Cart) session.getAttribute("posCart")).getCheckoutKey());
            long salesBefore = sales.count();

            jdbc.update("update users set enabled = false where id = ?", cashier.getId());

            mvc.perform(post("/pos/checkout").param("checkoutKey", checkoutKey).session(session).with(csrf()))
                    .andExpect(redirectedUrl("/login?expired"));
            assertThat(sales.count()).isEqualTo(salesBefore);
            assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(9);
        } finally {
            products.deleteById(product.getId());
            categories.deleteById(category.getId());
        }
    }

    @Test
    void ownPasswordChangeKeepsOnlyThisBrowserSignedIn() throws Exception {
        MockHttpSession browserA = signIn();
        MockHttpSession browserB = signIn();

        mvc.perform(post("/account/password").session(browserA).with(csrf())
                        .param("currentPassword", PASSWORD)
                        .param("newPassword", "Fresh-Heron-7743")
                        .param("confirmPassword", "Fresh-Heron-7743"))
                .andExpect(redirectedUrl("/"));

        mvc.perform(get("/pos").session(browserA)).andExpect(status().isOk());
        mvc.perform(get("/account/password").session(browserA)).andExpect(status().isOk());
        mvc.perform(get("/pos").session(browserB)).andExpect(redirectedUrl("/login?expired"));
    }

    @Test
    void loginPageAndStaticFilesNeedNoLogin() throws Exception {
        mvc.perform(get("/login")).andExpect(status().isOk());
        mvc.perform(get("/css/app.css")).andExpect(status().isOk());
    }

    @Test
    void checksTheUserOncePerPageAndNeverForStaticFiles() throws Exception {
        MockHttpSession session = signIn();

        clearInvocations(currentUser);
        mvc.perform(get("/pos").session(session)).andExpect(status().isOk());
        verify(currentUser, times(1)).isStillValid(any());

        clearInvocations(currentUser);
        mvc.perform(get("/css/app.css").session(session)).andExpect(status().isOk());
        verify(currentUser, never()).isStillValid(any());
    }
}
