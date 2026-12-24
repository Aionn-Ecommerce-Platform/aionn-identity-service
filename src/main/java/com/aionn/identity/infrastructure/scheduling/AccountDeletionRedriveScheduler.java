package com.aionn.identity.infrastructure.scheduling;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically re-publishes AccountDeleted events for recently deleted accounts so services can
 * erase any late rows written after their first cleanup pass. Protected by ShedLock for multi-
 * instance deployments.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AccountDeletionRedriveScheduler {

    private final AccountDeletionRedriveProcessor processor;

    @Scheduled(fixedDelayString = "${aionn.identity.account-deletion.redrive-interval-ms:600000}",
            initialDelayString = "${aionn.identity.account-deletion.redrive-initial-delay-ms:120000}")
    @SchedulerLock(name = "identity-account-deletion-redrive", lockAtMostFor = "PT9M", lockAtLeastFor = "PT30S")
    public void redriveDueDeletions() {
        try {
            int count = processor.redriveDue();
            if (count > 0) {
                log.info("Re-published {} account deletion events", count);
            }
        } catch (RuntimeException ex) {
            log.error("Account deletion re-drive sweep failed", ex);
        }
    }
}
