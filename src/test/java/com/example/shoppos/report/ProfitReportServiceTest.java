package com.example.shoppos.report;

import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
import com.example.shoppos.sale.Cart;
import com.example.shoppos.sale.DiscountType;
import com.example.shoppos.sale.PaymentMethod;
import com.example.shoppos.sale.Sale;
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
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
@Transactional
@WithMockUser(roles = "ADMIN")
class ProfitReportServiceTest {

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        @Primary
        Clock testClock() {
            return Clock.fixed(Instant.parse("2026-05-15T10:00:00Z"), ZoneId.of("Africa/Cairo"));
        }
    }

    @Autowired
    private Clock clock;

    @Autowired
    private ProfitReportService profitReportService;

    @Autowired
    private SaleService saleService;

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

    @BeforeEach
    void setUp() {
        category = categories.save(new Category("Report Cat " + SEQ.incrementAndGet()));
        cashier = users.save(new User("rep_cashier_" + SEQ.incrementAndGet(),
                passwordEncoder.encode("x"), "Report Cashier", Role.CASHIER));
        admin = users.save(new User("rep_admin_" + SEQ.incrementAndGet(),
                passwordEncoder.encode("x"), "Report Admin", Role.ADMIN));
    }

    private Product product(String name, String cost, String sell, int stock) {
        int n = SEQ.incrementAndGet();
        return products.save(new Product(name, "REP-SKU-" + n, "REP-BC-" + n, category,
                new BigDecimal(cost), new BigDecimal(sell), stock, 5, true));
    }

    private Sale completeSale(Product p1, int qty1, Product p2, int qty2, DiscountType discountType, BigDecimal discountValue) {
        Cart cart = new Cart();
        if (p1 != null) {
            cart.getItems().put(p1.getId(), qty1);
        }
        if (p2 != null) {
            cart.getItems().put(p2.getId(), qty2);
        }
        cart.setDiscountType(discountType);
        cart.setDiscountValue(discountValue);
        cart.setPaymentMethod(PaymentMethod.CASH);
        cart.setCashTendered(new BigDecimal("1000.00"));
        return saleService.completeSale(cart, cashier);
    }

    @Test
    void computesRevenueCostProfitAndMarginForSingleSale() {
        Product p1 = product("Widget A", "6.00", "10.00", 20);
        Product p2 = product("Widget B", "2.00", "5.00", 20);

        completeSale(p1, 2, p2, 1, DiscountType.NONE, BigDecimal.ZERO);

        LocalDate today = LocalDate.now(clock);
        ProfitReportService.ProfitReport report = profitReportService.report(today, today);

        assertFalse(report.dateRangeInvalid());
        assertEquals(1L, report.saleCount());
        assertEquals(new BigDecimal("25.00"), report.revenue());
        assertEquals(new BigDecimal("0.00"), report.discountsGiven());
        assertEquals(new BigDecimal("14.00"), report.costOfGoods());
        assertEquals(new BigDecimal("11.00"), report.grossProfit());
        assertEquals(new BigDecimal("44.0"), report.marginPercent());
    }

    @Test
    void appliesPercentDiscountToTotalsWhileKeepingProductSalesBeforeDiscount() {
        Product p1 = product("Widget A", "6.00", "10.00", 20);
        Product p2 = product("Widget B", "2.00", "5.00", 20);

        completeSale(p1, 2, p2, 1, DiscountType.PERCENT, new BigDecimal("10"));

        LocalDate today = LocalDate.now(clock);
        ProfitReportService.ProfitReport report = profitReportService.report(today, today);

        assertEquals(new BigDecimal("22.50"), report.revenue());
        assertEquals(new BigDecimal("2.50"), report.discountsGiven());
        assertEquals(new BigDecimal("14.00"), report.costOfGoods());
        assertEquals(new BigDecimal("8.50"), report.grossProfit());
        assertEquals(new BigDecimal("37.8"), report.marginPercent());

        assertEquals(2, report.products().size());
        assertEquals("Widget A", report.products().get(0).productName());
        assertEquals(new BigDecimal("20.00"), report.products().get(0).sales());
        assertEquals("Widget B", report.products().get(1).productName());
        assertEquals(new BigDecimal("5.00"), report.products().get(1).sales());
    }

    @Test
    void excludesVoidedSalesFromAllFigures() {
        Product p1 = product("Widget A", "6.00", "10.00", 20);
        Sale completed = completeSale(p1, 1, null, 0, DiscountType.NONE, BigDecimal.ZERO);
        Sale voided = completeSale(p1, 2, null, 0, DiscountType.NONE, BigDecimal.ZERO);
        saleService.voidSale(voided.getId(), admin, "Wrong item");

        LocalDate today = LocalDate.now(clock);
        ProfitReportService.ProfitReport report = profitReportService.report(today, today);

        assertEquals(1L, report.saleCount());
        assertEquals(completed.getTotal(), report.revenue());
        assertEquals(new BigDecimal("6.00"), report.costOfGoods());
        assertEquals(new BigDecimal("4.00"), report.grossProfit());
        assertEquals(1, report.products().size());
        assertEquals(1L, report.products().get(0).quantitySold());
    }

    @Test
    void respectsWholeDayRangeBoundaries() {
        Product p1 = product("Boundary Item", "3.00", "10.00", 20);
        Sale beforeFrom = completeSale(p1, 1, null, 0, DiscountType.NONE, BigDecimal.ZERO);
        Sale atEndOfTo = completeSale(p1, 2, null, 0, DiscountType.NONE, BigDecimal.ZERO);
        entityManager.flush();

        LocalDate from = LocalDate.of(2026, 4, 10);
        LocalDate to = LocalDate.of(2026, 4, 12);

        jdbcTemplate.update("UPDATE sales SET created_at = ? WHERE id = ?",
                Timestamp.valueOf(LocalDateTime.of(2026, 4, 9, 23, 59)), beforeFrom.getId());
        jdbcTemplate.update("UPDATE sales SET created_at = ? WHERE id = ?",
                Timestamp.valueOf(LocalDateTime.of(2026, 4, 12, 23, 59)), atEndOfTo.getId());
        entityManager.clear();

        ProfitReportService.ProfitReport report = profitReportService.report(from, to);

        assertEquals(1L, report.saleCount());
        assertEquals(new BigDecimal("20.00"), report.revenue());
        assertEquals(new BigDecimal("6.00"), report.costOfGoods());
    }

    @Test
    void flagsUnknownCostLinesAndExcludesThemFromCost() {
        Product p1 = product("Legacy Item", "4.00", "10.00", 20);
        Sale sale = completeSale(p1, 2, null, 0, DiscountType.NONE, BigDecimal.ZERO);
        entityManager.flush();

        jdbcTemplate.update("UPDATE sale_items SET unit_cost = NULL WHERE sale_id = ?", sale.getId());
        entityManager.clear();

        LocalDate today = LocalDate.now(clock);
        ProfitReportService.ProfitReport report = profitReportService.report(today, today);

        assertEquals(new BigDecimal("20.00"), report.revenue());
        assertEquals(new BigDecimal("0.00"), report.costOfGoods());
        assertEquals(new BigDecimal("20.00"), report.grossProfit());
        assertEquals(1L, report.unknownCostLines());
        assertEquals(1, report.products().size());
        assertTrue(report.products().get(0).partlyUnknownCost());
    }

    @Test
    void returnsZerosAndNullMarginWhenNoSalesInPeriod() {
        ProfitReportService.ProfitReport report = profitReportService.report(
                LocalDate.of(2020, 1, 1), LocalDate.of(2020, 1, 31));

        assertFalse(report.dateRangeInvalid());
        assertEquals(0L, report.saleCount());
        assertEquals(new BigDecimal("0.00"), report.revenue());
        assertEquals(new BigDecimal("0.00"), report.discountsGiven());
        assertEquals(new BigDecimal("0.00"), report.costOfGoods());
        assertEquals(new BigDecimal("0.00"), report.grossProfit());
        assertNull(report.marginPercent());
        assertEquals(0L, report.unknownCostLines());
        assertTrue(report.products().isEmpty());
    }

    @Test
    void defaultsToFirstOfMonthThroughTodayFromFixedClock() {
        ProfitReportService.ProfitReport report = profitReportService.report(null, null);

        assertEquals(LocalDate.of(2026, 5, 1), report.from());
        assertEquals(LocalDate.of(2026, 5, 15), report.to());
    }
}
