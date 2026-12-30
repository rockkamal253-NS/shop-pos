package com.example.shoppos.day;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface DayClosingRepository extends JpaRepository<DayClosing, Long> {

    Optional<DayClosing> findByBusinessDate(LocalDate businessDate);

    boolean existsByBusinessDate(LocalDate businessDate);

    /** Closed days whose sales, voids or returns are not the ones that were saved at the closing. */
    @Query(nativeQuery = true, value = """
            select c.business_date
            from day_closings c
            left join (select cast(created_at as date) as sale_day, count(*) as sale_count,
                              sum(case when payment_method = 'CASH' then total else 0 end) as cash,
                              sum(case when payment_method = 'CARD' then total else 0 end) as card
                       from sales group by cast(created_at as date)) s on s.sale_day = c.business_date
            left join (select b.back_day, sum(b.voided) as void_count, sum(b.cash) as cash, sum(b.card) as card
                       from (select cast(voided_at as date) as back_day, 1 as voided,
                                    case when payment_method = 'CASH' then total else 0 end as cash,
                                    case when payment_method = 'CARD' then total else 0 end as card
                             from sales where status = 'VOIDED'
                             union all
                             select cast(r.created_at as date), 0,
                                    case when o.payment_method = 'CASH' then r.refund_amount else 0 end,
                                    case when o.payment_method = 'CARD' then r.refund_amount else 0 end
                             from sale_returns r join sales o on o.id = r.sale_id) b
                       group by b.back_day) v on v.back_day = c.business_date
            where c.sale_count <> coalesce(s.sale_count, 0) or c.void_count <> coalesce(v.void_count, 0)
               or c.cash_sales <> coalesce(s.cash, 0) or c.card_sales <> coalesce(s.card, 0)
               or c.cash_refunds <> coalesce(v.cash, 0) or c.card_refunds <> coalesce(v.card, 0)
            order by c.business_date
            """)
    List<LocalDate> findChangedDays();
}
