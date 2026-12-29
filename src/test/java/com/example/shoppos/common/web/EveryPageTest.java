package com.example.shoppos.common.web;

import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
import com.example.shoppos.sale.Cart;
import com.example.shoppos.sale.PaymentMethod;
import com.example.shoppos.sale.Sale;
import com.example.shoppos.sale.SaleService;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserPrincipal;
import com.example.shoppos.user.UserRepository;
import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A mistake in a template cuts the page off, and the status can still be right. So every page is read to its end. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class EveryPageTest {

    private static final Pattern ACTIVE_MENU_ITEM =
            Pattern.compile("<a (?=[^>]*bg-primary-50)[^>]*title=\"([^\"]+)\"");

    @Autowired
    private MockMvc mvc;
    @Autowired
    private UserRepository users;
    @Autowired
    private CategoryRepository categories;
    @Autowired
    private ProductRepository products;
    @Autowired
    private SaleService sales;
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    private User admin;
    private User cashier;
    /** Address in the controller -> address to open. */
    private final Map<String, String> pages = new TreeMap<>();

    @BeforeEach
    void setUp() {
        admin = users.save(new User("every_admin", "x", "Every Admin", Role.ADMIN));
        cashier = users.save(new User("every_cashier", "x", "Every Cashier", Role.CASHIER));
        Category category = categories.save(new Category("Every page"));
        Product product = products.save(new Product("Every Tea", "EVERY-TEA", "EVERY-TEA", category,
                new BigDecimal("1.00"), new BigDecimal("2.00"), 9, 5, true));
        products.save(new Product("Every Retired", "EVERY-OLD", "EVERY-OLD", category,
                new BigDecimal("1.00"), new BigDecimal("2.00"), 9, 5, false));
        Cart cart = new Cart();
        cart.getItems().put(product.getId(), 1);
        cart.setPaymentMethod(PaymentMethod.CARD);
        Sale sale = sales.completeSale(cart, admin);

        pages.put("/account/password", "/account/password");
        pages.put("/admin/audit", "/admin/audit");
        pages.put("/admin/dashboard", "/admin/dashboard");
        pages.put("/admin/reports/closing", "/admin/reports/closing");
        pages.put("/admin/reports/profit", "/admin/reports/profit");
        pages.put("/admin/users", "/admin/users");
        pages.put("/categories", "/categories");
        pages.put("/categories/new", "/categories/new");
        pages.put("/categories/{id}/edit", "/categories/" + category.getId() + "/edit");
        pages.put("/inventory/adjust", "/inventory/adjust");
        pages.put("/inventory/movements", "/inventory/movements?productId=" + product.getId());
        pages.put("/pos", "/pos");
        pages.put("/products", "/products");
        pages.put("/products/new", "/products/new");
        pages.put("/products/{id}/edit", "/products/" + product.getId() + "/edit");
        pages.put("/sales", "/sales");
        pages.put("/sales/{id}", "/sales/" + sale.getId());
        pages.put("/sales/{id}/receipt", "/sales/" + sale.getId() + "/receipt");
        pages.put("/sales/{id}/return", "/sales/" + sale.getId() + "/return");
    }

    private String open(String url, User who) throws Exception {
        return mvc.perform(get(url).with(user(new UserPrincipal(who)))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void everyPageIsListedHere() {
        Set<String> addresses = new TreeSet<>();
        mappings.getHandlerMethods().forEach((info, method) -> {
            if (method.getBeanType().getPackageName().startsWith("com.example.shoppos")
                    && info.getMethodsCondition().getMethods().contains(RequestMethod.GET)) {
                addresses.addAll(info.getPatternValues());
            }
        });
        // A redirect, a part of a page, and the page for visitors.
        addresses.removeAll(Set.of("/", "/pos/search", "/login"));
        assertThat(pages.keySet()).as("add a new page to the list in setUp").isEqualTo(addresses);
    }

    @Test
    void everyPageIsCompleteAndMarksOneMenuItem() throws Exception {
        for (Map.Entry<String, String> page : pages.entrySet()) {
            String html = open(page.getValue(), admin);
            assertThat(html.trim()).as(page.getKey()).endsWith("</html>");
            // Without it the browser asks for /favicon.ico, which does not exist.
            assertThat(html).as("tab icon on " + page.getKey()).contains("rel=\"icon\"");
            // Browsers ignore the whole pattern when a "-" inside [ ] has no backslash.
            assertThat(html).as("pattern on " + page.getKey()).doesNotContainPattern("pattern=\"[^\"]*[^\\\\]-]");
            if (html.contains("aria-label=\"Main\"")) {
                Matcher active = ACTIVE_MENU_ITEM.matcher(html);
                assertThat(active.results().count()).as("marked menu items on " + page.getKey())
                        .isEqualTo(page.getKey().startsWith("/account") ? 0 : 1);
            }
        }
    }

    @Test
    void cashierPagesAreComplete() throws Exception {
        for (String url : new String[]{"/pos", "/products", "/account/password"}) {
            assertThat(open(url, cashier).trim()).as(url).endsWith("</html>");
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 403, 404, 405, 500})
    void errorPagesAreComplete(int code) throws Exception {
        String html = mvc.perform(get("/error").accept(MediaType.TEXT_HTML)
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, code)
                        .with(user(new UserPrincipal(cashier))))
                .andExpect(status().is(code)).andReturn().getResponse().getContentAsString();
        assertThat(html.trim()).endsWith("</html>");
        if (code == 403) {
            assertThat(html).contains("You do not have access to this page").contains("Back to register");
        }
    }

    /** The product form says "Active (visible on the register)". */
    @Test
    void inactiveProductIsNotOnTheRegisterButInTheProductList() throws Exception {
        assertThat(open("/pos/search?q=every-", cashier)).contains("Every Tea").doesNotContain("Every Retired");
        assertThat(open("/pos/search?q=EVERY-OLD", cashier)).contains("No products found");
        assertThat(open("/products?q=every-", admin)).contains("Every Tea").contains("Every Retired");
    }
}
