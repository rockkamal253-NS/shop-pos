package com.example.shoppos;

import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

/** Lets a test change saved history, as the owner of the database could. H2 has no lock, so there it only runs the action. */
public final class HistoryLock {

    private static final List<String> LOCKED = List.of("sales", "sale_items", "day_closings");

    private HistoryLock() {
    }

    public static void without(JdbcTemplate jdbc, Runnable action) {
        boolean postgres = Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>) c ->
                c.getMetaData().getDatabaseProductName().equals("PostgreSQL")));
        if (!postgres) {
            action.run();
            return;
        }
        LOCKED.forEach(table -> jdbc.execute("alter table " + table + " disable trigger user"));
        try {
            action.run();
        } finally {
            LOCKED.forEach(table -> jdbc.execute("alter table " + table + " enable trigger user"));
        }
    }
}
