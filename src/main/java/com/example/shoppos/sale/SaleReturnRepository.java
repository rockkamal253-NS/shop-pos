package com.example.shoppos.sale;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public interface SaleReturnRepository extends JpaRepository<SaleReturn, Long> {

    @Query("""
            select s.paymentMethod as paymentMethod,
                   count(r) as returnCount,
                   coalesce(sum(r.refundAmount), 0) as total
            from SaleReturn r join r.sale s
            where r.createdAt >= :from and r.createdAt < :to
            group by s.paymentMethod
            """)
    List<PaymentMethodRefundSummary> summarizeByPaymentMethodBetween(@Param("from") LocalDateTime from,
                                                                     @Param("to") LocalDateTime to);

    @Query("""
            select coalesce(sum(r.grossAmount), 0) as grossAmount,
                   coalesce(sum(r.refundAmount), 0) as refundAmount,
                   coalesce((select sum(case when ri.restocked = true then ri.quantity * si.unitCost else 0 end)
                             from SaleReturnItem ri join ri.saleReturn r2 join ri.saleItem si
                             where r2.createdAt >= :from and r2.createdAt < :to), 0) as restockedKnownCost
            from SaleReturn r
            where r.createdAt >= :from and r.createdAt < :to
            """)
    ReturnTotals summarizeTotalsBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("""
            select si.productId as productId,
                   si.productName as productName,
                   coalesce(sum(ri.quantity), 0) as quantityReturned,
                   coalesce(sum(ri.lineTotal), 0) as grossReturned,
                   coalesce(sum(case when ri.restocked = true then ri.quantity * si.unitCost else 0 end), 0) as restockedKnownCost
            from SaleReturnItem ri join ri.saleReturn r join ri.saleItem si
            where r.createdAt >= :from and r.createdAt < :to
            group by si.productId, si.productName
            """)
    List<ProductReturnRow> findProductReturnsBetween(@Param("from") LocalDateTime from,
                                                     @Param("to") LocalDateTime to);

    @EntityGraph(attributePaths = {"sale", "returnedBy"})
    @Query("""
            select r from SaleReturn r
            where r.createdAt >= :from and r.createdAt < :to
            order by r.createdAt asc, r.id asc
            """)
    List<SaleReturn> findBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    interface PaymentMethodRefundSummary {
        PaymentMethod getPaymentMethod();

        long getReturnCount();

        BigDecimal getTotal();
    }

    interface ReturnTotals {
        BigDecimal getGrossAmount();

        BigDecimal getRefundAmount();

        BigDecimal getRestockedKnownCost();
    }

    interface ProductReturnRow {
        Long getProductId();

        String getProductName();

        long getQuantityReturned();

        BigDecimal getGrossReturned();

        BigDecimal getRestockedKnownCost();
    }
}
