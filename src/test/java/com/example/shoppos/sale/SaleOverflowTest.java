package com.example.shoppos.sale;

import com.example.shoppos.common.web.BusinessRuleException;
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
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SaleOverflowTest {

    private static final String TOO_LARGE_MSG =
            "This sale is too large for one transaction. Split it into two sales.";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private SaleService saleService;

    @Autowired
    private CartService cartService;

    @Autowired
    private UserRepository users;

    @Autowired
    private CategoryRepository categories;

    @MockitoSpyBean
    private ProductRepository products;

    @Autowired
    private SaleRepository sales;

    @Autowired
    private StockMovementRepository movements;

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
                sales.findById(saleId).ifPresent(sales::delete);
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

    private User createCashier() {
        String s = suffix();
        User u = users.save(new User("so_cashier_" + s, encoder.encode("SecretPass123"), "Cashier_" + s, Role.CASHIER));
        createdUserIds.add(u.getId());
        return u;
    }

    private Product createProduct(String sellPrice, int stock) {
        String s = suffix();
        Category category = categories.save(new Category("Cat_" + s));
        createdCategoryIds.add(category.getId());
        Product product = products.save(new Product(
                "Prod_" + s,
                "SKU-" + s,
                "BC-" + s,
                category,
                new BigDecimal("5.00"),
                new BigDecimal(sellPrice),
                stock,
                2,
                true
        ));
        createdProductIds.add(product.getId());
        return product;
    }

    @Test
    void overflowingSaleThrowsBusinessRuleExceptionAndWritesNothing() {
        User cashier = createCashier();
        Product product = createProduct("9999999999.99", 5);
        long salesBefore = sales.count();

        Cart cart = new Cart();
        cart.setPaymentMethod(PaymentMethod.CARD);
        cart.getItems().put(product.getId(), 2);

        assertThatThrownBy(() -> saleService.completeSale(cart, cashier))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(TOO_LARGE_MSG);

        assertThat(sales.count()).isEqualTo(salesBefore);
        Product reloaded = products.findById(product.getId()).orElseThrow();
        assertThat(reloaded.getStockQuantity()).isEqualTo(5);
        assertThat(movements.findByProductIdOrderByCreatedAtDesc(product.getId(), Pageable.unpaged()).getContent())
                .isEmpty();
    }

    @Test
    void saleAtExactMaxAmountIsAccepted() {
        User cashier = createCashier();
        Product product = createProduct("9999999.99", 3);

        Cart cart = new Cart();
        cart.setPaymentMethod(PaymentMethod.CARD);
        cart.getItems().put(product.getId(), 1);

        Sale sale = saleService.completeSale(cart, cashier);
        createdSaleIds.add(sale.getId());

        assertThat(sale.getTotal()).isEqualByComparingTo("9999999.99");
        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(2);
    }

    @Test
    void saleJustAboveMaxAmountIsRejected() {
        User cashier = createCashier();
        Product product = createProduct("10000000.00", 3);
        long salesBefore = sales.count();

        Cart cart = new Cart();
        cart.setPaymentMethod(PaymentMethod.CARD);
        cart.getItems().put(product.getId(), 1);

        assertThatThrownBy(() -> saleService.completeSale(cart, cashier))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(TOO_LARGE_MSG);

        assertThat(sales.count()).isEqualTo(salesBefore);
        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(3);
    }

    @Test
    void productSearchTruncatesLongQueryTo100Characters() throws Exception {
        User cashier = createCashier();
        String longQuery = "a".repeat(5000);

        mvc.perform(get("/products").param("q", longQuery).with(user(new UserPrincipal(cashier))))
                .andExpect(status().isOk());

        verify(products).search(argThat(q -> q != null && q.length() == 100), any(Pageable.class));
    }

    @Test
    void posSearchAndScanTruncateLongQueryTo100Characters() {
        String longQuery = "b".repeat(5000);
        cartService.searchResults(longQuery);
        verify(products).search(argThat(q -> q != null && q.length() == 100), eq(true), any(Pageable.class));

        String longScan = "c".repeat(5000);
        cartService.findByBarcodeOrSku(longScan);
        verify(products).findByBarcode(argThat(t -> t != null && t.length() == 100));
    }
}
