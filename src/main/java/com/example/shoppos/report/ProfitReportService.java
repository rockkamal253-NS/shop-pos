package com.example.shoppos.report;

import com.example.shoppos.sale.SaleItemRepository;
import com.example.shoppos.sale.SaleRepository;
import com.example.shoppos.sale.SaleReturnRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@PreAuthorize("hasRole('ADMIN')")
public class ProfitReportService {

    private static final BigDecimal ZERO_MONEY = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final int MAX_PRODUCT_ROWS = 50;

    private final SaleRepository sales;
    private final SaleItemRepository saleItems;
    private final SaleReturnRepository saleReturns;
    private final Clock clock;

    public ProfitReportService(SaleRepository sales,
                               SaleItemRepository saleItems,
                               SaleReturnRepository saleReturns,
                               Clock clock) {
        this.sales = sales;
        this.saleItems = saleItems;
        this.saleReturns = saleReturns;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public ProfitReport report(LocalDate from, LocalDate to) {
        LocalDate today = LocalDate.now(clock);
        LocalDate effectiveFrom = from != null ? from : today.withDayOfMonth(1);
        LocalDate effectiveTo = to != null ? to : today;

        if (effectiveFrom.isAfter(effectiveTo)) {
            return new ProfitReport(
                    effectiveFrom,
                    effectiveTo,
                    true,
                    0L,
                    ZERO_MONEY,
                    ZERO_MONEY,
                    ZERO_MONEY,
                    ZERO_MONEY,
                    ZERO_MONEY,
                    null,
                    0L,
                    List.of()
            );
        }

        LocalDateTime start = effectiveFrom.atStartOfDay();
        LocalDateTime end = effectiveTo.plusDays(1).atStartOfDay();

        SaleRepository.ProfitSummary summary = sales.summarizeCompletedBetween(start, end);
        SaleReturnRepository.ReturnTotals returnTotals = saleReturns.summarizeTotalsBetween(start, end);

        List<SaleItemRepository.ProductProfitRow> rawSales =
                saleItems.findProductProfits(start, end, Pageable.unpaged());
        List<SaleReturnRepository.ProductReturnRow> rawReturns =
                saleReturns.findProductReturnsBetween(start, end);

        long saleCount = summary != null ? summary.getSaleCount() : 0L;
        BigDecimal grossReturns = money(returnTotals != null ? returnTotals.getGrossAmount() : null);
        BigDecimal refunds = money(returnTotals != null ? returnTotals.getRefundAmount() : null);
        BigDecimal restockedCost = money(returnTotals != null ? returnTotals.getRestockedKnownCost() : null);

        BigDecimal revenue = money(summary != null ? summary.getRevenue() : null)
                .subtract(refunds)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal returnedDiscount = grossReturns.subtract(refunds).setScale(2, RoundingMode.HALF_UP);
        BigDecimal discountsGiven = money(summary != null ? summary.getDiscountTotal() : null)
                .subtract(returnedDiscount)
                .setScale(2, RoundingMode.HALF_UP);
        // The product rows hold every sold line, so their sum is the total; no second query over all sales.
        BigDecimal costOfGoods = money(rawSales.stream()
                .map(SaleItemRepository.ProductProfitRow::getKnownCost).reduce(BigDecimal.ZERO, BigDecimal::add))
                .subtract(restockedCost)
                .setScale(2, RoundingMode.HALF_UP);
        long unknownCostLines = rawSales.stream()
                .mapToLong(SaleItemRepository.ProductProfitRow::getUnknownCostLines).sum();

        BigDecimal grossProfit = revenue.subtract(costOfGoods).setScale(2, RoundingMode.HALF_UP);
        BigDecimal marginPercent = margin(grossProfit, revenue);

        Map<ProductKey, MutableProduct> merged = new LinkedHashMap<>();
        for (SaleItemRepository.ProductProfitRow row : rawSales) {
            ProductKey key = new ProductKey(row.getProductId(), row.getProductName());
            MutableProduct acc = merged.computeIfAbsent(key, k -> new MutableProduct());
            acc.quantity += row.getQuantitySold();
            acc.sales = acc.sales.add(money(row.getSalesTotal()));
            acc.cost = acc.cost.add(money(row.getKnownCost()));
            acc.unknownCostLines += row.getUnknownCostLines();
        }
        for (SaleReturnRepository.ProductReturnRow row : rawReturns) {
            ProductKey key = new ProductKey(row.getProductId(), row.getProductName());
            MutableProduct acc = merged.computeIfAbsent(key, k -> new MutableProduct());
            acc.quantity -= row.getQuantityReturned();
            acc.sales = acc.sales.subtract(money(row.getGrossReturned()));
            acc.cost = acc.cost.subtract(money(row.getRestockedKnownCost()));
        }

        List<ProductProfit> products = merged.entrySet().stream()
                .map(entry -> {
                    ProductKey key = entry.getKey();
                    MutableProduct acc = entry.getValue();
                    BigDecimal rowSales = acc.sales.setScale(2, RoundingMode.HALF_UP);
                    BigDecimal rowCost = acc.cost.setScale(2, RoundingMode.HALF_UP);
                    BigDecimal rowProfit = rowSales.subtract(rowCost).setScale(2, RoundingMode.HALF_UP);
                    BigDecimal rowMargin = margin(rowProfit, rowSales);
                    return new ProductProfit(
                            key.productId(),
                            key.productName(),
                            acc.quantity,
                            rowSales,
                            rowCost,
                            rowProfit,
                            rowMargin,
                            acc.unknownCostLines > 0
                    );
                })
                .sorted(Comparator.comparing(ProductProfit::profit).reversed()
                        .thenComparing(ProductProfit::sales, Comparator.reverseOrder())
                        .thenComparing(ProductProfit::productName, Comparator.nullsLast(String::compareTo)))
                .limit(MAX_PRODUCT_ROWS)
                .toList();

        return new ProfitReport(
                effectiveFrom,
                effectiveTo,
                false,
                saleCount,
                revenue,
                refunds,
                discountsGiven,
                costOfGoods,
                grossProfit,
                marginPercent,
                unknownCostLines,
                products
        );
    }

    private static BigDecimal money(BigDecimal value) {
        return value == null ? ZERO_MONEY : value.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal margin(BigDecimal profit, BigDecimal revenue) {
        if (revenue.compareTo(BigDecimal.ZERO) <= 0) {
            return null;
        }
        return profit.multiply(HUNDRED).divide(revenue, 1, RoundingMode.HALF_UP);
    }

    private record ProductKey(Long productId, String productName) {
    }

    private static final class MutableProduct {
        long quantity;
        BigDecimal sales = ZERO_MONEY;
        BigDecimal cost = ZERO_MONEY;
        long unknownCostLines;
    }

    public record ProfitReport(
            LocalDate from,
            LocalDate to,
            boolean dateRangeInvalid,
            long saleCount,
            BigDecimal revenue,
            BigDecimal refunds,
            BigDecimal discountsGiven,
            BigDecimal costOfGoods,
            BigDecimal grossProfit,
            BigDecimal marginPercent,
            long unknownCostLines,
            List<ProductProfit> products
    ) {
    }

    public record ProductProfit(
            Long productId,
            String productName,
            long quantitySold,
            BigDecimal sales,
            BigDecimal cost,
            BigDecimal profit,
            BigDecimal marginPercent,
            boolean partlyUnknownCost
    ) {
    }
}
