package com.example.shoppos.sale;

import com.example.shoppos.inventory.MovementType;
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
import org.springframework.mock.web.MockHttpSession;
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
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CheckoutIntegrationTest {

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
    private CartService cartService;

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

    private User createUser(String prefix, Role role) {
        String s = suffix();
        User u = users.save(new User(prefix + "_" + s, encoder.encode("SecretPass123"), "User_" + s, role));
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

    private Long extractSaleId(MvcResult result) {
        String hxRedirect = result.getResponse().getHeader("HX-Redirect");
        assertThat(hxRedirect).isNotNull().matches("/sales/\\d+/receipt\\?print=1");
        Long saleId = Long.parseLong(hxRedirect.replaceAll("/sales/(\\d+)/receipt\\?print=1", "$1"));
        createdSaleIds.add(saleId);
        return saleId;
    }

    private void assertRejectedCheckout(MvcResult result, long salesBefore, Product product, int expectedStock,
                                        MockHttpSession session, boolean expectCartNotEmpty) {
        assertThat(result.getResponse().getHeader("HX-Redirect")).isNull();
        assertThat(result.getModelAndView()).isNotNull();
        assertThat(result.getModelAndView().getModel().get("checkoutError")).isNotNull();
        assertThat(saleRepository.count()).isEqualTo(salesBefore);
        if (product != null) {
            products.findById(product.getId()).ifPresent(p -> assertThat(p.getStockQuantity()).isEqualTo(expectedStock));
        }
        if (expectCartNotEmpty) {
            assertThat(cartService.getCart(session).isEmpty()).isFalse();
        }
    }

    @Test
    void emptyCart_rejected() throws Exception {
        User cashier = createUser("co_cashier", Role.CASHIER);
        MockHttpSession session = new MockHttpSession();
        long salesBefore = saleRepository.count();

        MvcResult result = mvc.perform(post("/pos/checkout")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();

        assertRejectedCheckout(result, salesBefore, null, 0, session, false);
    }

    @Test
    void cashWithNoTenderAndTenderBelowTotal_rejected() throws Exception {
        User cashier = createUser("co_cashier", Role.CASHIER);
        Product product = createProduct("25.00", 5);
        MockHttpSession session = new MockHttpSession();

        mvc.perform(post("/pos/cart/add/{id}", product.getId())
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        mvc.perform(post("/pos/cart/payment/CASH")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        long salesBefore = saleRepository.count();
        MvcResult noTenderResult = mvc.perform(post("/pos/checkout")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();
        assertRejectedCheckout(noTenderResult, salesBefore, product, 5, session, true);

        mvc.perform(post("/pos/cart/tender")
                        .session(session)
                        .param("amount", "20.00")
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        MvcResult lowTenderResult = mvc.perform(post("/pos/checkout")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();
        assertRejectedCheckout(lowTenderResult, salesBefore, product, 5, session, true);
    }

    @Test
    void cardWithNoTender_succeedsWithNullCashFields() throws Exception {
        User cashier = createUser("co_cashier", Role.CASHIER);
        Product product = createProduct("18.50", 5);
        MockHttpSession session = new MockHttpSession();

        mvc.perform(post("/pos/cart/add/{id}", product.getId())
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        mvc.perform(post("/pos/cart/payment/CARD")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        MvcResult result = mvc.perform(post("/pos/checkout")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();

        Long saleId = extractSaleId(result);
        Sale sale = saleRepository.findById(saleId).orElseThrow();
        assertThat(sale.getCashTendered()).isNull();
        assertThat(sale.getChangeDue()).isNull();
    }

    @Test
    void cashSuccess_decreasesStock_clearsCartFromSession_andCashierCanGetReceipt() throws Exception {
        User cashier = createUser("co_cashier", Role.CASHIER);
        Product product = createProduct("15.00", 4);
        MockHttpSession session = new MockHttpSession();

        mvc.perform(post("/pos/cart/add/{id}", product.getId())
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        mvc.perform(post("/pos/cart/payment/CASH")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        mvc.perform(post("/pos/cart/tender")
                        .session(session)
                        .param("amount", "20.00")
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        MvcResult result = mvc.perform(post("/pos/checkout")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();

        Long saleId = extractSaleId(result);
        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(3);
        assertThat(session.getAttribute(CartService.SESSION_KEY)).isNull();

        mvc.perform(get("/sales/{id}/receipt", saleId)
                        .with(user(new UserPrincipal(cashier))))
                .andExpect(status().isOk());
    }

    @Test
    void quantityEqualToStock_succeeds_stockBecomesZero_andCreatesOneSaleMovement() throws Exception {
        User cashier = createUser("co_cashier", Role.CASHIER);
        Product product = createProduct("12.00", 3);
        MockHttpSession session = new MockHttpSession();

        mvc.perform(post("/pos/cart/add/{id}", product.getId())
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        mvc.perform(post("/pos/cart/qty/{id}", product.getId())
                        .session(session)
                        .param("qty", "3")
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        mvc.perform(post("/pos/cart/payment/CARD")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        MvcResult result = mvc.perform(post("/pos/checkout")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();

        Long saleId = extractSaleId(result);
        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isZero();

        List<StockMovement> saleMovements = movements
                .findByProductIdOrderByCreatedAtDesc(product.getId(), Pageable.unpaged())
                .getContent()
                .stream()
                .filter(m -> m.getType() == MovementType.SALE && ("SALE #" + saleId).equals(m.getReference()))
                .toList();
        assertThat(saleMovements).hasSize(1);
        assertThat(saleMovements.get(0).getQuantityDelta()).isEqualTo(-3);
    }

    @Test
    void stockLoweredInDbAfterAddToCart_rejected() throws Exception {
        User cashier = createUser("co_cashier", Role.CASHIER);
        Product product = createProduct("10.00", 5);
        MockHttpSession session = new MockHttpSession();

        mvc.perform(post("/pos/cart/add/{id}", product.getId())
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        mvc.perform(post("/pos/cart/qty/{id}", product.getId())
                        .session(session)
                        .param("qty", "4")
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        mvc.perform(post("/pos/cart/payment/CARD")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        Product dbProduct = products.findById(product.getId()).orElseThrow();
        dbProduct.setStockQuantity(2);
        products.saveAndFlush(dbProduct);

        long salesBefore = saleRepository.count();
        MvcResult result = mvc.perform(post("/pos/checkout")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();

        assertRejectedCheckout(result, salesBefore, product, 2, session, true);
    }

    @Test
    void productDeactivatedAfterAddToCart_rejected() throws Exception {
        User cashier = createUser("co_cashier", Role.CASHIER);
        Product product = createProduct("10.00", 5);
        MockHttpSession session = new MockHttpSession();

        mvc.perform(post("/pos/cart/add/{id}", product.getId())
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        mvc.perform(post("/pos/cart/payment/CARD")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        Product dbProduct = products.findById(product.getId()).orElseThrow();
        dbProduct.setActive(false);
        products.saveAndFlush(dbProduct);

        long salesBefore = saleRepository.count();
        MvcResult result = mvc.perform(post("/pos/checkout")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();

        assertRejectedCheckout(result, salesBefore, product, 5, session, true);
    }

    @Test
    void productDeletedAfterAddToCart_rejectedWithNoLongerExistsMessage() throws Exception {
        User cashier = createUser("co_cashier", Role.CASHIER);
        Product product = createProduct("10.00", 5);
        MockHttpSession session = new MockHttpSession();

        mvc.perform(post("/pos/cart/add/{id}", product.getId())
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        mvc.perform(post("/pos/cart/payment/CARD")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        products.deleteById(product.getId());

        long salesBefore = saleRepository.count();
        MvcResult result = mvc.perform(post("/pos/checkout")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();

        assertRejectedCheckout(result, salesBefore, null, 0, session, true);
        String error = (String) result.getModelAndView().getModel().get("checkoutError");
        assertThat(error).containsIgnoringCase("no longer exists");
    }

    @Test
    void cashierSetsAllowedAmountDiscountThenReducesQtyAbove20Percent_rejectedAtCheckout() throws Exception {
        User cashier = createUser("co_cashier", Role.CASHIER);
        Product product = createProduct("50.00", 5);
        MockHttpSession session = new MockHttpSession();

        mvc.perform(post("/pos/cart/add/{id}", product.getId())
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        mvc.perform(post("/pos/cart/qty/{id}", product.getId())
                        .session(session)
                        .param("qty", "2")
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        // Subtotal = 100.00; 20% = 20.00 (allowed)
        mvc.perform(post("/pos/cart/discount")
                        .session(session)
                        .param("discountType", "AMOUNT")
                        .param("discountValue", "20.00")
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        // Reduce qty to 1 -> subtotal = 50.00; 20.00 is 40% > 20%
        mvc.perform(post("/pos/cart/qty/{id}", product.getId())
                        .session(session)
                        .param("qty", "1")
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        mvc.perform(post("/pos/cart/payment/CARD")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        long salesBefore = saleRepository.count();
        MvcResult result = mvc.perform(post("/pos/checkout")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();

        assertRejectedCheckout(result, salesBefore, product, 5, session, true);
    }

    @Test
    void cashierSetsPercent50Discount_errorToastAndCartDiscountUnchanged() throws Exception {
        User cashier = createUser("co_cashier", Role.CASHIER);
        Product product = createProduct("20.00", 5);
        MockHttpSession session = new MockHttpSession();

        mvc.perform(post("/pos/cart/add/{id}", product.getId())
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        mvc.perform(post("/pos/cart/discount")
                        .session(session)
                        .param("discountType", "PERCENT")
                        .param("discountValue", "50")
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(header().string("HX-Trigger", containsString("error")));

        Cart cart = cartService.getCart(session);
        assertThat(cart.getDiscountType()).isEqualTo(DiscountType.NONE);
        assertThat(cart.getDiscountValue()).isEqualByComparingTo("0.00");
    }

    @Test
    void adminAmountDiscountLargerThanSubtotalPaidByCard_clampedToZero() throws Exception {
        User admin = createUser("co_admin", Role.ADMIN);
        Product product = createProduct("30.00", 5);
        MockHttpSession session = new MockHttpSession();

        mvc.perform(post("/pos/cart/add/{id}", product.getId())
                        .session(session)
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf()))
                .andExpect(status().isOk());

        mvc.perform(post("/pos/cart/discount")
                        .session(session)
                        .param("discountType", "AMOUNT")
                        .param("discountValue", "50.00")
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf()))
                .andExpect(status().isOk());

        mvc.perform(post("/pos/cart/payment/CARD")
                        .session(session)
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf()))
                .andExpect(status().isOk());

        MvcResult result = mvc.perform(post("/pos/checkout")
                        .session(session)
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();

        Long saleId = extractSaleId(result);
        Sale sale = saleRepository.findById(saleId).orElseThrow();
        assertThat(sale.getTotal()).isEqualByComparingTo("0.00");
        assertThat(sale.getDiscountAmount()).isEqualByComparingTo(sale.getSubtotal());
    }

    @Test
    void checkoutWithoutCsrf_returns403AndCreatesNoSale() throws Exception {
        User cashier = createUser("co_cashier", Role.CASHIER);
        Product product = createProduct("10.00", 5);
        MockHttpSession session = new MockHttpSession();

        mvc.perform(post("/pos/cart/add/{id}", product.getId())
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk());

        long salesBefore = saleRepository.count();
        mvc.perform(post("/pos/checkout")
                        .session(session)
                        .with(user(new UserPrincipal(cashier))))
                .andExpect(status().isForbidden());

        assertThat(saleRepository.count()).isEqualTo(salesBefore);
    }

    @Test
    void anonymousCheckoutWithCsrf_redirectedToLoginAndCreatesNoSale() throws Exception {
        MockHttpSession session = new MockHttpSession();
        long salesBefore = saleRepository.count();

        mvc.perform(post("/pos/checkout")
                        .session(session)
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));

        assertThat(saleRepository.count()).isEqualTo(salesBefore);
    }

    @Test
    void completedSale_keepsUnitCostAtTimeOfSale() throws Exception {
        User cashier = createUser("co_cashier", Role.CASHIER);
        Product product = createProduct("12.00", 5); // cost price 5.00
        MockHttpSession session = new MockHttpSession();

        mvc.perform(post("/pos/cart/add/{id}", product.getId())
                        .session(session).with(user(new UserPrincipal(cashier))).with(csrf()))
                .andExpect(status().isOk());
        mvc.perform(post("/pos/cart/payment/CARD")
                        .session(session).with(user(new UserPrincipal(cashier))).with(csrf()))
                .andExpect(status().isOk());
        MvcResult result = mvc.perform(post("/pos/checkout")
                        .session(session).with(user(new UserPrincipal(cashier))).with(csrf()))
                .andExpect(status().isOk())
                .andReturn();
        Long saleId = extractSaleId(result);

        Product reloaded = products.findById(product.getId()).orElseThrow();
        reloaded.setCostPrice(new BigDecimal("9.00"));
        products.save(reloaded);

        Sale sale = saleRepository.findWithDetailsById(saleId).orElseThrow();
        assertThat(sale.getItems()).hasSize(1);
        assertThat(sale.getItems().get(0).getUnitCost()).isEqualByComparingTo("5.00");
    }
}
