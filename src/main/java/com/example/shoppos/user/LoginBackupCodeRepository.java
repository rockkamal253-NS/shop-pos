package com.example.shoppos.user;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface LoginBackupCodeRepository extends JpaRepository<LoginBackupCode, Long> {

    long countByUserId(Long userId);

    /** 1 when the code existed. Deleting and counting in one statement: a code cannot be used twice. */
    @Modifying
    @Query("delete from LoginBackupCode c where c.userId = :userId and c.codeHash = :hash")
    int useCode(@Param("userId") Long userId, @Param("hash") String hash);

    @Modifying
    @Query("delete from LoginBackupCode c where c.userId = :userId")
    int deleteByUser(@Param("userId") Long userId);
}
