package com.ats.auth;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserAccountRepository extends JpaRepository<UserAccount, UUID> {

    /** Callers pass the lower-cased email — that is how it is stored. */
    Optional<UserAccount> findByEmail(String email);

    boolean existsByEmail(String email);

    /**
     * select … for update: holds the account's row until the transaction ends. One-click apply takes it
     * first, so a double click waits here and then sees the application the first click made.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from UserAccount u where u.id = :id")
    Optional<UserAccount> lockById(@Param("id") UUID id);
}
