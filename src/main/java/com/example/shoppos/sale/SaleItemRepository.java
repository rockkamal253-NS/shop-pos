package com.example.shoppos.sale;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public interface SaleItemRepository extends JpaRepository<SaleItem, Long> {

    boolean existsByProductId(Long productId);

    @Query("""
            select si.productId as productId, si.productName as productName,
                   sum(si.quantity) as quantitySold, sum(si.lineTotal) as revenue
            from SaleItem si join si.sale s
            where s.status = 'COMPLETED' and s.createdAt >= :since
            group by si.productId, si.productName
            order by quantitySold desc
            """)
    List<TopProduct> findTopProducts(@Param("since") LocalDateTime since, Pageable pageable);

    interface TopProduct {
        Long getProductId();

        String getProductName();

        long getQuantitySold();

        BigDecimal getRevenue();
    }

    @Query("""
            select coalesce(sum(si.quantity * si.unitCost), 0) as knownCost,
                   coalesce(sum(case when si.unitCost is null then 1 else 0 end), 0) as unknownCostLines
            from SaleItem si join si.sale s
            where s.status = 'COMPLETED' and s.createdAt >= :from and s.createdAt < :to
            """)
    CostSummary summarizeCostsBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("""
            select si.productId as productId,
                   si.productName as productName,
                   coalesce(sum(si.quantity), 0) as quantitySold,
                   coalesce(sum(si.lineTotal), 0) as salesTotal,
                   coalesce(sum(si.quantity * si.unitCost), 0) as knownCost,
                   coalesce(sum(si.lineTotal), 0) - coalesce(sum(si.quantity * si.unitCost), 0) as profit,
                   coalesce(sum(case when si.unitCost is null then 1 else 0 end), 0) as unknownCostLines
            from SaleItem si join si.sale s
            where s.status = 'COMPLETED' and s.createdAt >= :from and s.createdAt < :to
            group by si.productId, si.productName
            order by profit desc, salesTotal desc, si.productName asc
            """)
    List<ProductProfitRow> findProductProfits(@Param("from") LocalDateTime from,
                                              @Param("to") LocalDateTime to,
                                              Pageable pageable);

    interface CostSummary {
        BigDecimal getKnownCost();

        long getUnknownCostLines();
    }

    interface ProductProfitRow {
        Long getProductId();

        String getProductName();

        long getQuantitySold();

        BigDecimal getSalesTotal();

        BigDecimal getKnownCost();

        BigDecimal getProfit();

        long getUnknownCostLines();
    }
}
