package com.myservers.backend.servers.api;

import com.myservers.backend.servers.api.ServerDtos.DiscountChange;
import com.myservers.backend.servers.api.ServerDtos.ServerDiscounts;
import com.myservers.backend.servers.api.ServerDtos.ServerInput;
import com.myservers.backend.servers.api.ServerDtos.ServerSaved;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Servers, codes and per-server discounts (API v2: real HTTP statuses, {@code {code, message}} errors). */
@RestController
@RequestMapping("/api/v1/servers/admin")
@PreAuthorize("hasAuthority('ADMIN')")
@RequiredArgsConstructor
public class AdminServersController {

    private final AdminServersService servers;

    @PostMapping("/servers")
    @ResponseStatus(HttpStatus.CREATED)
    public ServerSaved create(@RequestBody ServerInput input) {
        return servers.create(input);
    }

    @PutMapping("/servers/{id}")
    public ServerSaved update(@PathVariable Long id, @RequestBody ServerInput input) {
        return servers.update(id, input);
    }

    @DeleteMapping("/servers/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        servers.delete(id);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/codes/{id}")
    public ResponseEntity<Void> deleteCode(@PathVariable Long id) {
        servers.deleteCode(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/servers/{id}/discounts")
    public ServerDiscounts discounts(@PathVariable Long id) {
        return servers.discounts(id);
    }

    @PutMapping("/servers/{id}/discounts/users/{userId}")
    public ResponseEntity<Void> setUserDiscount(@PathVariable Long id, @PathVariable Integer userId, @RequestBody DiscountChange change) {
        servers.setUserDiscount(id, userId, change);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/servers/{id}/discounts/users/{userId}")
    public ResponseEntity<Void> removeUserDiscount(@PathVariable Long id, @PathVariable Integer userId) {
        servers.removeUserDiscount(id, userId);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/servers/{id}/discounts/groups/{groupId}")
    public ResponseEntity<Void> setGroupDiscount(@PathVariable Long id, @PathVariable Long groupId, @RequestBody DiscountChange change) {
        servers.setGroupDiscount(id, groupId, change);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/servers/{id}/discounts/groups/{groupId}")
    public ResponseEntity<Void> removeGroupDiscount(@PathVariable Long id, @PathVariable Long groupId) {
        servers.removeGroupDiscount(id, groupId);
        return ResponseEntity.noContent().build();
    }
}
