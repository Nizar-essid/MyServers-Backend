package com.myservers.backend.files.controllers;

import com.myservers.backend.files.services.FilesService;
import com.myservers.backend.servers.classes.GeneralResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.Optional;

/**
 * Server logos and application icons.
 *
 * <p>Reading images stays public (they are displayed with {@code <img>}). Uploading is restricted
 * to administrators; it used to be open to anonymous callers.</p>
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/files/basic")
@RequiredArgsConstructor
public class FileController {

    private final FilesService fileService;
    private final Environment env;

    @PreAuthorize("hasAuthority('ADMIN')")
    @PostMapping("/upload")
    public GeneralResponse upload(@RequestPart("file") MultipartFile file) {
        try {
            String fileName = fileService.uploadDocument(file, env.getProperty("webApplication.imagesPath"));
            return GeneralResponse.builder()
                    .result(fileName)
                    .status(200L)
                    .build();
        } catch (IllegalArgumentException e) {
            return GeneralResponse.builder()
                    .result(e.getMessage())
                    .status(400L)
                    .trueFalse(false)
                    .build();
        } catch (Exception e) {
            log.error("Image upload failed", e);
            return GeneralResponse.builder()
                    .result("Upload failed")
                    .status(500L)
                    .trueFalse(false)
                    .build();
        }
    }

    @GetMapping("/open/{path}")
    public ResponseEntity<Resource> getDocumentContent(@PathVariable String path) {
        return serve(fileService.resolveExisting(env.getProperty("webApplication.imagesPath"), path));
    }

    @GetMapping("/applications/icons/{filename:.+}")
    public ResponseEntity<Resource> getApplicationIcon(@PathVariable String filename) {
        String imagesPath = env.getProperty("webApplication.imagesPath");
        String iconsFolder = imagesPath == null ? null : Paths.get(imagesPath, "uploads", "applications", "icons").toString();
        return serve(fileService.resolveExisting(iconsFolder, filename));
    }

    private ResponseEntity<Resource> serve(Optional<Path> file) {
        if (file.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        Resource resource = new FileSystemResource(file.get());
        MediaType mediaType = MediaTypeFactory.getMediaType(resource).orElse(MediaType.APPLICATION_OCTET_STREAM);
        return ResponseEntity.ok()
                .contentType(mediaType)
                .cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePublic())
                .header("X-Content-Type-Options", "nosniff")
                .body(resource);
    }
}
