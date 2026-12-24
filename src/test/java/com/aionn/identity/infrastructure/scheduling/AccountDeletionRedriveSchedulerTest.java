package com.aionn.identity.infrastructure.scheduling;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccountDeletionRedriveSchedulerTest {

    @Mock
    private AccountDeletionRedriveProcessor processor;

    @Test
    void runsTheProcessorSweep() {
        when(processor.redriveDue()).thenReturn(2);
        AccountDeletionRedriveScheduler scheduler = new AccountDeletionRedriveScheduler(processor);

        assertThatCode(scheduler::redriveDueDeletions).doesNotThrowAnyException();

        verify(processor).redriveDue();
    }

    @Test
    void sweepFailureIsLoggedAndDoesNotPropagate() {
        when(processor.redriveDue()).thenThrow(new IllegalStateException("database down"));
        AccountDeletionRedriveScheduler scheduler = new AccountDeletionRedriveScheduler(processor);

        assertThatCode(scheduler::redriveDueDeletions).doesNotThrowAnyException();

        verify(processor).redriveDue();
    }
}
