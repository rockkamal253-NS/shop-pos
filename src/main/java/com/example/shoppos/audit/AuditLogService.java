package com.example.shoppos.audit;

import com.example.shoppos.common.web.LogSanitizer;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.EnumSet;

@Service
@PreAuthorize("hasRole('ADMIN')")
@Transactional(readOnly = true)
public class AuditLogService {

    static final int PAGE_SIZE = 50;
    private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("occurredAt"), Sort.Order.desc("id"));

    private final AuditRepository repository;

    public AuditLogService(AuditRepository repository) {
        this.repository = repository;
    }

    public Page<AuditEntry> search(AuditFilterForm filter, int page) {
        int safePage = Math.max(0, page);
        Pageable pageable = PageRequest.of(safePage, PAGE_SIZE, NEWEST_FIRST);

        LocalDateTime from = filter.getFrom() == null ? null : filter.getFrom().atStartOfDay();
        LocalDateTime to = filter.getTo() == null ? null : filter.getTo().plusDays(1).atStartOfDay();
        String username = normalizeUser(filter.getUser());
        Collection<AuditAction> actions = filter.getAction() == null
                ? EnumSet.allOf(AuditAction.class)
                : EnumSet.of(filter.getAction());

        return repository.search(from, to, username, actions, pageable);
    }

    private static String normalizeUser(String user) {
        if (user == null || user.isBlank()) {
            return null;
        }
        return LogSanitizer.safe(user.trim());
    }
}
