package com.example.shoppos.sale;

import com.example.shoppos.audit.AuditAction;
import com.example.shoppos.audit.AuditService;
import com.example.shoppos.common.format.FormatService;
import com.example.shoppos.common.web.BusinessRuleException;
import com.example.shoppos.common.web.NotFoundException;
import com.example.shoppos.inventory.InventoryService;
import com.example.shoppos.inventory.MovementType;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import org.hibernate.Hibernate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Sale completion and voiding. Both run in ONE transaction:
 * sale + snapshot items are written, stock is decremented (optimistic locking
 * on Product prevents overselling under concurrency), and a stock movement is
 * recorded for every affected product.
 */
@Service
public class SaleService {

    private final SaleRepository sales;
    private final ProductRepository products;
    private final InventoryService inventory;
    private final AuditService auditService;
    private final int maxCashierDiscountPercent;

    @Autowired
    public SaleService(SaleRepository sales, ProductRepository products, InventoryService inventory,
                       AuditService auditService,
                       @Value("${app.max-cashier-discount-percent:20}") int maxCashierDiscountPercent) {
        this.sales = sales;
        this.products = products;
        this.inventory = inventory;
        this.auditService = auditService;
        this.maxCashierDiscountPercent = maxCashierDiscountPercent;
    }

    /** Convenience constructor for tests that don't need to override the limit. */
    public SaleService(SaleRepository sales, ProductRepository products, InventoryService inventory,
                       AuditService auditService) {
        this(sales, products, inventory, auditService, 20);
    }

    /** Completes the sale without comparing the total with a page. */
    @Transactional
    public Sale completeSale(Cart cart, User cashier) {
        return completeSale(cart, cashier, null);
    }

    /**
     * @param expectedTotal the total the cashier saw; the sale is refused when it is not the total now,
     *                      because a price changed in between. Null skips this check.
     */
    @Transactional
    public Sale completeSale(Cart cart, User cashier, BigDecimal expectedTotal) {
        if (cart.isEmpty()) {
            throw new BusinessRuleException("The cart is empty.");
        }
        for (var entry : cart.getItems().entrySet()) {
            if (entry.getValue() == null || entry.getValue() < 1) {
                throw new BusinessRuleException("Invalid quantity in cart.");
            }
        }

        // 1. Load and validate everything BEFORE writing anything.
        List<Long> sortedProductIds = cart.getItems().keySet().stream().sorted().toList();
        Map<Long, Product> productMap = products.findAllById(sortedProductIds).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));

        List<String> shortages = new ArrayList<>();
        BigDecimal subtotal = BigDecimal.ZERO;

        for (Long productId : sortedProductIds) {
            Product product = productMap.get(productId);
            if (product == null) {
                throw new BusinessRuleException("A product in the cart no longer exists.");
            }
            if (!product.isActive()) {
                throw new BusinessRuleException("\"" + FormatService.isolate(product.getName()) + "\" is inactive and cannot be sold.");
            }
            int qty = cart.getItems().get(productId);
            if (product.getStockQuantity() < qty) {
                shortages.add(FormatService.isolate(product.getName()) + " (available " + product.getStockQuantity()
                        + ", requested " + qty + ")");
            }
            subtotal = subtotal.add(SalePricing.lineTotal(product.getSellPrice(), qty));
        }
        if (!shortages.isEmpty()) {
            throw new InsufficientStockException(shortages);
        }

        boolean cash = cart.getPaymentMethod() == PaymentMethod.CASH;
        SalePricing.Totals totals = SalePricing.compute(subtotal, cart.getDiscountType(),
                cart.getDiscountValue(), cash ? cart.getCashTendered() : null);
        if (subtotal.compareTo(CartService.MAX_AMOUNT) > 0 || totals.total().compareTo(CartService.MAX_AMOUNT) > 0) {
            throw new BusinessRuleException("This sale is too large for one transaction. Split it into two sales.");
        }
        // Inside the transaction: a price change after this point fails on the product version instead.
        if (expectedTotal != null && expectedTotal.compareTo(totals.total()) != 0) {
            throw new BusinessRuleException("The total changed from " + expectedTotal.toPlainString() + " to "
                    + totals.total().toPlainString() + ". Check it with the customer, then complete the sale again.");
        }
        if (cash && (cart.getCashTendered() == null || totals.changeDue().signum() < 0)) {
            throw new BusinessRuleException("Cash tendered is less than the total.");
        }

        // Enforce cashier discount cap (admins are exempt).
        if (cashier.getRole() != Role.ADMIN) {
            BigDecimal maxAllowed = SalePricing.maxCashierDiscount(subtotal, maxCashierDiscountPercent);
            if (totals.discountAmount().compareTo(maxAllowed) > 0) {
                throw new BusinessRuleException(
                        "Discounts above " + maxCashierDiscountPercent + "% need an admin.");
            }
        }

        // 2. Build the sale with price/name snapshots, then persist to obtain the ID.
        Sale sale = new Sale(cashier, totals.subtotal(), cart.getDiscountType(), cart.getDiscountValue(),
                totals.discountAmount(), totals.total(), cart.getPaymentMethod(),
                cash ? cart.getCashTendered() : null, cash ? totals.changeDue() : null);
        sale.setCheckoutKey(cart.getCheckoutKey());
        for (var entry : cart.getItems().entrySet()) {
            Product product = productMap.get(entry.getKey());
            sale.addItem(new SaleItem(product, entry.getValue(),
                    SalePricing.lineTotal(product.getSellPrice(), entry.getValue())));
        }
        sale = sales.save(sale);
        sales.flush();

        // 3. Decrement stock (version bump => concurrent sales cannot oversell) and record movements.
        String reference = "SALE #" + sale.getId();
        for (Long productId : sortedProductIds) {
            Product product = productMap.get(productId);
            int qty = cart.getItems().get(productId);
            product.setStockQuantity(product.getStockQuantity() - qty);
            products.saveAndFlush(product);
            inventory.record(product, MovementType.SALE, -qty, reference, cashier, "Sold at register");
        }
        if (totals.discountAmount().signum() > 0) {
            auditService.record(AuditAction.SALE_DISCOUNTED, "SALE", sale.getId(), "Sale #" + sale.getId(),
                    "type=" + cart.getDiscountType() + " value=" + cart.getDiscountValue().toPlainString()
                            + " discount=" + totals.discountAmount().toPlainString()
                            + " total=" + totals.total().toPlainString());
        }
        return sale;
    }

    /** ADMIN: undo a sale — restores stock and writes a VOID_RESTORE movement per item. */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public Sale voidSale(Long saleId, User admin, String reason) {
        String trimmedReason = reason == null ? "" : reason.trim();
        if (trimmedReason.isEmpty()) {
            throw new BusinessRuleException("A reason is required to void a sale.");
        }
        if (trimmedReason.length() > 255) {
            throw new BusinessRuleException("The reason can be at most 255 characters.");
        }
        Sale sale = sales.findWithDetailsById(saleId)
                .orElseThrow(() -> new NotFoundException("Sale not found."));
        if (sale.isVoided()) {
            throw new BusinessRuleException("This sale is already voided.");
        }
        Hibernate.initialize(sale.getReturns());
        if (sale.hasReturns()) {
            throw new BusinessRuleException(
                    "This sale has returned items, so it cannot be voided. Return the remaining items instead.");
        }
        // A void removes the sale from the reports of its own day; a return counts on the day of the return.
        if (isDayClosed(sale)) {
            throw new BusinessRuleException("The day of this sale is already closed. Use Return items instead.");
        }
        List<Long> productIds = sale.getItems().stream()
                .map(SaleItem::getProductId)
                .distinct()
                .sorted()
                .toList();
        Map<Long, Product> productMap = products.findAllById(productIds).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));

        List<SaleItem> sortedItems = sale.getItems().stream()
                .sorted(Comparator.comparing(SaleItem::getProductId))
                .toList();
        for (SaleItem item : sortedItems) {
            Product product = productMap.get(item.getProductId());
            if (product == null) {
                throw new BusinessRuleException(
                        "Product \"" + FormatService.isolate(item.getProductName()) + "\" no longer exists — stock cannot be restored.");
            }
            product.setStockQuantity(product.getStockQuantity() + item.getQuantity());
            products.saveAndFlush(product);
            inventory.record(product, MovementType.VOID_RESTORE, item.getQuantity(),
                    "VOID #" + sale.getId(), admin, trimmedReason);
        }
        sale.setStatus(SaleStatus.VOIDED);
        sale.setVoidedAt(LocalDateTime.now());
        sale.setVoidedBy(admin);
        sale.setVoidReason(trimmedReason);
        Sale saved = sales.save(sale);
        auditService.record(AuditAction.SALE_VOIDED, "SALE", saved.getId(),
                "Sale #" + saved.getId(),
                "total=" + saved.getTotal().toPlainString()
                        + " items=" + saved.getItems().size()
                        + " reason=" + trimmedReason);
        return saved;
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public boolean isDayClosed(Sale sale) {
        return sales.countClosings(sale.getCreatedAt().toLocalDate()) > 0;
    }

    @Transactional(readOnly = true)
    public Optional<Sale> findCompleted(UUID checkoutKey, User cashier) {
        return sales.findByCheckoutKeyAndCashierId(checkoutKey, cashier.getId());
    }

    @Transactional(readOnly = true)
    public Sale get(Long id) {
        Sale sale = sales.findWithDetailsById(id).orElseThrow(() -> new NotFoundException("Sale not found."));
        Hibernate.initialize(sale.getReturns());
        sale.getReturns().forEach(r -> Hibernate.initialize(r.getItems()));
        return sale;
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public Page<Sale> search(LocalDateTime from, LocalDateTime to, Long cashierId, int page) {
        Page<Sale> result = sales.search(from, to, cashierId, PageRequest.of(Math.max(0, page), 20, Sort.by(Sort.Direction.DESC, "createdAt")));
        result.forEach(sale -> {
            Hibernate.initialize(sale.getItems());
            Hibernate.initialize(sale.getReturns());
            sale.getReturns().forEach(r -> Hibernate.initialize(r.getItems()));
        });
        return result;
    }
}
