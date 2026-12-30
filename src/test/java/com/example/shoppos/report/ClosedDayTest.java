package com.example.shoppos.report;

import com.example.shoppos.day.DayClosing;
import com.example.shoppos.AsAdmin;
import com.example.shoppos.HistoryLock;
import com.example.shoppos.common.web.BusinessRuleException;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Nothing changes on a closed day, also when the change and the closing happen at the same moment. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:closedday;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ClosedDayTest {

    private static final String TODAY_CLOSED = "Today is already closed";

    @Autowired
    private DayClosingService closings;
    @Autowired
    private SaleService sales;
    @Autowired
    private SaleReturnService returns;
    @Autowired
    private UserRepository users;
    @Autowired
    private CategoryRepository categories;
    @Autowired
    private ProductRepository products;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    PlatformTransactionManager transactions;
    @Autowired
    private MockMvc mvc;
    @Autowired
    private Clock clock;

    private User admin;
    Product tea;
    Product rice;
    private LocalDate today;

    @BeforeEach
    void setUp() {
        today = LocalDate.now(clock);
        admin = users.findByUsername("closed_day_admin").orElseGet(() ->
                users.save(new User("closed_day_admin", "hash", "Closed Day", Role.ADMIN)));
        Category category = categories.save(new Category("Closed day " + System.nanoTime()));
        tea = product("Tea", category);
        rice = product("Rice", category);
    }

    @AfterEach
    void openTheDaysAgain() {
        HistoryLock.without(jdbc, () -> jdbc.update("delete from day_closings"));
    }

    @Test
    void afterClosingTodayNothingIsSoldVoidedOrReturned() {
        Sale saleOfToday = sell(tea);
        Sale olderSale = sell(tea);
        HistoryLock.without(jdbc, () -> jdbc.update("update sales set created_at = ? where id = ?",
                Timestamp.valueOf(today.minusDays(1).atTime(12, 0)), olderSale.getId()));
        close();

        assertThatThrownBy(() -> sell(rice)).isInstanceOf(BusinessRuleException.class).hasMessageContaining(TODAY_CLOSED);
        for (Sale sale : new Sale[]{saleOfToday, olderSale}) {
            assertThatThrownBy(() -> voidSale(sale)).isInstanceOf(BusinessRuleException.class).hasMessageContaining(TODAY_CLOSED);
            assertThatThrownBy(() -> returnOne(sale)).isInstanceOf(BusinessRuleException.class).hasMessageContaining(TODAY_CLOSED);
        }
        assertReportIsRight();
    }

    @Test
    void closingYesterdayDoesNotStopToday() {
        AsAdmin.run(() -> closings.close(today.minusDays(1), BigDecimal.ZERO, BigDecimal.ZERO, admin));

        returnOne(sell(tea));
        voidSale(sell(tea));
    }

    @Test
    void closingWaitsForASaleThatIsBeingSaved() throws Exception {
        secondWaitsForFirst(() -> sell(tea), this::close);
        assertReportIsRight();
    }

    @Test
    void closingWaitsForAVoidThatIsBeingSaved() throws Exception {
        Sale sale = sell(tea);
        secondWaitsForFirst(() -> voidSale(sale), this::close);
        assertReportIsRight();
    }

    @Test
    void closingWaitsForAReturnThatIsBeingSaved() throws Exception {
        Sale sale = sell(tea);
        secondWaitsForFirst(() -> returnOne(sale), this::close);
        assertReportIsRight();
    }

    @Test
    void saleVoidAndReturnWaitForTheClosingAndAreRefused() throws Exception {
        Sale first = sell(tea);
        Sale second = sell(tea);
        assertRefusedAfterWaiting(() -> sell(rice));
        assertRefusedAfterWaiting(() -> voidSale(first));
        assertRefusedAfterWaiting(() -> returnOne(second));
    }

    @Test
    void pagesTellAboutTheClosedDay() throws Exception {
        String warning = "The register stops until midnight";
        assertThat(page("/admin/reports/closing")).contains(warning);
        assertThat(page("/admin/reports/closing?date=" + today.minusDays(1))).contains("Counted cash").doesNotContain(warning);

        Sale sale = sell(tea);
        MockHttpSession register = new MockHttpSession();
        send(register, "/pos/cart/add/" + rice.getId());
        send(register, "/pos/cart/payment/CARD");
        close();

        assertThat(send(register, "/pos/checkout")).contains(TODAY_CLOSED, "Rice");
        assertThat(page("/sales/" + sale.getId())).contains(TODAY_CLOSED).doesNotContain("Void sale", "/return\"");
        assertThat(page("/sales/" + sale.getId() + "/return")).contains(TODAY_CLOSED).doesNotContain("Save return");
        assertReportIsRight();
    }

    private void assertRefusedAfterWaiting(Callable<?> change) throws Exception {
        try {
            assertThatThrownBy(() -> secondWaitsForFirst(this::close, change)).rootCause()
                    .isInstanceOf(BusinessRuleException.class).hasMessageContaining(TODAY_CLOSED);
            assertReportIsRight();
        } finally {
            openTheDaysAgain();
        }
    }

    private void assertReportIsRight() {
        DayClosingService.DaySummary day = AsAdmin.get(() -> closings.day(today));
        assertThat(day.closing()).isNotNull();
        assertThat(day.changedAfterClosing()).isFalse();
    }

    /** Starts {@code second} in another thread before {@code first} is committed. */
    private void secondWaitsForFirst(Callable<?> first, Callable<?> second) throws Exception {
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<?> waiting = new TransactionTemplate(transactions).execute(tx -> {
                try {
                    first.call();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                Future<?> f = pool.submit(second);
                assertThatThrownBy(() -> f.get(800, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                return f;
            });
            waiting.get(20, TimeUnit.SECONDS);
        }
    }

    private DayClosing close() {
        return AsAdmin.get(() -> closings.close(today, BigDecimal.ZERO, BigDecimal.ZERO, admin));
    }

    Sale sell(Product product) {
        Cart cart = new Cart();
        cart.getItems().put(product.getId(), 2);
        cart.setPaymentMethod(PaymentMethod.CARD);
        return sales.completeSale(cart, admin);
    }

    private Sale voidSale(Sale sale) {
        return AsAdmin.get(() -> sales.voidSale(sale.getId(), admin, "wrong"));
    }

    private Object returnOne(Sale sale) {
        SaleReturnForm.Line line = new SaleReturnForm.Line();
        line.setSaleItemId(jdbc.queryForObject("select id from sale_items where sale_id = ?", Long.class, sale.getId()));
        line.setQuantity(1);
        SaleReturnForm form = new SaleReturnForm();
        form.setVersion(jdbc.queryForObject("select version from sales where id = ?", Long.class, sale.getId()));
        form.setReason("broken");
        form.getLines().add(line);
        return AsAdmin.get(() -> returns.returnItems(sale.getId(), form, admin));
    }

    private Product product(String name, Category category) {
        String code = name + System.nanoTime();
        return products.save(new Product(name, code, code, category, new BigDecimal("5.00"), new BigDecimal("10.00"), 50, 1, true));
    }

    private String page(String url) throws Exception {
        return mvc.perform(get(url).with(user(new UserPrincipal(admin)))).andReturn().getResponse().getContentAsString();
    }

    private String send(MockHttpSession session, String url) throws Exception {
        return mvc.perform(post(url).session(session).with(user(new UserPrincipal(admin))).with(csrf()))
                .andReturn().getResponse().getContentAsString();
    }
}
