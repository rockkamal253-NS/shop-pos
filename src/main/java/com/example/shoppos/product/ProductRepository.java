package com.example.shoppos.product;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ProductRepository extends JpaRepository<Product, Long> {

    boolean existsBySkuIgnoreCase(String sku);

    boolean existsByBarcodeIgnoreCase(String barcode);

    boolean existsBySkuIgnoreCaseAndIdNot(String sku, Long id);

    boolean existsByBarcodeIgnoreCaseAndIdNot(String barcode, Long id);

    boolean existsByCategoryId(Long categoryId);

    Optional<Product> findByBarcode(String barcode);

    Optional<Product> findBySkuIgnoreCase(String sku);

    /** All products, also inactive ones. */
    default Page<Product> search(String q, Pageable pageable) {
        return search(q, false, pageable);
    }

    /** Search by name, SKU or barcode fragment (case-insensitive). In the text, % and _ are normal characters. */
    default Page<Product> search(String q, boolean activeOnly, Pageable pageable) {
        String text = q == null ? null : q.replace("!", "!!").replace("%", "!%").replace("_", "!_");
        return searchEscaped(text, activeOnly, pageable);
    }

    @EntityGraph(attributePaths = "category")
    @Query("""
            select p from Product p
            where (:activeOnly = false or p.active = true)
              and (cast(:q as String) is null
                   or lower(p.name) like lower(concat('%', cast(:q as String), '%')) escape '!'
                   or lower(p.sku) like lower(concat('%', cast(:q as String), '%')) escape '!'
                   or lower(p.barcode) like lower(concat('%', cast(:q as String), '%')) escape '!')
            """)
    Page<Product> searchEscaped(@Param("q") String q, @Param("activeOnly") boolean activeOnly, Pageable pageable);

    /** Active products at or below their low-stock threshold, most critical first. */
    @EntityGraph(attributePaths = "category")
    @Query("select p from Product p where p.active = true and p.stockQuantity <= p.lowStockThreshold order by p.stockQuantity asc")
    List<Product> findLowStock(Pageable pageable);

    @Query("select count(p) from Product p where p.active = true and p.stockQuantity <= p.lowStockThreshold")
    long countLowStock();
}
