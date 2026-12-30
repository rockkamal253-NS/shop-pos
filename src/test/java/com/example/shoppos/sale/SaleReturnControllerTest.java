package com.example.shoppos.sale;

import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserPrincipal;
import com.example.shoppos.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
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
class SaleReturnControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private SaleService saleService;

    @Autowired
    private SaleReturnRepository saleReturns;

    @Autowired
    private ProductRepository products;

    @Autowired
    private CategoryRepository categories;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static final AtomicInteger SEQ = new AtomicInteger();

    private User admin;
    private User cashier;
    private UserPrincipal adminPrincipal;
    private UserPrincipal cashierPrincipal;
    private Product tea;
    private Product cup;

    @BeforeEach
    void setUp() {
        Category cat = categories.save(new Category("CtlRet Cat " + SEQ.incrementAndGet()));
        admin = users.save(new User("ctlret_admin_" + SEQ.incrementAndGet(),
                passwordEncoder.encode("x"), "Ctl Admin", Role.ADMIN));
        cashier = users.save(new User("ctlret_cashier_" + SEQ.incrementAndGet(),
                passwordEncoder.encode("x"), "Ctl Cashier", Role.CASHIER));
        adminPrincipal = new UserPrincipal(admin);
        cashierPrincipal = new UserPrincipal(cashier);

        int n1 = SEQ.incrementAndGet();
        tea = products.save(new Product("Tea", "CR-TEA-" + n1, "CR-BC-T-" + n1, cat,
                new BigDecimal("6.00"), new BigDecimal("10.00"), 10, 5, true));
        int n2 = SEQ.incrementAndGet();
        cup = products.save(new Product("Cup", "CR-CUP-" + n2, "CR-BC-C-" + n2, cat,
                new BigDecimal("2.00"), new BigDecimal("5.00"), 10, 5, true));
    }

    private Sale createCashMainSale() {
        Cart cart = new Cart();
        cart.getItems().put(tea.getId(), 3);
        cart.getItems().put(cup.getId(), 2);
        cart.setDiscountType(DiscountType.AMOUNT);
        cart.setDiscountValue(new BigDecimal("4.00"));
        cart.setPaymentMethod(PaymentMethod.CASH);
        cart.setCashTendered(new BigDecimal("40.00"));
        return saleService.completeSale(cart, cashier);
    }

    private Sale createCardSale() {
        Cart cart = new Cart();
        cart.getItems().put(tea.getId(), 2);
        cart.setDiscountType(DiscountType.NONE);
        cart.setDiscountValue(BigDecimal.ZERO);
        cart.setPaymentMethod(PaymentMethod.CARD);
        return saleService.completeSale(cart, cashier);
    }

    @Test
    void cashierGets403AndMissingCsrfGets403AndUnknownSaleGets404() throws Exception {
        Sale sale = createCashMainSale();

        mockMvc.perform(get("/sales/" + sale.getId() + "/return").with(user(cashierPrincipal)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/sales/" + sale.getId() + "/return").with(user(cashierPrincipal)).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/sales/" + sale.getId() + "/return").with(user(adminPrincipal)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/sales/999999999/return").with(user(adminPrincipal)))
                .andExpect(status().isNotFound());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void cashReturnRedirectsWithCashMessageAndDoubleSubmitMakesOneReturn() throws Exception {
        Category cat = categories.save(new Category("DblCat " + SEQ.incrementAndGet()));
        User a = users.save(new User("dbl_a_" + SEQ.incrementAndGet(),
                passwordEncoder.encode("x"), "Dbl Admin", Role.ADMIN));
        User c = users.save(new User("dbl_c_" + SEQ.incrementAndGet(),
                passwordEncoder.encode("x"), "Dbl Cashier", Role.CASHIER));
        int n1 = SEQ.incrementAndGet();
        Product t = products.save(new Product("Tea", "DR-TEA-" + n1, "DR-BC-T-" + n1, cat,
                new BigDecimal("6.00"), new BigDecimal("10.00"), 10, 5, true));
        int n2 = SEQ.incrementAndGet();
        Product cp = products.save(new Product("Cup", "DR-CUP-" + n2, "DR-BC-C-" + n2, cat,
                new BigDecimal("2.00"), new BigDecimal("5.00"), 10, 5, true));
        Sale sale = null;
        try {
            Cart cart = new Cart();
            cart.getItems().put(t.getId(), 3);
            cart.getItems().put(cp.getId(), 2);
            cart.setDiscountType(DiscountType.AMOUNT);
            cart.setDiscountValue(new BigDecimal("4.00"));
            cart.setPaymentMethod(PaymentMethod.CASH);
            cart.setCashTendered(new BigDecimal("40.00"));
            sale = saleService.completeSale(cart, c);

            Long teaItemId = sale.getItems().stream()
                    .filter(i -> i.getProductId().equals(t.getId())).findFirst().orElseThrow().getId();
            Long cupItemId = sale.getItems().stream()
                    .filter(i -> i.getProductId().equals(cp.getId())).findFirst().orElseThrow().getId();
            UserPrincipal ap = new UserPrincipal(a);
            long before = saleReturns.count();

            mockMvc.perform(post("/sales/" + sale.getId() + "/return")
                            .with(user(ap))
                            .with(csrf())
                            .param("version", String.valueOf(sale.getVersion()))
                            .param("reason", "Returned")
                            .param("lines[0].saleItemId", String.valueOf(teaItemId))
                            .param("lines[0].quantity", "1")
                            .param("lines[0].restock", "true")
                            .param("lines[1].saleItemId", String.valueOf(cupItemId))
                            .param("lines[1].quantity", "1"))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/sales/" + sale.getId()))
                    .andExpect(flash().attribute("toastSuccess",
                            "Return saved. Give the customer 13.50 EGP in cash."));

            assertEquals(before + 1, saleReturns.count());

            // Same version posted again is refused.
            mockMvc.perform(post("/sales/" + sale.getId() + "/return")
                            .with(user(ap))
                            .with(csrf())
                            .param("version", String.valueOf(sale.getVersion()))
                            .param("reason", "Duplicate click")
                            .param("lines[0].saleItemId", String.valueOf(teaItemId))
                            .param("lines[0].quantity", "1")
                            .param("lines[0].restock", "true"))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/sales/" + sale.getId()))
                    .andExpect(flash().attribute("toastError",
                            "This sale changed since you opened the page. Check it and try again."));

            assertEquals(before + 1, saleReturns.count());
        } finally {
            if (sale != null) {
                jdbcTemplate.update("DELETE FROM sale_return_items WHERE return_id IN (SELECT id FROM sale_returns WHERE sale_id = ?)", sale.getId());
                jdbcTemplate.update("DELETE FROM sale_returns WHERE sale_id = ?", sale.getId());
                jdbcTemplate.update("DELETE FROM audit_log WHERE target_type = 'SALE' AND target_id = ?", sale.getId());
                jdbcTemplate.update("DELETE FROM sale_items WHERE sale_id = ?", sale.getId());
                jdbcTemplate.update("DELETE FROM sales WHERE id = ?", sale.getId());
            }
            jdbcTemplate.update("DELETE FROM stock_movements WHERE product_id IN (?, ?)", t.getId(), cp.getId());
            jdbcTemplate.update("DELETE FROM products WHERE id IN (?, ?)", t.getId(), cp.getId());
            jdbcTemplate.update("DELETE FROM categories WHERE id = ?", cat.getId());
            jdbcTemplate.update("DELETE FROM users WHERE id IN (?, ?)", c.getId(), a.getId());
        }
    }

    @Test
    void cardReturnRedirectsWithCardMessageAndPagesRenderWithReturn() throws Exception {
        Sale sale = createCardSale();
        Long teaItemId = sale.getItems().get(0).getId();

        mockMvc.perform(post("/sales/" + sale.getId() + "/return")
                        .with(user(adminPrincipal))
                        .with(csrf())
                        .param("version", String.valueOf(sale.getVersion()))
                        .param("reason", "Card return")
                        .param("lines[0].saleItemId", String.valueOf(teaItemId))
                        .param("lines[0].quantity", "1")
                        .param("lines[0].restock", "true"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/sales/" + sale.getId()))
                .andExpect(flash().attribute("toastSuccess",
                        "Return saved. Refund 10.00 EGP to the customer's card on the card machine."));

        mockMvc.perform(get("/sales/" + sale.getId()).with(user(adminPrincipal)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Partly returned")))
                .andExpect(content().string(containsString("Card return")));
        mockMvc.perform(get("/sales").with(user(adminPrincipal)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Partly returned")));
        mockMvc.perform(get("/sales/" + sale.getId() + "/receipt").with(user(cashierPrincipal)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Returned")))
                .andExpect(content().string(containsString("Net paid")));
        mockMvc.perform(get("/admin/reports/closing").with(user(adminPrincipal)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Returns on this day")));
        mockMvc.perform(get("/admin/reports/profit").with(user(adminPrincipal)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Refunds")));
        mockMvc.perform(get("/inventory/movements").param("productId", String.valueOf(tea.getId()))
                        .with(user(adminPrincipal)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Return")));
    }

    @Test
    void returnPageShowsEveryItemWithItsSoldQuantity() throws Exception {
        Sale sale = createCashMainSale();
        String html = mockMvc.perform(get("/sales/" + sale.getId() + "/return").with(user(adminPrincipal)))
                .andExpect(status().isOk())
                .andExpect(view().name("sale/return"))
                .andReturn().getResponse().getContentAsString();

        assertThat(html.trim()).endsWith("</html>");
        assertThat(html).contains("action=\"/sales/" + sale.getId() + "/return\"", "Tea", "Cup",
                "name=\"version\"", "name=\"reason\"", "name=\"lines[0].quantity\"", "name=\"lines[1].quantity\"",
                "name=\"lines[1].restock\"", "Save return");
    }

    @Test
    void tooManyUnitsShowsFormAgainWithError() throws Exception {
        Sale sale = createCardSale();
        Long teaItemId = sale.getItems().get(0).getId();

        mockMvc.perform(post("/sales/" + sale.getId() + "/return")
                        .with(user(adminPrincipal))
                        .with(csrf())
                        .param("version", String.valueOf(sale.getVersion()))
                        .param("reason", "Too many")
                        .param("lines[0].saleItemId", String.valueOf(teaItemId))
                        .param("lines[0].quantity", "99")
                        .param("lines[0].restock", "true"))
                .andExpect(status().isOk())
                .andExpect(view().name("sale/return"))
                .andExpect(content().string(containsString("Cannot return 99")));
    }

    @Test
    void returnRestoreTypeIsRefusedOnManualStockAdjustForm() throws Exception {
        mockMvc.perform(post("/inventory/adjust")
                        .with(user(adminPrincipal))
                        .with(csrf())
                        .param("productId", String.valueOf(tea.getId()))
                        .param("type", "RETURN_RESTORE")
                        .param("quantity", "1")
                        .param("note", "Manual attempt"))
                .andExpect(status().isOk())
                .andExpect(view().name("inventory/adjust"))
                .andExpect(content().string(containsString("This adjustment type is reserved for sales.")));
    }

    @Test
    void veryLongSaleCanBeReturned() throws Exception {
        Cart cart = new Cart();
        for (int i = 0; i < 300; i++) {
            int n = SEQ.incrementAndGet();
            Product p = products.save(new Product("Long " + n, "LONG-" + n, "LONG-" + n, tea.getCategory(),
                    new BigDecimal("1.00"), new BigDecimal("2.00"), 5, 1, true));
            cart.getItems().put(p.getId(), 1);
        }
        cart.setPaymentMethod(PaymentMethod.CARD);
        Sale sale = saleService.completeSale(cart, cashier);

        var request = post("/sales/" + sale.getId() + "/return").with(user(adminPrincipal)).with(csrf())
                .param("version", String.valueOf(sale.getVersion())).param("reason", "Returned");
        for (int i = 0; i < 300; i++) {
            request.param("lines[" + i + "].saleItemId", String.valueOf(sale.getItems().get(i).getId()));
            request.param("lines[" + i + "].quantity", i == 299 ? "1" : "");
        }
        mockMvc.perform(request).andExpect(redirectedUrl("/sales/" + sale.getId()))
                .andExpect(flash().attributeExists("toastSuccess"));
    }
}
