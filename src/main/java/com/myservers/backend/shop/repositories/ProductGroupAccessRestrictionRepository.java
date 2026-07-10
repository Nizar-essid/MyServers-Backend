package com.myservers.backend.shop.repositories;

import com.myservers.backend.shop.entities.Product;
import com.myservers.backend.shop.entities.ProductGroupAccessRestriction;
import com.myservers.backend.users.entities.UserGroup;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ProductGroupAccessRestrictionRepository extends JpaRepository<ProductGroupAccessRestriction, Long> {
    Optional<ProductGroupAccessRestriction> findByProductAndUserGroup(Product product, UserGroup userGroup);
    List<ProductGroupAccessRestriction> findByProductId(Long productId);
    List<ProductGroupAccessRestriction> findByUserGroupId(Long userGroupId);
    boolean existsByProductIdAndUserGroupIdAndBlockedTrue(Long productId, Long userGroupId);
    List<ProductGroupAccessRestriction> findByProductIdAndBlockedTrue(Long productId);

    @org.springframework.data.jpa.repository.Query("select r from ProductGroupAccessRestriction r join fetch r.userGroup g where r.product.id = :productId and r.blocked = true")
    List<ProductGroupAccessRestriction> findByProductIdAndBlockedTrueFetchUserGroup(@org.springframework.data.repository.query.Param("productId") Long productId);
}
