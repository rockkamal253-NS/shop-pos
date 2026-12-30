package com.example.shoppos.selfcheck;

import com.example.shoppos.audit.AuditAction;
import com.example.shoppos.audit.AuditService;
import com.example.shoppos.day.DayClosingRepository;
import com.example.shoppos.inventory.StockMovementRepository;
import com.example.shoppos.inventory.StockMovementRepository.HistoryDifference;
import com.example.shoppos.inventory.StockMovementRepository.StockDifference;
import com.example.shoppos.sale.SaleRepository;
import com.example.shoppos.sale.SaleRepository.TotalDifference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Compares numbers that are saved in two places. It only reports a difference and never changes a number,
 * because it cannot know which side is right.
 */
@Component
public class SelfCheckJob {

    private static final Logger log = LoggerFactory.getLogger(SelfCheckJob.class);

    private final StockMovementRepository movements;
    private final SaleRepository sales;
    private final DayClosingRepository closings;
    private final AuditService auditService;
    private final Clock clock;
    private volatile Result lastResult;

    public SelfCheckJob(StockMovementRepository movements, SaleRepository sales, DayClosingRepository closings,
                        AuditService auditService, Clock clock) {
        this.movements = movements;
        this.sales = sales;
        this.closings = closings;
        this.auditService = auditService;
        this.clock = clock;
    }

    /** Also at the start: a shop computer may be off at night, and the last result is not kept over a restart. */
    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(cron = "0 15 3 * * *", zone = "${app.timezone:Africa/Cairo}")
    public void run() {
        // Nothing may escape from here: an exception at the start would stop the app.
        Result result = compare(LocalDateTime.now(clock));
        lastResult = result;
        if (result.hasDifferences()) {
            String summary = "products=" + result.stock().size() + " sales=" + result.totals().size()
                    + " history=" + result.history().size() + " days=" + result.days().size();
            log.warn("The self-check found differences: {}", summary);
            try {
                auditService.record(AuditAction.SELF_CHECK_FAILED, null, null, null, summary);
            } catch (RuntimeException e) {
                log.error("The self-check could not write its audit row", e);
            }
        }
    }

    private Result compare(LocalDateTime now) {
        try {
            return new Result(now, false, movements.findStockDifferences(), sales.findTotalDifferences(),
                    movements.findHistoryDifferences(), closings.findChangedDays());
        } catch (RuntimeException e) {
            log.error("The self-check could not be finished", e);
            return new Result(now, true, List.of(), List.of(), List.of(), List.of());
        }
    }

    /** Null until the first check is done, shortly after the start. */
    public Result lastResult() {
        return lastResult;
    }

    public record Result(LocalDateTime checkedAt, boolean failed, List<StockDifference> stock,
                         List<TotalDifference> totals, List<HistoryDifference> history, List<LocalDate> days) {

        public Result {
            stock = List.copyOf(stock);
            totals = List.copyOf(totals);
            history = List.copyOf(history);
            days = List.copyOf(days);
        }

        public boolean hasDifferences() {
            return !stock.isEmpty() || !totals.isEmpty() || !history.isEmpty() || !days.isEmpty();
        }
    }
}
