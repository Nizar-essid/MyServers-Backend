package com.myservers.backend.shop.services;

import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.shop.classes.ProductAccessGroupRequest;
import com.myservers.backend.shop.classes.ProductAccessGroupResponse;
import com.myservers.backend.shop.classes.ProductAccessUserSummary;
import com.myservers.backend.shop.services.ProductAccessRestrictionService;
import com.myservers.backend.shop.entities.Product;
import com.myservers.backend.shop.entities.ProductAccessGroup;
import com.myservers.backend.shop.entities.ProductAccessGroupUser;
import com.myservers.backend.shop.repositories.ProductAccessGroupRepository;
import com.myservers.backend.shop.repositories.ProductAccessGroupUserRepository;
import com.myservers.backend.shop.repositories.ProductRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class ProductAccessService {

    @Autowired
    private ProductAccessGroupRepository productAccessGroupRepository;

    @Autowired
    private ProductAccessGroupUserRepository productAccessGroupUserRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ProductAccessRestrictionService productAccessRestrictionService;

    /**
     * Admins always have access.
     * Products without access groups are visible to all shop users.
     * Products with access groups are visible only to users listed in at least one group.
     */
    public boolean canUserAccessProduct(User user, Long productId) {
        if (user == null || productId == null) {
            return false;
        }
        if (user.getRole() == Role.ADMIN) {
            return true;
        }
        if (!productAccessRestrictionService.hasProductAccessForUser(user, productId)) {
            return false;
        }
        if (!productAccessGroupRepository.existsByProductId(productId)) {
            return true;
        }
        return productAccessGroupUserRepository.existsByProductIdAndUserId(productId, user.getId());
    }

    public List<ProductAccessGroupResponse> getGroupsForProduct(Long productId) {
        return productAccessGroupRepository.findByProductId(productId)
                .stream()
                .map(this::convertToResponse)
                .collect(Collectors.toList());
    }

    @Transactional
    public ProductAccessGroupResponse createGroup(Long productId, ProductAccessGroupRequest request) {
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new RuntimeException("Product not found"));

        ProductAccessGroup group = ProductAccessGroup.builder()
                .product(product)
                .name(request.getName() != null && !request.getName().isBlank() ? request.getName().trim() : "Access group")
                .dateCreation(new Date())
                .build();

        ProductAccessGroup saved = productAccessGroupRepository.save(group);
        syncGroupUsers(saved, request.getUserIds());
        return convertToResponse(productAccessGroupRepository.findById(saved.getId()).orElse(saved));
    }

    @Transactional
    public ProductAccessGroupResponse updateGroup(Long groupId, ProductAccessGroupRequest request) {
        ProductAccessGroup group = productAccessGroupRepository.findById(groupId)
                .orElseThrow(() -> new RuntimeException("Access group not found"));

        if (request.getName() != null && !request.getName().isBlank()) {
            group.setName(request.getName().trim());
        }
        group.setLatestUpdate(new Date());
        productAccessGroupRepository.save(group);
        syncGroupUsers(group, request.getUserIds());
        return convertToResponse(productAccessGroupRepository.findById(groupId).orElse(group));
    }

    @Transactional
    public void deleteGroup(Long groupId) {
        if (!productAccessGroupRepository.existsById(groupId)) {
            throw new RuntimeException("Access group not found");
        }
        productAccessGroupRepository.deleteById(groupId);
    }

    private void syncGroupUsers(ProductAccessGroup group, List<Integer> userIds) {
        group.getUsers().clear();
        if (userIds == null || userIds.isEmpty()) {
            productAccessGroupRepository.save(group);
            return;
        }
        for (Integer userId : userIds) {
            User user = userRepository.findById(userId)
                    .orElseThrow(() -> new RuntimeException("User not found: " + userId));
            ProductAccessGroupUser membership = ProductAccessGroupUser.builder()
                    .group(group)
                    .user(user)
                    .dateCreation(new Date())
                    .build();
            group.getUsers().add(membership);
        }
        productAccessGroupRepository.save(group);
    }

    private ProductAccessGroupResponse convertToResponse(ProductAccessGroup group) {
        List<ProductAccessUserSummary> users = group.getUsers() == null ? List.of() :
                group.getUsers().stream()
                        .map(m -> ProductAccessUserSummary.builder()
                                .id(m.getUser().getId())
                                .firstname(m.getUser().getFirstname())
                                .lastname(m.getUser().getLastname())
                                .email(m.getUser().getEmail())
                                .build())
                        .collect(Collectors.toList());

        List<Integer> userIds = users.stream().map(ProductAccessUserSummary::getId).collect(Collectors.toList());

        return ProductAccessGroupResponse.builder()
                .id(group.getId())
                .productId(group.getProduct().getId())
                .name(group.getName())
                .dateCreation(group.getDateCreation())
                .userIds(userIds)
                .users(users)
                .build();
    }
}
