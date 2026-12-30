package com.example.shoppos.common.format;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

class FormatServiceTest {

    private final FormatService fmt = new FormatService("EGP");

    @Test
    void moneyUsesGroupingAndCurrencySuffix() {
        assertEquals("1,234.50 EGP", fmt.money(new BigDecimal("1234.50")));
        assertEquals("0.00 EGP", fmt.money(BigDecimal.ZERO));
        assertEquals("\u2014", fmt.money(null));
    }

    @Test
    void currencyIsExposedForFormLabels() {
        assertEquals("EGP", fmt.currency());
    }

    @Test
    void plainMoneyHasNoGrouping() {
        assertEquals("12345.60", fmt.moneyPlain(new BigDecimal("12345.60")));
    }

    @Test
    void marksOnlyNamesWithArabic() {
        String tea = "\u0634\u0627\u064a 100g";
        assertThat(FormatService.isolate(tea)).isEqualTo("\u2068" + tea + "\u2069");
        assertThat(FormatService.isolate("Tea 100g")).isEqualTo("Tea 100g");
        assertThat(FormatService.isolate(null)).isNull();
    }
}
