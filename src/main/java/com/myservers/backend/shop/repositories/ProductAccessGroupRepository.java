package com.myservers.backend.shop.repositories;

import com.myservers.backend.shop.entities.ProductAccessGroup;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ProductAccessGroupRepository extends JpaRepository<ProductAccessGroup, Long> {
    List<ProductAccessGroup> findByProductId(Long productId);
    boolean existsByProductId(Long productId);
}
