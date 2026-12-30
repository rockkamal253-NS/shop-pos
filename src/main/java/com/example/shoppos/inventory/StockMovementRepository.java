package com.example.shoppos.inventory;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface StockMovementRepository extends JpaRepository<StockMovement, Long> {

    boolean existsByProductId(Long productId);

    @EntityGraph(attributePaths = {"product", "user"})
    Page<StockMovement> findByProductIdOrderByCreatedAtDesc(Long productId, Pageable pageable);

    /** One statement, so a sale made at the same moment cannot look like a difference. */
    @Query("""
            select p.id as productId, p.name as productName, p.stockQuantity as stock,
                   coalesce(sum(m.quantityDelta), 0) as movementSum
            from Product p left join StockMovement m on m.product = p
            group by p.id, p.name, p.stockQuantity
            having p.stockQuantity <> coalesce(sum(m.quantityDelta), 0)
            order by p.id
            """)
    List<StockDifference> findStockDifferences();

    /** Sold, voided and restocked items whose number is not the same in the sales and in the stock history. */
    @Query(nativeQuery = true, value = """
            select x.reference as reference, x.product_id as productId, p.name as productName,
                   cast(sum(x.in_sales) as bigint) as inSales, cast(sum(x.in_history) as bigint) as inHistory
            from (
                select 'SALE #' || i.sale_id as reference, i.product_id, i.quantity as in_sales, 0 as in_history
                from sale_items i
                union all
                select 'VOID #' || i.sale_id, i.product_id, i.quantity, 0
                from sale_items i join sales s on s.id = i.sale_id where s.status = 'VOIDED'
                union all
                select 'RETURN #' || r.return_id, i.product_id, r.quantity, 0
                from sale_return_items r join sale_items i on i.id = r.sale_item_id where r.restocked = true
                union all
                select m.reference, m.product_id, 0,
                       case when m.movement_type = 'SALE' then -m.quantity_delta else m.quantity_delta end
                from stock_movements m where m.movement_type in ('SALE', 'VOID_RESTORE', 'RETURN_RESTORE')
            ) x join products p on p.id = x.product_id
            group by x.reference, x.product_id, p.name
            having sum(x.in_sales) <> sum(x.in_history)
            order by x.product_id, x.reference
            """)
    List<HistoryDifference> findHistoryDifferences();

    interface HistoryDifference {
        String getReference();

        Long getProductId();

        String getProductName();

        long getInSales();

        long getInHistory();
    }

    interface StockDifference {
        Long getProductId();

        String getProductName();

        long getStock();

        long getMovementSum();
    }
}
