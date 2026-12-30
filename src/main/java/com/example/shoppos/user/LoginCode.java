package com.example.shoppos.user;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/** While this row exists, its user needs a code from the phone after the password. */
@Entity
@Table(name = "login_codes")
class LoginCode {

    @Id
    @Column(name = "user_id")
    private Long userId;

    /** Encrypted, see {@link LoginCodeKey}. */
    @Column(nullable = false, length = 200)
    private String secret;

    /** The time step of the last used code. Only a later one is accepted, so each code works once. */
    @Column(name = "last_step", nullable = false)
    private long lastStep;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    protected LoginCode() {
    }

    LoginCode(Long userId, String secret, long lastStep, LocalDateTime createdAt) {
        this.userId = userId;
        this.secret = secret;
        this.lastStep = lastStep;
        this.createdAt = createdAt;
    }

    Long getUserId() {
        return userId;
    }

    String getSecret() {
        return secret;
    }
}
