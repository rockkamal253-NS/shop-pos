package com.example.shoppos.sale;

import com.example.shoppos.user.User;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import org.hibernate.annotations.BatchSize;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** A partial (or final) return of one or more items from a completed sale. Never edited or deleted. */
@Entity
@Table(name = "sale_returns")
public class SaleReturn {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "sale_id", nullable = false)
    private Sale sale;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @ManyToOne(optional = false, fetch = FetchType.EAGER)
    @JoinColumn(name = "returned_by_id", nullable = false)
    private User returnedBy;

    @Column(nullable = false, length = 255)
    private String reason;

    @Column(name = "gross_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal grossAmount;

    @Column(name = "refund_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal refundAmount;

    @OneToMany(mappedBy = "saleReturn", cascade = CascadeType.ALL, orphanRemoval = true)
    @BatchSize(size = 50)
    @OrderBy("id")
    private List<SaleReturnItem> items = new ArrayList<>();

    protected SaleReturn() {
    }

    public SaleReturn(Sale sale, LocalDateTime createdAt, User returnedBy, String reason,
                      BigDecimal grossAmount, BigDecimal refundAmount) {
        this.sale = sale;
        this.createdAt = createdAt;
        this.returnedBy = returnedBy;
        this.reason = reason;
        this.grossAmount = grossAmount;
        this.refundAmount = refundAmount;
    }

    public void addItem(SaleReturnItem item) {
        items.add(item);
        item.setSaleReturn(this);
    }

    public Long getId() {
        return id;
    }

    public Sale getSale() {
        return sale;
    }

    void setSale(Sale sale) {
        this.sale = sale;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public User getReturnedBy() {
        return returnedBy;
    }

    public String getReason() {
        return reason;
    }

    public BigDecimal getGrossAmount() {
        return grossAmount;
    }

    public BigDecimal getRefundAmount() {
        return refundAmount;
    }

    public List<SaleReturnItem> getItems() {
        return items;
    }
}
