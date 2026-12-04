package com.myservers.backend.users.repositories;

import com.myservers.backend.users.entities.WalletEntry;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface WalletEntryRepository extends JpaRepository<WalletEntry, Long> {

    /** Newest first. */
    @EntityGraph(attributePaths = "admin")
    Page<WalletEntry> findByUserIdOrderByIdDesc(Integer userId, Pageable pageable);

    /** Accounts whose balance is not the sum of their entries: {user id, email, balance, sum of entries}. */
    @Query("SELECT u.id, u.email, u.balance, COALESCE(SUM(e.amount), 0) FROM User u LEFT JOIN WalletEntry e ON e.user = u " +
           "GROUP BY u.id, u.email, u.balance HAVING u.balance <> COALESCE(SUM(e.amount), 0)")
    List<Object[]> findMismatches();

    @Query("SELECT COUNT(e) FROM WalletEntry e WHERE e.user.id = :userId")
    long countByUserId(@Param("userId") Integer userId);
}
