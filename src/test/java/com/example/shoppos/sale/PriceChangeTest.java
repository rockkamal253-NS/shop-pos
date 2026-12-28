package com.example.shoppos.sale;

import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserPrincipal;
import com.example.shoppos.user.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The customer pays the total on the screen, so a sale with another total must not be saved. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PriceChangeTest {

    private static final Pattern TOTAL = Pattern.compile("name=\"expectedTotal\" value=\"([^\"]*)\"");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepository users;

    @Autowired
    private CategoryRepository categories;

    @Autowired
    private ProductRepository products;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @MockitoSpyBean
    private SaleService sales;

    private final MockHttpSession session = new MockHttpSession();
    private User cashier;
    private Category category;
    private Product product;

    @BeforeEach
    void setUp() {
        String s = UUID.randomUUID().toString().substring(0, 8);
        cashier = users.save(new User("price_" + s, "hash", "Price Cashier", Role.CASHIER));
        category = categories.save(new Category("Price " + s));
        product = products.save(new Product("Price item " + s, "PRICE-" + s, "PB-" + s, category,
                new BigDecimal("50.00"), new BigDecimal("100.00"), 10, 1, true));
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("delete from stock_movements where product_id = ?", product.getId());
        jdbc.update("delete from sale_items where product_id = ?", product.getId());
        jdbc.update("delete from sales where cashier_id = ?", cashier.getId());
        jdbc.update("delete from products where id = ?", product.getId());
        jdbc.update("delete from categories where id = ?", category.getId());
        jdbc.update("delete from users where id = ?", cashier.getId());
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.session(session).with(user(new UserPrincipal(cashier))).with(csrf()))
                .andExpect(status().isOk())
                .andReturn().getResponse();
    }

    /** The total inside the page, the one the browser sends back. */
    private String shownTotal(MockHttpServletResponse page) throws Exception {
        Matcher m = TOTAL.matcher(page.getContentAsString());
        assertThat(m.find()).isTrue();
        return m.group(1);
    }

    private String addToCart() throws Exception {
        return shownTotal(send(post("/pos/cart/add/{id}", product.getId())));
    }

    private MockHttpServletResponse checkout(String expectedTotal) throws Exception {
        return send(post("/pos/checkout").param("expectedTotal", expectedTotal));
    }

    /** In its own transaction, like a change made by an admin on another computer. */
    private void setPrice(String price) {
        TransactionTemplate own = new TransactionTemplate(transactions);
        own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        own.executeWithoutResult(tx -> jdbc.update(
                "update products set sell_price = ?, version = version + 1 where id = ?",
                new BigDecimal(price), product.getId()));
    }

    private List<BigDecimal> savedTotals() {
        return jdbc.queryForList("select total from sales where cashier_id = ?", BigDecimal.class, cashier.getId());
    }

    private void assertRefused(MockHttpServletResponse response) throws Exception {
        assertThat(response.getHeader("HX-Redirect")).isNull();
        assertThat(response.getContentAsString()).contains("The total changed from 100.00 to 120.00.");
        assertThat(savedTotals()).isEmpty();
        assertThat(products.findById(product.getId()).orElseThrow().getStockQuantity()).isEqualTo(10);
    }

    @Test
    void cardSaleIsRefusedOnceAndThenSavedWithTheNewTotal() throws Exception {
        addToCart();
        String total = shownTotal(send(post("/pos/cart/payment/CARD")));
        assertThat(total).isEqualTo("100.00");
        setPrice("120.00");

        MockHttpServletResponse refused = checkout(total);
        assertRefused(refused);

        String newTotal = shownTotal(refused);
        assertThat(newTotal).isEqualTo("120.00");
        assertThat(checkout(newTotal).getHeader("HX-Redirect")).startsWith("/sales/");
        assertThat(savedTotals()).containsExactly(new BigDecimal("120.00"));
    }

    @Test
    void cashSaleIsRefusedEvenWhenTheCashIsEnough() throws Exception {
        addToCart();
        String total = shownTotal(send(post("/pos/cart/tender").param("amount", "200")));
        setPrice("120.00");

        assertRefused(checkout(total));
    }

    @Test
    void lowerPriceIsRefusedToo() throws Exception {
        addToCart();
        String total = shownTotal(send(post("/pos/cart/payment/CARD")));
        setPrice("80.00");

        assertThat(checkout(total).getContentAsString()).contains("The total changed from 100.00 to 80.00.");
        assertThat(savedTotals()).isEmpty();
    }

    @Test
    void unchangedPriceIsSavedAtOnce() throws Exception {
        addToCart();
        String total = shownTotal(send(post("/pos/cart/payment/CARD")));

        assertThat(checkout(total).getHeader("HX-Redirect")).startsWith("/sales/");
        assertThat(savedTotals()).containsExactly(new BigDecimal("100.00"));
    }

    @Test
    void automaticRetryChecksTheTotalAgain() throws Exception {
        addToCart();
        String total = shownTotal(send(post("/pos/cart/payment/CARD")));
        doAnswer(call -> {
            setPrice("120.00");
            throw new OptimisticLockingFailureException("price changed during the sale");
        }).doCallRealMethod().when(sales).completeSale(any(), any(), any());

        assertRefused(checkout(total));
        verify(sales, times(2)).completeSale(any(), any(), any());
    }
}
