package com.example.shoppos.inventory;

import com.example.shoppos.audit.AuditAction;
import com.example.shoppos.audit.AuditService;
import com.example.shoppos.common.format.FormatService;
import com.example.shoppos.common.web.BusinessRuleException;
import com.example.shoppos.common.web.NotFoundException;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
import com.example.shoppos.user.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InventoryService {

    private static final int PAGE_SIZE = 25;

    private final StockMovementRepository movements;
    private final ProductRepository products;
    private final AuditService auditService;

    public InventoryService(StockMovementRepository movements, ProductRepository products, AuditService auditService) {
        this.movements = movements;
        this.products = products;
        this.auditService = auditService;
    }

    /** Manual adjustment (receive / correction / damage) with a mandatory reason. */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public Product adjust(StockAdjustForm form, User user) {
        if (form.getQuantity() == null || form.getQuantity() < 1) {
            throw new BusinessRuleException("Quantity must be at least 1.");
        }
        if (form.getType() == null) {
            throw new BusinessRuleException("Choose an adjustment type.");
        }
        if (form.getProductId() == null) {
            throw new NotFoundException("Product not found.");
        }
        Product product = products.findById(form.getProductId())
                .orElseThrow(() -> new NotFoundException("Product not found."));

        int delta = switch (form.getType()) {
            case RECEIVE -> form.getQuantity();
            case DAMAGE -> -form.getQuantity();
            case CORRECTION -> form.getDirection() == StockAdjustForm.Direction.INCREASE
                    ? form.getQuantity() : -form.getQuantity();
            case SALE, VOID_RESTORE, RETURN_RESTORE -> throw new BusinessRuleException(
                    "This adjustment type is reserved for sales.");
        };

        int newStock = product.getStockQuantity() + delta;
        if (newStock < 0) {
            throw new BusinessRuleException(
                    "Adjustment would leave " + FormatService.isolate(product.getName()) + " with negative stock (current: "
                            + product.getStockQuantity() + ").");
        }
        product.setStockQuantity(newStock);
        movements.save(new StockMovement(product, form.getType(), delta, newStock, "MANUAL", user, form.getNote()));
        String note = form.getNote() != null ? form.getNote() : "";
        if (note.length() > 200) {
            note = note.substring(0, 200);
        }
        String details = "type=" + form.getType() + " delta=" + delta + " newStock=" + newStock + " note=" + note;
        auditService.record(AuditAction.STOCK_ADJUSTED, "PRODUCT", product.getId(), product.getName(), details);
        return product;
    }

    /** System-side movement record (sale, void restore). Must be called within the caller's transaction. */
    @Transactional
    public void record(Product product, MovementType type, int delta, String reference, User user, String note) {
        movements.save(new StockMovement(product, type, delta, product.getStockQuantity(), reference, user, note));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public Page<StockMovement> movements(Long productId, int page) {
        return movements.findByProductIdOrderByCreatedAtDesc(productId,
                PageRequest.of(Math.max(0, page), PAGE_SIZE));
    }
}
