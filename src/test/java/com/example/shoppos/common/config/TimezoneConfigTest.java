package com.example.shoppos.common.config;

import com.example.shoppos.ShopTimeZone;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.mock.env.MockEnvironment;

import java.time.ZoneId;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;

/** Without a database: H2 would remember Tokyo for all later tests. SelfCheckTest checks the zone in the running app. */
class TimezoneConfigTest {

    private final TimeZone before = TimeZone.getDefault();

    @AfterEach
    void restore() {
        TimeZone.setDefault(before);
    }

    @Test
    void configuredZoneBecomesTheDefault() {
        new ShopTimeZone().postProcessEnvironment(
                new MockEnvironment().withProperty("app.timezone", "Asia/Tokyo"), new SpringApplication());
        assertThat(ZoneId.systemDefault()).isEqualTo(ZoneId.of("Asia/Tokyo"));
    }

    @Test
    void cairoIsUsedWhenNothingIsConfigured() {
        new ShopTimeZone().postProcessEnvironment(new MockEnvironment(), new SpringApplication());
        assertThat(ZoneId.systemDefault()).isEqualTo(ZoneId.of("Africa/Cairo"));
    }
}
