package com.example.shoppos.sale;

import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
class SaleReturnConcurrencyTest {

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

    private static final AtomicInteger SEQ = new AtomicInteger();

    private Long createdSaleId;
    private Long createdProductId;
    private Long createdCategoryId;
    private Long createdCashierId;
    private Long createdAdminId;

    @AfterEach
    void cleanUp() {
        if (createdSaleId != null) {
            jdbcTemplate.update("DELETE FROM sale_return_items WHERE return_id IN (SELECT id FROM sale_returns WHERE sale_id = ?)", createdSaleId);
            jdbcTemplate.update("DELETE FROM sale_returns WHERE sale_id = ?", createdSaleId);
            jdbcTemplate.update("DELETE FROM audit_log WHERE target_type = 'SALE' AND target_id = ?", createdSaleId);
            jdbcTemplate.update("DELETE FROM sale_items WHERE sale_id = ?", createdSaleId);
            jdbcTemplate.update("DELETE FROM sales WHERE id = ?", createdSaleId);
        }
        if (createdProductId != null) {
            jdbcTemplate.update("DELETE FROM stock_movements WHERE product_id = ?", createdProductId);
            jdbcTemplate.update("DELETE FROM products WHERE id = ?", createdProductId);
        }
        if (createdCategoryId != null) {
            jdbcTemplate.update("DELETE FROM categories WHERE id = ?", createdCategoryId);
        }
        if (createdCashierId != null) {
            jdbcTemplate.update("DELETE FROM users WHERE id = ?", createdCashierId);
        }
        if (createdAdminId != null) {
            jdbcTemplate.update("DELETE FROM users WHERE id = ?", createdAdminId);
        }
        SecurityContextHolder.clearContext();
    }

    private void authenticateAsAdmin(User admin) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(admin.getUsername(), "x",
                        List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
    }

    private Sale setupSingleUnitSale() {
        int n = SEQ.incrementAndGet();
        Category cat = categories.save(new Category("ConcCat " + n));
        createdCategoryId = cat.getId();
        User cashier = users.save(new User("conc_c_" + n, passwordEncoder.encode("x"), "Conc Cashier", Role.CASHIER));
        createdCashierId = cashier.getId();
        User admin = users.save(new User("conc_a_" + n, passwordEncoder.encode("x"), "Conc Admin", Role.ADMIN));
        createdAdminId = admin.getId();
        Product p = products.save(new Product("Conc Item", "CONC-SKU-" + n, "CONC-BC-" + n, cat,
                new BigDecimal("5.00"), new BigDecimal("10.00"), 1, 1, true));
        createdProductId = p.getId();

        Cart cart = new Cart();
        cart.getItems().put(p.getId(), 1);
        cart.setDiscountType(DiscountType.NONE);
        cart.setDiscountValue(BigDecimal.ZERO);
        cart.setPaymentMethod(PaymentMethod.CASH);
        cart.setCashTendered(new BigDecimal("10.00"));
        Sale sale = saleService.completeSale(cart, cashier);
        createdSaleId = sale.getId();
        return sale;
    }

    @Test
    void twoThreadsReturningLastUnitAtOnceLetOnlyOneSucceed() throws Exception {
        Sale sale = setupSingleUnitSale();
        User admin = users.findById(createdAdminId).orElseThrow();
        Long itemId = sale.getItems().get(0).getId();

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger failures = new AtomicInteger();

        Runnable task = () -> {
            authenticateAsAdmin(admin);
            SaleReturnForm form = new SaleReturnForm();
            form.setVersion(sale.getVersion());
            form.setReason("Concurrent return");
            SaleReturnForm.Line line = new SaleReturnForm.Line();
            line.setSaleItemId(itemId);
            line.setQuantity(1);
            line.setRestock(true);
            form.setLines(List.of(line));
            ready.countDown();
            try {
                start.await();
                saleReturnService.returnItems(sale.getId(), form, admin);
                successes.incrementAndGet();
            } catch (Exception e) {
                failures.incrementAndGet();
            } finally {
                SecurityContextHolder.clearContext();
            }
        };

        Future<?> f1 = executor.submit(task);
        Future<?> f2 = executor.submit(task);
        ready.await(5, TimeUnit.SECONDS);
        start.countDown();
        f1.get(10, TimeUnit.SECONDS);
        f2.get(10, TimeUnit.SECONDS);
        executor.shutdown();

        assertEquals(1, successes.get());
        assertEquals(1, failures.get());
        assertEquals(1, products.findById(createdProductId).orElseThrow().getStockQuantity());
    }

    @Test
    void returnAndVoidAtOnceLetOnlyOneSucceed() throws Exception {
        Sale sale = setupSingleUnitSale();
        User admin = users.findById(createdAdminId).orElseThrow();
        Long itemId = sale.getItems().get(0).getId();

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger failures = new AtomicInteger();

        Future<?> returnFuture = executor.submit(() -> {
            authenticateAsAdmin(admin);
            SaleReturnForm form = new SaleReturnForm();
            form.setVersion(sale.getVersion());
            form.setReason("Concurrent return");
            SaleReturnForm.Line line = new SaleReturnForm.Line();
            line.setSaleItemId(itemId);
            line.setQuantity(1);
            line.setRestock(true);
            form.setLines(List.of(line));
            ready.countDown();
            try {
                start.await();
                saleReturnService.returnItems(sale.getId(), form, admin);
                successes.incrementAndGet();
            } catch (Exception e) {
                failures.incrementAndGet();
            } finally {
                SecurityContextHolder.clearContext();
            }
        });

        Future<?> voidFuture = executor.submit(() -> {
            authenticateAsAdmin(admin);
            ready.countDown();
            try {
                start.await();
                saleService.voidSale(sale.getId(), admin, "Concurrent void");
                successes.incrementAndGet();
            } catch (Exception e) {
                failures.incrementAndGet();
            } finally {
                SecurityContextHolder.clearContext();
            }
        });

        ready.await(5, TimeUnit.SECONDS);
        start.countDown();
        returnFuture.get(10, TimeUnit.SECONDS);
        voidFuture.get(10, TimeUnit.SECONDS);
        executor.shutdown();

        assertEquals(1, successes.get());
        assertEquals(1, failures.get());
        assertEquals(1, products.findById(createdProductId).orElseThrow().getStockQuantity());
    }
}
