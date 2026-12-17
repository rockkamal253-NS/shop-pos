package com.example.shoppos.audit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
class AuditRepositoryTest {

    @Autowired
    private AuditRepository auditRepository;

    @Test
    void savesAndReadsAuditEntry() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 17, 10, 0, 0);
        AuditEntry saved = auditRepository.save(new AuditEntry(
                now,
                "admin",
                1L,
                AuditAction.PRODUCT_CREATED,
                "PRODUCT",
                42L,
                "Widget",
                "created"
        ));

        assertThat(saved.getId()).isNotNull();
        AuditEntry loaded = auditRepository.findById(saved.getId()).orElseThrow();
        assertThat(loaded.getOccurredAt()).isEqualTo(now);
        assertThat(loaded.getActorUsername()).isEqualTo("admin");
        assertThat(loaded.getActorId()).isEqualTo(1L);
        assertThat(loaded.getAction()).isEqualTo(AuditAction.PRODUCT_CREATED);
        assertThat(loaded.getTargetType()).isEqualTo("PRODUCT");
        assertThat(loaded.getTargetId()).isEqualTo(42L);
        assertThat(loaded.getTargetLabel()).isEqualTo("Widget");
        assertThat(loaded.getDetails()).isEqualTo("created");
    }

    @Test
    void auditEntryIsImmutableAndRepositoryHasOnlyPurgeDelete() {
        List<String> setters = Arrays.stream(AuditEntry.class.getDeclaredMethods())
                .map(Method::getName)
                .filter(name -> name.startsWith("set"))
                .toList();
        assertThat(setters).isEmpty();

        List<String> declaredMutators = Arrays.stream(AuditRepository.class.getDeclaredMethods())
                .map(Method::getName)
                .filter(name -> name.startsWith("delete") || name.startsWith("update") || name.startsWith("save"))
                .toList();
        assertThat(declaredMutators).containsExactly("deleteByActionInAndOccurredAtBefore");
    }
}
