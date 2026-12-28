package com.example.shoppos.user;

import org.springframework.data.jpa.repository.JpaRepository;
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
}
