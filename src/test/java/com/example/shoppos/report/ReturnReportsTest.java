package com.example.shoppos.report;

import com.example.shoppos.common.web.BusinessRuleException;
import com.example.shoppos.day.DayClosing;
import com.example.shoppos.dashboard.DashboardService;
import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
import com.example.shoppos.sale.Cart;
import com.example.shoppos.sale.DiscountType;
import com.example.shoppos.sale.PaymentMethod;
import com.example.shoppos.sale.Sale;
import com.example.shoppos.sale.SaleReturn;
import com.example.shoppos.sale.SaleReturnForm;
import com.example.shoppos.sale.SaleReturnService;
import com.example.shoppos.sale.SaleService;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
@Transactional
@WithMockUser(roles = "ADMIN")
class ReturnReportsTest {

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        @Primary
        Clock testClock() {
            // Fixed "today" = 2026-12-05 in Africa/Cairo
            return Clock.fixed(Instant.parse("2026-12-05T10:00:00Z"), ZoneId.of("Africa/Cairo"));
        }
    }

    @Autowired
    private ProfitReportService profitReportService;

    @Autowired
    private DayClosingService dayClosingService;

    @Autowired
    private DashboardService dashboardService;

    @Autowired
    private SaleService saleService;

    @Autowired
    private SaleReturnService saleReturnService;

    @Autowired
    private ProductRepository products;

    @Autowired
    private CategoryRepository categories;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    private static final AtomicInteger SEQ = new AtomicInteger();

    private Category category;
    private User cashier;
    private User admin;
    private Product tea;
    private Product cup;
    private Sale sale;

    @BeforeEach
    void setUp() {
        category = categories.save(new Category("RepRet Cat " + SEQ.incrementAndGet()));
        cashier = users.save(new User("repret_c_" + SEQ.incrementAndGet(),
                passwordEncoder.encode("x"), "Report Cashier", Role.CASHIER));
        admin = users.save(new User("repret_a_" + SEQ.incrementAndGet(),
                passwordEncoder.encode("x"), "Report Admin", Role.ADMIN));
        int n1 = SEQ.incrementAndGet();
        tea = products.save(new Product("Tea", "RR-TEA-" + n1, "RR-BC-T-" + n1, category,
                new BigDecimal("6.00"), new BigDecimal("10.00"), 10, 5, true));
        int n2 = SEQ.incrementAndGet();
        cup = products.save(new Product("Cup", "RR-CUP-" + n2, "RR-BC-C-" + n2, category,
                new BigDecimal("2.00"), new BigDecimal("5.00"), 10, 5, true));

        Cart cart = new Cart();
        cart.getItems().put(tea.getId(), 3);
        cart.getItems().put(cup.getId(), 2);
        cart.setDiscountType(DiscountType.AMOUNT);
        cart.setDiscountValue(new BigDecimal("4.00"));
        cart.setPaymentMethod(PaymentMethod.CASH);
        cart.setCashTendered(new BigDecimal("40.00"));
        sale = saleService.completeSale(cart, cashier);

        entityManager.flush();
        jdbcTemplate.update("UPDATE sales SET created_at = ? WHERE id = ?",
                Timestamp.valueOf(LocalDateTime.of(2026, 12, 1, 10, 0)), sale.getId());
        entityManager.clear();

        Sale reloaded = saleService.get(sale.getId());
        Long teaItemId = reloaded.getItems().stream()
                .filter(i -> i.getProductId().equals(tea.getId())).findFirst().orElseThrow().getId();
        Long cupItemId = reloaded.getItems().stream()
                .filter(i -> i.getProductId().equals(cup.getId())).findFirst().orElseThrow().getId();

        SaleReturnForm form = new SaleReturnForm();
        form.setVersion(reloaded.getVersion());
        form.setReason("1 tea restocked, 1 cup damaged");
        SaleReturnForm.Line l1 = new SaleReturnForm.Line();
        l1.setSaleItemId(teaItemId);
        l1.setQuantity(1);
        l1.setRestock(true);
        SaleReturnForm.Line l2 = new SaleReturnForm.Line();
        l2.setSaleItemId(cupItemId);
        l2.setQuantity(1);
        l2.setRestock(false);
        form.setLines(List.of(l1, l2));

        SaleReturn ret = saleReturnService.returnItems(reloaded.getId(), form, admin);
        assertEquals(new BigDecimal("13.50"), ret.getRefundAmount());
        entityManager.flush();
        entityManager.clear();
    }

    private ProfitReportService.ProductProfit findProduct(ProfitReportService.ProfitReport report, Long productId) {
        return report.products().stream()
                .filter(p -> productId.equals(p.productId()))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void profitReportMatchesMainExampleAcrossAllThreeRanges() {
        // 1-31 Dec
        var fullMonth = profitReportService.report(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31));
        assertEquals(1L, fullMonth.saleCount());
        assertEquals(new BigDecimal("22.50"), fullMonth.revenue());
        assertEquals(new BigDecimal("13.50"), fullMonth.refunds());
        assertEquals(new BigDecimal("2.50"), fullMonth.discountsGiven());
        assertEquals(new BigDecimal("16.00"), fullMonth.costOfGoods());
        assertEquals(new BigDecimal("6.50"), fullMonth.grossProfit());
        assertEquals(new BigDecimal("28.9"), fullMonth.marginPercent());
        var teaFull = findProduct(fullMonth, tea.getId());
        assertEquals(2L, teaFull.quantitySold());
        assertEquals(new BigDecimal("20.00"), teaFull.sales());
        assertEquals(new BigDecimal("12.00"), teaFull.cost());
        assertEquals(new BigDecimal("8.00"), teaFull.profit());
        var cupFull = findProduct(fullMonth, cup.getId());
        assertEquals(1L, cupFull.quantitySold());
        assertEquals(new BigDecimal("5.00"), cupFull.sales());
        assertEquals(new BigDecimal("4.00"), cupFull.cost());
        assertEquals(new BigDecimal("1.00"), cupFull.profit());

        // 1 Dec only
        var dec1 = profitReportService.report(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 1));
        assertEquals(1L, dec1.saleCount());
        assertEquals(new BigDecimal("36.00"), dec1.revenue());
        assertEquals(new BigDecimal("0.00"), dec1.refunds());
        assertEquals(new BigDecimal("4.00"), dec1.discountsGiven());
        assertEquals(new BigDecimal("22.00"), dec1.costOfGoods());
        assertEquals(new BigDecimal("14.00"), dec1.grossProfit());
        assertEquals(new BigDecimal("38.9"), dec1.marginPercent());
        var teaDec1 = findProduct(dec1, tea.getId());
        assertEquals(3L, teaDec1.quantitySold());
        assertEquals(new BigDecimal("30.00"), teaDec1.sales());
        assertEquals(new BigDecimal("18.00"), teaDec1.cost());
        assertEquals(new BigDecimal("12.00"), teaDec1.profit());
        var cupDec1 = findProduct(dec1, cup.getId());
        assertEquals(2L, cupDec1.quantitySold());
        assertEquals(new BigDecimal("10.00"), cupDec1.sales());
        assertEquals(new BigDecimal("4.00"), cupDec1.cost());
        assertEquals(new BigDecimal("6.00"), cupDec1.profit());

        // 5 Dec only
        var dec5 = profitReportService.report(LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 5));
        assertEquals(0L, dec5.saleCount());
        assertEquals(new BigDecimal("-13.50"), dec5.revenue());
        assertEquals(new BigDecimal("13.50"), dec5.refunds());
        assertEquals(new BigDecimal("-1.50"), dec5.discountsGiven());
        assertEquals(new BigDecimal("-6.00"), dec5.costOfGoods());
        assertEquals(new BigDecimal("-7.50"), dec5.grossProfit());
        assertNull(dec5.marginPercent());
        var teaDec5 = findProduct(dec5, tea.getId());
        assertEquals(-1L, teaDec5.quantitySold());
        assertEquals(new BigDecimal("-10.00"), teaDec5.sales());
        assertEquals(new BigDecimal("-6.00"), teaDec5.cost());
        assertEquals(new BigDecimal("-4.00"), teaDec5.profit());
        var cupDec5 = findProduct(dec5, cup.getId());
        assertEquals(-1L, cupDec5.quantitySold());
        assertEquals(new BigDecimal("-5.00"), cupDec5.sales());
        assertEquals(new BigDecimal("0.00"), cupDec5.cost());
        assertEquals(new BigDecimal("-5.00"), cupDec5.profit());
    }

    @Test
    void dayClosingAndDashboardReflectReturnOnReturnDay() {
        DayClosingService.DaySummary dec1 = dayClosingService.day(LocalDate.of(2026, 12, 1));
        assertEquals(new BigDecimal("36.00"), dec1.cashSales());
        assertEquals(new BigDecimal("0.00"), dec1.cashRefunds());

        DayClosingService.DaySummary dec5 = dayClosingService.day(LocalDate.of(2026, 12, 5));
        assertEquals(new BigDecimal("13.50"), dec5.cashRefunds());
        assertEquals(new BigDecimal("0.00"), dec5.cardRefunds());
        assertEquals(1, dec5.returns().size());

        DayClosing closing = dayClosingService.close(LocalDate.of(2026, 12, 5),
                new BigDecimal("100.00"), new BigDecimal("86.50"), admin);
        assertEquals(new BigDecimal("86.50"), closing.getExpectedCash());
        assertEquals(new BigDecimal("0.00"), closing.getCashDifference());
        assertFalse(dayClosingService.day(LocalDate.of(2026, 12, 5)).changedAfterClosing());

        // Another return on the closed day is refused, so the saved report stays right.
        Sale reloaded = saleService.get(sale.getId());
        Long teaItemId = reloaded.getItems().stream()
                .filter(i -> i.getProductId().equals(tea.getId())).findFirst().orElseThrow().getId();
        SaleReturnForm form = new SaleReturnForm();
        form.setVersion(reloaded.getVersion());
        form.setReason("Returned after close");
        SaleReturnForm.Line line = new SaleReturnForm.Line();
        line.setSaleItemId(teaItemId);
        line.setQuantity(1);
        line.setRestock(true);
        form.setLines(List.of(line));
        assertThrows(BusinessRuleException.class,
                () -> saleReturnService.returnItems(reloaded.getId(), form, admin));
        entityManager.flush();
        entityManager.clear();

        assertFalse(dayClosingService.day(LocalDate.of(2026, 12, 5)).changedAfterClosing());
    }

    @Test
    void dashboardTodayRevenueSubtractsTodaysRefunds() {
        DashboardService.DashboardStats stats = dashboardService.stats();
        assertEquals(new BigDecimal("-13.50"), stats.todayRevenue());
        assertEquals(0L, stats.todayTransactions());
    }
}
