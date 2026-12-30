package com.example.shoppos.day;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.Optional;

public interface DayClosingRepository extends JpaRepository<DayClosing, Long> {

    Optional<DayClosing> findByBusinessDate(LocalDate businessDate);

    boolean existsByBusinessDate(LocalDate businessDate);
}
