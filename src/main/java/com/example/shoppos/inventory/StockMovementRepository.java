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

    interface StockDifference {
        Long getProductId();

        String getProductName();

        long getStock();

        long getMovementSum();
    }
}
