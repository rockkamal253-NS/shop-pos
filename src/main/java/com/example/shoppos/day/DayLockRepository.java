package com.example.shoppos.day;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import java.util.Optional;

interface DayLockRepository extends Repository<DayLock, Integer> {

    /** Shared on PostgreSQL. H2 has no shared row lock, so there the changes wait for each other. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select d from DayLock d where d.id = 1")
    Optional<DayLock> lockForChange();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from DayLock d where d.id = 1")
    Optional<DayLock> lockForClosing();
}
