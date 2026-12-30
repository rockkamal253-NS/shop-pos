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
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.domain.Pageable;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OneSalePerCheckoutTest {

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

    @MockitoSpyBean
    private SaleService saleService;

    private final List<Long> createdProductIds = new ArrayList<>();
    private final List<Long> createdCategoryIds = new ArrayList<>();
    private final List<Long> createdUserIds = new ArrayList<>();

    @AfterEach
    void tearDown() {
        reset(saleService);
        try {
            for (Long productId : createdProductIds) {
                List<StockMovement> productMovements = movements
                        .findByProductIdOrderByCreatedAtDesc(productId, Pageable.unpaged())
                        .getContent();
                if (!productMovements.isEmpty()) {
                    movements.deleteAll(productMovements);
                }
            }
            for (Long userId : createdUserIds) {
                List<Sale> userSales = saleRepository.findAll().stream()
                        .filter(s -> s.getCashier().getId().equals(userId))
                        .toList();
                if (!userSales.isEmpty()) {
                    saleRepository.deleteAll(userSales);
                }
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

    private void addCardItem(MockHttpSession session, User cashier, Product product) throws Exception {
        mvc.perform(post("/pos/cart/add/{id}", product.getId())
                        .session(session).with(user(new UserPrincipal(cashier))).with(csrf()))
                .andExpect(status().isOk());
        mvc.perform(post("/pos/cart/payment/CARD")
                        .session(session).with(user(new UserPrincipal(cashier))).with(csrf()))
                .andExpect(status().isOk());
    }

    private List<StockMovement> saleMovementsFor(Long productId) {
        return movements.findByProductIdOrderByCreatedAtDesc(productId, Pageable.unpaged())
                .getContent()
                .stream()
                .filter(m -> m.getType() == MovementType.SALE)
                .toList();
    }

    private Long extractSaleId(String hxRedirect) {
        assertThat(hxRedirect).isNotNull().matches("/sales/\\d+/receipt\\?print=1");
        return Long.parseLong(hxRedirect.replaceAll("/sales/(\\d+)/receipt\\?print=1", "$1"));
    }

    @Test
    void lostAnswerFromDatabase_answersWithReceiptSavesOneSaleAndClearsCart() throws Exception {
        User cashier = createUser("once_lost", Role.CASHIER);
        Product product = createProduct("10.00", 10);
        MockHttpSession session = new MockHttpSession();
        addCardItem(session, cashier, product);
        UUID key = cartService.getCart(session).getCheckoutKey();

        long salesBefore = saleRepository.count();
        AtomicBoolean firstCall = new AtomicBoolean(true);
        doAnswer(invocation -> {
            if (firstCall.compareAndSet(true, false)) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        throw new DataAccessResourceFailureException("Simulated lost commit answer");
                    }
                });
            }
            return invocation.callRealMethod();
        }).when(saleService).completeSale(any(Cart.class), any(User.class), any());

        MvcResult result = mvc.perform(post("/pos/checkout")
                        .session(session)
                        .param("checkoutKey", key.toString())
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();

        Long saleId = extractSaleId(result.getResponse().getHeader("HX-Redirect"));
        assertThat(saleRepository.count() - salesBefore).isEqualTo(1L);
        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(9);
        assertThat(saleMovementsFor(product.getId())).hasSize(1);
        assertThat(session.getAttribute(CartService.SESSION_KEY)).isNull();
        assertThat(saleRepository.findById(saleId).orElseThrow().getCheckoutKey()).isEqualTo(key);
    }

    @Test
    void sameRequestAgainWithSameKeyAfterSuccess_returnsSameReceiptAndOneSale() throws Exception {
        User cashier = createUser("once_replay", Role.CASHIER);
        Product product = createProduct("10.00", 10);
        MockHttpSession session = new MockHttpSession();
        addCardItem(session, cashier, product);
        UUID key = cartService.getCart(session).getCheckoutKey();

        long salesBefore = saleRepository.count();
        MvcResult first = mvc.perform(post("/pos/checkout")
                        .session(session)
                        .param("checkoutKey", key.toString())
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();
        String firstRedirect = first.getResponse().getHeader("HX-Redirect");
        extractSaleId(firstRedirect);

        MvcResult second = mvc.perform(post("/pos/checkout")
                        .session(session)
                        .param("checkoutKey", key.toString())
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();

        assertThat(second.getResponse().getHeader("HX-Redirect")).isEqualTo(firstRedirect);
        assertThat(saleRepository.count() - salesBefore).isEqualTo(1L);
        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(9);
        assertThat(saleMovementsFor(product.getId())).hasSize(1);
    }

    @Test
    void sixConcurrentRequestsWithSameCart_saveOnlyOneSale() throws Exception {
        runSixConcurrentTest(20, 1);
    }

    @Test
    void sixConcurrentRequestsWithWholeStock_saveOnlyOneSaleAndNobodySeesShortage() throws Exception {
        runSixConcurrentTest(5, 5);
    }

    private void runSixConcurrentTest(int stock, int qty) throws Exception {
        for (int round = 0; round < 10; round++) {
            User cashier = createUser("once_conc_" + round, Role.CASHIER);
            Product product = createProduct("10.00", stock);

            Cart sharedCart = new Cart();
            sharedCart.getItems().put(product.getId(), qty);
            sharedCart.setPaymentMethod(PaymentMethod.CARD);

            List<MockHttpSession> sessions = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                MockHttpSession s = new MockHttpSession();
                s.setAttribute(CartService.SESSION_KEY, sharedCart);
                sessions.add(s);
            }

            long salesBefore = saleRepository.count();
            CountDownLatch ready = new CountDownLatch(6);
            CountDownLatch go = new CountDownLatch(1);
            List<String> redirects = Collections.synchronizedList(new ArrayList<>());
            List<String> bodies = Collections.synchronizedList(new ArrayList<>());
            ExecutorService pool = Executors.newFixedThreadPool(6);
            try {
                List<Future<?>> futures = new ArrayList<>();
                for (MockHttpSession s : sessions) {
                    futures.add(pool.submit(() -> {
                        ready.countDown();
                        try {
                            go.await();
                            MvcResult r = mvc.perform(post("/pos/checkout")
                                            .session(s)
                                            .param("checkoutKey", sharedCart.getCheckoutKey().toString())
                                            .with(user(new UserPrincipal(cashier)))
                                            .with(csrf()))
                                    .andReturn();
                            redirects.add(String.valueOf(r.getResponse().getHeader("HX-Redirect")));
                            bodies.add(r.getResponse().getContentAsString());
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    }));
                }
                ready.await();
                go.countDown();
                for (Future<?> f : futures) {
                    f.get();
                }
            } finally {
                pool.shutdownNow();
            }

            assertThat(saleRepository.count() - salesBefore).as("round %d created sales", round).isEqualTo(1L);
            assertThat(redirects).hasSize(6);
            assertThat(redirects).allMatch(r -> r.matches("/sales/\\d+/receipt\\?print=1"));
            assertThat(redirects.stream().distinct().count()).isEqualTo(1L);
            assertThat(bodies).noneMatch(b -> b.toLowerCase().contains("not enough stock"));
            assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(stock - qty);
            assertThat(saleMovementsFor(product.getId())).hasSize(1);
        }
    }

    @Test
    void oldPageKeyWithNewCart_returnsOldReceiptAndLeavesNewCartUnchanged() throws Exception {
        User cashier = createUser("once_oldpage", Role.CASHIER);
        Product product = createProduct("10.00", 10);
        MockHttpSession session = new MockHttpSession();

        addCardItem(session, cashier, product);
        UUID firstKey = cartService.getCart(session).getCheckoutKey();
        MvcResult first = mvc.perform(post("/pos/checkout")
                        .session(session)
                        .param("checkoutKey", firstKey.toString())
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();
        String firstRedirect = first.getResponse().getHeader("HX-Redirect");
        extractSaleId(firstRedirect);

        addCardItem(session, cashier, product);
        UUID secondKey = cartService.getCart(session).getCheckoutKey();
        assertThat(secondKey).isNotEqualTo(firstKey);

        long salesBefore = saleRepository.count();
        MvcResult stale = mvc.perform(post("/pos/checkout")
                        .session(session)
                        .param("checkoutKey", firstKey.toString())
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();

        assertThat(stale.getResponse().getHeader("HX-Redirect")).isEqualTo(firstRedirect);
        assertThat(saleRepository.count()).isEqualTo(salesBefore);
        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(9);
        assertThat(saleMovementsFor(product.getId())).hasSize(1);
        assertThat(cartService.getCart(session).getCheckoutKey()).isEqualTo(secondKey);
        assertThat(cartService.getCart(session).getItems()).containsEntry(product.getId(), 1);
    }

    @Test
    void unknownKeyWithFilledCart_refusesAndKeepsCart() throws Exception {
        User cashier = createUser("once_unknown", Role.CASHIER);
        Product product = createProduct("10.00", 10);
        MockHttpSession session = new MockHttpSession();
        addCardItem(session, cashier, product);
        UUID cartKey = cartService.getCart(session).getCheckoutKey();
        UUID unknownKey = UUID.randomUUID();

        long salesBefore = saleRepository.count();
        MvcResult result = mvc.perform(post("/pos/checkout")
                        .session(session)
                        .param("checkoutKey", unknownKey.toString())
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();

        assertThat(result.getResponse().getHeader("HX-Redirect")).isNull();
        assertThat(result.getModelAndView()).isNotNull();
        assertThat(result.getModelAndView().getModel().get("checkoutError"))
                .isEqualTo("This page was out of date. Please check the cart and try again.");
        assertThat(saleRepository.count()).isEqualTo(salesBefore);
        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(10);
        assertThat(cartService.getCart(session).getCheckoutKey()).isEqualTo(cartKey);
        assertThat(cartService.getCart(session).getItems()).containsEntry(product.getId(), 1);
    }

    @Test
    void noKeySent_worksAsToday() throws Exception {
        User cashier = createUser("once_nokey", Role.CASHIER);
        Product product = createProduct("10.00", 10);
        MockHttpSession session = new MockHttpSession();
        addCardItem(session, cashier, product);
        UUID cartKey = cartService.getCart(session).getCheckoutKey();

        long salesBefore = saleRepository.count();
        MvcResult result = mvc.perform(post("/pos/checkout")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();

        Long saleId = extractSaleId(result.getResponse().getHeader("HX-Redirect"));
        assertThat(saleRepository.count() - salesBefore).isEqualTo(1L);
        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(9);
        assertThat(saleMovementsFor(product.getId())).hasSize(1);
        assertThat(saleRepository.findById(saleId).orElseThrow().getCheckoutKey()).isEqualTo(cartKey);
    }

    @Test
    void invalidKeyAbc_createsNoSaleAndNoServerError() throws Exception {
        User cashier = createUser("once_abc", Role.CASHIER);
        Product product = createProduct("10.00", 10);
        MockHttpSession session = new MockHttpSession();
        addCardItem(session, cashier, product);

        long salesBefore = saleRepository.count();
        MvcResult result = mvc.perform(post("/pos/checkout")
                        .session(session)
                        .param("checkoutKey", "abc")
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isLessThan(500);
        assertThat(saleRepository.count()).isEqualTo(salesBefore);
        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(10);
        assertThat(saleMovementsFor(product.getId())).isEmpty();
    }

    @Test
    void anotherCashierSendsKeyOfCompletedSale_saysCartIsEmptyAndNoReceipt() throws Exception {
        User cashier1 = createUser("once_c1", Role.CASHIER);
        User cashier2 = createUser("once_c2", Role.CASHIER);
        Product product = createProduct("10.00", 10);
        MockHttpSession session1 = new MockHttpSession();
        addCardItem(session1, cashier1, product);
        UUID key = cartService.getCart(session1).getCheckoutKey();

        MvcResult first = mvc.perform(post("/pos/checkout")
                        .session(session1)
                        .param("checkoutKey", key.toString())
                        .with(user(new UserPrincipal(cashier1)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();
        extractSaleId(first.getResponse().getHeader("HX-Redirect"));

        long salesBefore = saleRepository.count();
        MockHttpSession session2 = new MockHttpSession();
        MvcResult second = mvc.perform(post("/pos/checkout")
                        .session(session2)
                        .param("checkoutKey", key.toString())
                        .with(user(new UserPrincipal(cashier2)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();

        assertThat(second.getResponse().getHeader("HX-Redirect")).isNull();
        assertThat(second.getModelAndView()).isNotNull();
        assertThat(second.getModelAndView().getModel().get("checkoutError")).isEqualTo("The cart is empty.");
        assertThat(saleRepository.count()).isEqualTo(salesBefore);
        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(9);
        assertThat(saleMovementsFor(product.getId())).hasSize(1);
    }

    @Test
    void twoNormalSalesInOneSession_getDifferentKeys() throws Exception {
        User cashier = createUser("once_two", Role.CASHIER);
        Product product = createProduct("10.00", 10);
        MockHttpSession session = new MockHttpSession();

        addCardItem(session, cashier, product);
        UUID key1 = cartService.getCart(session).getCheckoutKey();
        MvcResult first = mvc.perform(post("/pos/checkout")
                        .session(session)
                        .param("checkoutKey", key1.toString())
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();
        Long saleId1 = extractSaleId(first.getResponse().getHeader("HX-Redirect"));

        addCardItem(session, cashier, product);
        UUID key2 = cartService.getCart(session).getCheckoutKey();
        MvcResult second = mvc.perform(post("/pos/checkout")
                        .session(session)
                        .param("checkoutKey", key2.toString())
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();
        Long saleId2 = extractSaleId(second.getResponse().getHeader("HX-Redirect"));

        assertThat(saleId2).isNotEqualTo(saleId1);
        assertThat(key2).isNotEqualTo(key1);
        assertThat(saleRepository.findById(saleId1).orElseThrow().getCheckoutKey()).isEqualTo(key1);
        assertThat(saleRepository.findById(saleId2).orElseThrow().getCheckoutKey()).isEqualTo(key2);
        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(8);
        assertThat(saleMovementsFor(product.getId())).hasSize(2);
    }

    @Test
    void refusedDueToNotEnoughStockThenCorrected_keepsKeyAndCompletesOneSale() throws Exception {
        User cashier = createUser("once_retry", Role.CASHIER);
        Product product = createProduct("10.00", 2);
        MockHttpSession session = new MockHttpSession();
        addCardItem(session, cashier, product);
        mvc.perform(post("/pos/cart/qty/{id}", product.getId())
                        .session(session).param("qty", "2").with(user(new UserPrincipal(cashier))).with(csrf()))
                .andExpect(status().isOk());
        UUID key = cartService.getCart(session).getCheckoutKey();

        Product dbProduct = products.findById(product.getId()).orElseThrow();
        dbProduct.setStockQuantity(1);
        products.saveAndFlush(dbProduct);

        long salesBefore = saleRepository.count();
        MvcResult refused = mvc.perform(post("/pos/checkout")
                        .session(session)
                        .param("checkoutKey", key.toString())
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(refused.getResponse().getHeader("HX-Redirect")).isNull();
        assertThat(saleRepository.count()).isEqualTo(salesBefore);
        assertThat(cartService.getCart(session).getCheckoutKey()).isEqualTo(key);
        assertThat(cartService.getCart(session).getItems()).containsEntry(product.getId(), 2);

        mvc.perform(post("/pos/cart/qty/{id}", product.getId())
                        .session(session).param("qty", "1").with(user(new UserPrincipal(cashier))).with(csrf()))
                .andExpect(status().isOk());
        assertThat(cartService.getCart(session).getCheckoutKey()).isEqualTo(key);

        MvcResult ok = mvc.perform(post("/pos/checkout")
                        .session(session)
                        .param("checkoutKey", key.toString())
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();
        Long saleId = extractSaleId(ok.getResponse().getHeader("HX-Redirect"));
        assertThat(saleRepository.count() - salesBefore).isEqualTo(1L);
        assertThat(saleRepository.findById(saleId).orElseThrow().getCheckoutKey()).isEqualTo(key);
        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isZero();
        assertThat(saleMovementsFor(product.getId())).hasSize(1);
    }

    @Test
    void getPos_rendersHiddenCheckoutKeyAndTotalForTheButton() throws Exception {
        User cashier = createUser("once_page", Role.CASHIER);
        MockHttpSession session = new MockHttpSession();

        MvcResult result = mvc.perform(get("/pos")
                        .session(session)
                        .with(user(new UserPrincipal(cashier))))
                .andExpect(status().isOk())
                .andReturn();

        UUID key = cartService.getCart(session).getCheckoutKey();
        String body = result.getResponse().getContentAsString();
        assertThat(body).contains("id=\"checkoutKey\"");
        assertThat(body).contains("name=\"checkoutKey\"");
        assertThat(body).contains("value=\"" + key + "\"");
        assertThat(body).contains("id=\"expectedTotal\"").contains("data-checkout=\"/pos/checkout\"");
    }
}
