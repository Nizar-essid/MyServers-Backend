package com.myservers.backend.notifications.api;

import com.myservers.backend.notifications.api.AdminNotificationsService.AdminNotification;
import com.myservers.backend.notifications.api.AdminNotificationsService.NotificationInput;
import com.myservers.backend.notifications.enums.NotificationDisplayType;
import com.myservers.backend.servers.api.CustomerDtos;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Notification administration (API v2: real HTTP statuses, {@code {code, message}} errors). */
@RestController
@RequestMapping("/api/v1/notifications/admin/messages")
@PreAuthorize("hasAuthority('ADMIN')")
@RequiredArgsConstructor
public class AdminNotificationsController {

    private final AdminNotificationsService service;

    /** {@code displayType} omitted lists both kinds. */
    @GetMapping
    public List<AdminNotification> list(@RequestParam(name = "displayType", required = false) NotificationDisplayType displayType,
                                        @RequestParam(name = "includeExpired", defaultValue = "true") boolean includeExpired) {
        return service.list(displayType, includeExpired);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AdminNotification create(@RequestBody NotificationInput input) {
        return service.create(input);
    }

    @PutMapping("/{id}")
    public AdminNotification update(@PathVariable Long id, @RequestBody NotificationInput input) {
        return service.update(id, input);
    }

    @PutMapping("/{id}/extend")
    public AdminNotification extend(@PathVariable Long id, @RequestParam("days") int days) {
        return service.extend(id, days);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(AdminNotificationsService.NotificationException.class)
    public ResponseEntity<CustomerDtos.ApiError> handle(AdminNotificationsService.NotificationException e) {
        return ResponseEntity.status(e.getStatus()).body(new CustomerDtos.ApiError(e.getCode(), e.getMessage()));
    }
}
