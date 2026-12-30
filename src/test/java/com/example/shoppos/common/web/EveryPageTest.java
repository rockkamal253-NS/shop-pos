package com.example.shoppos.common.web;

import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
import com.example.shoppos.sale.Cart;
import com.example.shoppos.sale.PaymentMethod;
import com.example.shoppos.sale.Sale;
import com.example.shoppos.sale.SaleReturnForm;
import com.example.shoppos.sale.SaleReturnService;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.math.BigDecimal;
import java.util.List;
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

    /** Part of every name in this test, so a name can be found on a page. */
    private static final String ARABIC = "\u0634\u0627\u064a \u0643\u0644\u0635\u0641\u062d\u0629";
    /** Text between two tags, with the tag before it. */
    private static final Pattern NAME_ON_PAGE = Pattern.compile("(<[^<>]*>)[^<>]*" + ARABIC);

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
    private SaleReturnService returns;
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    private User admin;
    private User cashier;
    /** Address in the controller -> address to open. */
    private final Map<String, String> pages = new TreeMap<>();

    @BeforeEach
    void setUp() {
        admin = users.save(new User("every_admin", "x", "Every Admin " + ARABIC, Role.ADMIN));
        cashier = users.save(new User("every_cashier", "x", "Every Cashier", Role.CASHIER));
        Category category = categories.save(new Category("Every page " + ARABIC));
        Product product = products.save(new Product("Every Tea " + ARABIC, "EVERY-TEA", "EVERY-TEA", category,
                new BigDecimal("1.00"), new BigDecimal("2.00"), 9, 5, true));
        products.save(new Product("Every Retired", "EVERY-OLD", "EVERY-OLD", category,
                new BigDecimal("1.00"), new BigDecimal("2.00"), 9, 5, false));
        Cart cart = new Cart();
        cart.getItems().put(product.getId(), 2);
        cart.setPaymentMethod(PaymentMethod.CARD);
        Sale sale = sales.completeSale(cart, admin);
        SaleReturnForm.Line line = new SaleReturnForm.Line();
        line.setSaleItemId(sale.getItems().get(0).getId());
        line.setQuantity(1);
        SaleReturnForm form = new SaleReturnForm();
        form.setVersion(sale.getVersion());
        form.setReason("Every reason " + ARABIC);
        form.setLines(List.of(line));
        UserPrincipal principal = new UserPrincipal(admin);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        returns.returnItems(sale.getId(), form, admin);
        SecurityContextHolder.clearContext();

        pages.put("/account/code", "/account/code");
        pages.put("/account/password", "/account/password");
        pages.put("/admin/audit", "/admin/audit");
        pages.put("/admin/dashboard", "/admin/dashboard");
        pages.put("/admin/reports/closing", "/admin/reports/closing");
        pages.put("/admin/reports/profit", "/admin/reports/profit");
        pages.put("/admin/users", "/admin/users");
        pages.put("/categories", "/categories");
        pages.put("/categories/new", "/categories/new");
        pages.put("/categories/{id}/edit", "/categories/" + category.getId() + "/edit");
        pages.put("/categories/{id}", "/categories/" + category.getId());
        pages.put("/inventory/adjust", "/inventory/adjust");
        pages.put("/inventory/movements", "/inventory/movements?productId=" + product.getId());
        pages.put("/pos", "/pos");
        pages.put("/products", "/products");
        pages.put("/products/new", "/products/new");
        pages.put("/products/{id}/edit", "/products/" + product.getId() + "/edit");
        pages.put("/products/{id}", "/products/" + product.getId());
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
        addresses.removeAll(Set.of("/", "/pos/search", "/login", "/login/code"));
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

    /** Without bdi, "100g" after an Arabic name is torn apart: the number moves to one side and the "g" to the other. */
    @Test
    void namesKeepTheirOwnOrderOnEveryPage() throws Exception {
        pages.put("search on the register", "/pos/search?q=EVERY-TEA");
        Map<String, Long> found = new TreeMap<>();
        for (Map.Entry<String, String> page : pages.entrySet()) {
            Matcher name = NAME_ON_PAGE.matcher(open(page.getValue(), admin));
            long count = 0;
            while (name.find()) {
                count++;
                assertThat(name.group(1)).as(page.getKey() + ": " + name.group())
                        .matches("<bdi>|<option [^>]*dir=\"auto\".*");
            }
            found.put(page.getKey(), count);
        }
        // Without these counts the test would pass when the names never reach the page. Most pages also show the admin's name.
        assertThat(found.get("/sales/{id}")).isGreaterThanOrEqualTo(5);
        assertThat(found.get("/sales/{id}/receipt")).isGreaterThanOrEqualTo(3);
        assertThat(found.get("search on the register")).isEqualTo(2);
        assertThat(found.get("/products/new")).isEqualTo(2);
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

    @Test
    void percentAndUnderscoreAreNormalCharactersInTheSearch() throws Exception {
        Category category = categories.save(new Category("Search signs"));
        for (String name : new String[]{"Juice 50% off", "Juice R_1", "Juice RX1", "Juice wow!"}) {
            products.save(new Product(name, name, name, category, BigDecimal.ONE, BigDecimal.TEN, 9, 5, true));
        }
        for (String page : new String[]{"/products?q=", "/pos/search?q="}) {
            assertThat(open(page + "R_1", admin)).contains("Juice R_1").doesNotContain("Juice RX1");
            assertThat(open(page + "%", admin)).contains("Juice 50% off").doesNotContain("Juice RX1");
            assertThat(open(page + "wow!", admin)).contains("Juice wow!").doesNotContain("Juice RX1");
        }
    }
}
