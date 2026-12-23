package com.example.shoppos.report;

import com.example.shoppos.user.User;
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
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "day_closings")
public class DayClosing {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "business_date", nullable = false, unique = true)
    private LocalDate businessDate;

    @Column(name = "sale_count", nullable = false)
    private long saleCount;

    @Column(name = "void_count", nullable = false)
    private long voidCount;

    @Column(name = "cash_sales", nullable = false, precision = 12, scale = 2)
    private BigDecimal cashSales;

    @Column(name = "cash_refunds", nullable = false, precision = 12, scale = 2)
    private BigDecimal cashRefunds;

    @Column(name = "card_sales", nullable = false, precision = 12, scale = 2)
    private BigDecimal cardSales;

    @Column(name = "card_refunds", nullable = false, precision = 12, scale = 2)
    private BigDecimal cardRefunds;

    @Column(name = "opening_float", nullable = false, precision = 12, scale = 2)
    private BigDecimal openingFloat;

    @Column(name = "expected_cash", nullable = false, precision = 12, scale = 2)
    private BigDecimal expectedCash;

    @Column(name = "counted_cash", nullable = false, precision = 12, scale = 2)
    private BigDecimal countedCash;

    @Column(name = "cash_difference", nullable = false, precision = 12, scale = 2)
    private BigDecimal cashDifference;

    @ManyToOne(optional = false, fetch = FetchType.EAGER)
    @JoinColumn(name = "closed_by_id", nullable = false)
    private User closedBy;

    @Column(name = "closed_at", nullable = false)
    private LocalDateTime closedAt;

    protected DayClosing() {
    }

    public DayClosing(LocalDate businessDate,
                      long saleCount,
                      long voidCount,
                      BigDecimal cashSales,
                      BigDecimal cashRefunds,
                      BigDecimal cardSales,
                      BigDecimal cardRefunds,
                      BigDecimal openingFloat,
                      BigDecimal expectedCash,
                      BigDecimal countedCash,
                      BigDecimal cashDifference,
                      User closedBy,
                      LocalDateTime closedAt) {
        this.businessDate = businessDate;
        this.saleCount = saleCount;
        this.voidCount = voidCount;
        this.cashSales = cashSales;
        this.cashRefunds = cashRefunds;
        this.cardSales = cardSales;
        this.cardRefunds = cardRefunds;
        this.openingFloat = openingFloat;
        this.expectedCash = expectedCash;
        this.countedCash = countedCash;
        this.cashDifference = cashDifference;
        this.closedBy = closedBy;
        this.closedAt = closedAt;
    }

    public Long getId() {
        return id;
    }

    public LocalDate getBusinessDate() {
        return businessDate;
    }

    public long getSaleCount() {
        return saleCount;
    }

    public long getVoidCount() {
        return voidCount;
    }

    public BigDecimal getCashSales() {
        return cashSales;
    }

    public BigDecimal getCashRefunds() {
        return cashRefunds;
    }

    public BigDecimal getCardSales() {
        return cardSales;
    }

    public BigDecimal getCardRefunds() {
        return cardRefunds;
    }

    public BigDecimal getOpeningFloat() {
        return openingFloat;
    }

    public BigDecimal getExpectedCash() {
        return expectedCash;
    }

    public BigDecimal getCountedCash() {
        return countedCash;
    }

    public BigDecimal getCashDifference() {
        return cashDifference;
    }

    public User getClosedBy() {
        return closedBy;
    }

    public LocalDateTime getClosedAt() {
        return closedAt;
    }

    public BigDecimal getNetCash() {
        return cashSales.subtract(cashRefunds);
    }

    public BigDecimal getNetCard() {
        return cardSales.subtract(cardRefunds);
    }
}
