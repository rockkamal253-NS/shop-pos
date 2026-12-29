package com.example.shoppos.common;

import com.example.shoppos.audit.AuditAction;
import com.example.shoppos.audit.AuditEntry;
import com.example.shoppos.audit.AuditRepository;
import com.example.shoppos.inventory.MovementType;
import com.example.shoppos.inventory.StockMovement;
import com.example.shoppos.inventory.StockMovementRepository;
import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
import com.example.shoppos.report.DayClosing;
import com.example.shoppos.report.DayClosingRepository;
import com.example.shoppos.sale.DiscountType;
import com.example.shoppos.sale.PaymentMethod;
import com.example.shoppos.sale.Sale;
import com.example.shoppos.sale.SaleItem;
import com.example.shoppos.sale.SaleItemRepository;
import com.example.shoppos.sale.SaleRepository;
import com.example.shoppos.sale.SaleReturn;
import com.example.shoppos.sale.SaleReturnItem;
import com.example.shoppos.sale.SaleReturnRepository;
import com.example.shoppos.sale.SaleStatus;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers(disabledWithoutDocker = true)
class PostgresFilterQueriesTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private SaleRepository saleRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private SaleItemRepository saleItemRepository;

    @Autowired
    private StockMovementRepository stockMovementRepository;

    @Autowired
    private DayClosingRepository dayClosingRepository;

    @Autowired
    private SaleReturnRepository saleReturnRepository;

    @Autowired
    private AuditRepository auditRepository;

    @Autowired
    private jakarta.persistence.EntityManager entityManager;

    private User cashier1;
    private User cashier2;
    private LocalDateTime baseTime;

    @BeforeEach
    void setUp() {
        saleReturnRepository.deleteAll();
        saleRepository.deleteAll();
        productRepository.deleteAll();
        categoryRepository.deleteAll();
        userRepository.deleteAll();

        cashier1 = userRepository.save(new User("cashier1", "hash1", "Cashier One", Role.CASHIER));
        cashier2 = userRepository.save(new User("cashier2", "hash2", "Cashier Two", Role.CASHIER));

        Category cat = categoryRepository.save(new Category("Groceries"));

        productRepository.save(new Product("Milk 1L", "SKU-MILK", "BAR-MILK-123", cat,
                new BigDecimal("10.00"), new BigDecimal("15.00"), 50, 5, true));
        productRepository.save(new Product("Whole Bread", "SKU-BREAD", "BAR-BREAD-456", cat,
                new BigDecimal("5.00"), new BigDecimal("8.00"), 30, 5, true));
        productRepository.save(new Product("Butter 200g", "SKU-BUTTER", "BAR-BUTTER-789", cat,
                new BigDecimal("20.00"), new BigDecimal("25.00"), 20, 5, true));

        baseTime = LocalDateTime.of(2026, 11, 23, 10, 0, 0);

        Sale sale1 = new Sale(cashier1, new BigDecimal("15.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("15.00"),
                PaymentMethod.CASH, new BigDecimal("20.00"), new BigDecimal("5.00"));
        sale1.setCreatedAt(baseTime.minusDays(2));
        saleRepository.save(sale1);

        Sale sale2 = new Sale(cashier2, new BigDecimal("8.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("8.00"),
                PaymentMethod.CASH, new BigDecimal("10.00"), new BigDecimal("2.00"));
        sale2.setCreatedAt(baseTime.minusDays(1));
        saleRepository.save(sale2);

        Sale sale3 = new Sale(cashier1, new BigDecimal("25.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("25.00"),
                PaymentMethod.CASH, new BigDecimal("30.00"), new BigDecimal("5.00"));
        sale3.setCreatedAt(baseTime);
        saleRepository.save(sale3);
    }

    // --- ProductRepository.search ---

    @Test
    void productSearch_qNull_returnsAll() {
        Page<Product> result = productRepository.search(null, PageRequest.of(0, 10));
        assertThat(result.getContent()).hasSize(3);
    }

    @Test
    void productSearch_fragmentMatchesNameCaseInsensitively() {
        Page<Product> result = productRepository.search("milk", PageRequest.of(0, 10));
        assertThat(result.getContent()).extracting(Product::getName).contains("Milk 1L");
    }

    @Test
    void productSearch_fragmentMatchesSkuCaseInsensitively() {
        Page<Product> result = productRepository.search("sku-bread", PageRequest.of(0, 10));
        assertThat(result.getContent()).extracting(Product::getSku).contains("SKU-BREAD");
    }

    @Test
    void productSearch_fragmentMatchesBarcodeCaseInsensitively() {
        Page<Product> result = productRepository.search("bar-butter", PageRequest.of(0, 10));
        assertThat(result.getContent()).extracting(Product::getBarcode).contains("BAR-BUTTER-789");
    }

    @Test
    void productSearch_matchingNothing_returnsEmpty() {
        Page<Product> result = productRepository.search("nonexistentfragmentxyz", PageRequest.of(0, 10));
        assertThat(result.getContent()).isEmpty();
    }

    @Test
    void productSearch_activeOnlyLeavesOutInactiveProducts() {
        Category cat = categoryRepository.findAll().get(0);
        productRepository.save(new Product("Old Milk", "SKU-OLD", "BAR-OLD", cat,
                new BigDecimal("1.00"), new BigDecimal("2.00"), 5, 5, false));

        assertThat(productRepository.search("milk", true, PageRequest.of(0, 10)).getContent())
                .extracting(Product::getName).containsExactly("Milk 1L");
        assertThat(productRepository.search(null, true, PageRequest.of(0, 10)).getContent()).hasSize(3);
        assertThat(productRepository.search("milk", PageRequest.of(0, 10)).getContent()).hasSize(2);
    }

    @Test
    void productSearch_pagingWorks() {
        Page<Product> page0 = productRepository.search(null, PageRequest.of(0, 2));
        assertThat(page0.getContent()).hasSize(2);
        assertThat(page0.getTotalElements()).isEqualTo(3);

        Page<Product> page1 = productRepository.search(null, PageRequest.of(1, 2));
        assertThat(page1.getContent()).hasSize(1);
    }

    // --- SaleRepository.search ---

    @Test
    void saleSearch_allFiltersNull_returnsAll() {
        Page<Sale> result = saleRepository.search(null, null, null, PageRequest.of(0, 10));
        assertThat(result.getContent()).hasSize(3);
    }

    @Test
    void saleSearch_onlyFrom_filtersCorrectly() {
        Page<Sale> result = saleRepository.search(baseTime.minusDays(1), null, null, PageRequest.of(0, 10));
        assertThat(result.getContent()).hasSize(2);
    }

    @Test
    void saleSearch_onlyTo_filtersCorrectly() {
        Page<Sale> result = saleRepository.search(null, baseTime, null, PageRequest.of(0, 10));
        assertThat(result.getContent()).hasSize(2);
    }

    @Test
    void saleSearch_onlyCashierId_filtersCorrectly() {
        Page<Sale> result = saleRepository.search(null, null, cashier2.getId(), PageRequest.of(0, 10));
        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().get(0).getCashier().getId()).isEqualTo(cashier2.getId());
    }

    @Test
    void saleSearch_allThreeFilters_filtersCorrectly() {
        Page<Sale> result = saleRepository.search(baseTime.minusDays(3), baseTime.plusDays(1), cashier1.getId(), PageRequest.of(0, 10));
        assertThat(result.getContent()).hasSize(2);
    }

    @Test
    void saleSearch_pagingWorks() {
        Page<Sale> page0 = saleRepository.search(null, null, null, PageRequest.of(0, 2));
        assertThat(page0.getContent()).hasSize(2);
        assertThat(page0.getTotalElements()).isEqualTo(3);

        Page<Sale> page1 = saleRepository.search(null, null, null, PageRequest.of(1, 2));
        assertThat(page1.getContent()).hasSize(1);
    }

    // --- CategoryRepository.findAllWithCounts ---

    @Test
    void findAllWithCounts_returnsCategoriesWithCountOrderedByName() {
        categoryRepository.save(new Category("Zzz Empty"));
        List<CategoryRepository.CategoryWithCount> list = categoryRepository.findAllWithCounts();

        assertThat(list).hasSize(2);
        assertThat(list.get(0).getName()).isEqualTo("Groceries");
        assertThat(list.get(0).getProductCount()).isEqualTo(3L);
        assertThat(list.get(1).getName()).isEqualTo("Zzz Empty");
        assertThat(list.get(1).getProductCount()).isEqualTo(0L);
    }

    // --- ProductRepository.findLowStock ---

    @Test
    void findLowStock_returnsActiveProductsAtOrBelowThresholdOrderedByStock() {
        Category cat = categoryRepository.findAll().get(0);
        Product p0 = productRepository.save(new Product("P0", "SKU-P0", "BAR-P0", cat,
                new BigDecimal("1.00"), new BigDecimal("2.00"), 0, 5, true));
        Product p2 = productRepository.save(new Product("P2", "SKU-P2", "BAR-P2", cat,
                new BigDecimal("1.00"), new BigDecimal("2.00"), 2, 5, true));
        Product p4 = productRepository.save(new Product("P4", "SKU-P4", "BAR-P4", cat,
                new BigDecimal("1.00"), new BigDecimal("2.00"), 4, 5, true));
        productRepository.save(new Product("P-Inactive", "SKU-INACT", "BAR-INACT", cat,
                new BigDecimal("1.00"), new BigDecimal("2.00"), 0, 5, false));
        productRepository.save(new Product("P-Healthy", "SKU-HLTH", "BAR-HLTH", cat,
                new BigDecimal("1.00"), new BigDecimal("2.00"), 10, 5, true));

        List<Product> lowStock = productRepository.findLowStock(PageRequest.of(0, 10));
        assertThat(lowStock).extracting(Product::getId).containsExactly(p0.getId(), p2.getId(), p4.getId());

        List<Product> lowStockPage = productRepository.findLowStock(PageRequest.of(0, 2));
        assertThat(lowStockPage).extracting(Product::getId).containsExactly(p0.getId(), p2.getId());
    }

    // --- SaleItemRepository.findTopProducts ---

    @Test
    void findTopProducts_returnsTopSellersOrderedByQuantitySold() {
        List<Product> prods = productRepository.findAll();
        Product prodA = prods.get(0);
        Product prodB = prods.get(1);

        LocalDateTime since = baseTime.plusHours(1);

        // Completed sale 1 (after since)
        Sale s1 = new Sale(cashier1, new BigDecimal("91.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("91.00"),
                PaymentMethod.CASH, new BigDecimal("100.00"), new BigDecimal("9.00"));
        s1.setCreatedAt(since.plusHours(1));
        s1.addItem(new SaleItem(prodA, 5, new BigDecimal("75.00")));
        s1.addItem(new SaleItem(prodB, 2, new BigDecimal("16.00")));
        saleRepository.save(s1);

        // Completed sale 2 (after since)
        Sale s2 = new Sale(cashier1, new BigDecimal("53.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("53.00"),
                PaymentMethod.CASH, new BigDecimal("60.00"), new BigDecimal("7.00"));
        s2.setCreatedAt(since.plusHours(2));
        s2.addItem(new SaleItem(prodA, 3, new BigDecimal("45.00")));
        s2.addItem(new SaleItem(prodB, 1, new BigDecimal("8.00")));
        saleRepository.save(s2);

        // Voided sale (must NOT count)
        Sale sVoided = new Sale(cashier1, new BigDecimal("160.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("160.00"),
                PaymentMethod.CASH, new BigDecimal("160.00"), BigDecimal.ZERO);
        sVoided.setStatus(SaleStatus.VOIDED);
        sVoided.setCreatedAt(since.plusHours(3));
        sVoided.addItem(new SaleItem(prodB, 20, new BigDecimal("160.00")));
        saleRepository.save(sVoided);

        // Old completed sale before since (must NOT count)
        Sale sOld = new Sale(cashier1, new BigDecimal("160.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("160.00"),
                PaymentMethod.CASH, new BigDecimal("160.00"), BigDecimal.ZERO);
        sOld.setCreatedAt(since.minusDays(1));
        sOld.addItem(new SaleItem(prodB, 20, new BigDecimal("160.00")));
        saleRepository.save(sOld);

        List<SaleItemRepository.TopProduct> top = saleItemRepository.findTopProducts(since, PageRequest.of(0, 10));
        assertThat(top).hasSize(2);

        SaleItemRepository.TopProduct first = top.get(0);
        assertThat(first.getProductId()).isEqualTo(prodA.getId());
        assertThat(first.getProductName()).isEqualTo(prodA.getName());
        assertThat(first.getQuantitySold()).isEqualTo(8L);
        assertThat(first.getRevenue()).isEqualByComparingTo("120.00");

        SaleItemRepository.TopProduct second = top.get(1);
        assertThat(second.getProductId()).isEqualTo(prodB.getId());
        assertThat(second.getProductName()).isEqualTo(prodB.getName());
        assertThat(second.getQuantitySold()).isEqualTo(3L);
        assertThat(second.getRevenue()).isEqualByComparingTo("24.00");

        List<SaleItemRepository.TopProduct> page1 = saleItemRepository.findTopProducts(since, PageRequest.of(0, 1));
        assertThat(page1).hasSize(1);
        assertThat(page1.get(0).getProductId()).isEqualTo(prodA.getId());
    }

    // --- SaleRepository.revenueBetween ---

    @Test
    void revenueBetween_sumsCompletedSalesAndExcludesVoidedOrOutOfRange() {
        LocalDateTime from = baseTime.plusDays(10);
        LocalDateTime to = baseTime.plusDays(12);

        // Sale exactly at from -> included (createdAt >= from)
        Sale sAtFrom = new Sale(cashier1, new BigDecimal("50.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("50.00"),
                PaymentMethod.CASH, new BigDecimal("50.00"), BigDecimal.ZERO);
        sAtFrom.setCreatedAt(from);
        saleRepository.save(sAtFrom);

        // Sale inside range -> included
        Sale sInside = new Sale(cashier1, new BigDecimal("30.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("30.00"),
                PaymentMethod.CASH, new BigDecimal("30.00"), BigDecimal.ZERO);
        sInside.setCreatedAt(from.plusDays(1));
        saleRepository.save(sInside);

        // Voided sale inside range -> excluded
        Sale sVoided = new Sale(cashier1, new BigDecimal("100.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("100.00"),
                PaymentMethod.CASH, new BigDecimal("100.00"), BigDecimal.ZERO);
        sVoided.setStatus(SaleStatus.VOIDED);
        sVoided.setCreatedAt(from.plusHours(12));
        saleRepository.save(sVoided);

        // Sale exactly at to -> excluded (createdAt < to)
        Sale sAtTo = new Sale(cashier1, new BigDecimal("70.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("70.00"),
                PaymentMethod.CASH, new BigDecimal("70.00"), BigDecimal.ZERO);
        sAtTo.setCreatedAt(to);
        saleRepository.save(sAtTo);

        // Sale before from -> excluded
        Sale sBefore = new Sale(cashier1, new BigDecimal("20.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("20.00"),
                PaymentMethod.CASH, new BigDecimal("20.00"), BigDecimal.ZERO);
        sBefore.setCreatedAt(from.minusHours(1));
        saleRepository.save(sBefore);

        BigDecimal revenue = saleRepository.revenueBetween(from, to);
        assertThat(revenue).isEqualByComparingTo("80.00");

        // Empty range returns zero (not null)
        BigDecimal emptyRev = saleRepository.revenueBetween(to.plusDays(5), to.plusDays(6));
        assertThat(emptyRev).isNotNull();
        assertThat(emptyRev.compareTo(BigDecimal.ZERO)).isEqualTo(0);
    }

    // --- SaleRepository.countCompletedBetween ---

    @Test
    void countCompletedBetween_countsCompletedSalesInBoundary() {
        LocalDateTime from = baseTime.plusDays(20);
        LocalDateTime to = baseTime.plusDays(22);

        Sale sAtFrom = new Sale(cashier1, new BigDecimal("10.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("10.00"),
                PaymentMethod.CASH, new BigDecimal("10.00"), BigDecimal.ZERO);
        sAtFrom.setCreatedAt(from);
        saleRepository.save(sAtFrom);

        Sale sInside = new Sale(cashier1, new BigDecimal("20.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("20.00"),
                PaymentMethod.CASH, new BigDecimal("20.00"), BigDecimal.ZERO);
        sInside.setCreatedAt(from.plusDays(1));
        saleRepository.save(sInside);

        Sale sVoided = new Sale(cashier1, new BigDecimal("30.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("30.00"),
                PaymentMethod.CASH, new BigDecimal("30.00"), BigDecimal.ZERO);
        sVoided.setStatus(SaleStatus.VOIDED);
        sVoided.setCreatedAt(from.plusHours(12));
        saleRepository.save(sVoided);

        Sale sAtTo = new Sale(cashier1, new BigDecimal("40.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("40.00"),
                PaymentMethod.CASH, new BigDecimal("40.00"), BigDecimal.ZERO);
        sAtTo.setCreatedAt(to);
        saleRepository.save(sAtTo);

        long count = saleRepository.countCompletedBetween(from, to);
        assertThat(count).isEqualTo(2L);

        long emptyCount = saleRepository.countCompletedBetween(to.plusDays(5), to.plusDays(6));
        assertThat(emptyCount).isEqualTo(0L);
    }

    // --- SaleRepository.findWithDetailsById ---

    @Test
    void sale_findWithDetailsById_loadsAssociatedDetailsOrEmpty() {
        User admin = userRepository.save(new User("admin_test", "hash", "Admin Test", Role.ADMIN));
        Product prod = productRepository.findAll().get(0);

        Sale s = new Sale(cashier1, new BigDecimal("15.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("15.00"),
                PaymentMethod.CASH, new BigDecimal("20.00"), new BigDecimal("5.00"));
        s.setStatus(SaleStatus.VOIDED);
        s.setVoidedBy(admin);
        s.setVoidedAt(baseTime);
        s.addItem(new SaleItem(prod, 1, new BigDecimal("15.00")));
        Sale saved = saleRepository.save(s);

        Optional<Sale> loaded = saleRepository.findWithDetailsById(saved.getId());
        assertThat(loaded).isPresent();
        assertThat(loaded.get().getCashier().getUsername()).isEqualTo("cashier1");
        assertThat(loaded.get().getVoidedBy().getUsername()).isEqualTo("admin_test");
        assertThat(loaded.get().getItems()).hasSize(1);
        assertThat(loaded.get().getItems().get(0).getProductName()).isEqualTo("Milk 1L");

        assertThat(saleRepository.findWithDetailsById(999999L)).isEmpty();
    }

    // --- ProductRepository: findByBarcode, findBySkuIgnoreCase, existsBy* ---

    @Test
    void product_findByBarcode_returnsProductOrEmpty() {
        Optional<Product> found = productRepository.findByBarcode("BAR-MILK-123");
        assertThat(found).isPresent();
        assertThat(found.get().getName()).isEqualTo("Milk 1L");

        assertThat(productRepository.findByBarcode("BAR-NONEXISTENT")).isEmpty();
    }

    @Test
    void product_findBySkuIgnoreCase_matchesCaseInsensitively() {
        Optional<Product> found = productRepository.findBySkuIgnoreCase("sku-milk");
        assertThat(found).isPresent();
        assertThat(found.get().getName()).isEqualTo("Milk 1L");

        assertThat(productRepository.findBySkuIgnoreCase("sku-nonexistent")).isEmpty();
    }

    @Test
    void product_existsBySkuIgnoreCase_matchesCaseInsensitively() {
        assertThat(productRepository.existsBySkuIgnoreCase("sku-milk")).isTrue();
        assertThat(productRepository.existsBySkuIgnoreCase("SKU-MILK")).isTrue();
        assertThat(productRepository.existsBySkuIgnoreCase("sku-nonexistent")).isFalse();
    }

    @Test
    void product_existsByBarcodeIgnoreCase_matchesCaseInsensitively() {
        assertThat(productRepository.existsByBarcodeIgnoreCase("bar-milk-123")).isTrue();
        assertThat(productRepository.existsByBarcodeIgnoreCase("BAR-MILK-123")).isTrue();
        assertThat(productRepository.existsByBarcodeIgnoreCase("bar-nonexistent")).isFalse();
    }

    @Test
    void product_existsBySkuIgnoreCaseAndIdNot_excludesGivenId() {
        Product p = productRepository.findAll().get(0);
        assertThat(productRepository.existsBySkuIgnoreCaseAndIdNot("sku-milk", p.getId())).isFalse();
        assertThat(productRepository.existsBySkuIgnoreCaseAndIdNot("sku-milk", p.getId() + 999L)).isTrue();
        assertThat(productRepository.existsBySkuIgnoreCaseAndIdNot("sku-nonexistent", p.getId() + 999L)).isFalse();
    }

    @Test
    void product_existsByBarcodeIgnoreCaseAndIdNot_excludesGivenId() {
        Product p = productRepository.findAll().get(0);
        assertThat(productRepository.existsByBarcodeIgnoreCaseAndIdNot("bar-milk-123", p.getId())).isFalse();
        assertThat(productRepository.existsByBarcodeIgnoreCaseAndIdNot("bar-milk-123", p.getId() + 999L)).isTrue();
        assertThat(productRepository.existsByBarcodeIgnoreCaseAndIdNot("bar-nonexistent", p.getId() + 999L)).isFalse();
    }

    @Test
    void product_existsByCategoryId_returnsTrueWhenCategoryHasProducts() {
        Category cat = categoryRepository.findAll().get(0);
        assertThat(productRepository.existsByCategoryId(cat.getId())).isTrue();
        assertThat(productRepository.existsByCategoryId(cat.getId() + 999L)).isFalse();
    }

    // --- CategoryRepository: existsByNameIgnoreCase, existsByNameIgnoreCaseAndIdNot ---

    @Test
    void category_existsByNameIgnoreCase_checksCaseInsensitively() {
        assertThat(categoryRepository.existsByNameIgnoreCase("groceries")).isTrue();
        assertThat(categoryRepository.existsByNameIgnoreCase("GROCERIES")).isTrue();
        assertThat(categoryRepository.existsByNameIgnoreCase("NonExistent")).isFalse();
    }

    @Test
    void category_existsByNameIgnoreCaseAndIdNot_excludesGivenId() {
        Category cat = categoryRepository.findAll().get(0);
        assertThat(categoryRepository.existsByNameIgnoreCaseAndIdNot("groceries", cat.getId())).isFalse();
        assertThat(categoryRepository.existsByNameIgnoreCaseAndIdNot("groceries", cat.getId() + 999L)).isTrue();
        assertThat(categoryRepository.existsByNameIgnoreCaseAndIdNot("nonexistent", cat.getId() + 999L)).isFalse();
    }

    // --- SaleItemRepository: existsByProductId ---

    @Test
    void saleItem_existsByProductId_returnsTrueWhenItemExists() {
        Product prod = productRepository.findAll().get(0);
        Sale sale = new Sale(cashier1, new BigDecimal("15.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("15.00"),
                PaymentMethod.CASH, new BigDecimal("20.00"), new BigDecimal("5.00"));
        sale.addItem(new SaleItem(prod, 1, new BigDecimal("15.00")));
        saleRepository.save(sale);

        assertThat(saleItemRepository.existsByProductId(prod.getId())).isTrue();
        assertThat(saleItemRepository.existsByProductId(prod.getId() + 999L)).isFalse();
    }

    // --- StockMovementRepository: existsByProductId, findByProductIdOrderByCreatedAtDesc, findTop50ByOrderByCreatedAtDesc ---

    @Test
    void stockMovement_existsByProductId_returnsTrueWhenMovementExists() {
        Product prod = productRepository.findAll().get(0);
        StockMovement movement = new StockMovement(prod, MovementType.RECEIVE, 10, 60,
                "PO-100", cashier1, "Initial stock");
        stockMovementRepository.save(movement);

        assertThat(stockMovementRepository.existsByProductId(prod.getId())).isTrue();
        assertThat(stockMovementRepository.existsByProductId(prod.getId() + 999L)).isFalse();
    }

    @Test
    void stockMovement_findByProductIdOrderByCreatedAtDesc_returnsOrderedPagedMovements() {
        Product prod = productRepository.findAll().get(0);
        StockMovement m1 = new StockMovement(prod, MovementType.RECEIVE, 10, 60,
                "PO-1", cashier1, "First");
        stockMovementRepository.save(m1);

        StockMovement m2 = new StockMovement(prod, MovementType.SALE, -2, 58,
                "SALE-1", cashier1, "Second");
        stockMovementRepository.save(m2);

        Page<StockMovement> page = stockMovementRepository.findByProductIdOrderByCreatedAtDesc(
                prod.getId(), PageRequest.of(0, 10));
        assertThat(page.getContent()).hasSize(2);
        assertThat(page.getContent().get(0).getReference()).isEqualTo("SALE-1");
        assertThat(page.getContent().get(1).getReference()).isEqualTo("PO-1");

        Page<StockMovement> emptyPage = stockMovementRepository.findByProductIdOrderByCreatedAtDesc(
                prod.getId() + 999L, PageRequest.of(0, 10));
        assertThat(emptyPage.getContent()).isEmpty();
    }

    @Test
    void stockMovement_findTop50ByOrderByCreatedAtDesc_returnsRecentMovements() {
        Product prod = productRepository.findAll().get(0);
        StockMovement m1 = new StockMovement(prod, MovementType.RECEIVE, 5, 55,
                "REF-1", cashier1, "Note 1");
        stockMovementRepository.save(m1);

        StockMovement m2 = new StockMovement(prod, MovementType.DAMAGE, -1, 54,
                "REF-2", cashier1, "Note 2");
        stockMovementRepository.save(m2);

        List<StockMovement> top = stockMovementRepository.findTop50ByOrderByCreatedAtDesc();
        assertThat(top).isNotEmpty();
        assertThat(top.get(0).getReference()).isEqualTo("REF-2");
        assertThat(top.get(1).getReference()).isEqualTo("REF-1");
    }

    // --- UserRepository: findByUsername, existsByUsername, findByRoleOrderByIdAsc ---

    @Test
    void user_findByUsername_returnsUserOrEmpty() {
        Optional<User> found = userRepository.findByUsername("cashier1");
        assertThat(found).isPresent();
        assertThat(found.get().getDisplayName()).isEqualTo("Cashier One");

        assertThat(userRepository.findByUsername("nonexistent")).isEmpty();
    }

    @Test
    void user_existsByUsername_returnsTrueForExistingUser() {
        assertThat(userRepository.existsByUsername("cashier1")).isTrue();
        assertThat(userRepository.existsByUsername("nonexistent")).isFalse();
    }

    @Test
    void user_findByRoleOrderByIdAsc_returnsUsersOrderedById() {
        List<User> cashiers = userRepository.findByRoleOrderByIdAsc(Role.CASHIER);
        assertThat(cashiers).hasSize(2);
        assertThat(cashiers.get(0).getUsername()).isEqualTo("cashier1");
        assertThat(cashiers.get(1).getUsername()).isEqualTo("cashier2");
        assertThat(cashiers.get(0).getId()).isLessThan(cashiers.get(1).getId());

        List<User> admins = userRepository.findByRoleOrderByIdAsc(Role.ADMIN);
        assertThat(admins).isEmpty();
    }

    // --- Profit report queries: summarizeCompletedBetween, summarizeCostsBetween, findProductProfits ---

    @Test
    void profitReportQueries_returnExpectedSumsAndExcludeVoidedAndHandleNullCost() {
        List<Product> allProducts = productRepository.findAll();
        Product milk = allProducts.get(0);   // cost 10.00, sell 15.00
        Product bread = allProducts.get(1);  // cost 5.00, sell 8.00

        Sale completed = new Sale(cashier1, new BigDecimal("38.00"), DiscountType.AMOUNT,
                new BigDecimal("3.00"), new BigDecimal("3.00"), new BigDecimal("35.00"),
                PaymentMethod.CASH, new BigDecimal("40.00"), new BigDecimal("5.00"));
        completed.setCreatedAt(baseTime.plusHours(1));
        completed.addItem(new SaleItem(milk, 2, new BigDecimal("30.00")));
        completed.addItem(new SaleItem(bread, 1, new BigDecimal("8.00")));
        // Simulate a pre-V3 line with NULL unit_cost
        SaleItem unknownCostItem = new SaleItem(bread, 1, new BigDecimal("8.00"));
        try {
            var unitCostField = SaleItem.class.getDeclaredField("unitCost");
            unitCostField.setAccessible(true);
            unitCostField.set(unknownCostItem, null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        completed.addItem(unknownCostItem);
        saleRepository.save(completed);

        Sale voided = new Sale(cashier1, new BigDecimal("15.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("15.00"),
                PaymentMethod.CASH, new BigDecimal("20.00"), new BigDecimal("5.00"));
        voided.setCreatedAt(baseTime.plusHours(2));
        voided.addItem(new SaleItem(milk, 1, new BigDecimal("15.00")));
        voided.setStatus(SaleStatus.VOIDED);
        voided.setVoidedBy(cashier1);
        voided.setVoidReason("Mistake");
        voided.setVoidedAt(baseTime.plusHours(3));
        saleRepository.save(voided);

        LocalDateTime from = baseTime.plusMinutes(30);
        LocalDateTime to = baseTime.plusDays(1);

        SaleRepository.ProfitSummary summary = saleRepository.summarizeCompletedBetween(from, to);
        assertThat(summary.getSaleCount()).isEqualTo(1L);
        assertThat(summary.getRevenue()).isEqualByComparingTo("35.00");
        assertThat(summary.getDiscountTotal()).isEqualByComparingTo("3.00");

        SaleItemRepository.CostSummary costs = saleItemRepository.summarizeCostsBetween(from, to);
        // 2 * 10.00 (milk) + 1 * 5.00 (bread) + NULL (unknown bread) = 25.00
        assertThat(costs.getKnownCost()).isEqualByComparingTo("25.00");
        assertThat(costs.getUnknownCostLines()).isEqualTo(1L);

        List<SaleItemRepository.ProductProfitRow> rows = saleItemRepository.findProductProfits(
                from, to, PageRequest.of(0, 50));
        assertThat(rows).hasSize(2);
        // Bread: sales 16.00, known cost 5.00, profit 11.00, unknown lines 1
        // Milk: sales 30.00, known cost 20.00, profit 10.00, unknown lines 0
        assertThat(rows.get(0).getProductName()).isEqualTo("Whole Bread");
        assertThat(rows.get(0).getQuantitySold()).isEqualTo(2L);
        assertThat(rows.get(0).getSalesTotal()).isEqualByComparingTo("16.00");
        assertThat(rows.get(0).getKnownCost()).isEqualByComparingTo("5.00");
        assertThat(rows.get(0).getProfit()).isEqualByComparingTo("11.00");
        assertThat(rows.get(0).getUnknownCostLines()).isEqualTo(1L);

        assertThat(rows.get(1).getProductName()).isEqualTo("Milk 1L");
        assertThat(rows.get(1).getQuantitySold()).isEqualTo(2L);
        assertThat(rows.get(1).getSalesTotal()).isEqualByComparingTo("30.00");
        assertThat(rows.get(1).getKnownCost()).isEqualByComparingTo("20.00");
        assertThat(rows.get(1).getProfit()).isEqualByComparingTo("10.00");
        assertThat(rows.get(1).getUnknownCostLines()).isEqualTo(0L);
    }

    // --- Day closing queries and DayClosingRepository ---

    @Test
    void dayClosingQueriesAndPersistenceWorkOnPostgres() {
        dayClosingRepository.deleteAll();
        User admin = userRepository.save(new User("pg_admin", "hash", "PG Admin", Role.ADMIN));

        LocalDate day = LocalDate.of(2026, 6, 10);
        LocalDateTime start = day.atStartOfDay();
        LocalDateTime end = day.plusDays(1).atStartOfDay();

        Sale cash = new Sale(cashier1, new BigDecimal("20.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("20.00"),
                PaymentMethod.CASH, new BigDecimal("20.00"), BigDecimal.ZERO);
        cash.setCreatedAt(start.plusHours(9));
        saleRepository.save(cash);

        Sale card = new Sale(cashier2, new BigDecimal("35.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("35.00"),
                PaymentMethod.CARD, null, null);
        card.setCreatedAt(start.plusHours(11));
        saleRepository.save(card);

        Sale voidedLater = new Sale(cashier1, new BigDecimal("12.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("12.00"),
                PaymentMethod.CASH, new BigDecimal("15.00"), new BigDecimal("3.00"));
        voidedLater.setCreatedAt(start.minusDays(1).plusHours(14));
        voidedLater.setStatus(SaleStatus.VOIDED);
        voidedLater.setVoidedBy(admin);
        voidedLater.setVoidReason("Defective");
        voidedLater.setVoidedAt(start.plusHours(12));
        saleRepository.save(voidedLater);

        List<SaleRepository.PaymentMethodSummary> salesByMethod =
                saleRepository.summarizeSalesByPaymentMethodBetween(start, end);
        assertThat(salesByMethod).hasSize(2);

        List<SaleRepository.PaymentMethodSummary> voidsByMethod =
                saleRepository.summarizeVoidsByPaymentMethodBetween(start, end);
        assertThat(voidsByMethod).hasSize(1);
        assertThat(voidsByMethod.get(0).getPaymentMethod()).isEqualTo(PaymentMethod.CASH);
        assertThat(voidsByMethod.get(0).getTotal()).isEqualByComparingTo("12.00");

        List<SaleRepository.CashierSalesSummary> byCashier =
                saleRepository.summarizeCashierSalesBetween(start, end);
        assertThat(byCashier).hasSize(2);
        assertThat(byCashier.get(0).getDisplayName()).isEqualTo("Cashier One");
        assertThat(byCashier.get(0).getCashTotal()).isEqualByComparingTo("20.00");
        assertThat(byCashier.get(1).getDisplayName()).isEqualTo("Cashier Two");
        assertThat(byCashier.get(1).getCardTotal()).isEqualByComparingTo("35.00");

        List<Sale> voids = saleRepository.findVoidedBetween(start, end);
        assertThat(voids).hasSize(1);
        assertThat(voids.get(0).getVoidedBy().getUsername()).isEqualTo("pg_admin");

        DayClosing saved = dayClosingRepository.saveAndFlush(new DayClosing(
                day, 2L, 1L,
                new BigDecimal("20.00"), new BigDecimal("12.00"),
                new BigDecimal("35.00"), new BigDecimal("0.00"),
                new BigDecimal("50.00"), new BigDecimal("58.00"),
                new BigDecimal("58.00"), new BigDecimal("0.00"),
                admin, start.plusHours(21)));
        assertThat(dayClosingRepository.findByBusinessDate(day)).isPresent();
        assertThat(saved.getId()).isNotNull();

        assertThatThrownBy(() -> dayClosingRepository.saveAndFlush(new DayClosing(
                day, 0L, 0L,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                admin, start.plusHours(22))))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // --- Sale returns queries and constraints (TASK-27) ---

    @Test
    void saleReturnQueriesWorkWithDataAndEmptyPeriodOnPostgres() {
        User admin = userRepository.save(new User("ret_pg_admin", "hash", "Return Admin", Role.ADMIN));
        List<Product> allProducts = productRepository.findAll();
        Product milk = allProducts.get(0);  // cost 10.00, sell 15.00
        Product bread = allProducts.get(1); // cost 5.00, sell 8.00

        LocalDateTime saleTime = LocalDateTime.of(2026, 12, 1, 10, 0);
        LocalDateTime returnTime = LocalDateTime.of(2026, 12, 5, 14, 0);
        LocalDateTime from = LocalDateTime.of(2026, 12, 5, 0, 0);
        LocalDateTime to = LocalDateTime.of(2026, 12, 6, 0, 0);

        Sale sale = new Sale(cashier1, new BigDecimal("23.00"), DiscountType.AMOUNT,
                new BigDecimal("3.00"), new BigDecimal("3.00"), new BigDecimal("20.00"),
                PaymentMethod.CASH, new BigDecimal("20.00"), BigDecimal.ZERO);
        sale.setCreatedAt(saleTime);
        SaleItem milkItem = new SaleItem(milk, 1, new BigDecimal("15.00"));
        SaleItem breadItem = new SaleItem(bread, 1, new BigDecimal("8.00"));
        sale.addItem(milkItem);
        sale.addItem(breadItem);
        sale = saleRepository.saveAndFlush(sale);

        SaleReturn ret = new SaleReturn(sale, returnTime, admin, "Return test",
                new BigDecimal("23.00"), new BigDecimal("20.00"));
        ret.addItem(new SaleReturnItem(milkItem, 1, true, new BigDecimal("15.00")));
        ret.addItem(new SaleReturnItem(breadItem, 1, false, new BigDecimal("8.00")));
        saleReturnRepository.saveAndFlush(ret);

        // With data
        assertThat(saleRepository.refundsBetween(from, to)).isEqualByComparingTo("20.00");

        List<SaleReturnRepository.PaymentMethodRefundSummary> byMethod =
                saleReturnRepository.summarizeByPaymentMethodBetween(from, to);
        assertThat(byMethod).hasSize(1);
        assertThat(byMethod.get(0).getPaymentMethod()).isEqualTo(PaymentMethod.CASH);
        assertThat(byMethod.get(0).getTotal()).isEqualByComparingTo("20.00");

        SaleReturnRepository.ReturnTotals totals = saleReturnRepository.summarizeTotalsBetween(from, to);
        assertThat(totals.getGrossAmount()).isEqualByComparingTo("23.00");
        assertThat(totals.getRefundAmount()).isEqualByComparingTo("20.00");
        assertThat(totals.getRestockedKnownCost()).isEqualByComparingTo("10.00");

        List<SaleReturnRepository.ProductReturnRow> byProduct =
                saleReturnRepository.findProductReturnsBetween(from, to);
        assertThat(byProduct).hasSize(2);

        List<SaleReturn> list = saleReturnRepository.findBetween(from, to);
        assertThat(list).hasSize(1);
        assertThat(list.get(0).getReturnedBy().getUsername()).isEqualTo("ret_pg_admin");

        // Empty period
        LocalDateTime emptyFrom = LocalDateTime.of(2027, 1, 1, 0, 0);
        LocalDateTime emptyTo = LocalDateTime.of(2027, 1, 2, 0, 0);
        assertThat(saleRepository.refundsBetween(emptyFrom, emptyTo)).isEqualByComparingTo("0.00");
        assertThat(saleReturnRepository.summarizeByPaymentMethodBetween(emptyFrom, emptyTo)).isEmpty();
        SaleReturnRepository.ReturnTotals emptyTotals =
                saleReturnRepository.summarizeTotalsBetween(emptyFrom, emptyTo);
        assertThat(emptyTotals.getGrossAmount()).isEqualByComparingTo("0.00");
        assertThat(emptyTotals.getRefundAmount()).isEqualByComparingTo("0.00");
        assertThat(emptyTotals.getRestockedKnownCost()).isEqualByComparingTo("0.00");
        assertThat(saleReturnRepository.findProductReturnsBetween(emptyFrom, emptyTo)).isEmpty();
        assertThat(saleReturnRepository.findBetween(emptyFrom, emptyTo)).isEmpty();
    }

    @Test
    void returnRestoreConstraintAndRefundCheckAreEnforcedOnPostgres() {
        User admin = userRepository.save(new User("chk_pg_admin", "hash", "Check Admin", Role.ADMIN));
        Product milk = productRepository.findAll().get(0);

        // RETURN_RESTORE is accepted
        StockMovement m = new StockMovement(milk, MovementType.RETURN_RESTORE, 1, 51,
                "RETURN #1", admin, "Restocked");
        assertThat(stockMovementRepository.saveAndFlush(m).getId()).isNotNull();

        // Unknown movement type is refused by chk_movement_type
        assertThatThrownBy(() -> {
            entityManager.createNativeQuery(
                    "INSERT INTO stock_movements (product_id, movement_type, quantity_delta, stock_after, user_id) " +
                            "VALUES (:pid, 'UNKNOWN_TYPE', 1, 52, :uid)")
                    .setParameter("pid", milk.getId())
                    .setParameter("uid", admin.getId())
                    .executeUpdate();
            entityManager.flush();
        }).isInstanceOf(Exception.class);
    }

    @Test
    void refundCheckRefusesRefundAboveGrossOnPostgres() {
        User admin = userRepository.save(new User("chk2_pg_admin", "hash", "Check2 Admin", Role.ADMIN));
        Sale sale = new Sale(cashier1, new BigDecimal("15.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("15.00"),
                PaymentMethod.CASH, new BigDecimal("15.00"), BigDecimal.ZERO);
        sale.setCreatedAt(baseTime);
        sale = saleRepository.saveAndFlush(sale);

        SaleReturn invalid = new SaleReturn(sale, baseTime.plusHours(1), admin, "Too high",
                new BigDecimal("10.00"), new BigDecimal("12.00"));
        assertThatThrownBy(() -> saleReturnRepository.saveAndFlush(invalid))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // --- AuditRepository.search (TASK-28) ---

    @Test
    void auditSearch_handlesNullFiltersEachFilterAndAllTogetherWithSortAndPaging() {
        auditRepository.deleteAll();
        LocalDateTime t1 = LocalDateTime.of(2026, 12, 20, 10, 0);
        LocalDateTime t2 = LocalDateTime.of(2026, 12, 21, 10, 0);
        LocalDateTime t3 = LocalDateTime.of(2026, 12, 22, 10, 0);

        AuditEntry e1 = auditRepository.saveAndFlush(new AuditEntry(
                t1, "aud_pg_1", null, AuditAction.LOGIN_SUCCESS, null, null, null, "d1"));
        AuditEntry e2 = auditRepository.saveAndFlush(new AuditEntry(
                t2, "aud_pg_2", null, AuditAction.SALE_VOIDED, "SALE", 10L, "Sale #10", "d2"));
        AuditEntry e3 = auditRepository.saveAndFlush(new AuditEntry(
                t2, "aud_pg_1", null, AuditAction.SALE_VOIDED, "SALE", 11L, "Sale #11", "d3"));
        AuditEntry e4 = auditRepository.saveAndFlush(new AuditEntry(
                t3, "aud_pg_1", null, AuditAction.PRODUCT_UPDATED, "PRODUCT", 5L, "Milk", "d4"));

        Sort sort = Sort.by(Sort.Order.desc("occurredAt"), Sort.Order.desc("id"));
        var allActions = EnumSet.allOf(AuditAction.class);

        // Every optional value null, page size smaller than result
        Page<AuditEntry> allPage0 = auditRepository.search(null, null, null, allActions, PageRequest.of(0, 2, sort));
        assertThat(allPage0.getTotalElements()).isEqualTo(4);
        assertThat(allPage0.getContent()).extracting(AuditEntry::getId).containsExactly(e4.getId(), e3.getId());

        Page<AuditEntry> allPage1 = auditRepository.search(null, null, null, allActions, PageRequest.of(1, 2, sort));
        assertThat(allPage1.getContent()).extracting(AuditEntry::getId).containsExactly(e2.getId(), e1.getId());

        // Only from
        assertThat(auditRepository.search(t2, null, null, allActions, PageRequest.of(0, 10, sort)).getContent())
                .extracting(AuditEntry::getId).containsExactly(e4.getId(), e3.getId(), e2.getId());

        // Only to (exclusive)
        assertThat(auditRepository.search(null, t3, null, allActions, PageRequest.of(0, 10, sort)).getContent())
                .extracting(AuditEntry::getId).containsExactly(e3.getId(), e2.getId(), e1.getId());

        // Only username (case-insensitive)
        assertThat(auditRepository.search(null, null, "AUD_PG_2", allActions, PageRequest.of(0, 10, sort)).getContent())
                .extracting(AuditEntry::getId).containsExactly(e2.getId());

        // Only action
        assertThat(auditRepository.search(null, null, null, EnumSet.of(AuditAction.PRODUCT_UPDATED), PageRequest.of(0, 10, sort)).getContent())
                .extracting(AuditEntry::getId).containsExactly(e4.getId());

        // All filters together
        assertThat(auditRepository.search(t2, t3, "aud_pg_1", EnumSet.of(AuditAction.SALE_VOIDED), PageRequest.of(0, 10, sort)).getContent())
                .extracting(AuditEntry::getId).containsExactly(e3.getId());
    }

    // --- Sale checkout_key (TASK-31) ---

    @Test
    void checkoutKeyLookupAndUniqueConstraintWorkOnPostgres() {
        UUID key = UUID.randomUUID();
        Sale s1 = new Sale(cashier1, new BigDecimal("10.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("10.00"),
                PaymentMethod.CARD, null, null);
        s1.setCheckoutKey(key);
        s1 = saleRepository.saveAndFlush(s1);

        assertThat(saleRepository.findByCheckoutKeyAndCashierId(key, cashier1.getId()))
                .isPresent()
                .get()
                .extracting(Sale::getId)
                .isEqualTo(s1.getId());
        assertThat(saleRepository.findByCheckoutKeyAndCashierId(key, cashier2.getId())).isEmpty();

        Sale duplicate = new Sale(cashier1, new BigDecimal("10.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("10.00"),
                PaymentMethod.CARD, null, null);
        duplicate.setCheckoutKey(key);
        assertThatThrownBy(() -> saleRepository.saveAndFlush(duplicate))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void twoSalesWithNullCheckoutKeyAreAcceptedOnPostgres() {
        Sale nullKey1 = new Sale(cashier1, new BigDecimal("10.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("10.00"),
                PaymentMethod.CARD, null, null);
        Sale nullKey2 = new Sale(cashier1, new BigDecimal("12.00"), DiscountType.NONE,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("12.00"),
                PaymentMethod.CARD, null, null);

        Sale saved1 = saleRepository.saveAndFlush(nullKey1);
        Sale saved2 = saleRepository.saveAndFlush(nullKey2);

        assertThat(saved1.getCheckoutKey()).isNull();
        assertThat(saved2.getCheckoutKey()).isNull();
        assertThat(saved1.getId()).isNotEqualTo(saved2.getId());
    }
}
