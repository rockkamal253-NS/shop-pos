package com.example.shoppos;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

import java.time.ZoneId;
import java.util.TimeZone;

/**
 * Makes the shop time zone the default of the whole app, so every LocalDateTime.now() is shop time.
 * It must run before a database driver is loaded: H2 remembers the zone it finds first, and would save dates
 * one day off on a computer in another zone. Registered in META-INF/spring.factories.
 */
public class ShopTimeZone implements EnvironmentPostProcessor, Ordered {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String zone = environment.getProperty("app.timezone", "Africa/Cairo");
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneId.of(zone)));
    }

    /** Last, so that application.yml is already read. */
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
