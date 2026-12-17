package com.example.shoppos.audit;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;

public interface AuditRepository extends JpaRepository<AuditEntry, Long> {

    @Modifying
    @Query("delete from AuditEntry e where e.action in :actions and e.occurredAt < :cutoff")
    int deleteByActionInAndOccurredAtBefore(@Param("actions") Collection<AuditAction> actions,
                                            @Param("cutoff") LocalDateTime cutoff);
}
