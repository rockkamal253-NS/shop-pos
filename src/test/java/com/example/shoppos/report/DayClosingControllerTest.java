package com.example.shoppos.report;

import com.example.shoppos.day.DayClosingRepository;
import com.example.shoppos.day.DayClosing;
import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
import com.example.shoppos.sale.Cart;
import com.example.shoppos.sale.DiscountType;
import com.example.shoppos.sale.PaymentMethod;
import com.example.shoppos.sale.Sale;
import com.example.shoppos.sale.SaleService;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserPrincipal;
import com.example.shoppos.user.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicInteger;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class DayClosingControllerTest {

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        @Primary
        Clock testClock() {
            return Clock.fixed(Instant.parse("2026-05-15T10:00:00Z"), ZoneId.of("Africa/Cairo"));
        }
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepository users;

    @Autowired
    private DayClosingRepository dayClosings;

    @Autowired
    private CategoryRepository categories;

    @Autowired
    private ProductRepository products;

    @Autowired
    private SaleService saleService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    private static final AtomicInteger SEQ = new AtomicInteger();

    private User admin;
    private User cashier;

    @BeforeEach
    void setUp() {
        admin = users.save(new User("dc_ctrl_admin_" + SEQ.incrementAndGet(),
                passwordEncoder.encode("x"), "Controller Admin", Role.ADMIN));
        cashier = users.save(new User("dc_ctrl_cashier_" + SEQ.incrementAndGet(),
                passwordEncoder.encode("x"), "Controller Cashier", Role.CASHIER));
    }

    private UserPrincipal adminPrincipal() {
        return new UserPrincipal(admin);
    }

    private UserPrincipal cashierPrincipal() {
        return new UserPrincipal(cashier);
    }

    @Test
    void anonymousGetRedirectsToLogin() throws Exception {
        mvc.perform(get("/admin/reports/closing"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
    }

    @Test
    void cashierGetAndPostReturnForbiddenAndSaveNothing() throws Exception {
        mvc.perform(get("/admin/reports/closing").with(user(cashierPrincipal())))
                .andExpect(status().isForbidden());

        mvc.perform(post("/admin/reports/closing")
                        .param("date", "2026-05-15")
                        .param("openingFloat", "10.00")
                        .param("countedCash", "10.00")
                        .with(csrf())
                        .with(user(cashierPrincipal())))
                .andExpect(status().isForbidden());

        assertEquals(0L, dayClosings.count());
    }

    @Test
    void adminGetReturnsOkAndClosingView() throws Exception {
        mvc.perform(get("/admin/reports/closing").with(user(adminPrincipal())))
                .andExpect(status().isOk())
                .andExpect(view().name("report/closing"))
                .andExpect(content().string(containsString("Day closing")));
    }

    @Test
    void adminPostValidAmountsClosesDayAndHidesForm() throws Exception {
        mvc.perform(post("/admin/reports/closing")
                        .param("date", "2026-05-15")
                        .param("openingFloat", "100.00")
                        .param("countedCash", "100.00")
                        .with(csrf())
                        .with(user(adminPrincipal())))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/reports/closing?date=2026-05-15"))
                .andExpect(flash().attribute("toastSuccess", "Day closed."));

        assertEquals(1L, dayClosings.count());

        mvc.perform(get("/admin/reports/closing")
                        .param("date", "2026-05-15")
                        .with(user(adminPrincipal())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Closed by <bdi>Controller Admin</bdi>")))
                .andExpect(content().string(not(containsString("name=\"countedCash\""))));
    }

    @Test
    void invalidFormInputsReturn200WithFormAndSaveNothing() throws Exception {
        String[][] badCases = {
                {"", "10.00"},
                {"10.00", ""},
                {"-1", "10.00"},
                {"10000000", "10.00"},
                {"1.234", "10.00"},
                {"abc", "10.00"}
        };

        for (String[] c : badCases) {
            mvc.perform(post("/admin/reports/closing")
                            .param("date", "2026-05-15")
                            .param("openingFloat", c[0])
                            .param("countedCash", c[1])
                            .with(csrf())
                            .with(user(adminPrincipal())))
                    .andExpect(status().isOk())
                    .andExpect(view().name("report/closing"))
                    .andExpect(content().string(containsString("name=\"countedCash\"")));
        }

        assertEquals(0L, dayClosings.count());
    }

    @Test
    void tamperedExpectedAndDifferenceParamsAreIgnored() throws Exception {
        mvc.perform(post("/admin/reports/closing")
                        .param("date", "2026-05-15")
                        .param("openingFloat", "100.00")
                        .param("countedCash", "95.00")
                        .param("expectedCash", "1")
                        .param("cashDifference", "0")
                        .with(csrf())
                        .with(user(adminPrincipal())))
                .andExpect(status().is3xxRedirection());

        DayClosing saved = dayClosings.findByBusinessDate(LocalDate.of(2026, 5, 15)).orElseThrow();
        assertEquals(new BigDecimal("100.00"), saved.getExpectedCash());
        assertEquals(new BigDecimal("-5.00"), saved.getCashDifference());
    }

    @Test
    void secondPostForSameDaySetsToastError() throws Exception {
        mvc.perform(post("/admin/reports/closing")
                        .param("date", "2026-05-15")
                        .param("openingFloat", "0.00")
                        .param("countedCash", "0.00")
                        .with(csrf())
                        .with(user(adminPrincipal())))
                .andExpect(status().is3xxRedirection());

        mvc.perform(post("/admin/reports/closing")
                        .param("date", "2026-05-15")
                        .param("openingFloat", "0.00")
                        .param("countedCash", "0.00")
                        .with(csrf())
                        .with(user(adminPrincipal())))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("toastError", "This day is already closed."));
    }

    @Test
    void futureDateShowsMessageWithoutFormAndBadDateIsNot500() throws Exception {
        mvc.perform(get("/admin/reports/closing")
                        .param("date", "2026-05-16")
                        .with(user(adminPrincipal())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("This day has not started yet.")))
                .andExpect(content().string(not(containsString("name=\"countedCash\""))));

        int badStatus = mvc.perform(get("/admin/reports/closing")
                        .param("date", "abc")
                        .with(user(adminPrincipal())))
                .andReturn().getResponse().getStatus();
        assertTrue(badStatus < 500);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void voidReasonHtmlIsEscaped() throws Exception {
        Category cat = categories.save(new Category("Ctrl Cat " + SEQ.incrementAndGet()));
        int n = SEQ.incrementAndGet();
        Product p = products.save(new Product("Ctrl Item", "CTRL-SKU-" + n, "CTRL-BC-" + n, cat,
                new BigDecimal("5.00"), new BigDecimal("10.00"), 10, 2, true));

        Cart cart = new Cart();
        cart.getItems().put(p.getId(), 1);
        cart.setDiscountType(DiscountType.NONE);
        cart.setDiscountValue(BigDecimal.ZERO);
        cart.setPaymentMethod(PaymentMethod.CASH);
        cart.setCashTendered(new BigDecimal("10.00"));
        Sale sale = saleService.completeSale(cart, cashier);
        saleService.voidSale(sale.getId(), admin, "<b>x</b>");

        entityManager.flush();
        jdbcTemplate.update("UPDATE sales SET created_at = ?, voided_at = ? WHERE id = ?",
                Timestamp.valueOf(LocalDateTime.of(2026, 5, 15, 9, 0)),
                Timestamp.valueOf(LocalDateTime.of(2026, 5, 15, 9, 5)),
                sale.getId());
        entityManager.clear();

        mvc.perform(get("/admin/reports/closing")
                        .param("date", "2026-05-15")
                        .with(user(adminPrincipal())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("&lt;b&gt;x&lt;/b&gt;")))
                .andExpect(content().string(not(containsString("<b>x</b>"))));
    }

    @Test
    void adminNavShowsDayClosingLinkAndCashierNavDoesNot() throws Exception {
        mvc.perform(get("/admin/reports/closing").with(user(adminPrincipal())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/admin/reports/closing")));

        mvc.perform(get("/pos").with(user(cashierPrincipal())))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("/admin/reports/closing"))));
    }
}
