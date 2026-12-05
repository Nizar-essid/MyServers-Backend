package com.myservers.backend.users.api;

import com.myservers.backend.servers.api.CustomerDtos;
import com.myservers.backend.users.api.GroupDtos.AccessRequest;
import com.myservers.backend.users.api.GroupDtos.GroupInput;
import com.myservers.backend.users.api.GroupDtos.GroupSummary;
import com.myservers.backend.users.api.GroupDtos.MembersRequest;
import com.myservers.backend.users.api.GroupDtos.MembersResult;
import com.myservers.backend.users.api.GroupDtos.UserGroups;
import com.myservers.backend.users.api.GroupDtos.UserGroupsRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import com.myservers.backend.users.api.GroupDtos.MemberIds;

/** Group administration (API v2: real HTTP statuses, {@code {code, message}} errors). */
@RestController
@RequestMapping("/api/v1/users/admin")
@PreAuthorize("hasAuthority('ADMIN')")
@RequiredArgsConstructor
public class AdminGroupsController {

    private final AdminGroupsService service;

    @GetMapping("/groups")
    public List<GroupSummary> groups() {
        return service.groups();
    }

    @PostMapping("/groups")
    @ResponseStatus(HttpStatus.CREATED)
    public GroupSummary create(@RequestBody GroupInput input) {
        return service.create(input);
    }

    @PutMapping("/groups/{id}")
    public GroupSummary update(@PathVariable Long id, @RequestBody GroupInput input) {
        return service.update(id, input);
    }

    @DeleteMapping("/groups/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/groups/{id}/access")
    public GroupSummary access(@PathVariable Long id, @RequestBody AccessRequest request) {
        return service.setAccess(id, request);
    }

    @GetMapping("/groups/{id}/members")
    public MemberIds memberIds(@PathVariable Long id) {
        return service.memberIds(id);
    }

    @PutMapping("/groups/{id}/members")
    public MembersResult members(@PathVariable Long id, @RequestBody MembersRequest request) {
        return service.setMembers(id, request == null ? null : request.userIds());
    }

    @GetMapping("/users/{userId}/groups")
    public UserGroups userGroups(@PathVariable Integer userId) {
        return service.userGroups(userId);
    }

    @PutMapping("/users/{userId}/groups")
    public UserGroups setUserGroups(@PathVariable Integer userId, @RequestBody UserGroupsRequest request) {
        return service.setUserGroups(userId, request == null ? null : request.groupIds());
    }

    @ExceptionHandler(AdminGroupsService.GroupException.class)
    public ResponseEntity<CustomerDtos.ApiError> handle(AdminGroupsService.GroupException e) {
        return ResponseEntity.status(e.getStatus()).body(new CustomerDtos.ApiError(e.getCode(), e.getMessage()));
    }
}
