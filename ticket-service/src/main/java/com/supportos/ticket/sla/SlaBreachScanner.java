package com.supportos.ticket.sla;

import com.supportos.ticket.sla.SlaTimerStore.DueTimer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;

@Component
public class SlaBreachScanner {

    private static final Logger log = LoggerFactory.getLogger(SlaBreachScanner.class);
    private static final int BATCH = 200;

    private final SlaTimerStore timers;
    private final SlaBreachRecorder recorder;
    private final Clock clock = Clock.systemUTC();

    public SlaBreachScanner(SlaTimerStore timers, SlaBreachRecorder recorder) {
        this.timers = timers;
        this.recorder = recorder;
    }

    @Scheduled(fixedDelayString = "${supportos.sla.scan-interval:5s}")
    public void scan() {
        Instant now = clock.instant();
        for (SlaKind kind : SlaKind.values()) {
            for (DueTimer timer : timers.claimDue(kind, now, BATCH)) {
                try {
                    if (recorder.record(timer, now)) {
                        log.info("SLA breached: {} on ticket {} (due {})", kind, timer.ticketId(), timer.dueAt());
                    }
                } catch (RuntimeException e) {
                    // Put the timer back so the next scan retries it.
                    timers.schedule(kind, timer.ticketId(), timer.dueAt());
                    log.warn("Could not record SLA breach for ticket {}: {}", timer.ticketId(), e.getMessage());
                }
            }
        }
    }
}
