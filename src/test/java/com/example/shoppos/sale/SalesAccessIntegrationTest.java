package com.example.shoppos.sale;

import com.example.shoppos.inventory.StockMovement;
import com.example.shoppos.inventory.StockMovementRepository;
import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserPrincipal;
import com.example.shoppos.user.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SalesAccessIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepository users;

    @Autowired
    private CategoryRepository categories;

    @Autowired
    private ProductRepository products;

    @Autowired
    private SaleRepository saleRepository;

    @Autowired
    private StockMovementRepository movements;

    @Autowired
    private SaleService saleService;

    @Autowired
    private PasswordEncoder encoder;

    private final List<Long> createdSaleIds = new ArrayList<>();
    private final List<Long> createdProductIds = new ArrayList<>();
    private final List<Long> createdCategoryIds = new ArrayList<>();
    private final List<Long> createdUserIds = new ArrayList<>();

    @AfterEach
    void tearDown() {
        try {
            for (Long productId : createdProductIds) {
                List<StockMovement> productMovements = movements
                        .findByProductIdOrderByCreatedAtDesc(productId, Pageable.unpaged())
                        .getContent();
                if (!productMovements.isEmpty()) {
                    movements.deleteAll(productMovements);
                }
            }
            for (Long saleId : createdSaleIds) {
                saleRepository.findById(saleId).ifPresent(saleRepository::delete);
            }
            for (Long productId : createdProductIds) {
                products.findById(productId).ifPresent(products::delete);
            }
            for (Long categoryId : createdCategoryIds) {
                categories.findById(categoryId).ifPresent(categories::delete);
            }
            for (Long userId : createdUserIds) {
                users.findById(userId).ifPresent(users::delete);
            }
        } finally {
            createdSaleIds.clear();
            createdProductIds.clear();
            createdCategoryIds.clear();
            createdUserIds.clear();
        }
    }

    private String suffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    private User createUser(String prefix, String displayName, Role role) {
        String s = suffix();
        User u = users.save(new User(prefix + "_" + s, encoder.encode("SecretPass123"), displayName, role));
        createdUserIds.add(u.getId());
        return u;
    }

    private Product createProduct(int stock) {
        String s = suffix();
        Category category = categories.save(new Category("Cat_" + s));
        createdCategoryIds.add(category.getId());
        Product product = products.save(new Product(
                "Prod_" + s,
                "SKU-" + s,
                "BC-" + s,
                category,
                new BigDecimal("5.00"),
                new BigDecimal("10.00"),
                stock,
                2,
                true
        ));
        createdProductIds.add(product.getId());
        return product;
    }

    private Sale createSale(User cashier, Product product, int qty) {
        Cart cart = new Cart();
        cart.getItems().put(product.getId(), qty);
        cart.setPaymentMethod(PaymentMethod.CARD);
        Sale sale = saleService.completeSale(cart, cashier);
        createdSaleIds.add(sale.getId());
        return sale;
    }

    @Test
    void anonymousGetsSalesEndpoints_redirectedToLogin() throws Exception {
        User cashier = createUser("sa_anon", "AnonOwner_" + suffix(), Role.CASHIER);
        Product product = createProduct(10);
        Sale sale = createSale(cashier, product, 1);

        mvc.perform(get("/sales"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));

        mvc.perform(get("/sales/{id}", sale.getId()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));

        mvc.perform(get("/sales/{id}/receipt", sale.getId()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
    }

    @Test
    void salesListAndDetail_cashierGets403EvenForOwnSale_adminGets200() throws Exception {
        User cashier = createUser("sa_cashier", "CashierZq7x_" + suffix(), Role.CASHIER);
        User admin = createUser("sa_admin", "AdminZq7x_" + suffix(), Role.ADMIN);
        Product product = createProduct(10);
        Sale sale = createSale(cashier, product, 1);

        mvc.perform(get("/sales").with(user(new UserPrincipal(cashier))))
                .andExpect(status().isForbidden());

        mvc.perform(get("/sales/{id}", sale.getId()).with(user(new UserPrincipal(cashier))))
                .andExpect(status().isForbidden());

        mvc.perform(get("/sales").with(user(new UserPrincipal(admin))))
                .andExpect(status().isOk());

        mvc.perform(get("/sales/{id}", sale.getId()).with(user(new UserPrincipal(admin))))
                .andExpect(status().isOk());
    }

    @Test
    void receiptAccess_owner200_otherCashier404WithoutOwnerName_admin200() throws Exception {
        String ownerDisplay = "OwnerZq7x_" + suffix();
        User owner = createUser("sa_owner", ownerDisplay, Role.CASHIER);
        User other = createUser("sa_other", "OtherZq7x_" + suffix(), Role.CASHIER);
        User admin = createUser("sa_admin", "AdminZq7x_" + suffix(), Role.ADMIN);
        Product product = createProduct(10);
        Sale sale = createSale(owner, product, 1);

        mvc.perform(get("/sales/{id}/receipt", sale.getId()).with(user(new UserPrincipal(owner))))
                .andExpect(status().isOk());

        mvc.perform(get("/sales/{id}/receipt", sale.getId()).with(user(new UserPrincipal(other))))
                .andExpect(status().isNotFound())
                .andExpect(content().string(not(containsString(ownerDisplay))));

        mvc.perform(get("/sales/{id}/receipt", sale.getId()).with(user(new UserPrincipal(admin))))
                .andExpect(status().isOk());
    }

    @Test
    void nonExistingSaleId_returns404ForCashierReceiptAndAdminEndpoints() throws Exception {
        User cashier = createUser("sa_cashier", "CashierZq7x_" + suffix(), Role.CASHIER);
        User admin = createUser("sa_admin", "AdminZq7x_" + suffix(), Role.ADMIN);
        long missingId = 999_999_999L;

        mvc.perform(get("/sales/{id}/receipt", missingId).with(user(new UserPrincipal(cashier))))
                .andExpect(status().isNotFound());

        mvc.perform(get("/sales/{id}/receipt", missingId).with(user(new UserPrincipal(admin))))
                .andExpect(status().isNotFound());

        mvc.perform(get("/sales/{id}", missingId).with(user(new UserPrincipal(admin))))
                .andExpect(status().isNotFound());
    }

    @Test
    @SuppressWarnings("unchecked")
    void salesListFilter_byCashierIdAndPastDateRange() throws Exception {
        User cashier1 = createUser("sa_c1", "CashierOne_" + suffix(), Role.CASHIER);
        User cashier2 = createUser("sa_c2", "CashierTwo_" + suffix(), Role.CASHIER);
        User admin = createUser("sa_admin", "Admin_" + suffix(), Role.ADMIN);
        Product product = createProduct(10);
        Sale sale1 = createSale(cashier1, product, 1);
        createSale(cashier2, product, 1);

        MvcResult filteredResult = mvc.perform(get("/sales")
                        .param("cashierId", cashier1.getId().toString())
                        .with(user(new UserPrincipal(admin))))
                .andExpect(status().isOk())
                .andReturn();

        Page<Sale> filteredPage = (Page<Sale>) filteredResult.getModelAndView().getModel().get("page");
        assertThat(filteredPage.getContent())
                .extracting(Sale::getId)
                .containsExactly(sale1.getId());

        MvcResult pastResult = mvc.perform(get("/sales")
                        .param("cashierId", cashier1.getId().toString())
                        .param("from", "2020-01-01")
                        .param("to", "2020-01-02")
                        .with(user(new UserPrincipal(admin))))
                .andExpect(status().isOk())
                .andReturn();

        Page<Sale> pastPage = (Page<Sale>) pastResult.getModelAndView().getModel().get("page");
        assertThat(pastPage.getContent()).isEmpty();
    }

    @Test
    void voidSale_cashier403_adminVoidsAndRestoresStock_secondVoidShowsToastError() throws Exception {
        User cashier = createUser("sa_cashier", "Cashier_" + suffix(), Role.CASHIER);
        User admin = createUser("sa_admin", "Admin_" + suffix(), Role.ADMIN);
        Product product = createProduct(10);
        Sale sale = createSale(cashier, product, 3);

        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(7);

        mvc.perform(post("/sales/{id}/void", sale.getId())
                        .param("reason", "Customer changed mind")
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isForbidden());

        assertThat(saleRepository.findById(sale.getId()).orElseThrow().getStatus()).isEqualTo(SaleStatus.COMPLETED);
        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(7);

        mvc.perform(post("/sales/{id}/void", sale.getId())
                        .param("reason", "Customer changed mind")
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/sales/" + sale.getId()));

        assertThat(saleRepository.findById(sale.getId()).orElseThrow().getStatus()).isEqualTo(SaleStatus.VOIDED);
        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(10);

        mvc.perform(post("/sales/{id}/void", sale.getId())
                        .param("reason", "Customer changed mind")
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/sales/" + sale.getId()))
                .andExpect(flash().attributeExists("toastError"));

        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(10);
    }

    @Test
    void voidSale_withoutReason_rejectedWithToastErrorAndLeavesSaleCompleted() throws Exception {
        User cashier = createUser("sa_cashier", "Cashier_" + suffix(), Role.CASHIER);
        User admin = createUser("sa_admin", "Admin_" + suffix(), Role.ADMIN);
        Product product = createProduct(10);
        Sale sale = createSale(cashier, product, 3);

        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(7);

        mvc.perform(post("/sales/{id}/void", sale.getId())
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/sales/" + sale.getId()))
                .andExpect(flash().attribute("toastError", "A reason is required to void a sale."));

        assertThat(saleRepository.findById(sale.getId()).orElseThrow().getStatus()).isEqualTo(SaleStatus.COMPLETED);
        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(7);
    }

    @Test
    void voidSale_reasonIsHtmlEscapedOnSaleDetailPage() throws Exception {
        User cashier = createUser("sa_cashier", "Cashier_" + suffix(), Role.CASHIER);
        User admin = createUser("sa_admin", "Admin_" + suffix(), Role.ADMIN);
        Product product = createProduct(10);
        Sale sale = createSale(cashier, product, 1);

        mvc.perform(post("/sales/{id}/void", sale.getId())
                        .param("reason", "<b>Damaged</b>")
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/sales/" + sale.getId()));

        mvc.perform(get("/sales/{id}", sale.getId())
                        .with(user(new UserPrincipal(admin))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Reason:")))
                .andExpect(content().string(containsString("&lt;b&gt;Damaged&lt;/b&gt;")))
                .andExpect(content().string(not(containsString("<b>Damaged</b>"))));
    }

    @Test
    void salesList_doesNotContainQuickVoidFormForCompletedSale() throws Exception {
        User cashier = createUser("sa_cashier", "Cashier_" + suffix(), Role.CASHIER);
        User admin = createUser("sa_admin", "Admin_" + suffix(), Role.ADMIN);
        Product product = createProduct(10);
        Sale sale = createSale(cashier, product, 1);

        mvc.perform(get("/sales")
                        .with(user(new UserPrincipal(admin))))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("/sales/" + sale.getId() + "/void"))))
                .andExpect(content().string(containsString("/sales/" + sale.getId() + "/receipt")));
    }
}
