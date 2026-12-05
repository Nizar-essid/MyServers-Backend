package com.myservers.backend.security.passwords;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;

public interface PasswordLinkRepository extends JpaRepository<PasswordLink, Long> {

    Optional<PasswordLink> findByTokenHash(String tokenHash);

    /** Locked: a link cannot be used twice by two requests arriving together. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from PasswordLink l where l.tokenHash = :hash")
    Optional<PasswordLink> lockByTokenHash(@Param("hash") String tokenHash);

    /** Ends the account's open links (a newer link was sent, or the password was chosen). */
    @Modifying
    @Query("update PasswordLink l set l.usedAt = :now where l.user.id = :userId and l.usedAt is null")
    int endOpenLinks(@Param("userId") Integer userId, @Param("now") LocalDateTime now);

    @Modifying
    @Query("delete from PasswordLink l where l.expiresAt < :before or l.usedAt < :before")
    int deleteEndedBefore(@Param("before") LocalDateTime before);
}
