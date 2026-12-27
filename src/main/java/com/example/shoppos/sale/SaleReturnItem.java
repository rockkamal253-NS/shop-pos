package com.example.shoppos.sale;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.math.BigDecimal;

/** A single line inside a {@link SaleReturn}. */
@Entity
@Table(name = "sale_return_items")
public class SaleReturnItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "return_id", nullable = false)
    private SaleReturn saleReturn;

    @ManyToOne(optional = false, fetch = FetchType.EAGER)
    @JoinColumn(name = "sale_item_id", nullable = false)
    private SaleItem saleItem;

    @Column(nullable = false)
    private int quantity;

    @Column(nullable = false)
    private boolean restocked;

    @Column(name = "line_total", nullable = false, precision = 12, scale = 2)
    private BigDecimal lineTotal;

    protected SaleReturnItem() {
    }

    public SaleReturnItem(SaleItem saleItem, int quantity, boolean restocked, BigDecimal lineTotal) {
        this.saleItem = saleItem;
        this.quantity = quantity;
        this.restocked = restocked;
        this.lineTotal = lineTotal;
    }

    public Long getId() {
        return id;
    }

    public SaleReturn getSaleReturn() {
        return saleReturn;
    }

    void setSaleReturn(SaleReturn saleReturn) {
        this.saleReturn = saleReturn;
    }

    public SaleItem getSaleItem() {
        return saleItem;
    }

    public int getQuantity() {
        return quantity;
    }

    public boolean isRestocked() {
        return restocked;
    }

    public BigDecimal getLineTotal() {
        return lineTotal;
    }
}
