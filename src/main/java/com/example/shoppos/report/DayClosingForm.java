package com.example.shoppos.report;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

public class DayClosingForm {

    @NotNull(message = "Starting cash is required (type 0 if none).")
    @DecimalMin(value = "0.00", message = "Starting cash cannot be negative.")
    @DecimalMax(value = "9999999.99", message = "Amount is too large.")
    @Digits(integer = 7, fraction = 2, message = "Use at most 2 decimal places.")
    private BigDecimal openingFloat;

    @NotNull(message = "Counted cash is required.")
    @DecimalMin(value = "0.00", message = "Counted cash cannot be negative.")
    @DecimalMax(value = "9999999.99", message = "Amount is too large.")
    @Digits(integer = 7, fraction = 2, message = "Use at most 2 decimal places.")
    private BigDecimal countedCash;

    public BigDecimal getOpeningFloat() {
        return openingFloat;
    }

    public void setOpeningFloat(BigDecimal openingFloat) {
        this.openingFloat = openingFloat;
    }

    public BigDecimal getCountedCash() {
        return countedCash;
    }

    public void setCountedCash(BigDecimal countedCash) {
        this.countedCash = countedCash;
    }
}
