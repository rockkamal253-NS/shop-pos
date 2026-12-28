package com.example.shoppos.product;

import com.example.shoppos.AsAdmin;
import com.example.shoppos.inventory.StockMovementRepository;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserPrincipal;
import com.example.shoppos.user.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ProductEditFlowTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ProductService productService;

    @Autowired
    private ProductRepository products;

    @Autowired
    private CategoryRepository categories;

    @Autowired
    private StockMovementRepository movements;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordEncoder encoder;

    private final List<Long> createdProductIds = new ArrayList<>();
    private final List<Long> createdCategoryIds = new ArrayList<>();
    private final List<Long> createdUserIds = new ArrayList<>();

    @AfterEach
    void tearDown() {
        try {
            for (Long productId : createdProductIds) {
                var productMovements = movements.findByProductIdOrderByCreatedAtDesc(productId, Pageable.unpaged()).getContent();
                if (!productMovements.isEmpty()) {
                    movements.deleteAll(productMovements);
                }
                products.findById(productId).ifPresent(products::delete);
            }
            for (Long categoryId : createdCategoryIds) {
                categories.findById(categoryId).ifPresent(categories::delete);
            }
            for (Long userId : createdUserIds) {
                users.findById(userId).ifPresent(users::delete);
            }
        } finally {
            createdProductIds.clear();
            createdCategoryIds.clear();
            createdUserIds.clear();
        }
    }

    private User createAdmin() {
        String s = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        User u = users.save(new User("pef_admin_" + s, encoder.encode("SecretPass123"), "Admin " + s, Role.ADMIN));
        createdUserIds.add(u.getId());
        return u;
    }

    private Product createProduct(User admin) {
        String s = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        Category category = categories.save(new Category("PEF Cat " + s));
        createdCategoryIds.add(category.getId());

        ProductForm form = new ProductForm();
        form.setName("Orig Name " + s);
        form.setSku("PEF-SKU-" + s);
        form.setBarcode("PEF-BC-" + s);
        form.setCategoryId(category.getId());
        form.setCostPrice(new BigDecimal("5.00"));
        form.setSellPrice(new BigDecimal("10.00"));
        form.setStockQuantity(10);
        form.setLowStockThreshold(3);
        form.setActive(true);

        Product created = AsAdmin.get(() -> productService.create(form, admin));
        createdProductIds.add(created.getId());
        return created;
    }

    @Test
    void editFormContainsHiddenStockQuantityAndVersionInputs() throws Exception {
        User admin = createAdmin();
        Product product = createProduct(admin);

        String html = mvc.perform(get("/products/" + product.getId() + "/edit")
                        .with(user(new UserPrincipal(admin))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).containsPattern("<input[^>]*type=\"hidden\"[^>]*name=\"stockQuantity\"");
        assertThat(html).containsPattern("<input[^>]*type=\"hidden\"[^>]*name=\"version\"");
    }

    @Test
    void postEditWithAllFormFieldsRedirectsAndSavesNewName() throws Exception {
        User admin = createAdmin();
        Product product = createProduct(admin);

        String html = mvc.perform(get("/products/" + product.getId() + "/edit")
                        .with(user(new UserPrincipal(admin))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        MockHttpServletRequestBuilder req = post("/products/" + product.getId())
                .with(user(new UserPrincipal(admin)))
                .with(csrf())
                .param("name", "Updated Name")
                .param("sku", product.getSku())
                .param("barcode", product.getBarcode())
                .param("categoryId", product.getCategory().getId().toString())
                .param("costPrice", "5.00")
                .param("sellPrice", "12.50")
                .param("lowStockThreshold", "3")
                .param("active", "true")
                .param("version", product.getVersion().toString());
        if (html.contains("name=\"stockQuantity\"")) {
            req.param("stockQuantity", String.valueOf(product.getStockQuantity()));
        }

        mvc.perform(req)
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/products"))
                .andExpect(flash().attributeExists("toastSuccess"));

        Product reloaded = products.findById(product.getId()).orElseThrow();
        assertThat(reloaded.getName()).isEqualTo("Updated Name");
    }

    @Test
    void postEditWithChangedStockQuantityKeepsDatabaseStockUnchanged() throws Exception {
        User admin = createAdmin();
        Product product = createProduct(admin);

        mvc.perform(post("/products/" + product.getId())
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf())
                        .param("name", "Stock Tamper Name")
                        .param("sku", product.getSku())
                        .param("barcode", product.getBarcode())
                        .param("categoryId", product.getCategory().getId().toString())
                        .param("costPrice", "5.00")
                        .param("sellPrice", "10.00")
                        .param("stockQuantity", "999")
                        .param("lowStockThreshold", "3")
                        .param("active", "true")
                        .param("version", product.getVersion().toString()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/products"));

        Product reloaded = products.findById(product.getId()).orElseThrow();
        assertThat(reloaded.getName()).isEqualTo("Stock Tamper Name");
        assertThat(reloaded.getStockQuantity()).isEqualTo(10);
    }

    @Test
    void postEditWithStaleVersionRedirectsWithToastErrorAndKeepsFirstEdit() throws Exception {
        User admin = createAdmin();
        Product product = createProduct(admin);
        Long oldVersion = product.getVersion();

        mvc.perform(post("/products/" + product.getId())
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf())
                        .param("name", "First Edit")
                        .param("sku", product.getSku())
                        .param("barcode", product.getBarcode())
                        .param("categoryId", product.getCategory().getId().toString())
                        .param("costPrice", "5.00")
                        .param("sellPrice", "11.00")
                        .param("stockQuantity", String.valueOf(product.getStockQuantity()))
                        .param("lowStockThreshold", "3")
                        .param("active", "true")
                        .param("version", oldVersion.toString()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/products"));

        mvc.perform(post("/products/" + product.getId())
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf())
                        .header("Referer", "http://localhost/products/" + product.getId() + "/edit")
                        .param("name", "Stale Edit")
                        .param("sku", product.getSku())
                        .param("barcode", product.getBarcode())
                        .param("categoryId", product.getCategory().getId().toString())
                        .param("costPrice", "5.00")
                        .param("sellPrice", "10.00")
                        .param("stockQuantity", String.valueOf(product.getStockQuantity()))
                        .param("lowStockThreshold", "3")
                        .param("active", "true")
                        .param("version", oldVersion.toString()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/products/" + product.getId() + "/edit"))
                .andExpect(flash().attribute("toastError", containsString("Someone else updated this record")));

        Product reloaded = products.findById(product.getId()).orElseThrow();
        assertThat(reloaded.getName()).isEqualTo("First Edit");
    }
}
