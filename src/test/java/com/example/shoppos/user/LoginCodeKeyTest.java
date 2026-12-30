package com.example.shoppos.user;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LoginCodeKeyTest {

    private static final String KEY = "a-long-and-random-key-for-this-test";

    private static LoginCodeKey key(String value) {
        return new LoginCodeKey(value, new MockEnvironment());
    }

    @Test
    void onlyTheSameKeyAndTheSameUserCanReadASecret() {
        String saved = key(KEY).encrypt(7L, "SECRET");
        assertThat(saved).doesNotContain("SECRET").isNotEqualTo(key(KEY).encrypt(7L, "SECRET"));
        assertThat(key(KEY).decrypt(7L, saved)).isEqualTo("SECRET");
        assertThatThrownBy(() -> key(KEY).decrypt(8L, saved)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> key(KEY + "2").decrypt(7L, saved)).hasMessageContaining("APP_SECURITY_CODEKEY");
        assertThat(key(KEY).hash(7L, "CODE")).hasSize(64).isNotEqualTo(key(KEY).hash(8L, "CODE"));
    }

    @Test
    void withoutAKeyTheAppStartsButLoginCodesAreNotPossible() {
        assertThat(key(" ").isSet()).isFalse();
        assertThatThrownBy(() -> key("").encrypt(1L, "x")).hasMessageContaining("not set");
        assertThatThrownBy(() -> key("").hash(1L, "x")).hasMessageContaining("not set");
    }

    @Test
    void weakKeysStopTheStart() {
        assertThatThrownBy(() -> key("short")).hasMessageContaining("too short");
        MockEnvironment prod = new MockEnvironment();
        prod.setActiveProfiles("prod");
        assertThatThrownBy(() -> new LoginCodeKey("dev-only-key-for-login-codes-not-secret", prod)).hasMessageContaining("development value");
    }
}
