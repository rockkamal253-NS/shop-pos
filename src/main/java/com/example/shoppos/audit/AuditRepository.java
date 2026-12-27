package com.example.shoppos.audit;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;

public interface AuditRepository extends JpaRepository<AuditEntry, Long> {

    @Query("""
            select a from AuditEntry a
            where (cast(:from as LocalDateTime) is null or a.occurredAt >= :from)
              and (cast(:to as LocalDateTime) is null or a.occurredAt < :to)
              and (cast(:username as String) is null or lower(a.actorUsername) = lower(cast(:username as String)))
              and a.action in :actions
            """)
    Page<AuditEntry> search(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                            @Param("username") String username,
                            @Param("actions") Collection<AuditAction> actions, Pageable pageable);

    @Modifying
    @Query("delete from AuditEntry e where e.action in :actions and e.occurredAt < :cutoff")
    int deleteByActionInAndOccurredAtBefore(@Param("actions") Collection<AuditAction> actions,
                                            @Param("cutoff") LocalDateTime cutoff);
}
