package com.myservers.backend.applications.controllers;

import com.myservers.backend.applications.entities.Application;
import com.myservers.backend.applications.services.ApplicationService;
import com.myservers.backend.applications.services.FileUploadService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import jakarta.servlet.http.HttpServletRequest;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/applications")
@org.springframework.security.access.prepost.PreAuthorize("hasAuthority('ADMIN')")
public class ApplicationController {

    @Autowired
    private ApplicationService applicationService;

    @Autowired
    private FileUploadService fileUploadService;
@Autowired
private Environment env;
    @GetMapping
    public ResponseEntity<List<Application>> getAllApplications() {
        List<Application> applications = applicationService.getAllActiveApplications();
        return ResponseEntity.ok(applications);
    }

    @org.springframework.security.access.prepost.PreAuthorize("isAuthenticated()")
    @GetMapping("/active")
    public ResponseEntity<List<Application>> getActiveApplications() {
        List<Application> activeApplications = applicationService.getActiveApplications();
        return ResponseEntity.ok(activeApplications);
    }

    @GetMapping("/admin/all")
    public ResponseEntity<List<Application>> getAllApplicationsForAdmin() {
        List<Application> applications = applicationService.getAllApplications();
        return ResponseEntity.ok(applications);
    }

    @GetMapping("/category/{category}")
    public ResponseEntity<List<Application>> getApplicationsByCategory(@PathVariable String category) {
        try {
            Application.ApplicationCategory appCategory = Application.ApplicationCategory.valueOf(category.toUpperCase());
            List<Application> applications = applicationService.getApplicationsByCategory(appCategory);
            return ResponseEntity.ok(applications);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    @GetMapping("/popular")
    public ResponseEntity<List<Application>> getPopularApplications() {
        List<Application> applications = applicationService.getPopularApplications();
        return ResponseEntity.ok(applications);
    }

    @GetMapping("/search")
    public ResponseEntity<List<Application>> searchApplications(@RequestParam String q) {
        List<Application> applications = applicationService.searchApplications(q);
        return ResponseEntity.ok(applications);
    }

    @GetMapping("/search/category/{category}")
    public ResponseEntity<List<Application>> searchApplicationsByCategory(
            @PathVariable String category,
            @RequestParam String q) {
        try {
            Application.ApplicationCategory appCategory = Application.ApplicationCategory.valueOf(category.toUpperCase());
            List<Application> applications = applicationService.searchApplicationsByCategory(appCategory, q);
            return ResponseEntity.ok(applications);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    @GetMapping("/{id}")
    public ResponseEntity<Application> getApplicationById(@PathVariable Long id) {
        return applicationService.getApplicationById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping
    public ResponseEntity<Application> createApplication(@RequestBody Application application) {
        try {
            if (application.getCategory() == null) {
                return ResponseEntity.badRequest().build();
            }
            Application createdApplication = applicationService.createApplication(application);
            return ResponseEntity.ok(createdApplication);
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    @PutMapping("/{id}")
    public ResponseEntity<Application> updateApplication(@PathVariable Long id, @RequestBody Application application) {
        try {
            Application updatedApplication = applicationService.updateApplication(id, application);
            return ResponseEntity.ok(updatedApplication);
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteApplication(@PathVariable Long id) {
        try {
            applicationService.deleteApplication(id);
            return ResponseEntity.ok().build();
        } catch (RuntimeException e) {
            return ResponseEntity.notFound().build();
        }
    }

    @org.springframework.security.access.prepost.PreAuthorize("isAuthenticated()")
    @PostMapping("/{id}/download")
    public ResponseEntity<Void> incrementDownloadCount(@PathVariable Long id) {
        try {
            applicationService.incrementDownloadCount(id);
            return ResponseEntity.ok().build();
        } catch (RuntimeException e) {
            return ResponseEntity.notFound().build();
        }
    }

    @GetMapping("/categories")
    public ResponseEntity<List<Application.ApplicationCategory>> getAllCategories() {
        List<Application.ApplicationCategory> categories = applicationService.getAllCategories();
        return ResponseEntity.ok(categories);
    }

    @PostMapping("/upload-icon")
    public ResponseEntity<Map<String, String>> uploadIcon(@RequestParam("file") MultipartFile file, HttpServletRequest request) {
        try {
            String filename = fileUploadService.uploadImage(file,env.getProperty("webApplication.imagesPath"));
            Map<String, String> response = new HashMap<>();
            response.put("imagePath", filename);
            response.put("message", "Image uploadée avec succès");
            return ResponseEntity.ok(response);
        } catch (IOException | IllegalArgumentException e) {
            Map<String, String> response = new HashMap<>();
            response.put("error", "Erreur lors de l'upload de l'image: " + e.getMessage());
            return ResponseEntity.badRequest().body(response);
        }
    }

    @org.springframework.security.access.prepost.PreAuthorize("permitAll()")
    @GetMapping("/icons/{filename:.+}")
    public ResponseEntity<Resource> serveIcon(@PathVariable String filename) {
        try {
            Path iconsDir = Paths.get(env.getProperty("webApplication.imagesPath"), "uploads/applications/icons/").toAbsolutePath().normalize();
            Path filePath = iconsDir.resolve(filename).normalize();
            if (!filePath.startsWith(iconsDir)) {
                return ResponseEntity.notFound().build();
            }
            Resource resource = new UrlResource(filePath.toUri());

            if (resource.exists() && resource.isReadable()) {
                return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + resource.getFilename() + "\"")
                    .contentType(MediaType.IMAGE_JPEG)
                    .body(resource);
            } else {
                return ResponseEntity.notFound().build();
            }
        } catch (IOException e) {
            return ResponseEntity.notFound().build();
        }
    }
}
