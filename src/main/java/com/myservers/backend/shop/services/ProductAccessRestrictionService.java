package com.myservers.backend.shop.services;

import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.shop.entities.Product;
import com.myservers.backend.shop.entities.ProductGroupAccessRestriction;
import com.myservers.backend.shop.repositories.ProductGroupAccessRestrictionRepository;
import com.myservers.backend.shop.repositories.ProductRepository;
import com.myservers.backend.users.entities.UserGroup;
import com.myservers.backend.users.repositories.UserGroupRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ProductAccessRestrictionService {

    private final ProductGroupAccessRestrictionRepository repository;
    private final ProductRepository productRepository;
    private final UserGroupRepository userGroupRepository;

    public List<Product> getAllProducts() {
        return productRepository.findAll();
    }

    public boolean isProductBlockedForGroup(Long productId, Long groupId) {
        return repository.existsByProductIdAndUserGroupIdAndBlockedTrue(productId, groupId);
    }

    @Transactional(readOnly = true)
    public List<UserGroup> getBlockedGroupsForProduct(Long productId) {
        return repository.findByProductIdAndBlockedTrueFetchUserGroup(productId)
                .stream()
                .map(ProductGroupAccessRestriction::getUserGroup)
                .collect(Collectors.toList());
    }

    public List<Product> getProductsBlockedForGroup(Long groupId) {
        return repository.findByUserGroupId(groupId)
                .stream()
                .filter(ProductGroupAccessRestriction::getBlocked)
                .map(ProductGroupAccessRestriction::getProduct)
                .collect(Collectors.toList());
    }

    @Transactional
    public void blockGroupForProduct(Long productId, Long groupId) {
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new RuntimeException("Product not found"));
        UserGroup group = userGroupRepository.findById(groupId)
                .orElseThrow(() -> new RuntimeException("User group not found"));

        ProductGroupAccessRestriction restriction = repository.findByProductAndUserGroup(product, group).orElse(null);
        if (restriction == null) {
            restriction = ProductGroupAccessRestriction.builder()
                    .product(product)
                    .userGroup(group)
                    .blocked(true)
                    .dateCreation(new Date())
                    .build();
        } else {
            restriction.setBlocked(true);
            restriction.setLatestUpdate(new Date());
        }
        repository.save(restriction);
    }

    @Transactional
    public void unblockGroupForProduct(Long productId, Long groupId) {
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new RuntimeException("Product not found"));
        UserGroup group = userGroupRepository.findById(groupId)
                .orElseThrow(() -> new RuntimeException("User group not found"));

        repository.findByProductAndUserGroup(product, group).ifPresent(restriction -> {
            restriction.setBlocked(false);
            restriction.setLatestUpdate(new Date());
            repository.save(restriction);
        });
    }

    public boolean hasProductAccessForUser(User user, Long productId) {
        if (user == null || productId == null) {
            return false;
        }
        if (user.getRole() == Role.ADMIN) {
            return true;
        }
        if (user.getUserGroups() == null || user.getUserGroups().isEmpty()) {
            return false;
        }
        return user.getUserGroups().stream()
                .noneMatch(group -> isProductBlockedForGroup(productId, group.getId()));
    }

    @Transactional(readOnly = true)
    public List<Product> getVisibleProductsForUser(User user) {
        if (user == null) {
            return List.of();
        }
        if (user.getRole() == Role.ADMIN) {
            return productRepository.findByIsActiveTrueAndIsAvailableTrueOrderByDateCreationDesc();
        }
        if (user.getUserGroups() == null || user.getUserGroups().isEmpty()) {
            return List.of();
        }
        return productRepository.findByIsActiveTrueAndIsAvailableTrueOrderByDateCreationDesc().stream()
                .filter(product -> hasProductAccessForUser(user, product.getId()))
                .collect(Collectors.toList());
    }
}
