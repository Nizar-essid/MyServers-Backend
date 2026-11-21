package com.myservers.backend.servers.controllers;

import com.myservers.backend.servers.classes.GeneralResponse;
import com.myservers.backend.servers.services.ServerAccessService;
import com.myservers.backend.users.dto.UserGroupDto;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;

@RestController
@RequestMapping("/api/v1/servers/admin/access")
@RequiredArgsConstructor
@org.springframework.security.access.prepost.PreAuthorize("hasAuthority('ADMIN')")
public class ServersAccessController {

    private final ServerAccessService serverAccessService;

    @GetMapping("/groups")
    public GeneralResponse getGroupsWithAccess() {
        try {
            java.util.List<UserGroupDto> groups = serverAccessService.getGroupsWithAccess();
            return GeneralResponse.builder()
                    .status(200L)
                    .result("Success")
                    .data(new ArrayList<>(groups))
                    .build();
        } catch (Exception e) {
            return GeneralResponse.builder()
                    .status(500L)
                    .result("Error: " + e.getMessage())
                    .build();
        }
    }

    @PostMapping("/groups/{groupId}/grant")
    public GeneralResponse grantAccess(@PathVariable Long groupId) {
        try {
            serverAccessService.grantAccess(groupId);
            return GeneralResponse.builder()
                    .status(200L)
                    .result("Server access granted successfully")
                    .build();
        } catch (Exception e) {
            return GeneralResponse.builder()
                    .status(500L)
                    .result("Error: " + e.getMessage())
                    .build();
        }
    }

    @PostMapping("/groups/{groupId}/revoke")
    public GeneralResponse revokeAccess(@PathVariable Long groupId) {
        try {
            serverAccessService.revokeAccess(groupId);
            return GeneralResponse.builder()
                    .status(200L)
                    .result("Server access revoked successfully")
                    .build();
        } catch (Exception e) {
            return GeneralResponse.builder()
                    .status(500L)
                    .result("Error: " + e.getMessage())
                    .build();
        }
    }
}

