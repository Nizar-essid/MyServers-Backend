package com.myservers.backend.servers.services;

import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.servers.entities.ServerAccess;
import com.myservers.backend.servers.repositories.ServerAccessRepository;
import com.myservers.backend.users.dto.UserGroupDto;
import com.myservers.backend.users.entities.UserGroup;
import com.myservers.backend.users.repositories.UserGroupAssignmentRepository;
import com.myservers.backend.users.repositories.UserGroupRepository;
import com.myservers.backend.users.services.DtoService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class ServerAccessService {

    @Autowired
    private ServerAccessRepository serverAccessRepository;

    @Autowired
    private UserGroupRepository userGroupRepository;

    @Autowired
    private DtoService dtoService;

    @Autowired
    private UserGroupAssignmentRepository userGroupAssignmentRepository;

    public boolean hasServerAccess(User user) {
        if (user == null) {
            return false;
        }

        // Admins always have access to servers, regardless of group membership
        if (user.getRole() == Role.ADMIN) {
            return true;
        }

        // Only active memberships of active groups count (a removed member keeps no access).
        for (UserGroup group : userGroupAssignmentRepository.findEffectiveGroupsForUser(user)) {
            ServerAccess access = serverAccessRepository.findByUserGroup(group).orElse(null);
            if (access != null && access.getHasAccess()) {
                return true;
            }
        }
        return false;
    }

    public List<UserGroupDto> getGroupsWithAccess() {
        return serverAccessRepository.findByHasAccessTrue()
                .stream()
                .map(ServerAccess::getUserGroup)
                .map(dtoService::convertToUserGroupDto)
                .collect(Collectors.toList());
    }

    public void grantAccess(Long userGroupId) {
        UserGroup userGroup = userGroupRepository.findById(userGroupId)
                .orElseThrow(() -> new RuntimeException("User group not found"));

        ServerAccess access = serverAccessRepository.findByUserGroup(userGroup).orElse(null);
        if (access == null) {
            access = ServerAccess.builder()
                    .userGroup(userGroup)
                    .hasAccess(true)
                    .dateCreation(new Date())
                    .build();
        } else {
            access.setHasAccess(true);
            access.setLatestUpdate(new Date());
        }
        serverAccessRepository.save(access);
    }

    public void revokeAccess(Long userGroupId) {
        UserGroup userGroup = userGroupRepository.findById(userGroupId)
                .orElseThrow(() -> new RuntimeException("User group not found"));

        ServerAccess access = serverAccessRepository.findByUserGroup(userGroup).orElse(null);
        if (access != null) {
            access.setHasAccess(false);
            access.setLatestUpdate(new Date());
            serverAccessRepository.save(access);
        }
    }
}

