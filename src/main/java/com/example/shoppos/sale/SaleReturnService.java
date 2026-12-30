package com.example.shoppos.sale;

import com.example.shoppos.day.BusinessDays;
import com.example.shoppos.audit.AuditAction;
import com.example.shoppos.audit.AuditService;
import com.example.shoppos.common.format.FormatService;
import com.example.shoppos.common.web.BusinessRuleException;
import com.example.shoppos.common.web.NotFoundException;
import com.example.shoppos.inventory.InventoryService;
import com.example.shoppos.inventory.MovementType;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
import com.example.shoppos.user.User;
import org.hibernate.Hibernate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@PreAuthorize("hasRole('ADMIN')")
public class SaleReturnService {

    static final String STALE_SALE_MESSAGE =
            "This sale changed since you opened the page. Check it and try again.";

    private final SaleRepository sales;
    private final SaleReturnRepository saleReturns;
    private final ProductRepository products;
    private final InventoryService inventory;
    private final AuditService auditService;
    private final BusinessDays days;
    private final int returnWindowDays;

    public SaleReturnService(SaleRepository sales,
                             SaleReturnRepository saleReturns,
                             ProductRepository products,
                             InventoryService inventory,
                             AuditService auditService,
                             BusinessDays days,
                             @Value("${app.return-window-days:14}") int returnWindowDays) {
        if (returnWindowDays < 0) {
            throw new IllegalArgumentException("app.return-window-days must be 0 or greater.");
        }
        this.sales = sales;
        this.saleReturns = saleReturns;
        this.products = products;
        this.inventory = inventory;
        this.auditService = auditService;
        this.days = days;
        this.returnWindowDays = returnWindowDays;
    }

    public int getReturnWindowDays() {
        return returnWindowDays;
    }

    /** Returns null if the sale can still be returned, or a user-facing refusal message otherwise. */
    public String checkEligibility(Sale sale) {
        if (sale.isVoided()) {
            return "This sale has been voided, so items cannot be returned.";
        }
        if (isTooOld(sale)) {
            return "This sale is older than the " + returnWindowDays + "-day return limit.";
        }
        if (sale.isFullyReturned()) {
            return "All items from this sale have already been returned.";
        }
        if (days.isTodayClosed()) {
            return BusinessDays.TODAY_CLOSED;
        }
        return null;
    }

    public boolean isTooOld(Sale sale) {
        LocalDate saleDate = sale.getCreatedAt().toLocalDate();
        return days.today().isAfter(saleDate.plusDays(returnWindowDays));
    }

    @Transactional
    public SaleReturn returnItems(Long saleId, SaleReturnForm form, User admin) {
        LocalDateTime now = days.startChange();
        Sale sale = sales.findForUpdateById(saleId)
                .orElseThrow(() -> new NotFoundException("Sale not found."));
        Hibernate.initialize(sale.getItems());
        Hibernate.initialize(sale.getReturns());
        sale.getReturns().forEach(r -> Hibernate.initialize(r.getItems()));

        if (form == null) {
            throw new BusinessRuleException("Select at least one item to return.");
        }
        if (form.getVersion() == null || !Objects.equals(sale.getVersion(), form.getVersion())) {
            throw new StaleSaleException(STALE_SALE_MESSAGE);
        }
        if (sale.isVoided()) {
            throw new BusinessRuleException("This sale has been voided, so items cannot be returned.");
        }
        if (isTooOld(sale)) {
            throw new BusinessRuleException("This sale is older than the " + returnWindowDays + "-day return limit.");
        }

        String trimmedReason = form.getReason() == null ? "" : form.getReason().trim();
        if (trimmedReason.isEmpty()) {
            throw new BusinessRuleException("A reason is required to return items.");
        }
        if (trimmedReason.length() > 255) {
            throw new BusinessRuleException("The reason can be at most 255 characters.");
        }

        Map<Long, SaleItem> itemsById = sale.getItems().stream()
                .collect(Collectors.toMap(SaleItem::getId, Function.identity()));

        Set<Long> seenItemIds = new HashSet<>();
        List<SelectedLine> selected = new ArrayList<>();
        int totalUnits = 0;
        int restockedUnits = 0;

        for (SaleReturnForm.Line line : form.getLines()) {
            if (line == null) {
                continue;
            }
            Long itemId = line.getSaleItemId();
            if (itemId == null || !itemsById.containsKey(itemId)) {
                throw new BusinessRuleException("One of the selected items is not part of this sale.");
            }
            if (!seenItemIds.add(itemId)) {
                throw new BusinessRuleException("An item was listed more than once in the return.");
            }
            Integer qtyObj = line.getQuantity();
            if (qtyObj == null || qtyObj == 0) {
                continue;
            }
            if (qtyObj < 0) {
                throw new BusinessRuleException("Return quantity cannot be negative.");
            }
            SaleItem saleItem = itemsById.get(itemId);
            int remaining = sale.remainingQuantity(saleItem);
            if (qtyObj > remaining) {
                throw new BusinessRuleException(
                        "Cannot return " + qtyObj + " of \"" + FormatService.isolate(saleItem.getProductName())
                                + "\" (" + remaining + " left to return).");
            }
            selected.add(new SelectedLine(saleItem, qtyObj, line.isRestock()));
            totalUnits += qtyObj;
            if (line.isRestock()) {
                restockedUnits += qtyObj;
            }
        }

        if (selected.isEmpty()) {
            throw new BusinessRuleException("Enter a quantity above 0 for at least one item.");
        }

        // Verify all restocked products still exist before writing anything.
        List<Long> restockProductIds = selected.stream()
                .filter(SelectedLine::restock)
                .map(l -> l.saleItem().getProductId())
                .distinct()
                .sorted()
                .toList();
        Map<Long, Product> productMap = restockProductIds.isEmpty()
                ? Map.of()
                : products.findAllById(restockProductIds).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));
        for (SelectedLine line : selected) {
            if (line.restock() && !productMap.containsKey(line.saleItem().getProductId())) {
                throw new BusinessRuleException(
                        "Product \"" + FormatService.isolate(line.saleItem().getProductName())
                                + "\" no longer exists — stock cannot be restored.");
            }
        }

        BigDecimal previousGross = sale.getReturns().stream()
                .map(SaleReturn::getGrossAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal previousRefunded = sale.getRefundedTotal();

        BigDecimal thisGross = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        for (SelectedLine line : selected) {
            thisGross = thisGross.add(SalePricing.lineTotal(line.saleItem().getUnitPrice(), line.quantity()));
        }
        BigDecimal totalGrossSoFar = previousGross.add(thisGross).setScale(2, RoundingMode.HALF_UP);
        BigDecimal totalRefundSoFar = SalePricing.refundSoFar(sale.getTotal(), sale.getSubtotal(), totalGrossSoFar);
        BigDecimal thisRefund = totalRefundSoFar.subtract(previousRefunded).setScale(2, RoundingMode.HALF_UP);

        SaleReturn saleReturn = new SaleReturn(sale, now, admin, trimmedReason, thisGross, thisRefund);
        for (SelectedLine line : selected) {
            BigDecimal lineTotal = SalePricing.lineTotal(line.saleItem().getUnitPrice(), line.quantity());
            saleReturn.addItem(new SaleReturnItem(line.saleItem(), line.quantity(), line.restock(), lineTotal));
        }

        saleReturn = saleReturns.saveAndFlush(saleReturn);
        sale.getReturns().add(saleReturn);

        // Restock in product id order so concurrent transactions lock products consistently.
        List<SelectedLine> sortedRestocks = selected.stream()
                .filter(SelectedLine::restock)
                .sorted(Comparator.comparing(l -> l.saleItem().getProductId()))
                .toList();
        String reference = "RETURN #" + saleReturn.getId();
        for (SelectedLine line : sortedRestocks) {
            Product product = productMap.get(line.saleItem().getProductId());
            product.setStockQuantity(product.getStockQuantity() + line.quantity());
            products.saveAndFlush(product);
            inventory.record(product, MovementType.RETURN_RESTORE, line.quantity(), reference, admin, trimmedReason);
        }

        auditService.record(AuditAction.SALE_RETURNED, "SALE", sale.getId(),
                "Sale #" + sale.getId(),
                "refund=" + thisRefund.toPlainString()
                        + " payment=" + sale.getPaymentMethod().name()
                        + " units=" + totalUnits
                        + " restocked=" + restockedUnits
                        + " reason=" + trimmedReason);

        return saleReturn;
    }

    private record SelectedLine(SaleItem saleItem, int quantity, boolean restock) {
    }

    public static class StaleSaleException extends BusinessRuleException {
        public StaleSaleException(String message) {
            super(message);
        }
    }
}
