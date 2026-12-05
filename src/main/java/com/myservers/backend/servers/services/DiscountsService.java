package com.myservers.backend.servers.services;

import java.math.BigDecimal;
import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.servers.entities.Server;
import com.myservers.backend.servers.repositories.ServerRepository;
import com.myservers.backend.users.entities.GroupServerDiscount;
import com.myservers.backend.users.entities.UserGroup;
import com.myservers.backend.users.entities.UserServerDiscount;
import com.myservers.backend.users.repositories.GroupServerDiscountRepository;
import com.myservers.backend.users.repositories.UserGroupAssignmentRepository;
import com.myservers.backend.users.repositories.UserGroupRepository;
import com.myservers.backend.users.repositories.UserServerDiscountRepository;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;
import com.myservers.backend.users.services.Money;

@Service
public class DiscountsService {

    @Autowired private UserRepository userRepository;
    @Autowired private ServerRepository serverRepository;
    @Autowired private UserGroupRepository userGroupRepository;
    @Autowired private UserGroupAssignmentRepository userGroupAssignmentRepository;
    @Autowired private UserServerDiscountRepository userServerDiscountRepository;
    @Autowired private GroupServerDiscountRepository groupServerDiscountRepository;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ServerDiscountsDTO {
        private Long serverId;
        private List<UserDiscountDTO> userDiscounts;
        private List<GroupDiscountDTO> groupDiscounts;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class UserDiscountDTO {
        private Integer userId;
        private BigDecimal discountPercentage;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class GroupDiscountDTO {
        private Long groupId;
        private BigDecimal discountPercentage;
    }

    public Optional<Server> getServer(Long serverId) {
        return serverRepository.findById(serverId);
    }

    public ServerDiscountsDTO getServerDiscounts(Long serverId) {
        Server server = serverRepository.findById(serverId)
                .orElseThrow(() -> new RuntimeException("Server not found"));

        List<UserDiscountDTO> userDiscounts = userServerDiscountRepository.findByServerAndIsActiveTrue(server)
                .stream()
                .map(usd -> UserDiscountDTO.builder()
                        .userId(usd.getUser().getId())
                        .discountPercentage(usd.getDiscountPercentage())
                        .build())
                .collect(Collectors.toList());

        List<GroupDiscountDTO> groupDiscounts = groupServerDiscountRepository.findByServerAndIsActiveTrue(server)
                .stream()
                .map(gsd -> GroupDiscountDTO.builder()
                        .groupId(gsd.getUserGroup().getId())
                        .discountPercentage(gsd.getDiscountPercentage())
                        .build())
                .collect(Collectors.toList());

        return ServerDiscountsDTO.builder()
                .serverId(serverId)
                .userDiscounts(userDiscounts)
                .groupDiscounts(groupDiscounts)
                .build();
    }

    public void setUserServerDiscount(Admin admin, Long serverId, Integer userId, BigDecimal discountPercentage) {
        discountPercentage = validPercent(discountPercentage);
        Server server = serverRepository.findById(serverId)
                .orElseThrow(() -> new RuntimeException("Server not found"));
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));

        // Deactivate existing if present
        userServerDiscountRepository.findByUserAndServerAndIsActiveTrue(user, server)
                .ifPresent(existing -> {
                    existing.setIsActive(false);
                    existing.setLatestUpdate(new Date());
                    existing.setUpdatedBy(admin);
                    userServerDiscountRepository.save(existing);
                });

        UserServerDiscount usd = UserServerDiscount.builder()
                .user(user)
                .server(server)
                .discountPercentage(discountPercentage)
                .isActive(true)
                .dateCreation(new Date())
                .createdBy(admin)
                .build();
        userServerDiscountRepository.save(usd);
    }

    public void removeUserServerDiscount(Admin admin, Long serverId, Integer userId) {
        Server server = serverRepository.findById(serverId)
                .orElseThrow(() -> new RuntimeException("Server not found"));
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));

        userServerDiscountRepository.findByUserAndServerAndIsActiveTrue(user, server)
                .ifPresent(existing -> {
                    existing.setIsActive(false);
                    existing.setLatestUpdate(new Date());
                    existing.setUpdatedBy(admin);
                    userServerDiscountRepository.save(existing);
                });
    }

    public void setGroupServerDiscount(Admin admin, Long serverId, Long groupId, BigDecimal discountPercentage) {
        discountPercentage = validPercent(discountPercentage);
        Server server = serverRepository.findById(serverId)
                .orElseThrow(() -> new RuntimeException("Server not found"));
        UserGroup group = userGroupRepository.findById(groupId)
                .orElseThrow(() -> new RuntimeException("Group not found"));

        // Deactivate existing if present
        groupServerDiscountRepository.findByUserGroupAndServerAndIsActiveTrue(group, server)
                .ifPresent(existing -> {
                    existing.setIsActive(false);
                    existing.setLatestUpdate(new Date());
                    existing.setUpdatedBy(admin);
                    groupServerDiscountRepository.save(existing);
                });

        GroupServerDiscount gsd = GroupServerDiscount.builder()
                .userGroup(group)
                .server(server)
                .discountPercentage(discountPercentage)
                .isActive(true)
                .dateCreation(new Date())
                .createdBy(admin)
                .build();
        groupServerDiscountRepository.save(gsd);
    }

    public void removeGroupServerDiscount(Admin admin, Long serverId, Long groupId) {
        Server server = serverRepository.findById(serverId)
                .orElseThrow(() -> new RuntimeException("Server not found"));
        UserGroup group = userGroupRepository.findById(groupId)
                .orElseThrow(() -> new RuntimeException("Group not found"));

        groupServerDiscountRepository.findByUserGroupAndServerAndIsActiveTrue(group, server)
                .ifPresent(existing -> {
                    existing.setIsActive(false);
                    existing.setLatestUpdate(new Date());
                    existing.setUpdatedBy(admin);
                    groupServerDiscountRepository.save(existing);
                });
    }

    /**
     * The best discount a customer has on a server, 0 to 100: their own or a group's discount on this
     * server, or the highest group-wide discount. Zero when there is none or it cannot be computed.
     * Every price (codes, on-demand servers, catalog) uses this one rule.
     */
    public BigDecimal bestDiscount(Integer userId, Long serverId) {
        BigDecimal best = Money.ZERO;
        try {
            best = best.max(computeEffectiveDiscount(userId, serverId).orElse(Money.ZERO));
            best = best.max(computeDefaultGroupDiscount(userId).orElse(Money.ZERO));
        } catch (RuntimeException e) {
            // An unknown user or server has no discount.
        }
        return best.min(BigDecimal.valueOf(100));
    }

    // Compute effective per-server discount as MAX among user-level and any group-level server discounts
    public Optional<BigDecimal> computeEffectiveDiscount(Integer userId, Long serverId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));
        Server server = serverRepository.findById(serverId)
                .orElseThrow(() -> new RuntimeException("Server not found"));

        BigDecimal userSpecific = userServerDiscountRepository.findByUserAndServerAndIsActiveTrue(user, server)
                .map(UserServerDiscount::getDiscountPercentage)
                .orElse(null);

        // Get groups for user
        var groups = userGroupAssignmentRepository.findEffectiveGroupsForUser(user);
        List<BigDecimal> groupDiscounts = new ArrayList<>();
        if (groups != null) {
            for (UserGroup g : groups) {
                groupServerDiscountRepository.findByUserGroupAndServerAndIsActiveTrue(g, server)
                        .map(GroupServerDiscount::getDiscountPercentage)
                        .ifPresent(groupDiscounts::add);
            }
        }

        List<BigDecimal> values = new ArrayList<>();
        if (userSpecific != null) values.add(userSpecific);
        if (groupDiscounts != null) values.addAll(groupDiscounts);
        if (values.isEmpty()) return Optional.empty();
        return Optional.of(Collections.max(values));
    }

    // Compute default group discount for a user (MAX across all groups' general discountPercentage)
    public Optional<BigDecimal> computeDefaultGroupDiscount(Integer userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));
        var groups = userGroupAssignmentRepository.findEffectiveGroupsForUser(user);
        if (groups == null || groups.isEmpty()) return Optional.empty();
        List<BigDecimal> dps = new ArrayList<>();
        for (UserGroup g : groups) {
            if (g.getDiscountPercentage() != null) dps.add(g.getDiscountPercentage());
        }
        if (dps.isEmpty()) return Optional.empty();
        return Optional.of(Collections.max(dps));
    }

    /** A percentage between 0 and 100, rounded to 3 decimals. */
    static BigDecimal validPercent(BigDecimal percent) {
        if (percent == null || percent.signum() < 0 || percent.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new IllegalArgumentException("Invalid discount percentage");
        }
        return Money.percent(percent);
    }
}
