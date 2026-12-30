package com.example.shoppos.report;

import com.example.shoppos.day.DayClosingRepository;
import com.example.shoppos.day.DayClosing;
import com.example.shoppos.common.web.BusinessRuleException;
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
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
@Transactional
@WithMockUser(roles = "ADMIN")
class DayClosingServiceTest {

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        @Primary
        Clock testClock() {
            return Clock.fixed(Instant.parse("2026-05-15T10:00:00Z"), ZoneId.of("Africa/Cairo"));
        }
    }

    @Autowired
    private DayClosingService dayClosingService;

    @Autowired
    private DayClosingRepository dayClosings;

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
        category = categories.save(new Category("Closing Cat " + SEQ.incrementAndGet()));
        cashier = users.save(new User("close_cashier_" + SEQ.incrementAndGet(),
                passwordEncoder.encode("x"), "Closing Cashier", Role.CASHIER));
        admin = users.save(new User("close_admin_" + SEQ.incrementAndGet(),
                passwordEncoder.encode("x"), "Closing Admin", Role.ADMIN));
    }

    private Product product(String name, String sell, int stock) {
        int n = SEQ.incrementAndGet();
        return products.save(new Product(name, "CLS-SKU-" + n, "CLS-BC-" + n, category,
                new BigDecimal("5.00"), new BigDecimal(sell), stock, 5, true));
    }

    private Sale completeSale(Product p, int qty, PaymentMethod method, User seller) {
        return completeSale(p, qty, method, seller, DiscountType.NONE, BigDecimal.ZERO, new BigDecimal("1000.00"));
    }

    private Sale completeSale(Product p, int qty, PaymentMethod method, User seller,
                              DiscountType discountType, BigDecimal discountValue, BigDecimal cashTendered) {
        Cart cart = new Cart();
        cart.getItems().put(p.getId(), qty);
        cart.setDiscountType(discountType);
        cart.setDiscountValue(discountValue);
        cart.setPaymentMethod(method);
        if (method == PaymentMethod.CASH) {
            cart.setCashTendered(cashTendered);
        }
        return saleService.completeSale(cart, seller);
    }

    private void setTimestamps(Long saleId, LocalDateTime createdAt, LocalDateTime voidedAt) {
        entityManager.flush();
        jdbcTemplate.update("UPDATE sales SET created_at = ? WHERE id = ?",
                Timestamp.valueOf(createdAt), saleId);
        if (voidedAt != null) {
            jdbcTemplate.update("UPDATE sales SET voided_at = ? WHERE id = ?",
                    Timestamp.valueOf(voidedAt), saleId);
        }
        entityManager.clear();
    }

    private void setupMainScenario(Product p) {
        Sale a = completeSale(p, 2, PaymentMethod.CASH, cashier); // 20.00
        Sale b = completeSale(p, 3, PaymentMethod.CARD, cashier); // 30.00
        Sale c = completeSale(p, 1, PaymentMethod.CASH, cashier); // 10.00
        Sale d = completeSale(p, 4, PaymentMethod.CASH, cashier); // 40.00

        saleService.voidSale(c.getId(), admin, "Customer return");
        saleService.voidSale(d.getId(), admin, "Wrong order");

        setTimestamps(a.getId(), LocalDateTime.of(2026, 5, 15, 9, 0), null);
        setTimestamps(b.getId(), LocalDateTime.of(2026, 5, 15, 11, 0), null);
        setTimestamps(c.getId(), LocalDateTime.of(2026, 5, 14, 16, 0), LocalDateTime.of(2026, 5, 15, 10, 0));
        setTimestamps(d.getId(), LocalDateTime.of(2026, 5, 15, 12, 0), LocalDateTime.of(2026, 5, 15, 13, 0));
    }

    @Test
    void fifteenMayAndFourteenMayLiveFiguresMatchMoneyRules() {
        Product p = product("Item", "10.00", 50);
        setupMainScenario(p);

        DayClosingService.DaySummary may15 = dayClosingService.day(LocalDate.of(2026, 5, 15));
        assertFalse(may15.future());
        assertNull(may15.closing());
        assertFalse(may15.changedAfterClosing());
        assertEquals(new BigDecimal("60.00"), may15.cashSales());
        assertEquals(new BigDecimal("50.00"), may15.cashRefunds());
        assertEquals(new BigDecimal("30.00"), may15.cardSales());
        assertEquals(new BigDecimal("0.00"), may15.cardRefunds());
        assertEquals(3L, may15.saleCount());
        assertEquals(2L, may15.voidCount());
        assertEquals(2, may15.voids().size());

        DayClosingService.DaySummary may14 = dayClosingService.day(LocalDate.of(2026, 5, 14));
        assertEquals(new BigDecimal("10.00"), may14.cashSales());
        assertEquals(new BigDecimal("0.00"), may14.cashRefunds());
        assertEquals(1L, may14.saleCount());
        assertEquals(0L, may14.voidCount());
    }

    @Test
    void closeFifteenMayPersistsExpectedAndDifferenceAndReloads() {
        Product p = product("Item", "10.00", 50);
        setupMainScenario(p);

        LocalDate may15 = LocalDate.of(2026, 5, 15);
        DayClosing saved = dayClosingService.close(may15, new BigDecimal("100.00"), new BigDecimal("108.50"), admin);
        entityManager.flush();
        entityManager.clear();

        DayClosing reloaded = dayClosings.findByBusinessDate(may15).orElseThrow();
        assertEquals(saved.getId(), reloaded.getId());
        assertEquals(new BigDecimal("110.00"), reloaded.getExpectedCash());
        assertEquals(new BigDecimal("-1.50"), reloaded.getCashDifference());
        assertEquals(admin.getId(), reloaded.getClosedBy().getId());
        assertEquals(LocalDateTime.of(2026, 5, 15, 13, 0), reloaded.getClosedAt());
    }

    @Test
    void closeComputesZeroAndPositiveDifference() {
        Product p = product("Item", "10.00", 50);
        setupMainScenario(p);

        DayClosing exact = dayClosingService.close(LocalDate.of(2026, 5, 15),
                new BigDecimal("100.00"), new BigDecimal("110.00"), admin);
        assertEquals(new BigDecimal("0.00"), exact.getCashDifference());

        DayClosing over = dayClosingService.close(LocalDate.of(2026, 5, 14),
                new BigDecimal("0.00"), new BigDecimal("11.00"), admin);
        assertEquals(new BigDecimal("10.00"), over.getExpectedCash());
        assertEquals(new BigDecimal("1.00"), over.getCashDifference());
    }

    @Test
    void usesSaleTotalNotCashTenderedAndAppliesDiscount() {
        Product p = product("Item", "10.00", 50);
        Sale overTendered = completeSale(p, 1, PaymentMethod.CASH, cashier,
                DiscountType.NONE, BigDecimal.ZERO, new BigDecimal("50.00"));
        Sale discounted = completeSale(p, 2, PaymentMethod.CASH, cashier,
                DiscountType.PERCENT, new BigDecimal("10"), new BigDecimal("20.00"));

        setTimestamps(overTendered.getId(), LocalDateTime.of(2026, 5, 15, 9, 0), null);
        setTimestamps(discounted.getId(), LocalDateTime.of(2026, 5, 15, 10, 0), null);

        DayClosingService.DaySummary may15 = dayClosingService.day(LocalDate.of(2026, 5, 15));
        assertEquals(new BigDecimal("28.00"), may15.cashSales());
    }

    @Test
    void voidedCardSaleAffectsCardRefundsNotExpectedCash() {
        Product p = product("Item", "10.00", 50);
        Sale cardSale = completeSale(p, 2, PaymentMethod.CARD, cashier);
        saleService.voidSale(cardSale.getId(), admin, "Card refund");
        setTimestamps(cardSale.getId(), LocalDateTime.of(2026, 5, 15, 9, 0), LocalDateTime.of(2026, 5, 15, 10, 0));

        DayClosing closing = dayClosingService.close(LocalDate.of(2026, 5, 15),
                new BigDecimal("50.00"), new BigDecimal("50.00"), admin);
        assertEquals(new BigDecimal("20.00"), closing.getCardSales());
        assertEquals(new BigDecimal("20.00"), closing.getCardRefunds());
        assertEquals(new BigDecimal("50.00"), closing.getExpectedCash());
        assertEquals(new BigDecimal("0.00"), closing.getCashDifference());
    }

    @Test
    void onlyARefundAllowsNegativeExpectedCash() {
        Product p = product("Item", "10.00", 50);
        Sale priorSale = completeSale(p, 1, PaymentMethod.CASH, cashier);
        saleService.voidSale(priorSale.getId(), admin, "Return");
        setTimestamps(priorSale.getId(), LocalDateTime.of(2026, 5, 14, 15, 0), LocalDateTime.of(2026, 5, 15, 11, 0));

        DayClosing closing = dayClosingService.close(LocalDate.of(2026, 5, 15),
                BigDecimal.ZERO, BigDecimal.ZERO, admin);
        assertEquals(new BigDecimal("-10.00"), closing.getExpectedCash());
        assertEquals(new BigDecimal("10.00"), closing.getCashDifference());
        assertNotNull(closing.getId());
    }

    @Test
    void respectsDayBoundariesForCreatedAtAndVoidedAt() {
        Product p = product("Item", "10.00", 50);
        Sale start = completeSale(p, 1, PaymentMethod.CASH, cashier);
        Sale end = completeSale(p, 2, PaymentMethod.CASH, cashier);
        Sale nextDay = completeSale(p, 4, PaymentMethod.CASH, cashier);

        saleService.voidSale(start.getId(), admin, "v1");
        saleService.voidSale(end.getId(), admin, "v2");
        saleService.voidSale(nextDay.getId(), admin, "v3");

        setTimestamps(start.getId(), LocalDateTime.of(2026, 5, 15, 0, 0, 0), LocalDateTime.of(2026, 5, 15, 0, 0, 0));
        setTimestamps(end.getId(), LocalDateTime.of(2026, 5, 15, 23, 59, 59), LocalDateTime.of(2026, 5, 15, 23, 59, 59));
        setTimestamps(nextDay.getId(), LocalDateTime.of(2026, 5, 16, 0, 0, 0), LocalDateTime.of(2026, 5, 16, 0, 0, 0));

        DayClosingService.DaySummary summary = dayClosingService.day(LocalDate.of(2026, 5, 15));
        assertEquals(2L, summary.saleCount());
        assertEquals(new BigDecimal("30.00"), summary.cashSales());
        assertEquals(2L, summary.voidCount());
        assertEquals(new BigDecimal("30.00"), summary.cashRefunds());
    }

    @Test
    void closingSameDayTwiceThrowsAndKeepsOriginalRow() {
        LocalDate may15 = LocalDate.of(2026, 5, 15);
        DayClosing first = dayClosingService.close(may15, new BigDecimal("50.00"), new BigDecimal("50.00"), admin);

        BusinessRuleException ex = assertThrows(BusinessRuleException.class,
                () -> dayClosingService.close(may15, new BigDecimal("99.00"), new BigDecimal("99.00"), admin));
        assertEquals("This day is already closed.", ex.getMessage());

        DayClosing reloaded = dayClosings.findByBusinessDate(may15).orElseThrow();
        assertEquals(first.getId(), reloaded.getId());
        assertEquals(new BigDecimal("50.00"), reloaded.getOpeningFloat());
    }

    @Test
    void futureDateRefusedAndPastDateAllowed() {
        LocalDate may16 = LocalDate.of(2026, 5, 16);
        BusinessRuleException ex = assertThrows(BusinessRuleException.class,
                () -> dayClosingService.close(may16, BigDecimal.ZERO, BigDecimal.ZERO, admin));
        assertEquals("You cannot close a day that has not started yet.", ex.getMessage());
        assertTrue(dayClosings.findByBusinessDate(may16).isEmpty());

        DayClosing may14 = dayClosingService.close(LocalDate.of(2026, 5, 14), BigDecimal.ZERO, BigDecimal.ZERO, admin);
        assertNotNull(may14.getId());
    }

    @Test
    void changedAfterClosingFlagDetectsLaterSalesWithoutAlteringSavedClosing() {
        Product p = product("Item", "10.00", 50);
        Sale s1 = completeSale(p, 1, PaymentMethod.CASH, cashier);
        setTimestamps(s1.getId(), LocalDateTime.of(2026, 5, 15, 9, 0), null);
        // Made before the closing, because the app refuses a sale afterwards. Only the database can still change the day.
        Sale s2 = completeSale(p, 2, PaymentMethod.CASH, cashier);
        setTimestamps(s2.getId(), LocalDateTime.of(2026, 5, 14, 18, 0), null);

        LocalDate may15 = LocalDate.of(2026, 5, 15);
        dayClosingService.close(may15, BigDecimal.ZERO, new BigDecimal("10.00"), admin);

        DayClosingService.DaySummary beforeExtra = dayClosingService.day(may15);
        assertFalse(beforeExtra.changedAfterClosing());

        setTimestamps(s2.getId(), LocalDateTime.of(2026, 5, 15, 18, 0), null);

        DayClosingService.DaySummary afterExtra = dayClosingService.day(may15);
        assertTrue(afterExtra.changedAfterClosing());
        assertEquals(new BigDecimal("10.00"), afterExtra.closing().getCashSales());
        assertEquals(1L, afterExtra.closing().getSaleCount());
    }

    @Test
    void perCashierRowsAggregateCountsCashAndCard() {
        User cashier2 = users.save(new User("close_cashier2_" + SEQ.incrementAndGet(),
                passwordEncoder.encode("x"), "Another Cashier", Role.CASHIER));
        Product p = product("Item", "10.00", 50);

        Sale s1 = completeSale(p, 1, PaymentMethod.CASH, cashier);
        Sale s2 = completeSale(p, 2, PaymentMethod.CARD, cashier);
        Sale s3 = completeSale(p, 3, PaymentMethod.CASH, cashier2);

        setTimestamps(s1.getId(), LocalDateTime.of(2026, 5, 15, 9, 0), null);
        setTimestamps(s2.getId(), LocalDateTime.of(2026, 5, 15, 10, 0), null);
        setTimestamps(s3.getId(), LocalDateTime.of(2026, 5, 15, 11, 0), null);

        DayClosingService.DaySummary summary = dayClosingService.day(LocalDate.of(2026, 5, 15));
        assertEquals(2, summary.cashiers().size());

        DayClosingService.CashierRow row0 = summary.cashiers().get(0);
        assertEquals("Another Cashier", row0.displayName());
        assertEquals(1L, row0.saleCount());
        assertEquals(new BigDecimal("30.00"), row0.cashTotal());
        assertEquals(new BigDecimal("0.00"), row0.cardTotal());

        DayClosingService.CashierRow row1 = summary.cashiers().get(1);
        assertEquals("Closing Cashier", row1.displayName());
        assertEquals(2L, row1.saleCount());
        assertEquals(new BigDecimal("10.00"), row1.cashTotal());
        assertEquals(new BigDecimal("20.00"), row1.cardTotal());
    }

    @Test
    void cashierCallingCloseThrowsAccessDenied() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(cashier.getUsername(), "x",
                        List.of(new SimpleGrantedAuthority("ROLE_CASHIER"))));

        assertThrows(AccessDeniedException.class,
                () -> dayClosingService.close(LocalDate.of(2026, 5, 15), BigDecimal.ZERO, BigDecimal.ZERO, cashier));
    }

    @Test
    void emptyDayHasZerosAndCanBeClosed() {
        DayClosingService.DaySummary summary = dayClosingService.day(LocalDate.of(2026, 5, 10));
        assertEquals(0L, summary.saleCount());
        assertEquals(0L, summary.voidCount());
        assertEquals(new BigDecimal("0.00"), summary.cashSales());
        assertEquals(new BigDecimal("0.00"), summary.cashRefunds());
        assertEquals(new BigDecimal("0.00"), summary.cardSales());
        assertEquals(new BigDecimal("0.00"), summary.cardRefunds());

        DayClosing closed = dayClosingService.close(LocalDate.of(2026, 5, 10), BigDecimal.ZERO, BigDecimal.ZERO, admin);
        assertNotNull(closed.getId());
        assertEquals(new BigDecimal("0.00"), closed.getExpectedCash());
        assertEquals(new BigDecimal("0.00"), closed.getCashDifference());
    }
}
