package com.myservers.backend.servers.services;

import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.servers.entities.Server;
import com.myservers.backend.servers.entities.ServerGroupAccessRestriction;
import com.myservers.backend.servers.repositories.ServerGroupAccessRestrictionRepository;
import com.myservers.backend.servers.repositories.ServerRepository;
import com.myservers.backend.users.entities.UserGroup;
import com.myservers.backend.users.repositories.UserGroupAssignmentRepository;
import com.myservers.backend.users.repositories.UserGroupRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ServerAccessRestrictionService {

    private final ServerGroupAccessRestrictionRepository repository;
    private final ServerRepository serverRepository;
    private final UserGroupRepository userGroupRepository;
    private final UserGroupAssignmentRepository userGroupAssignmentRepository;

    public List<Server> getAllServers() {
        return serverRepository.findByState(true); // deleted servers (state=false) are not listed
    }

    public boolean isServerBlockedForGroup(Long serverId, Long groupId) {
        return repository.existsByServerIdAndUserGroupIdAndBlockedTrue(serverId, groupId);
    }

    public List<UserGroup> getBlockedGroupsForServer(Long serverId) {
        return repository.findByServerIdAndBlockedTrue(serverId)
                .stream()
                .map(ServerGroupAccessRestriction::getUserGroup)
                .collect(Collectors.toList());
    }

    public List<Server> getServersBlockedForGroup(Long groupId) {
        return repository.findByUserGroupId(groupId)
                .stream()
                .filter(ServerGroupAccessRestriction::getBlocked)
                .map(ServerGroupAccessRestriction::getServer)
                .collect(Collectors.toList());
    }

    @Transactional
    public void blockGroupForServer(Long serverId, Long groupId) {
        Server server = serverRepository.findById(serverId)
                .orElseThrow(() -> new RuntimeException("Server not found"));
        UserGroup group = userGroupRepository.findById(groupId)
                .orElseThrow(() -> new RuntimeException("User group not found"));

        ServerGroupAccessRestriction restriction = repository.findByServerAndUserGroup(server, group).orElse(null);
        if (restriction == null) {
            restriction = ServerGroupAccessRestriction.builder()
                    .server(server)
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
    public void unblockGroupForServer(Long serverId, Long groupId) {
        Server server = serverRepository.findById(serverId)
                .orElseThrow(() -> new RuntimeException("Server not found"));
        UserGroup group = userGroupRepository.findById(groupId)
                .orElseThrow(() -> new RuntimeException("User group not found"));

        repository.findByServerAndUserGroup(server, group).ifPresent(restriction -> {
            restriction.setBlocked(false);
            restriction.setLatestUpdate(new Date());
            repository.save(restriction);
        });
    }

    public boolean hasServerAccessForUser(User user, Long serverId) {
        if (user == null || serverId == null) {
            return false;
        }
        if (user.getRole() == Role.ADMIN) {
            return true;
        }
        return notBlocked(userGroupAssignmentRepository.findEffectiveGroupsForUser(user), serverId);
    }

    /** A server is hidden when any of the user's current groups is blocked for it; no group means no servers. */
    private boolean notBlocked(List<UserGroup> groups, Long serverId) {
        return !groups.isEmpty() && groups.stream().noneMatch(group -> isServerBlockedForGroup(serverId, group.getId()));
    }

    @Transactional(readOnly = true)
    public List<Server> getVisibleServersForUser(User user) {
        if (user == null) {
            return List.of();
        }
        if (user.getRole() == Role.ADMIN) {
            return serverRepository.findByState(true);
        }
        List<UserGroup> groups = userGroupAssignmentRepository.findEffectiveGroupsForUser(user);
        if (groups.isEmpty()) {
            return List.of();
        }
        return serverRepository.findByState(true).stream()
                .filter(server -> notBlocked(groups, server.getId()))
                .collect(Collectors.toList());
    }
}
