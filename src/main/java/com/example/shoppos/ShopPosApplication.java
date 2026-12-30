package com.example.shoppos;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

@SpringBootApplication
public class ShopPosApplication {

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(ShopPosApplication.class);
        app.addListeners((ApplicationListener<ApplicationEnvironmentPreparedEvent>) event ->
                requireKnownProfile(event.getEnvironment()));
        app.run(args);
    }

    static void requireKnownProfile(Environment env) {
        if (!env.acceptsProfiles(Profiles.of("dev", "test", "prod"))) {
            throw new IllegalStateException("No Spring profile is active. Set SPRING_PROFILES_ACTIVE=prod for production (or dev for local development).");
        }
    }
}
