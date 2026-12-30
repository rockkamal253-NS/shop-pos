package com.example.shoppos.inventory;

import java.util.regex.Pattern;
import java.util.regex.Matcher;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.mock.web.MockHttpSession;
import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserPrincipal;
import com.example.shoppos.user.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.domain.Page;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.hamcrest.Matchers.containsString;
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
class InventoryPagesTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private CategoryRepository categories;

    @Autowired
    private ProductRepository products;

    @Autowired
    private StockMovementRepository movements;

    @Autowired
    private UserRepository users;

    @Autowired
    private EntityManager em;

    private User admin;
    private User cashier;
    private Product product;

    @BeforeEach
    void setUp() {
        admin = users.saveAndFlush(new User("inv_test_admin", "hash", "Inv Test Admin", Role.ADMIN));
        cashier = users.saveAndFlush(new User("inv_test_cashier", "hash", "Inv Test Cashier", Role.CASHIER));
        Category category = categories.saveAndFlush(new Category("Inv test category"));
        product = products.saveAndFlush(new Product(
                "Inv Test Widget",
                "INV-SKU-1",
                "INV-BAR-1",
                category,
                new BigDecimal("5.00"),
                new BigDecimal("10.00"),
                7,
                2,
                true));
    }

    private String adjustPage(String... params) throws Exception {
        var request = get("/inventory/adjust").with(user(new UserPrincipal(admin)));
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        String html = mvc.perform(request).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(html.trim()).endsWith("</html>");
        return html;
    }

    private Product another(String name, String sku, String barcode) {
        return products.saveAndFlush(new Product(name, sku, barcode, product.getCategory(),
                new BigDecimal("5.00"), new BigDecimal("10.00"), 7, 2, true));
    }

    @Test
    void adjustWithoutProductShowsTheSearchAndNoForm() throws Exception {
        assertThat(adjustPage()).contains("id=\"product-search\"", "id=\"product-results\"")
                .doesNotContain("Record adjustment", "<select");
    }

    @Test
    void searchShowsMatchesByNameWithALinkToEach() throws Exception {
        another("Inv Test Apple", "INV-SKU-2", "INV-BAR-2");

        String html = adjustPage("q", "inv test");

        assertThat(html).contains("/inventory/adjust?productId=" + product.getId());
        assertThat(html.indexOf("Inv Test Apple")).isPositive().isLessThan(html.indexOf("Inv Test Widget"));
        assertThat(adjustPage("q", "no such product")).contains("No products found");
    }

    @Test
    void onlyTheFirstProductsAreListed() throws Exception {
        for (int i = 10; i < 31; i++) {
            another("Many " + i, "MANY-" + i, "MANY-BAR-" + i);
        }
        assertThat(adjustPage("q", "many")).contains("First 20 of 21 products", "Many 29").doesNotContain("Many 30");
    }

    @Test
    void enterOpensTheProductWhenItIsClearWhichOneIsMeant() throws Exception {
        another("Inv Test Long", "INV-SKU-10", "INV-BAR-10"); // contains the shorter codes
        String open = "/inventory/adjust?productId=" + product.getId();
        for (String q : new String[]{"inv test widget", " inv-bar-1 ", "INV-SKU-1"}) {
            mvc.perform(get("/inventory/adjust").param("q", q).with(user(new UserPrincipal(admin))))
                    .andExpect(redirectedUrl(open));
        }
        assertThat(adjustPage("q", "inv-sku")).contains("Inv Test Long", "Inv Test Widget");
    }

    @Test
    void typingNeverLeavesThePage() throws Exception {
        mvc.perform(get("/inventory/adjust").param("q", "INV-BAR-1").header("HX-Request", "true")
                        .with(user(new UserPrincipal(admin))))
                .andExpect(status().isOk());
    }

    @Test
    void postWithoutProductSavesNothingAndAsksForOne() throws Exception {
        long before = movements.count();
        String html = mvc.perform(post("/inventory/adjust").param("type", "RECEIVE").param("quantity", "3")
                        .param("note", "Delivery").with(user(new UserPrincipal(admin))).with(csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(html).contains("class=\"field-error\"", "id=\"product-search\"");
        assertThat(html.trim()).endsWith("</html>");
        assertThat(movements.count()).isEqualTo(before);
    }

    @Test
    void adjustWithExistingProductIdShowsCurrentStockAndNoProductList() throws Exception {
        String html = mvc.perform(get("/inventory/adjust")
                        .param("productId", product.getId().toString())
                        .with(user(new UserPrincipal(admin))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("Current stock", "INV-SKU-1").doesNotContain("id=\"product-search\"");
        assertThat(html.trim()).endsWith("</html>");
    }

    @Test
    void adjustWithUnknownProductIdShowsProductList() throws Exception {
        String html = mvc.perform(get("/inventory/adjust")
                        .param("productId", "99999999")
                        .with(user(new UserPrincipal(admin))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("id=\"product-search\"").doesNotContain("Record adjustment");
        assertThat(html.trim()).endsWith("</html>");
    }

    @Test
    void postDamageExceedingStockShowsNegativeStockErrorAndKeepsStock() throws Exception {
        String html = mvc.perform(post("/inventory/adjust")
                        .param("productId", product.getId().toString())
                        .param("type", "DAMAGE")
                        .param("quantity", "8")
                        .param("note", "Broken box")
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("negative stock", "Current stock");
        assertThat(html.trim()).endsWith("</html>");
        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(7);
    }

    @Test
    void postWithBlankNoteShowsFormAgainWithErrorAndProduct() throws Exception {
        String html = mvc.perform(post("/inventory/adjust")
                        .param("productId", product.getId().toString())
                        .param("type", "RECEIVE")
                        .param("quantity", "3")
                        .param("note", "   ")
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("class=\"field-error\"", "Current stock", "INV-SKU-1");
        assertThat(html.trim()).endsWith("</html>");
        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(7);
    }

    @Test
    @SuppressWarnings("unchecked")
    void movementsPages26RowsNewestFirstAndClampsNegativePage() throws Exception {
        LocalDateTime base = LocalDateTime.of(2026, 1, 1, 10, 0);
        for (int i = 1; i <= 26; i++) {
            StockMovement m = movements.saveAndFlush(new StockMovement(
                    product, MovementType.RECEIVE, 1, i, "TEST-" + i, admin, "note-" + i));
            em.createNativeQuery("UPDATE stock_movements SET created_at = :ts WHERE id = :id")
                    .setParameter("ts", base.plusMinutes(i))
                    .setParameter("id", m.getId())
                    .executeUpdate();
        }
        em.flush();
        em.clear();

        Page<StockMovement> page0 = getMovementsPage(0);
        assertThat(page0.getContent()).hasSize(25);
        assertThat(page0.getTotalElements()).isEqualTo(26);
        assertThat(page0.getContent().get(0).getNote()).isEqualTo("note-26");
        assertThat(page0.getContent().get(24).getNote()).isEqualTo("note-2");

        Page<StockMovement> pageNeg = getMovementsPage(-1);
        assertThat(pageNeg.getContent()).hasSize(25);
        assertThat(pageNeg.getTotalElements()).isEqualTo(26);
        assertThat(pageNeg.getContent().get(0).getNote()).isEqualTo("note-26");

        Page<StockMovement> page1 = getMovementsPage(1);
        assertThat(page1.getContent()).hasSize(1);
        assertThat(page1.getTotalElements()).isEqualTo(26);
        assertThat(page1.getContent().get(0).getNote()).isEqualTo("note-1");

        Page<StockMovement> page9 = getMovementsPage(9);
        assertThat(page9.getContent()).isEmpty();
        assertThat(page9.getTotalElements()).isEqualTo(26);
    }

    @Test
    void movementsForUnknownProductReturns404() throws Exception {
        mvc.perform(get("/inventory/movements")
                        .param("productId", "99999999")
                        .with(user(new UserPrincipal(admin))))
                .andExpect(status().isNotFound());
    }

    @Test
    @SuppressWarnings("unchecked")
    void salesListCanBeFilteredByCashiersAndAdmins() throws Exception {
        MvcResult result = mvc.perform(get("/sales").with(user(new UserPrincipal(admin))))
                .andExpect(status().isOk())
                .andReturn();

        List<User> sellers = (List<User>) result.getModelAndView().getModel().get("sellers");
        assertThat(sellers).extracting(User::getUsername)
                .contains(cashier.getUsername(), admin.getUsername());
        assertThat(result.getResponse().getContentAsString())
                .contains(">Inv Test Cashier</option>", ">Inv Test Admin</option>");
    }

    @SuppressWarnings("unchecked")
    private Page<StockMovement> getMovementsPage(int page) throws Exception {
        MvcResult result = mvc.perform(get("/inventory/movements")
                        .param("productId", product.getId().toString())
                        .param("page", String.valueOf(page))
                        .with(user(new UserPrincipal(admin))))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(result.getResponse().getContentAsString().trim()).endsWith("</html>");
        return (Page<StockMovement>) result.getModelAndView().getModel().get("page");
    }

    @Test
    void sameFormSentTwiceIsSavedOnce() throws Exception {
        MockHttpSession session = new MockHttpSession();
        String key = openForm(session);

        send(session, key, "3").andExpect(redirectedUrl("/inventory/movements?productId=" + product.getId()));
        send(session, key, "3").andExpect(redirectedUrl("/inventory/movements?productId=" + product.getId()))
                .andExpect(flash().attribute("toastSuccess", containsString("already saved")));

        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(10);

        send(session, openForm(session), "3");
        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(13);
    }

    @Test
    void refusedFormCanBeCorrectedAndSentAgain() throws Exception {
        MockHttpSession session = new MockHttpSession();
        String key = openForm(session);

        String html = send(session, key, "0").andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(formKey(html)).isEqualTo(key);

        send(session, key, "2").andExpect(status().is3xxRedirection());
        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(9);
    }

    private String openForm(MockHttpSession session) throws Exception {
        return formKey(mvc.perform(get("/inventory/adjust").param("productId", product.getId().toString())
                .session(session).with(user(new UserPrincipal(admin)))).andReturn().getResponse().getContentAsString());
    }

    private static String formKey(String html) {
        Matcher key = Pattern.compile("name=\"formKey\" value=\"([^\"]+)\"").matcher(html);
        return key.find() ? key.group(1) : "";
    }

    private ResultActions send(MockHttpSession session, String key, String quantity) throws Exception {
        return mvc.perform(post("/inventory/adjust").session(session).with(user(new UserPrincipal(admin))).with(csrf())
                .param("formKey", key).param("productId", product.getId().toString())
                .param("type", "RECEIVE").param("quantity", quantity).param("note", "Delivery"));
    }
}
