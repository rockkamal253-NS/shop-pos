package com.example.shoppos.day;

import com.example.shoppos.common.web.BusinessRuleException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * The rule for closed days: nothing changes on a closed day. Sales, voids and returns all count on the day
 * they are made, so each of them starts with {@link #startChange()}, and closing with {@link #startClosing()}.
 */
@Service
public class BusinessDays {

    public static final String TODAY_CLOSED =
            "Today is already closed. Nothing can be sold, voided or returned until midnight.";

    private final DayClosingRepository closings;
    private final DayLockRepository lock;
    private final Clock clock;

    public BusinessDays(DayClosingRepository closings, DayLockRepository lock, Clock clock) {
        this.closings = closings;
        this.lock = lock;
        this.clock = clock;
    }

    /**
     * Refuses the change when today is closed. Until the transaction ends, no day can be closed; other changes
     * do not wait. Call it before any other lock.
     *
     * @return the time to save with the change, so that it belongs to the day that was checked
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public LocalDateTime startChange() {
        requireLock(lock.lockForChange());
        LocalDateTime now = LocalDateTime.now(clock);
        if (isClosed(now.toLocalDate())) {
            throw new BusinessRuleException(TODAY_CLOSED);
        }
        return now;
    }

    /** Waits for changes that are being saved, and holds back new ones until the transaction ends. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void startClosing() {
        requireLock(lock.lockForClosing());
    }

    @Transactional(readOnly = true)
    public boolean isClosed(LocalDate date) {
        return closings.existsByBusinessDate(date);
    }

    @Transactional(readOnly = true)
    public boolean isTodayClosed() {
        return isClosed(today());
    }

    public LocalDate today() {
        return LocalDate.now(clock);
    }

    private static void requireLock(Optional<DayLock> row) {
        if (row.isEmpty()) {
            throw new IllegalStateException("The row of day_lock is missing, so closing a day is not safe.");
        }
    }
}
