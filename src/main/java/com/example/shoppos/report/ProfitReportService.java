package com.example.shoppos.report;

import com.example.shoppos.sale.SaleItemRepository;
import com.example.shoppos.sale.SaleRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class ProfitReportService {

    private static final BigDecimal ZERO_MONEY = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final int MAX_PRODUCT_ROWS = 50;

    private final SaleRepository sales;
    private final SaleItemRepository saleItems;
    private final Clock clock;

    public ProfitReportService(SaleRepository sales, SaleItemRepository saleItems, Clock clock) {
        this.sales = sales;
        this.saleItems = saleItems;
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
                    null,
                    0L,
                    List.of()
            );
        }

        LocalDateTime start = effectiveFrom.atStartOfDay();
        LocalDateTime end = effectiveTo.plusDays(1).atStartOfDay();

        SaleRepository.ProfitSummary summary = sales.summarizeCompletedBetween(start, end);
        SaleItemRepository.CostSummary costSummary = saleItems.summarizeCostsBetween(start, end);
        List<SaleItemRepository.ProductProfitRow> rawRows =
                saleItems.findProductProfits(start, end, PageRequest.of(0, MAX_PRODUCT_ROWS));

        long saleCount = summary != null ? summary.getSaleCount() : 0L;
        BigDecimal revenue = money(summary != null ? summary.getRevenue() : null);
        BigDecimal discountsGiven = money(summary != null ? summary.getDiscountTotal() : null);
        BigDecimal costOfGoods = money(costSummary != null ? costSummary.getKnownCost() : null);
        long unknownCostLines = costSummary != null ? costSummary.getUnknownCostLines() : 0L;

        BigDecimal grossProfit = revenue.subtract(costOfGoods).setScale(2, RoundingMode.HALF_UP);
        BigDecimal marginPercent = margin(grossProfit, revenue);

        List<ProductProfit> products = rawRows.stream()
                .map(row -> {
                    BigDecimal rowSales = money(row.getSalesTotal());
                    BigDecimal rowCost = money(row.getKnownCost());
                    BigDecimal rowProfit = rowSales.subtract(rowCost).setScale(2, RoundingMode.HALF_UP);
                    BigDecimal rowMargin = margin(rowProfit, rowSales);
                    return new ProductProfit(
                            row.getProductId(),
                            row.getProductName(),
                            row.getQuantitySold(),
                            rowSales,
                            rowCost,
                            rowProfit,
                            rowMargin,
                            row.getUnknownCostLines() > 0
                    );
                })
                .toList();

        return new ProfitReport(
                effectiveFrom,
                effectiveTo,
                false,
                saleCount,
                revenue,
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
        if (revenue.compareTo(BigDecimal.ZERO) == 0) {
            return null;
        }
        return profit.multiply(HUNDRED).divide(revenue, 1, RoundingMode.HALF_UP);
    }

    public record ProfitReport(
            LocalDate from,
            LocalDate to,
            boolean dateRangeInvalid,
            long saleCount,
            BigDecimal revenue,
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
