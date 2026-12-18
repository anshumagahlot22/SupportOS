package com.supportos.tools.api;

import com.supportos.tools.audit.AuditLogEntry;
import com.supportos.tools.audit.AuditLogRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AuditController {

    private final AuditLogRepository audit;

    public AuditController(AuditLogRepository audit) {
        this.audit = audit;
    }

    @GetMapping("/api/tools/audit")
    @PreAuthorize("hasRole('ADMIN')")
    public Page<AuditLogEntry> recent(@PageableDefault(size = 50) Pageable pageable) {
        return audit.findAllByOrderByOccurredAtDesc(pageable);
    }
}
