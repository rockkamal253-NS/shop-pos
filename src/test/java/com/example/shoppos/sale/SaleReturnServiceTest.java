package com.example.shoppos.sale;

import com.example.shoppos.audit.AuditAction;
import com.example.shoppos.audit.AuditRepository;
import com.example.shoppos.common.web.BusinessRuleException;
import com.example.shoppos.inventory.MovementType;
import com.example.shoppos.inventory.StockMovementRepository;
import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
@Transactional
@WithMockUser(roles = "ADMIN")
class SaleReturnServiceTest {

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
    private SaleReturnService saleReturnService;

    @Autowired
    private SaleReturnRepository saleReturns;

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
    private StockMovementRepository movements;

    @Autowired
    private AuditRepository auditLogs;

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
        category = categories.save(new Category("Returns Cat " + SEQ.incrementAndGet()));
        cashier = users.save(new User("ret_cashier_" + SEQ.incrementAndGet(),
                passwordEncoder.encode("x"), "Returns Cashier", Role.CASHIER));
        admin = users.save(new User("ret_admin_" + SEQ.incrementAndGet(),
                passwordEncoder.encode("x"), "Returns Admin", Role.ADMIN));
    }

    private Product product(String name, String cost, String sell, int stock) {
        int n = SEQ.incrementAndGet();
        return products.save(new Product(name, "RET-SKU-" + n, "RET-BC-" + n, category,
                new BigDecimal(cost), new BigDecimal(sell), stock, 5, true));
    }

    private void setSaleCreatedAt(Long saleId, LocalDateTime createdAt) {
        entityManager.flush();
        jdbcTemplate.update("UPDATE sales SET created_at = ? WHERE id = ?",
                Timestamp.valueOf(createdAt), saleId);
        entityManager.clear();
    }

    private Sale completeCashSale(Product p, int qty, DiscountType discountType, String discountValue) {
        Cart cart = new Cart();
        cart.getItems().put(p.getId(), qty);
        cart.setDiscountType(discountType);
        cart.setDiscountValue(new BigDecimal(discountValue));
        cart.setPaymentMethod(PaymentMethod.CASH);
        cart.setCashTendered(new BigDecimal("1000.00"));
        return saleService.completeSale(cart, admin);
    }

    private SaleReturnForm form(Sale sale, String reason, SaleReturnForm.Line... lines) {
        SaleReturnForm form = new SaleReturnForm();
        form.setVersion(sale.getVersion());
        form.setReason(reason);
        form.setLines(List.of(lines));
        return form;
    }

    private SaleReturnForm.Line line(Long saleItemId, Integer quantity, boolean restock) {
        SaleReturnForm.Line line = new SaleReturnForm.Line();
        line.setSaleItemId(saleItemId);
        line.setQuantity(quantity);
        line.setRestock(restock);
        return line;
    }

    @Test
    void threeEqualUnitsWithDiscountRefund333Then334Then333() {
        Product p = product("Pen", "2.00", "5.00", 10);
        Sale sale = completeCashSale(p, 3, DiscountType.AMOUNT, "5.00");
        Long itemId = sale.getItems().get(0).getId();

        SaleReturn r1 = saleReturnService.returnItems(sale.getId(),
                form(sale, "First", line(itemId, 1, true)), admin);
        entityManager.flush();
        entityManager.clear();
        Sale after1 = saleService.get(sale.getId());

        SaleReturn r2 = saleReturnService.returnItems(sale.getId(),
                form(after1, "Second", line(itemId, 1, true)), admin);
        entityManager.flush();
        entityManager.clear();
        Sale after2 = saleService.get(sale.getId());

        SaleReturn r3 = saleReturnService.returnItems(sale.getId(),
                form(after2, "Third", line(itemId, 1, true)), admin);

        assertEquals(new BigDecimal("3.33"), r1.getRefundAmount());
        assertEquals(new BigDecimal("3.34"), r2.getRefundAmount());
        assertEquals(new BigDecimal("3.33"), r3.getRefundAmount());
        assertEquals(new BigDecimal("10.00"),
                r1.getRefundAmount().add(r2.getRefundAmount()).add(r3.getRefundAmount()));
    }

    @Test
    void mainExampleRefunds1350RestocksOnlyTeaAndWritesMovementAndAudit() {
        Product tea = product("Tea", "6.00", "10.00", 10);
        Product cup = product("Cup", "2.00", "5.00", 10);

        Cart cart = new Cart();
        cart.getItems().put(tea.getId(), 3);
        cart.getItems().put(cup.getId(), 2);
        cart.setDiscountType(DiscountType.AMOUNT);
        cart.setDiscountValue(new BigDecimal("4.00"));
        cart.setPaymentMethod(PaymentMethod.CASH);
        cart.setCashTendered(new BigDecimal("40.00"));
        Sale sale = saleService.completeSale(cart, admin);
        setSaleCreatedAt(sale.getId(), LocalDateTime.of(2026, 12, 1, 10, 0));

        Sale reloaded = saleService.get(sale.getId());
        Long teaItemId = reloaded.getItems().stream()
                .filter(i -> i.getProductId().equals(tea.getId())).findFirst().orElseThrow().getId();
        Long cupItemId = reloaded.getItems().stream()
                .filter(i -> i.getProductId().equals(cup.getId())).findFirst().orElseThrow().getId();

        SaleReturn ret = saleReturnService.returnItems(reloaded.getId(),
                form(reloaded, "Customer returned tea and broken cup",
                        line(teaItemId, 1, true),
                        line(cupItemId, 1, false)),
                admin);

        assertEquals(new BigDecimal("15.00"), ret.getGrossAmount());
        assertEquals(new BigDecimal("13.50"), ret.getRefundAmount());

        Product teaAfter = products.findById(tea.getId()).orElseThrow();
        Product cupAfter = products.findById(cup.getId()).orElseThrow();
        assertEquals(8, teaAfter.getStockQuantity()); // 10 - 3 + 1
        assertEquals(8, cupAfter.getStockQuantity()); // 10 - 2

        long teaRestores = movements.findAll().stream()
                .filter(m -> m.getProduct().getId().equals(tea.getId()) && m.getType() == MovementType.RETURN_RESTORE)
                .count();
        long cupRestores = movements.findAll().stream()
                .filter(m -> m.getProduct().getId().equals(cup.getId()) && m.getType() == MovementType.RETURN_RESTORE)
                .count();
        assertEquals(1L, teaRestores);
        assertEquals(0L, cupRestores);

        long audits = auditLogs.findAll().stream()
                .filter(a -> a.getAction() == AuditAction.SALE_RETURNED && reloaded.getId().equals(a.getTargetId()))
                .count();
        assertEquals(1L, audits);
    }

    @Test
    void hundredPercentDiscountRefundsZero() {
        Product p = product("Sample", "2.00", "10.00", 5);
        Sale sale = completeCashSale(p, 2, DiscountType.PERCENT, "100");
        Long itemId = sale.getItems().get(0).getId();

        SaleReturn ret = saleReturnService.returnItems(sale.getId(),
                form(sale, "Free promo returned", line(itemId, 1, true)), admin);
        assertEquals(new BigDecimal("10.00"), ret.getGrossAmount());
        assertEquals(new BigDecimal("0.00"), ret.getRefundAmount());
    }

    @Test
    void returnWindowBoundaryDay14AcceptedAndDay15Refused() {
        Product p = product("Book", "5.00", "10.00", 10);
        // Fixed today is 2026-12-05 -> 14 days ago is 2026-11-21 (accepted), 15 days ago is 2026-11-20 (refused)
        Sale boundaryOk = completeCashSale(p, 1, DiscountType.NONE, "0");
        setSaleCreatedAt(boundaryOk.getId(), LocalDateTime.of(2026, 11, 21, 23, 59));
        Sale okReloaded = saleService.get(boundaryOk.getId());
        SaleReturn saved = saleReturnService.returnItems(okReloaded.getId(),
                form(okReloaded, "Within 14 days", line(okReloaded.getItems().get(0).getId(), 1, true)), admin);
        assertEquals(new BigDecimal("10.00"), saved.getRefundAmount());

        Sale tooOld = completeCashSale(p, 1, DiscountType.NONE, "0");
        setSaleCreatedAt(tooOld.getId(), LocalDateTime.of(2026, 11, 20, 23, 59));
        Sale oldReloaded = saleService.get(tooOld.getId());
        long returnsBefore = saleReturns.count();
        assertThrows(BusinessRuleException.class, () -> saleReturnService.returnItems(oldReloaded.getId(),
                form(oldReloaded, "Too old", line(oldReloaded.getItems().get(0).getId(), 1, true)), admin));
        assertEquals(returnsBefore, saleReturns.count());
    }

    @Test
    void validationRefusalsWriteNothingAndKeepStockUnchanged() {
        Product p = product("Mug", "3.00", "8.00", 10);
        Sale sale = completeCashSale(p, 2, DiscountType.NONE, "0");
        Long itemId = sale.getItems().get(0).getId();

        Sale otherSale = completeCashSale(p, 1, DiscountType.NONE, "0");
        Long otherItemId = otherSale.getItems().get(0).getId();

        int stockBefore = products.findById(p.getId()).orElseThrow().getStockQuantity();
        long returnsBefore = saleReturns.count();

        // No quantity above 0
        assertThrows(BusinessRuleException.class, () -> saleReturnService.returnItems(sale.getId(),
                form(sale, "Empty", line(itemId, 0, true)), admin));
        // Negative quantity
        assertThrows(BusinessRuleException.class, () -> saleReturnService.returnItems(sale.getId(),
                form(sale, "Negative", line(itemId, -1, true)), admin));
        // Above remaining
        assertThrows(BusinessRuleException.class, () -> saleReturnService.returnItems(sale.getId(),
                form(sale, "Too many", line(itemId, 3, true)), admin));
        // Line not part of this sale
        assertThrows(BusinessRuleException.class, () -> saleReturnService.returnItems(sale.getId(),
                form(sale, "Wrong sale item", line(otherItemId, 1, true)), admin));
        // Duplicate line
        assertThrows(BusinessRuleException.class, () -> saleReturnService.returnItems(sale.getId(),
                form(sale, "Duplicate", line(itemId, 1, true), line(itemId, 1, false)), admin));
        // Blank reason
        assertThrows(BusinessRuleException.class, () -> saleReturnService.returnItems(sale.getId(),
                form(sale, "   ", line(itemId, 1, true)), admin));
        // Reason over 255 characters
        assertThrows(BusinessRuleException.class, () -> saleReturnService.returnItems(sale.getId(),
                form(sale, "x".repeat(256), line(itemId, 1, true)), admin));

        assertEquals(stockBefore, products.findById(p.getId()).orElseThrow().getStockQuantity());
        assertEquals(returnsBefore, saleReturns.count());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void staleVersionRefusedAndVersionRisesAfterReturn() {
        Category cat = categories.save(new Category("Stale Cat " + SEQ.incrementAndGet()));
        User c = users.save(new User("stale_c_" + SEQ.incrementAndGet(),
                passwordEncoder.encode("x"), "Stale Cashier", Role.CASHIER));
        User a = users.save(new User("stale_a_" + SEQ.incrementAndGet(),
                passwordEncoder.encode("x"), "Stale Admin", Role.ADMIN));
        int n = SEQ.incrementAndGet();
        Product p = products.save(new Product("Plate", "STL-SKU-" + n, "STL-BC-" + n, cat,
                new BigDecimal("4.00"), new BigDecimal("9.00"), 10, 5, true));
        Sale sale = null;
        try {
            Cart cart = new Cart();
            cart.getItems().put(p.getId(), 2);
            cart.setDiscountType(DiscountType.NONE);
            cart.setDiscountValue(BigDecimal.ZERO);
            cart.setPaymentMethod(PaymentMethod.CASH);
            cart.setCashTendered(new BigDecimal("100.00"));
            sale = saleService.completeSale(cart, c);
            Long originalVersion = sale.getVersion();
            Long saleId = sale.getId();
            Long itemId = sale.getItems().get(0).getId();

            SaleReturnForm stale = form(sale, "Stale", line(itemId, 1, true));
            stale.setVersion(originalVersion + 99);
            SaleReturnService.StaleSaleException ex = assertThrows(SaleReturnService.StaleSaleException.class,
                    () -> saleReturnService.returnItems(saleId, stale, a));
            assertEquals("This sale changed since you opened the page. Check it and try again.", ex.getMessage());

            saleReturnService.returnItems(saleId, form(sale, "Valid", line(itemId, 1, true)), a);
            Sale after = saleService.get(saleId);
            assertTrue(after.getVersion() > originalVersion);
        } finally {
            if (sale != null) {
                jdbcTemplate.update("DELETE FROM sale_return_items WHERE return_id IN (SELECT id FROM sale_returns WHERE sale_id = ?)", sale.getId());
                jdbcTemplate.update("DELETE FROM sale_returns WHERE sale_id = ?", sale.getId());
                jdbcTemplate.update("DELETE FROM audit_log WHERE target_type = 'SALE' AND target_id = ?", sale.getId());
                jdbcTemplate.update("DELETE FROM sale_items WHERE sale_id = ?", sale.getId());
                jdbcTemplate.update("DELETE FROM sales WHERE id = ?", sale.getId());
            }
            jdbcTemplate.update("DELETE FROM stock_movements WHERE product_id = ?", p.getId());
            jdbcTemplate.update("DELETE FROM products WHERE id = ?", p.getId());
            jdbcTemplate.update("DELETE FROM categories WHERE id = ?", cat.getId());
            jdbcTemplate.update("DELETE FROM users WHERE id IN (?, ?)", c.getId(), a.getId());
        }
    }

    @Test
    void voidRefusedAfterReturnAndReturnRefusedAfterVoid() {
        Product p = product("Bowl", "4.00", "9.00", 10);
        Sale returnedSale = completeCashSale(p, 2, DiscountType.NONE, "0");
        Long returnedItemId = returnedSale.getItems().get(0).getId();
        saleReturnService.returnItems(returnedSale.getId(),
                form(returnedSale, "Partial return", line(returnedItemId, 1, true)), admin);
        entityManager.flush();
        entityManager.clear();

        BusinessRuleException voidEx = assertThrows(BusinessRuleException.class,
                () -> saleService.voidSale(returnedSale.getId(), admin, "Try void"));
        assertEquals("This sale has returned items, so it cannot be voided. Return the remaining items instead.",
                voidEx.getMessage());

        Sale voidedSale = completeCashSale(p, 2, DiscountType.NONE, "0");
        saleService.voidSale(voidedSale.getId(), admin, "Wrong sale");
        entityManager.flush();
        entityManager.clear();
        Sale reloadedVoided = saleService.get(voidedSale.getId());

        assertThrows(BusinessRuleException.class, () -> saleReturnService.returnItems(reloadedVoided.getId(),
                form(reloadedVoided, "Try return", line(reloadedVoided.getItems().get(0).getId(), 1, true)), admin));
    }

    @Test
    void cashierCallingReturnItemsGetsAccessDenied() {
        Product p = product("Spoon", "1.00", "3.00", 10);
        Sale sale = completeCashSale(p, 1, DiscountType.NONE, "0");
        SaleReturnForm f = form(sale, "Cashier try", line(sale.getItems().get(0).getId(), 1, true));

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(cashier.getUsername(), "x",
                        List.of(new SimpleGrantedAuthority("ROLE_CASHIER"))));
        assertThrows(AccessDeniedException.class, () -> saleReturnService.returnItems(sale.getId(), f, cashier));
    }

    @Test
    void nullUnitCostAndRenamedProductStillReturn() {
        Product p = product("Old Tea", "5.00", "10.00", 10);
        Sale sale = completeCashSale(p, 2, DiscountType.NONE, "0");
        Long itemId = sale.getItems().get(0).getId();

        entityManager.flush();
        jdbcTemplate.update("UPDATE sale_items SET unit_cost = NULL WHERE id = ?", itemId);
        p.setName("Renamed Tea");
        products.saveAndFlush(p);
        entityManager.clear();

        Sale reloaded = saleService.get(sale.getId());
        SaleReturn ret = saleReturnService.returnItems(reloaded.getId(),
                form(reloaded, "Still works", line(itemId, 1, true)), admin);
        assertEquals(new BigDecimal("10.00"), ret.getRefundAmount());
        assertEquals(9, products.findById(p.getId()).orElseThrow().getStockQuantity());
    }
}
