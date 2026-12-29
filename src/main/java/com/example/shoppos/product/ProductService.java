package com.example.shoppos.product;

import com.example.shoppos.audit.AuditAction;
import com.example.shoppos.audit.AuditService;
import com.example.shoppos.common.web.BusinessRuleException;
import com.example.shoppos.common.web.DuplicateValueException;
import com.example.shoppos.common.web.NotFoundException;
import com.example.shoppos.inventory.InventoryService;
import com.example.shoppos.inventory.MovementType;
import com.example.shoppos.inventory.StockMovementRepository;
import com.example.shoppos.sale.SaleItemRepository;
import com.example.shoppos.user.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Service
@PreAuthorize("hasRole('ADMIN')")
public class ProductService {

    public static final int PAGE_SIZE = 20;
    private static final int MAX_QUERY_LENGTH = 100;

    private final ProductRepository products;
    private final CategoryRepository categories;
    private final InventoryService inventory;
    private final SaleItemRepository saleItems;
    private final com.example.shoppos.inventory.StockMovementRepository movements;
    private final AuditService auditService;

    public ProductService(ProductRepository products, CategoryRepository categories,
                          InventoryService inventory, SaleItemRepository saleItems,
                          StockMovementRepository movements, AuditService auditService) {
        this.products = products;
        this.categories = categories;
        this.inventory = inventory;
        this.saleItems = saleItems;
        this.movements = movements;
        this.auditService = auditService;
    }

    /** Cashiers see the product list too; the page hides the cost prices from them. */
    @PreAuthorize("hasAnyRole('ADMIN', 'CASHIER')")
    @Transactional(readOnly = true)
    public Page<Product> search(String query, int page) {
        String q = (query == null || query.isBlank()) ? null : query.trim();
        if (q != null && q.length() > MAX_QUERY_LENGTH) {
            q = q.substring(0, MAX_QUERY_LENGTH);
        }
        return products.search(q, PageRequest.of(Math.max(0, page), PAGE_SIZE, Sort.by(Sort.Direction.ASC, "name")));
    }

    @Transactional
    public Product create(ProductForm form, User currentUser) {
        validateUniqueness(form, null);
        Category category = categories.findById(form.getCategoryId())
                .orElseThrow(() -> new NotFoundException("Category not found."));

        Product product = new Product(form.getName().trim(), form.getSku().trim(), form.getBarcode().trim(),
                category, form.getCostPrice(), form.getSellPrice(),
                form.getStockQuantity(), form.getLowStockThreshold(), form.isActive());
        product = products.save(product);

        if (product.getStockQuantity() > 0) {
            inventory.record(product, MovementType.RECEIVE, product.getStockQuantity(), "INITIAL",
                    currentUser, "Initial stock on product creation");
        }
        auditService.record(AuditAction.PRODUCT_CREATED, "PRODUCT", product.getId(), product.getName(), null);
        return product;
    }

    /** Every product by name, to choose from. */
    @Transactional(readOnly = true)
    public List<Product> listAll() {
        return products.findAll(Sort.by(Sort.Direction.ASC, "name"));
    }

    @Transactional(readOnly = true)
    public Optional<Product> find(Long id) {
        return products.findById(id);
    }

    @Transactional(readOnly = true)
    public Product get(Long id) {
        return products.findById(id).orElseThrow(() -> new NotFoundException("Product not found."));
    }

    @Transactional
    public Product update(Long id, ProductForm form) {
        validateUniqueness(form, id);
        Product product = get(id);
        if (form.getVersion() != null && !form.getVersion().equals(product.getVersion())) {
            throw new ObjectOptimisticLockingFailureException(Product.class, id);
        }
        Category category = categories.findById(form.getCategoryId())
                .orElseThrow(() -> new NotFoundException("Category not found."));

        String newName = form.getName().trim();
        String newSku = form.getSku().trim();
        String newBarcode = form.getBarcode().trim();
        BigDecimal newCost = scalePrice(form.getCostPrice());
        BigDecimal newSell = scalePrice(form.getSellPrice());
        int newLowStock = form.getLowStockThreshold();
        boolean newActive = form.isActive();

        List<String> changes = collectChanges(product, newName, newSku, newBarcode, category,
                newCost, newSell, newLowStock, newActive);

        product.setName(newName);
        product.setSku(newSku);
        product.setBarcode(newBarcode);
        product.setCategory(category);
        product.setCostPrice(form.getCostPrice());
        product.setSellPrice(form.getSellPrice());
        product.setLowStockThreshold(newLowStock);
        product.setActive(newActive);
        // Stock is intentionally NOT changed here — adjustments keep the movement history accurate.
        Product saved = products.save(product);
        if (!changes.isEmpty()) {
            auditService.record(AuditAction.PRODUCT_UPDATED, "PRODUCT", saved.getId(), saved.getName(),
                    String.join("; ", changes));
        }
        return saved;
    }

    @Transactional
    public void delete(Long id) {
        Product product = get(id);
        if (saleItems.existsByProductId(id)) {
            throw new BusinessRuleException(
                    "\"" + product.getName() + "\" has recorded sales. Deactivate it instead of deleting.");
        }
        if (movements.existsByProductId(id)) {
            throw new BusinessRuleException(
                    "\"" + product.getName() + "\" has stock movement history. Deactivate it instead of deleting.");
        }
        products.delete(product);
        products.flush(); // force FK check inside this method so we can give a friendly error
        auditService.record(AuditAction.PRODUCT_DELETED, "PRODUCT", id, product.getName(), null);
    }

    private static List<String> collectChanges(Product product, String newName, String newSku, String newBarcode,
                                               Category newCategory, BigDecimal newCost, BigDecimal newSell,
                                               int newLowStock, boolean newActive) {
        List<String> changes = new ArrayList<>();
        if (!Objects.equals(product.getName(), newName)) {
            changes.add("name " + product.getName() + " -> " + newName);
        }
        if (!Objects.equals(product.getSku(), newSku)) {
            changes.add("sku " + product.getSku() + " -> " + newSku);
        }
        if (!Objects.equals(product.getBarcode(), newBarcode)) {
            changes.add("barcode " + product.getBarcode() + " -> " + newBarcode);
        }
        String oldCat = product.getCategory() != null ? product.getCategory().getName() : "";
        String newCat = newCategory.getName();
        if (!Objects.equals(oldCat, newCat)) {
            changes.add("category " + oldCat + " -> " + newCat);
        }
        BigDecimal oldCost = scalePrice(product.getCostPrice());
        if (oldCost != null && newCost != null ? oldCost.compareTo(newCost) != 0 : !Objects.equals(oldCost, newCost)) {
            changes.add("costPrice " + oldCost + " -> " + newCost);
        }
        BigDecimal oldSell = scalePrice(product.getSellPrice());
        if (oldSell != null && newSell != null ? oldSell.compareTo(newSell) != 0 : !Objects.equals(oldSell, newSell)) {
            changes.add("sellPrice " + oldSell + " -> " + newSell);
        }
        if (product.getLowStockThreshold() != newLowStock) {
            changes.add("lowStockThreshold " + product.getLowStockThreshold() + " -> " + newLowStock);
        }
        if (product.isActive() != newActive) {
            changes.add("active " + product.isActive() + " -> " + newActive);
        }
        return changes;
    }

    private static BigDecimal scalePrice(BigDecimal price) {
        return price != null ? price.setScale(2, RoundingMode.HALF_UP) : null;
    }

    /** Compares the trimmed values, because those are the ones that get saved. */
    private void validateUniqueness(ProductForm form, Long excludeId) {
        String sku = form.getSku().trim();
        String barcode = form.getBarcode().trim();
        if (excludeId == null ? products.existsBySkuIgnoreCase(sku)
                              : products.existsBySkuIgnoreCaseAndIdNot(sku, excludeId)) {
            throw new DuplicateValueException("sku", "This SKU is already used by another product.");
        }
        if (excludeId == null ? products.existsByBarcodeIgnoreCase(barcode)
                              : products.existsByBarcodeIgnoreCaseAndIdNot(barcode, excludeId)) {
            throw new DuplicateValueException("barcode", "This barcode is already used by another product.");
        }
    }
}
