package com.myservers.backend.shop.repositories;

import com.myservers.backend.shop.entities.Product;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ProductRepository extends JpaRepository<Product, Long> {
    List<Product> findByIsActiveTrueAndIsAvailableTrueOrderByDateCreationDesc();
    List<Product> findByIsActiveTrueOrderByDateCreationDesc();
    long countByCategory_Id(Long categoryId);

    /** Products that are not deleted, per category: [categoryId, count]. */
    @org.springframework.data.jpa.repository.Query("select p.category.id, count(p) from Product p where p.isActive = true and p.category is not null group by p.category.id")
    List<Object[]> countLiveByCategory();

    long countByCategory_IdAndIsActiveTrue(Long categoryId);

    /** Deleted products keep their category; this lets the category itself be deleted. */
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query("update Product p set p.category = null where p.category.id = :categoryId and p.isActive = false")
    int detachDeletedFromCategory(@org.springframework.data.repository.query.Param("categoryId") Long categoryId);
}

