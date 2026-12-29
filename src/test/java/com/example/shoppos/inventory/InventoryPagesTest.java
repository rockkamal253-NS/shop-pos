package com.example.shoppos.inventory;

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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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

    @Test
    void adjustWithoutProductIdShowsProductList() throws Exception {
        String html = mvc.perform(get("/inventory/adjust").with(user(new UserPrincipal(admin))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("<select", "Inv Test Widget (INV-SKU-1)");
        assertThat(html.trim()).endsWith("</html>");
    }

    @Test
    void productListIsSortedByName() throws Exception {
        products.saveAndFlush(new Product("Inv Test Apple", "INV-SKU-2", "INV-BAR-2", product.getCategory(),
                new BigDecimal("5.00"), new BigDecimal("10.00"), 7, 2, true));

        String html = mvc.perform(get("/inventory/adjust").with(user(new UserPrincipal(admin))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html.indexOf("Inv Test Apple")).isPositive().isLessThan(html.indexOf("Inv Test Widget"));
    }

    @Test
    void adjustWithExistingProductIdShowsCurrentStockAndNoProductList() throws Exception {
        String html = mvc.perform(get("/inventory/adjust")
                        .param("productId", product.getId().toString())
                        .with(user(new UserPrincipal(admin))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("Current stock", "INV-SKU-1").doesNotContain("<select");
        assertThat(html.trim()).endsWith("</html>");
    }

    @Test
    void adjustWithUnknownProductIdShowsProductList() throws Exception {
        String html = mvc.perform(get("/inventory/adjust")
                        .param("productId", "99999999")
                        .with(user(new UserPrincipal(admin))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("<select", "Inv Test Widget (INV-SKU-1)");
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
    void salesListAsAdminIncludesCashierAndExcludesAdminInModel() throws Exception {
        MvcResult result = mvc.perform(get("/sales").with(user(new UserPrincipal(admin))))
                .andExpect(status().isOk())
                .andReturn();

        List<User> cashiers = (List<User>) result.getModelAndView().getModel().get("cashiers");
        assertThat(cashiers).extracting(User::getUsername)
                .contains(cashier.getUsername())
                .doesNotContain(admin.getUsername());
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
}
