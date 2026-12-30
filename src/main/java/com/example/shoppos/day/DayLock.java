package com.example.shoppos.day;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** The single row (id 1) that changes share and a closing takes alone. It holds no data. */
@Entity
@Table(name = "day_lock")
class DayLock {

    @Id
    private Integer id;

    protected DayLock() {
    }
}
