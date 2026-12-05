package com.myservers.backend.applications.api;

import com.myservers.backend.applications.entities.Application;
import com.myservers.backend.applications.repositories.ApplicationRepository;
import com.myservers.backend.exceptions.ApiErrorException;
import com.myservers.backend.security.auth.services.AttemptLimiter;
import com.myservers.backend.security.config.JwtService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Comparator;
import java.util.List;

/**
 * Applications for customers (API v2): active ones only, as plain rows (the legacy endpoint returned
 * the entities), and a download count each account can raise once an hour per application.
 */
@RestController
@RequestMapping("/api/v1/applications")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class CustomerApplicationsController {

    public record AppRow(Long id, String name, String description, String version, String size, String icon,
                         String downloadUrl, String category, long downloadCount, boolean popular) {
    }

    private final ApplicationRepository applications;
    private final JwtService jwtService;
    private final AttemptLimiter limiter;

    @GetMapping("/available")
    @Transactional(readOnly = true)
    public List<AppRow> available() {
        return applications.findByIsActiveTrue().stream()
                .sorted(Comparator.comparing(Application::isPopular).reversed()
                        .thenComparing(Application::getName, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)))
                .map(CustomerApplicationsController::row)
                .toList();
    }

    @PostMapping("/{id}/downloads")
    @Transactional
    public ResponseEntity<Void> download(@PathVariable Long id) {
        Application app = applications.findById(id).filter(Application::isActive)
                .orElseThrow(() -> ApiErrorException.notFound("APPLICATION_NOT_FOUND", "Application not found"));
        if (limiter.tryAcquire("download:" + jwtService.getUser().getId() + ":" + app.getId(), 1, Duration.ofHours(1))) {
            applications.countDownload(app.getId());
        }
        return ResponseEntity.noContent().build();
    }

    static AppRow row(Application a) {
        return new AppRow(a.getId(), a.getName(), a.getDescription(), a.getVersion(), a.getSize(), a.getIcon(),
                a.getDownloadUrl(), a.getCategory() != null ? a.getCategory().name() : null,
                a.getDownloadCount() == null ? 0 : a.getDownloadCount(), a.isPopular());
    }
}
