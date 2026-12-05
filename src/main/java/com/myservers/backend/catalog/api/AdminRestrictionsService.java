package com.myservers.backend.catalog.api;

import com.myservers.backend.catalog.api.CatalogDtos.RestrictedItem;
import com.myservers.backend.exceptions.ApiErrorException;
import com.myservers.backend.servers.repositories.ServerGroupAccessRestrictionRepository;
import com.myservers.backend.servers.repositories.ServerRepository;
import com.myservers.backend.servers.services.ServerAccessRestrictionService;
import com.myservers.backend.shop.repositories.ProductGroupAccessRestrictionRepository;
import com.myservers.backend.shop.repositories.ProductRepository;
import com.myservers.backend.shop.services.ProductAccessRestrictionService;
import com.myservers.backend.users.repositories.UserGroupRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Which groups may not see a server or a product (API v2). The lists are built from two queries instead
 * of one query per item.
 */
@Service
@RequiredArgsConstructor
public class AdminRestrictionsService {

    private final ServerRepository servers;
    private final ProductRepository products;
    private final UserGroupRepository groups;
    private final ServerGroupAccessRestrictionRepository serverBlocks;
    private final ProductGroupAccessRestrictionRepository productBlocks;
    private final ServerAccessRestrictionService serverRestrictions;
    private final ProductAccessRestrictionService productRestrictions;

    @Transactional(readOnly = true)
    public List<RestrictedItem> servers() {
        Map<Long, List<Long>> blocked = pairs(serverBlocks.findAllBlockedPairs());
        return servers.findByState(true).stream()
                .map(s -> new RestrictedItem(s.getId(), s.getName_serv(), s.getLogo(), !Boolean.FALSE.equals(s.getActive()),
                        blocked.getOrDefault(s.getId(), List.of())))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<RestrictedItem> products() {
        Map<Long, List<Long>> blocked = pairs(productBlocks.findAllBlockedPairs());
        return products.findByIsActiveTrueOrderByDateCreationDesc().stream()
                .map(p -> new RestrictedItem(p.getId(), p.getName(), p.getImage() == null || p.getImage().isEmpty() ? null : p.getImage(),
                        !Boolean.FALSE.equals(p.getIsAvailable()), blocked.getOrDefault(p.getId(), List.of())))
                .toList();
    }

    @Transactional
    public void setServerBlocked(Long serverId, Long groupId, Boolean blocked) {
        servers.findById(serverId).filter(s -> s.isState())
                .orElseThrow(() -> ApiErrorException.notFound("SERVER_NOT_FOUND", "Server not found"));
        requireGroup(groupId);
        if (required(blocked)) {
            serverRestrictions.blockGroupForServer(serverId, groupId);
        } else {
            serverRestrictions.unblockGroupForServer(serverId, groupId);
        }
    }

    @Transactional
    public void setProductBlocked(Long productId, Long groupId, Boolean blocked) {
        products.findById(productId).filter(p -> !Boolean.FALSE.equals(p.getIsActive()))
                .orElseThrow(() -> ApiErrorException.notFound("PRODUCT_NOT_FOUND", "Product not found"));
        requireGroup(groupId);
        if (required(blocked)) {
            productRestrictions.blockGroupForProduct(productId, groupId);
        } else {
            productRestrictions.unblockGroupForProduct(productId, groupId);
        }
    }

    private void requireGroup(Long groupId) {
        if (groupId == null || !groups.existsById(groupId)) {
            throw ApiErrorException.notFound("GROUP_NOT_FOUND", "Group not found");
        }
    }

    private static boolean required(Boolean blocked) {
        if (blocked == null) {
            throw ApiErrorException.badRequest("INVALID_REQUEST", "blocked is required");
        }
        return blocked;
    }

    private static Map<Long, List<Long>> pairs(List<Object[]> rows) {
        Map<Long, List<Long>> result = new HashMap<>();
        for (Object[] row : rows) {
            result.computeIfAbsent((Long) row[0], k -> new ArrayList<>()).add((Long) row[1]);
        }
        result.values().forEach(list -> list.sort(Long::compare));
        return result;
    }
}
