package com.example.shoppos.selfcheck;

import com.example.shoppos.audit.AuditService;
import com.example.shoppos.day.DayClosingRepository;
import com.example.shoppos.inventory.StockMovementRepository;
import com.example.shoppos.sale.SaleRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Clock;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A broken check must be visible, and it must never stop the app at its start. */
class SelfCheckFailureTest {

    private final StockMovementRepository movements = mock(StockMovementRepository.class);
    private final AuditService audit = mock(AuditService.class);
    private final SelfCheckJob job = new SelfCheckJob(movements, mock(SaleRepository.class),
            mock(DayClosingRepository.class), audit,
            Clock.systemUTC());

    @Test
    void databaseErrorIsReportedAndDoesNotEscape() {
        when(movements.findStockDifferences()).thenThrow(new DataAccessResourceFailureException("down"));
        job.run();
        assertThat(job.lastResult().failed()).isTrue();
        assertThat(job.lastResult().hasDifferences()).isFalse();
    }

    @Test
    void differencesStayVisibleWhenTheAuditRowCannotBeSaved() {
        when(movements.findStockDifferences())
                .thenReturn(List.of(mock(StockMovementRepository.StockDifference.class)));
        doThrow(new DataAccessResourceFailureException("down")).when(audit).record(any(), any(), any(), any(), any());
        job.run();
        assertThat(job.lastResult().hasDifferences()).isTrue();
        assertThat(job.lastResult().failed()).isFalse();
    }
}
