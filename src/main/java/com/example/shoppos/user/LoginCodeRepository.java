package com.example.shoppos.user;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Set;

interface LoginCodeRepository extends JpaRepository<LoginCode, Long> {

    @Query("select c.userId from LoginCode c")
    Set<Long> findUserIds();

    /** 1 when the code is new. Two requests with the same code at the same moment: only one gets the 1. */
    @Modifying
    @Query("update LoginCode c set c.lastStep = :step where c.userId = :userId and c.lastStep < :step")
    int useStep(@Param("userId") Long userId, @Param("step") long step);

    @Modifying
    @Query("delete from LoginCode c where c.userId = :userId")
    int deleteByUser(@Param("userId") Long userId);
}
