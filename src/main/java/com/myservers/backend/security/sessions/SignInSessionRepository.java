package com.myservers.backend.security.sessions;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface SignInSessionRepository extends JpaRepository<SignInSession, Long> {

    /** Locked: two refreshes of the same token are handled one after the other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<SignInSession> findByTokenHash(String tokenHash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<SignInSession> findByPreviousTokenHash(String previousTokenHash);

    @Query("select s from SignInSession s where s.user.id = :userId and s.revokedAt is null and s.expiresAt > :now "
            + "order by s.lastUsedAt desc")
    List<SignInSession> findLive(@Param("userId") Integer userId, @Param("now") LocalDateTime now);

    @Modifying
    @Query("update SignInSession s set s.revokedAt = :now, s.revokedReason = :reason "
            + "where s.user.id = :userId and s.revokedAt is null and (:keep is null or s.id <> :keep)")
    int revokeAll(@Param("userId") Integer userId, @Param("keep") Long keep, @Param("now") LocalDateTime now,
                  @Param("reason") String reason);

    @Modifying
    @Query("update SignInSession s set s.revokedAt = :now, s.revokedReason = :reason "
            + "where s.user.id = :userId and s.audience = :audience and s.revokedAt is null")
    int revokeAudience(@Param("userId") Integer userId, @Param("audience") SessionAudience audience,
                       @Param("now") LocalDateTime now, @Param("reason") String reason);

    @Modifying
    @Query("delete from SignInSession s where s.expiresAt < :before or s.revokedAt < :before")
    int deleteEndedBefore(@Param("before") LocalDateTime before);
}
