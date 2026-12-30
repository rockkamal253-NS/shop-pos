package com.example.shoppos.user;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByUsername(String username);

    boolean existsByUsername(String username);

    /** Runs on every page: without an own transaction it is a single trip to the database. */
    @Transactional(propagation = Propagation.SUPPORTS, readOnly = true)
    boolean existsByIdAndEnabledTrueAndRoleAndPassword(Long id, Role role, String password);

    List<User> findByRoleOrderByIdAsc(Role role);

    /** Locks these users until the transaction ends, so two changes that depend on each other run one after the other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.role = :role order by u.id")
    List<User> findByRoleForUpdate(@Param("role") Role role);

    /**
     * Locks this user until the transaction ends and reads the newest saved values. Every change of a saved user
     * starts with it: a save writes all columns, so old values would undo a change made at the same moment.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> findByIdForUpdate(@Param("id") Long id);
}
