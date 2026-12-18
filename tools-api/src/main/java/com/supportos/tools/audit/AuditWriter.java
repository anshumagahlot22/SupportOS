package com.supportos.tools.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class AuditWriter {

    private static final Logger log = LoggerFactory.getLogger(AuditWriter.class);
    private final AuditLogRepository repository;

    public AuditWriter(AuditLogRepository repository) {
        this.repository = repository;
    }

    /** Own transaction: the audit row survives when the audited action rolls back. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void write(AuditLogEntry entry) {
        try {
            repository.save(entry);
        } catch (RuntimeException e) {
            // Never fail the caller's request because auditing failed; make it visible instead.
            log.error("AUDIT WRITE FAILED action={} actor={} outcome={}: {}",
                    entry.getAction(), entry.getActorId(), entry.getOutcome(), e.getMessage());
        }
    }
}
