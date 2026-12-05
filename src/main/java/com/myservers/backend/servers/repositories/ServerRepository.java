package com.myservers.backend.servers.repositories;

import com.myservers.backend.servers.entities.Server;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface ServerRepository extends JpaRepository<Server, Long> {
    @Transactional
    @Modifying
    @Query("update Server s set s.state = ?1 where s.id = ?2")
    int updateStateById(boolean state, Long id);

    List<Server> findByState(boolean state);

    long countByCategory_Id(Long categoryId);

    /** Servers that are not deleted, per category: [categoryId, count]. */
    @Query("select s.category.id, count(s) from Server s where s.state = true and s.category is not null group by s.category.id")
    List<Object[]> countLiveByCategory();

    long countByCategory_IdAndState(Long categoryId, boolean state);

    /** Deleted servers keep their category; this lets the category itself be deleted. */
    @Modifying
    @Query("update Server s set s.category = null where s.category.id = :categoryId and s.state = false")
    int detachDeletedFromCategory(@org.springframework.data.repository.query.Param("categoryId") Long categoryId);
}