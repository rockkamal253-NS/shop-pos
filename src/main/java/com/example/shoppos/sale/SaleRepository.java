package com.example.shoppos.sale;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SaleRepository extends JpaRepository<Sale, Long> {

    @EntityGraph(attributePaths = {"cashier", "items", "voidedBy"})
    Optional<Sale> findWithDetailsById(Long id);

    Optional<Sale> findByCheckoutKeyAndCashierId(UUID checkoutKey, Long cashierId);

    @Lock(LockModeType.OPTIMISTIC_FORCE_INCREMENT)
    @Query("select s from Sale s where s.id = :id")
    Optional<Sale> findForUpdateById(@Param("id") Long id);

    @EntityGraph(attributePaths = {"cashier"})
    @Query("""
            select s from Sale s
            where (cast(:from as LocalDateTime) is null or s.createdAt >= :from)
              and (cast(:to as LocalDateTime) is null or s.createdAt < :to)
              and (cast(:cashierId as Long) is null or s.cashier.id = :cashierId)
            """)
    Page<Sale> search(@Param("from") LocalDateTime from,
                      @Param("to") LocalDateTime to,
                      @Param("cashierId") Long cashierId,
                      Pageable pageable);

    @Query("select coalesce(sum(s.total), 0) from Sale s " +
            "where s.status = 'COMPLETED' and s.createdAt >= :from and s.createdAt < :to")
    BigDecimal revenueBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("select coalesce(sum(r.refundAmount), 0) from SaleReturn r " +
            "where r.createdAt >= :from and r.createdAt < :to")
    BigDecimal refundsBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("select count(s) from Sale s " +
            "where s.status = 'COMPLETED' and s.createdAt >= :from and s.createdAt < :to")
    long countCompletedBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("""
            select count(s) as saleCount,
                   coalesce(sum(s.total), 0) as revenue,
                   coalesce(sum(s.discountAmount), 0) as discountTotal
            from Sale s
            where s.status = 'COMPLETED' and s.createdAt >= :from and s.createdAt < :to
            """)
    ProfitSummary summarizeCompletedBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    interface ProfitSummary {
        long getSaleCount();

        BigDecimal getRevenue();

        BigDecimal getDiscountTotal();
    }

    @Query("""
            select s.paymentMethod as paymentMethod,
                   count(s) as saleCount,
                   coalesce(sum(s.total), 0) as total
            from Sale s
            where s.createdAt >= :from and s.createdAt < :to
            group by s.paymentMethod
            """)
    List<PaymentMethodSummary> summarizeSalesByPaymentMethodBetween(@Param("from") LocalDateTime from,
                                                                    @Param("to") LocalDateTime to);

    @Query("""
            select s.paymentMethod as paymentMethod,
                   count(s) as saleCount,
                   coalesce(sum(s.total), 0) as total
            from Sale s
            where s.status = 'VOIDED' and s.voidedAt >= :from and s.voidedAt < :to
            group by s.paymentMethod
            """)
    List<PaymentMethodSummary> summarizeVoidsByPaymentMethodBetween(@Param("from") LocalDateTime from,
                                                                    @Param("to") LocalDateTime to);

    @Query("""
            select s.cashier.id as cashierId,
                   s.cashier.displayName as displayName,
                   count(s) as saleCount,
                   coalesce(sum(case when s.paymentMethod = 'CASH' then s.total else 0 end), 0) as cashTotal,
                   coalesce(sum(case when s.paymentMethod = 'CARD' then s.total else 0 end), 0) as cardTotal
            from Sale s
            where s.createdAt >= :from and s.createdAt < :to
            group by s.cashier.id, s.cashier.displayName
            order by s.cashier.displayName asc, s.cashier.id asc
            """)
    List<CashierSalesSummary> summarizeCashierSalesBetween(@Param("from") LocalDateTime from,
                                                           @Param("to") LocalDateTime to);

    @EntityGraph(attributePaths = {"cashier", "voidedBy"})
    @Query("""
            select s from Sale s
            where s.status = 'VOIDED' and s.voidedAt >= :from and s.voidedAt < :to
            order by s.voidedAt asc, s.id asc
            """)
    List<Sale> findVoidedBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** Sales whose total is not the sum of their lines minus the discount. */
    @Query("""
            select s.id as saleId, s.total as total,
                   coalesce(sum(i.lineTotal), 0) - s.discountAmount as expectedTotal
            from Sale s left join s.items i
            group by s.id, s.total, s.discountAmount
            having s.total <> coalesce(sum(i.lineTotal), 0) - s.discountAmount
            order by s.id
            """)
    List<TotalDifference> findTotalDifferences();

    interface TotalDifference {
        Long getSaleId();

        BigDecimal getTotal();

        BigDecimal getExpectedTotal();
    }

    @Query("select count(c) from DayClosing c where c.businessDate = :date")
    long countClosings(@Param("date") LocalDate date);

    interface PaymentMethodSummary {
        PaymentMethod getPaymentMethod();

        long getSaleCount();

        BigDecimal getTotal();
    }

    interface CashierSalesSummary {
        Long getCashierId();

        String getDisplayName();

        long getSaleCount();

        BigDecimal getCashTotal();

        BigDecimal getCardTotal();
    }
}
