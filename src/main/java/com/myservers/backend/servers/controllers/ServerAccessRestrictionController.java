package com.myservers.backend.servers.controllers;

import com.myservers.backend.servers.classes.GeneralResponse;
import com.myservers.backend.servers.entities.Server;
import com.myservers.backend.servers.services.ServerAccessRestrictionService;
import com.myservers.backend.users.dto.UserGroupDto;
import com.myservers.backend.users.entities.UserGroup;
import com.myservers.backend.users.services.DtoService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/v1/servers/admin/access-restrictions")
@RequiredArgsConstructor
@org.springframework.security.access.prepost.PreAuthorize("hasAuthority('ADMIN')")
public class ServerAccessRestrictionController {

    private final ServerAccessRestrictionService service;
    private final DtoService dtoService;

    @GetMapping("/servers")
    public GeneralResponse getAllServers() {
        try {
            List<Server> servers = service.getAllServers();
            // Map to slim DTO containing only required fields
            List<com.myservers.backend.servers.responsesDataType.ServerListItem> list = servers.stream().map(s -> {
                var blocked = service.getBlockedGroupsForServer(s.getId())
                        .stream()
                        .map(dtoService::convertToUserGroupDto)
                        .collect(java.util.stream.Collectors.toList());
                return com.myservers.backend.servers.responsesDataType.ServerListItem.builder()
                        .id(s.getId())
                        .name_serv(s.getName_serv())
                        .logo(s.getLogo())
                        .blockedGroups(blocked)
                        .build();
            }).collect(java.util.stream.Collectors.toList());
            return GeneralResponse.builder().status(200L).result("Success").data(list).build();
        } catch (Exception e) {
            return GeneralResponse.builder().status(500L).result("Error: " + e.getMessage()).build();
        }
    }

    @GetMapping("/servers/{serverId}/groups")
    public GeneralResponse getBlockedGroupsForServer(@PathVariable Long serverId) {
        try {
            List<UserGroupDto> groups = service.getBlockedGroupsForServer(serverId)
                    .stream()
                    .map(dtoService::convertToUserGroupDto)
                    .collect(Collectors.toList());
            return GeneralResponse.builder().status(200L).result("Success").data(groups).build();
        } catch (Exception e) {
            return GeneralResponse.builder().status(500L).result("Error: " + e.getMessage()).build();
        }
    }

    @PostMapping("/servers/{serverId}/groups/{groupId}/block")
    public GeneralResponse blockGroup(@PathVariable Long serverId, @PathVariable Long groupId) {
        try {
            service.blockGroupForServer(serverId, groupId);
            return GeneralResponse.builder().status(200L).result("Server access blocked for group").build();
        } catch (Exception e) {
            return GeneralResponse.builder().status(500L).result("Error: " + e.getMessage()).build();
        }
    }

    @PostMapping("/servers/{serverId}/groups/{groupId}/unblock")
    public GeneralResponse unblockGroup(@PathVariable Long serverId, @PathVariable Long groupId) {
        try {
            service.unblockGroupForServer(serverId, groupId);
            return GeneralResponse.builder().status(200L).result("Server access unblocked for group").build();
        } catch (Exception e) {
            return GeneralResponse.builder().status(500L).result("Error: " + e.getMessage()).build();
        }
    }
}
