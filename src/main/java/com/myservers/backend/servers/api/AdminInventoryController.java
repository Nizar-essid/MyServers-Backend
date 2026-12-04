package com.myservers.backend.servers.api;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Administration API v2: code inventory. Real HTTP status codes and `{ "code", "message" }` errors.
 */
@RestController
@RequestMapping("/api/v1/servers/admin")
@PreAuthorize("hasAuthority('ADMIN')")
@RequiredArgsConstructor
public class AdminInventoryController {

    private final AdminInventoryService inventory;

    /** Every server (code-based and on-demand) with its stock per price point. */
    @GetMapping("/inventory")
    public List<InventoryDtos.InventoryServer> inventory() {
        return inventory.servers();
    }

    @GetMapping("/servers/{id}/codes")
    public List<InventoryDtos.InventoryCode> codes(@PathVariable Long id) {
        return inventory.codes(id);
    }

    @PostMapping("/servers/{id}/codes/import")
    public InventoryDtos.ImportResult importCodes(@PathVariable Long id, @RequestBody InventoryDtos.ImportRequest request,
                                                  @RequestParam(defaultValue = "false") boolean dryRun) {
        return inventory.importCodes(id, request, dryRun);
    }

    @PutMapping("/servers/{id}/code-groups")
    public InventoryDtos.GroupUpdateResult updateGroup(@PathVariable Long id, @RequestBody InventoryDtos.GroupUpdateRequest request) {
        return inventory.updateGroup(id, request);
    }

    @PutMapping("/servers/{id}/visibility")
    public ResponseEntity<Void> visibility(@PathVariable Long id, @RequestBody InventoryDtos.VisibilityRequest request) {
        inventory.setActive(id, request != null ? request.active() : null);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/codes/{id}/value")
    public ResponseEntity<InventoryDtos.RevealedCode> codeValue(@PathVariable Long id) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(inventory.reveal(id));
    }

    @ExceptionHandler(AdminInventoryService.InventoryException.class)
    public ResponseEntity<CustomerDtos.ApiError> handle(AdminInventoryService.InventoryException e) {
        return ResponseEntity.status(e.getStatus()).body(new CustomerDtos.ApiError(e.getCode(), e.getMessage()));
    }
}
