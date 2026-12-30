package com.example.shoppos.selfcheck;

import com.example.shoppos.HistoryLock;
import com.example.shoppos.audit.AuditAction;
import com.example.shoppos.audit.AuditEntry;
import com.example.shoppos.audit.AuditRepository;
import com.example.shoppos.inventory.InventoryService;
import com.example.shoppos.inventory.MovementType;
import com.example.shoppos.inventory.StockAdjustForm;
import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductForm;
import com.example.shoppos.product.ProductService;
import com.example.shoppos.report.DayClosingService;
import com.example.shoppos.sale.Cart;
import com.example.shoppos.sale.DiscountType;
import com.example.shoppos.sale.PaymentMethod;
import com.example.shoppos.sale.Sale;
import com.example.shoppos.sale.SaleReturnForm;
import com.example.shoppos.sale.SaleReturnService;
import com.example.shoppos.sale.SaleService;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;

/** Uses its own database: other tests create products with stock and without movements. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:selfcheck;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@WithMockUser(roles = "ADMIN")
class SelfCheckTest {

    @Autowired
    private SelfCheckJob job;
    @Autowired
    private ProductService products;
    @Autowired
    private CategoryRepository categories;
    @Autowired
    private InventoryService inventory;
    @Autowired
    private SaleService sales;
    @Autowired
    private SaleReturnService returns;
    @Autowired
    private DayClosingService closings;
    @Autowired
    private UserRepository users;
    @Autowired
    private AuditRepository audit;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private MockMvc mvc;

    private User admin;
    private Category category;
    private Product tea;

    @BeforeEach
    void setUp() {
        admin = users.save(new User("check_admin", "x", "Check Admin", Role.ADMIN));
        category = categories.save(new Category("Check"));
        tea = product("Check Tea", 20);
    }

    private Product product(String name, int stock) {
        ProductForm form = new ProductForm();
        form.setName(name);
        form.setSku(name);
        form.setBarcode(name);
        form.setCategoryId(category.getId());
        form.setCostPrice(new BigDecimal("1.00"));
        form.setSellPrice(new BigDecimal("3.33"));
        form.setStockQuantity(stock);
        form.setLowStockThreshold(0);
        form.setActive(true);
        return products.create(form, admin);
    }

    private Sale sale(int quantity, DiscountType type, String discount) {
        Cart cart = new Cart();
        cart.getItems().put(tea.getId(), quantity);
        cart.setPaymentMethod(PaymentMethod.CARD);
        cart.setDiscountType(type);
        cart.setDiscountValue(new BigDecimal(discount));
        return sales.completeSale(cart, admin);
    }

    private void adjust(MovementType type, StockAdjustForm.Direction direction) {
        StockAdjustForm form = new StockAdjustForm();
        form.setProductId(tea.getId());
        form.setType(type);
        form.setDirection(direction);
        form.setQuantity(2);
        form.setNote("check");
        inventory.adjust(form, admin);
    }

    private void change(String sql, Object... values) {
        entityManager.flush();
        HistoryLock.without(jdbc, () -> assertThat(jdbc.update(sql, values)).isEqualTo(1));
        entityManager.clear();
    }

    private List<AuditEntry> alarms() {
        return audit.findAll().stream().filter(e -> e.getAction() == AuditAction.SELF_CHECK_FAILED).toList();
    }

    private String page(String url) throws Exception {
        return mvc.perform(get(url).with(user(new UserPrincipal(admin)))).andReturn().getResponse().getContentAsString();
    }

    @Test
    void runsAtTheStartOfTheApp() {
        assertThat(job.lastResult()).isNotNull();
        assertThat(job.lastResult().failed()).isFalse();
    }

    @Test
    void normalWorkGivesNoAlarm() throws Exception {
        product("Check Nothing", 0);
        sale(3, DiscountType.NONE, "0");
        sale(3, DiscountType.PERCENT, "33");
        sale(1, DiscountType.AMOUNT, "100");
        sales.voidSale(sale(2, DiscountType.AMOUNT, "1.11").getId(), admin, "wrong");
        Sale returned = sale(4, DiscountType.PERCENT, "10");
        SaleReturnForm.Line line = new SaleReturnForm.Line();
        line.setSaleItemId(returned.getItems().get(0).getId());
        line.setQuantity(2);
        line.setRestock(true);
        SaleReturnForm form = new SaleReturnForm();
        form.setVersion(returned.getVersion());
        form.setReason("back");
        form.setLines(List.of(line));
        returns.returnItems(returned.getId(), form, admin);
        adjust(MovementType.RECEIVE, null);
        adjust(MovementType.DAMAGE, null);
        adjust(MovementType.CORRECTION, StockAdjustForm.Direction.INCREASE);
        adjust(MovementType.CORRECTION, StockAdjustForm.Direction.DECREASE);
        closings.close(LocalDate.now(), BigDecimal.ZERO, BigDecimal.ZERO, admin);

        job.run();

        assertThat(job.lastResult().stock()).isEmpty();
        assertThat(job.lastResult().totals()).isEmpty();
        assertThat(job.lastResult().history()).isEmpty();
        assertThat(job.lastResult().days()).isEmpty();
        assertThat(job.lastResult().failed()).isFalse();
        assertThat(alarms()).isEmpty();
        assertThat(page("/admin/dashboard")).contains("</html>").doesNotContain("do not add up", "self-check");
    }

    @Test
    void changedStockAndTotalAreFoundAndShown() throws Exception {
        Sale sale = sale(3, DiscountType.AMOUNT, "0.99");
        Product untouched = product("Check Empty", 0);
        change("update products set stock_quantity = 8 where id = ?", tea.getId());
        change("update products set stock_quantity = 5 where id = ?", untouched.getId());
        change("update sales set subtotal = 7.99, total = 7.00 where id = ?", sale.getId());

        job.run();

        SelfCheckJob.Result result = job.lastResult();
        assertThat(result.stock()).extracting("productId", "stock", "movementSum").containsExactly(
                tuple(tea.getId(), 8L, 17L),
                tuple(untouched.getId(), 5L, 0L));
        assertThat(result.totals()).hasSize(1);
        assertThat(result.totals().get(0).getSaleId()).isEqualTo(sale.getId());
        assertThat(result.totals().get(0).getExpectedTotal()).isEqualByComparingTo("9.00");
        assertThat(alarms()).extracting(AuditEntry::getDetails).containsExactly("products=2 sales=1 history=0 days=0");
        assertThat(alarms()).extracting(AuditEntry::getTargetType).containsOnlyNulls();

        assertThat(page("/admin/dashboard")).contains("Some numbers do not add up", "stock 8, movements 17",
                "stock 5, movements 0", "Sale #" + sale.getId(), "total 7.00 EGP, lines minus discount 9.00 EGP",
                "movements: 2", "discount: 1", "</html>").doesNotContain("Only the first 10");
        assertThat(jdbc.queryForObject("select stock_quantity from products where id = ?", Integer.class, tea.getId()))
                .as("the check changes nothing").isEqualTo(8);
    }

    @Test
    void saleWithoutLinesIsFound() {
        Sale sale = sale(1, DiscountType.NONE, "0");
        change("delete from sale_items where sale_id = ?", sale.getId());
        job.run();
        assertThat(job.lastResult().totals()).extracting("saleId").containsExactly(sale.getId());
    }

    @Test
    void deletedSaleIsFoundInTheStockHistory() throws Exception {
        Sale sale = sale(3, DiscountType.NONE, "0");
        change("delete from sale_items where sale_id = ?", sale.getId());
        change("delete from sales where id = ?", sale.getId());

        job.run();

        assertThat(job.lastResult().history()).extracting("reference", "productId", "inSales", "inHistory")
                .containsExactly(tuple("SALE #" + sale.getId(), tea.getId(), 0L, 3L));
        assertThat(alarms()).extracting(AuditEntry::getDetails).containsExactly("products=0 sales=0 history=1 days=0");
        assertThat(page("/admin/dashboard")).contains("stock history: 1",
                "SALE #" + sale.getId() + ", sales 0, stock history 3", "</html>");
    }

    @Test
    void changedQuantityAndVoidWithoutStockAreFound() {
        Sale changed = sale(3, DiscountType.NONE, "0");
        Sale voided = sale(2, DiscountType.NONE, "0");
        change("update sale_items set quantity = 1, line_total = unit_price where sale_id = ?", changed.getId());
        change("update sales set status = 'VOIDED', voided_at = created_at, voided_by_id = cashier_id where id = ?", voided.getId());

        job.run();

        assertThat(job.lastResult().history()).extracting("reference", "inSales", "inHistory").containsExactlyInAnyOrder(
                tuple("SALE #" + changed.getId(), 1L, 3L), tuple("VOID #" + voided.getId(), 2L, 0L));
    }

    @Test
    void dayIsSavedWithItsOwnDate() {
        closings.close(LocalDate.now(), BigDecimal.ZERO, BigDecimal.ZERO, admin);
        assertThat(jdbc.queryForObject("select cast(business_date as varchar(10)) from day_closings", String.class))
                .as("the date in the database, not shifted by the time zone of the computer").isEqualTo(LocalDate.now().toString());
    }

    @Test
    void loweredPriceOnAClosedDayIsFound() throws Exception {
        Sale sale = sale(3, DiscountType.NONE, "0");
        closings.close(LocalDate.now(), BigDecimal.ZERO, BigDecimal.ZERO, admin);
        change("update sale_items set unit_price = 1, line_total = 3 where sale_id = ?", sale.getId());
        change("update sales set subtotal = 3, total = 3 where id = ?", sale.getId());

        job.run();

        assertThat(job.lastResult().days()).containsExactly(LocalDate.now());
        assertThat(page("/admin/dashboard")).contains("Closed days that changed after the closing: 1",
                "/admin/reports/closing?date=" + LocalDate.now(), "</html>");
    }

    @Test
    void dashboardShowsOnlyTheFirstTen() throws Exception {
        for (int i = 0; i < 11; i++) {
            change("update products set stock_quantity = 777 where id = ?", product("Check Many " + i, 0).getId());
        }
        job.run();
        String page = page("/admin/dashboard");
        assertThat(page.split("stock 777, movements 0", -1)).hasSize(11);
        assertThat(page).contains("movements: 11", "Only the first 10 are shown.");
    }

    @Test
    void saleOfAClosedDayCannotBeVoidedButCanBeReturned() throws Exception {
        Sale sale = sale(3, DiscountType.NONE, "0");
        change("update sales set created_at = ? where id = ?",
                Timestamp.valueOf(LocalDate.now().minusDays(1).atTime(12, 0)), sale.getId());
        String url = "/sales/" + sale.getId();
        SecurityContext signedIn = SecurityContextHolder.getContext();
        assertThat(page(url)).as("day still open").contains("Void sale").doesNotContain("so it cannot be voided");

        // A page request signs the test user out again.
        SecurityContextHolder.setContext(signedIn);
        closings.close(LocalDate.now().minusDays(1), BigDecimal.ZERO, BigDecimal.ZERO, admin);
        assertThat(page(url)).contains("so it cannot be voided", url + "/return", "</html>").doesNotContain("Void sale");

        // A direct request, without the page.
        mvc.perform(post(url + "/void").param("reason", "wrong").with(csrf()).with(user(new UserPrincipal(admin))))
                .andExpect(flash().attribute("toastError",
                        "The day of this sale is already closed. Use Return items instead."));
        SecurityContextHolder.setContext(signedIn);
        entityManager.flush();
        entityManager.clear();
        assertThat(sales.get(sale.getId()).isVoided()).isFalse();
        assertThat(jdbc.queryForObject("select stock_quantity from products where id = ?", Integer.class, tea.getId()))
                .isEqualTo(17);
        assertThat(returns.checkEligibility(sales.get(sale.getId()))).isNull();
    }

    @Test
    void anotherClosedDayDoesNotMatter() {
        Sale sale = sale(1, DiscountType.NONE, "0");
        closings.close(LocalDate.now().minusDays(1), BigDecimal.ZERO, BigDecimal.ZERO, admin);
        assertThat(sales.voidSale(sale.getId(), admin, "wrong").isVoided()).isTrue();
    }
}
