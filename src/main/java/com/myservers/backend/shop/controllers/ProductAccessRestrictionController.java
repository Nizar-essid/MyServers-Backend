package com.myservers.backend.shop.controllers;

import com.myservers.backend.servers.classes.GeneralResponse;
import com.myservers.backend.shop.entities.Product;
import com.myservers.backend.shop.services.ProductAccessRestrictionService;
import com.myservers.backend.users.dto.UserGroupDto;
import com.myservers.backend.users.services.DtoService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/v1/shop/admin/access-restrictions")
@RequiredArgsConstructor
@org.springframework.security.access.prepost.PreAuthorize("hasAuthority('ADMIN')")
public class ProductAccessRestrictionController {

    private final ProductAccessRestrictionService service;
    private final DtoService dtoService;

    @GetMapping("/products")
    public GeneralResponse getAllProducts() {
        try {
            var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            if (auth != null) {
                System.out.println("[DEBUG] ProductAccessRestrictionController.getAllProducts principal=" + auth.getName());
                System.out.println("[DEBUG] Authorities: " + auth.getAuthorities());
            }
            List<Product> products = service.getAllProducts();
            List<com.myservers.backend.shop.responsesDataType.ProductListItem> list = products.stream().map(p -> {
                var blocked = service.getBlockedGroupsForProduct(p.getId())
                        .stream()
                        .map(dtoService::convertToUserGroupDto)
                        .collect(java.util.stream.Collectors.toList());
                return com.myservers.backend.shop.responsesDataType.ProductListItem.builder()
                        .id(p.getId())
                        .name(p.getName())
                        .image(p.getImage())
                        .blockedGroups(blocked)
                        .build();
            }).collect(java.util.stream.Collectors.toList());
            return GeneralResponse.builder().status(200L).result("Success").data(list).build();
        } catch (Exception e) {
            return GeneralResponse.builder().status(500L).result("Error: " + e.getMessage()).build();
        }
    }

    @GetMapping("/products/{productId}/groups")
    public GeneralResponse getBlockedGroupsForProduct(@PathVariable Long productId) {
        try {
            List<UserGroupDto> groups = service.getBlockedGroupsForProduct(productId)
                    .stream()
                    .map(dtoService::convertToUserGroupDto)
                    .collect(Collectors.toList());
            return GeneralResponse.builder().status(200L).result("Success").data(groups).build();
        } catch (Exception e) {
            return GeneralResponse.builder().status(500L).result("Error: " + e.getMessage()).build();
        }
    }

    @PostMapping("/products/{productId}/groups/{groupId}/block")
    public GeneralResponse blockGroup(@PathVariable Long productId, @PathVariable Long groupId) {
        try {
            service.blockGroupForProduct(productId, groupId);
            return GeneralResponse.builder().status(200L).result("Product access blocked for group").build();
        } catch (Exception e) {
            return GeneralResponse.builder().status(500L).result("Error: " + e.getMessage()).build();
        }
    }

    @PostMapping("/products/{productId}/groups/{groupId}/unblock")
    public GeneralResponse unblockGroup(@PathVariable Long productId, @PathVariable Long groupId) {
        try {
            service.unblockGroupForProduct(productId, groupId);
            return GeneralResponse.builder().status(200L).result("Product access unblocked for group").build();
        } catch (Exception e) {
            return GeneralResponse.builder().status(500L).result("Error: " + e.getMessage()).build();
        }
    }
}
