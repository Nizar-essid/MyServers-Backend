package com.myservers.backend.users.api;

import java.math.BigDecimal;
import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.servers.repositories.ServerAccessRepository;
import com.myservers.backend.servers.services.ServerAccessService;
import com.myservers.backend.shop.repositories.ShopAccessRepository;
import com.myservers.backend.shop.services.ShopAccessService;
import com.myservers.backend.users.api.GroupDtos.AccessRequest;
import com.myservers.backend.users.api.GroupDtos.GroupInput;
import com.myservers.backend.users.api.GroupDtos.GroupSummary;
import com.myservers.backend.users.api.GroupDtos.MembersResult;
import com.myservers.backend.users.api.GroupDtos.UserGroups;
import com.myservers.backend.users.entities.UserGroup;
import com.myservers.backend.users.entities.UserGroupAssignment;
import com.myservers.backend.users.repositories.UserGroupAssignmentRepository;
import com.myservers.backend.users.repositories.UserGroupRepository;
import jakarta.persistence.EntityManager;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import com.myservers.backend.users.services.Money;
import com.myservers.backend.users.api.GroupDtos.MemberIds;

/**
 * Group administration: one listing with member counts and area access, validated create and
 * update, membership changes in one request, and a delete that removes what depends on the group
 * (the legacy delete failed on foreign keys as soon as a group had members or rules).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminGroupsService {

    static final int MAX_NAME = 100;
    static final int MAX_DESCRIPTION = 500;

    private final UserGroupRepository groupRepository;
    private final UserGroupAssignmentRepository assignmentRepository;
    private final UserRepository userRepository;
    private final ServerAccessRepository serverAccessRepository;
    private final ShopAccessRepository shopAccessRepository;
    private final ServerAccessService serverAccessService;
    private final ShopAccessService shopAccessService;
    private final JwtService jwtService;
    private final EntityManager entityManager;

    @Transactional(readOnly = true)
    public List<GroupSummary> groups() {
        Map<Long, Long> members = memberCounts();
        Set<Long> servers = serverAccessGroups();
        Set<Long> shop = shopAccessGroups();
        return groupRepository.findAll().stream()
                .sorted(Comparator.comparing(g -> g.getName().toLowerCase(Locale.ROOT)))
                .map(g -> summary(g, members, servers, shop))
                .toList();
    }

    @Transactional(readOnly = true)
    public GroupSummary group(Long id) {
        return summary(find(id), memberCounts(), serverAccessGroups(), shopAccessGroups());
    }

    @Transactional
    public GroupSummary create(GroupInput input) {
        Valid valid = validate(input, null);
        UserGroup group = groupRepository.save(UserGroup.builder()
                .name(valid.name())
                .description(valid.description())
                .discountPercentage(valid.discount())
                .isActive(input.active() == null || input.active())
                .dateCreation(new Date())
                .createdBy(currentAdmin())
                .build());
        log.info("Group {} created", group.getId());
        return group(group.getId());
    }

    @Transactional
    public GroupSummary update(Long id, GroupInput input) {
        UserGroup group = find(id);
        Valid valid = validate(input, id);
        group.setName(valid.name());
        group.setDescription(valid.description());
        group.setDiscountPercentage(valid.discount());
        if (input.active() != null) {
            group.setIsActive(input.active());
        }
        group.setLatestUpdate(new Date());
        group.setUpdatedBy(currentAdmin());
        groupRepository.save(group);
        return group(id);
    }

    @Transactional
    public GroupSummary setAccess(Long id, AccessRequest request) {
        find(id);
        if (request == null || (request.servers() == null && request.shop() == null)) {
            throw new GroupException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Nothing to change");
        }
        if (request.servers() != null) {
            if (request.servers()) serverAccessService.grantAccess(id); else serverAccessService.revokeAccess(id);
        }
        if (request.shop() != null) {
            if (request.shop()) shopAccessService.grantAccess(id); else shopAccessService.revokeAccess(id);
        }
        return group(id);
    }

    /** Removes the group and every row that only makes sense with it. */
    @Transactional
    public void delete(Long id) {
        UserGroup group = find(id);
        for (String entity : List.of("UserGroupAssignment", "ServerAccess", "ShopAccess", "ServerGroupAccessRestriction",
                "ProductGroupAccessRestriction", "GroupServerDiscount", "GroupPrice")) {
            entityManager.createQuery("delete from " + entity + " e where e.userGroup = :group")
                    .setParameter("group", group)
                    .executeUpdate();
        }
        entityManager.createNativeQuery("delete from notification_user_groups where user_group_id = :id")
                .setParameter("id", id)
                .executeUpdate();
        entityManager.createQuery("delete from UserGroup g where g.id = :id").setParameter("id", id).executeUpdate();
        log.info("Group {} deleted", id);
    }

    @Transactional(readOnly = true)
    public MemberIds memberIds(Long groupId) {
        find(groupId);
        return new MemberIds(groupId, assignmentRepository.findActiveByGroupId(groupId).stream()
                .map(UserGroupAssignment::getUser)
                .filter(u -> u.getDeletedAt() == null)
                .map(User::getId)
                .distinct()
                .sorted()
                .toList());
    }

    /** Makes {@code userIds} the complete member list of the group. */
    @Transactional
    public MembersResult setMembers(Long groupId, List<Integer> userIds) {
        UserGroup group = find(groupId);
        Map<Integer, User> wanted = users(userIds);
        Admin admin = currentAdmin();
        Set<Integer> kept = new HashSet<>();
        int removed = 0;
        for (UserGroupAssignment assignment : assignmentRepository.findActiveByGroupId(groupId)) {
            Integer userId = assignment.getUser().getId();
            if (!wanted.containsKey(userId) || !kept.add(userId)) {
                assignment.setIsActive(false);
                removed += wanted.containsKey(userId) ? 0 : 1;
            }
        }
        int added = 0;
        for (User user : wanted.values()) {
            if (!kept.contains(user.getId())) {
                assignmentRepository.save(assignment(user, group, admin));
                added++;
            }
        }
        log.info("Group {} members: {} added, {} removed", groupId, added, removed);
        return new MembersResult(added, removed, wanted.size());
    }

    @Transactional(readOnly = true)
    public UserGroups userGroups(Integer userId) {
        requireUser(userId);
        return new UserGroups(userId, assignmentRepository.findActiveByUserId(userId).stream()
                .map(a -> a.getUserGroup().getId())
                .distinct()
                .sorted()
                .toList());
    }

    /** Makes {@code groupIds} the complete list of groups of the user. */
    @Transactional
    public UserGroups setUserGroups(Integer userId, List<Long> groupIds) {
        User user = requireUser(userId);
        Set<Long> ids = groupIds == null ? Set.of() : groupIds.stream().filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
        List<UserGroup> groups = groupRepository.findAllById(ids);
        if (groups.size() != ids.size()) {
            throw new GroupException(HttpStatus.NOT_FOUND, "GROUP_NOT_FOUND", "Group not found");
        }
        Admin admin = currentAdmin();
        Set<Long> kept = new HashSet<>();
        for (UserGroupAssignment assignment : assignmentRepository.findActiveByUserId(userId)) {
            Long groupId = assignment.getUserGroup().getId();
            if (!ids.contains(groupId) || !kept.add(groupId)) {
                assignment.setIsActive(false);
            }
        }
        for (UserGroup group : groups) {
            if (!kept.contains(group.getId())) {
                assignmentRepository.save(assignment(user, group, admin));
            }
        }
        return new UserGroups(userId, ids.stream().sorted().toList());
    }

    // ---- Helpers ---------------------------------------------------------------------------------

    private record Valid(String name, String description, BigDecimal discount) {
    }

    private Valid validate(GroupInput input, Long currentId) {
        if (input == null || input.name() == null || input.name().isBlank()) {
            throw new GroupException(HttpStatus.BAD_REQUEST, "NAME_REQUIRED", "A name is required");
        }
        String name = input.name().trim();
        String description = input.description() == null || input.description().isBlank() ? null : input.description().trim();
        if (name.length() > MAX_NAME || (description != null && description.length() > MAX_DESCRIPTION)) {
            throw new GroupException(HttpStatus.BAD_REQUEST, "TOO_LONG", "Name or description is too long");
        }
        BigDecimal discount = input.discountPercentage();
        if (discount != null && (discount.signum() < 0 || discount.compareTo(BigDecimal.valueOf(100)) > 0)) {
            throw new GroupException(HttpStatus.BAD_REQUEST, "INVALID_DISCOUNT", "The discount must be between 0 and 100");
        }
        boolean taken = groupRepository.findAll().stream()
                .anyMatch(g -> !g.getId().equals(currentId) && g.getName().equalsIgnoreCase(name));
        if (taken) {
            throw new GroupException(HttpStatus.CONFLICT, "NAME_TAKEN", "A group with this name already exists");
        }
        return new Valid(name, description, discount == null || discount.signum() == 0 ? null : Money.percent(discount));
    }

    private GroupSummary summary(UserGroup g, Map<Long, Long> members, Set<Long> servers, Set<Long> shop) {
        return new GroupSummary(g.getId(), g.getName(), g.getDescription(), g.getDiscountPercentage(),
                Boolean.TRUE.equals(g.getIsActive()), members.getOrDefault(g.getId(), 0L),
                servers.contains(g.getId()), shop.contains(g.getId()), g.getDateCreation());
    }

    private Map<Long, Long> memberCounts() {
        Map<Long, Long> counts = new HashMap<>();
        for (Object[] row : assignmentRepository.countActiveMembersByGroup()) {
            counts.put(((Number) row[0]).longValue(), ((Number) row[1]).longValue());
        }
        return counts;
    }

    private Set<Long> serverAccessGroups() {
        return serverAccessRepository.findByHasAccessTrue().stream().map(a -> a.getUserGroup().getId()).collect(Collectors.toSet());
    }

    private Set<Long> shopAccessGroups() {
        return shopAccessRepository.findByHasAccessTrue().stream().map(a -> a.getUserGroup().getId()).collect(Collectors.toSet());
    }

    private Map<Integer, User> users(List<Integer> userIds) {
        Set<Integer> ids = userIds == null ? Set.of() : userIds.stream().filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
        List<User> users = userRepository.findAllById(ids);
        if (users.size() != ids.size()) {
            throw new GroupException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User not found");
        }
        return users.stream().collect(Collectors.toMap(User::getId, u -> u));
    }

    private static UserGroupAssignment assignment(User user, UserGroup group, Admin admin) {
        return UserGroupAssignment.builder().user(user).userGroup(group).assignedBy(admin)
                .assignedDate(new Date()).isActive(true).build();
    }

    private UserGroup find(Long id) {
        return groupRepository.findById(id)
                .orElseThrow(() -> new GroupException(HttpStatus.NOT_FOUND, "GROUP_NOT_FOUND", "Group not found"));
    }

    private User requireUser(Integer id) {
        return userRepository.findById(id)
                .orElseThrow(() -> new GroupException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User not found"));
    }

    private Admin currentAdmin() {
        try {
            return jwtService.getAdmin();
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Getter
    public static class GroupException extends RuntimeException {
        private final HttpStatus status;
        private final String code;

        public GroupException(HttpStatus status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
    }
}
