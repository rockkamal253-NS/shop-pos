package com.example.shoppos;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class ShopPosApplicationProfileTest {

    @Test
    void noActiveProfile_throwsIllegalStateException() {
        MockEnvironment env = new MockEnvironment();
        assertThatThrownBy(() -> ShopPosApplication.requireKnownProfile(env))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SPRING_PROFILES_ACTIVE");
    }

    @Test
    void devProfile_doesNotThrow() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("dev");
        assertDoesNotThrow(() -> ShopPosApplication.requireKnownProfile(env));
    }

    @Test
    void testProfile_doesNotThrow() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("test");
        assertDoesNotThrow(() -> ShopPosApplication.requireKnownProfile(env));
    }

    @Test
    void prodProfile_doesNotThrow() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");
        assertDoesNotThrow(() -> ShopPosApplication.requireKnownProfile(env));
    }

    @Test
    void unknownProfile_throwsIllegalStateException() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("staging");
        assertThatThrownBy(() -> ShopPosApplication.requireKnownProfile(env))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SPRING_PROFILES_ACTIVE");
    }

    @Test
    void devProfile_isReachableOnlyFromThisComputer() throws Exception {
        // Its admin password is public, so other devices in the network must not reach it.
        PropertySource<?> dev = new YamlPropertySourceLoader()
                .load("dev", new ClassPathResource("application-dev.yml")).getFirst();
        assertThat(dev.getProperty("server.address")).isEqualTo("127.0.0.1");
    }
}
