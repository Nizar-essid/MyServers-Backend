package com.myservers.backend.shop.repositories;

import com.myservers.backend.shop.entities.ProductAccessGroupUser;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProductAccessGroupUserRepository extends JpaRepository<ProductAccessGroupUser, Long> {
    boolean existsByGroupIdAndUser_Id(Long groupId, Integer userId);

    @Query("SELECT CASE WHEN COUNT(pagu) > 0 THEN true ELSE false END FROM ProductAccessGroupUser pagu " +
           "JOIN pagu.group g WHERE g.product.id = :productId AND pagu.user.id = :userId")
    boolean existsByProductIdAndUserId(@Param("productId") Long productId, @Param("userId") Integer userId);

    void deleteByGroupId(Long groupId);
}
