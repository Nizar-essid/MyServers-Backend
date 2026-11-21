package com.myservers.backend.files.services;

import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Stores uploaded images and resolves stored files safely.
 *
 * <p>Uploads used to keep the client-supplied file name (allowing {@code ../} path traversal)
 * and accepted any content. Files are now stored under a random name with an extension derived
 * from the detected image type, and every read is confined to the storage folder.</p>
 */
@Service
public class FilesService {

    public static final long MAX_UPLOAD_BYTES = 5L * 1024 * 1024;

    /** Allowed image types: detected magic bytes -> stored extension. SVG is excluded (it can carry scripts). */
    private static final Map<String, String> EXTENSION_BY_TYPE = Map.of(
            "image/png", ".png",
            "image/jpeg", ".jpg",
            "image/gif", ".gif",
            "image/webp", ".webp");

    public String uploadDocument(MultipartFile file, String folder) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("The file is empty");
        }
        if (file.getSize() > MAX_UPLOAD_BYTES) {
            throw new IllegalArgumentException("The file is too large (max 5 MB)");
        }
        String detectedType = detectImageType(file);
        String extension = EXTENSION_BY_TYPE.get(detectedType);
        if (extension == null) {
            throw new IllegalArgumentException("Only PNG, JPEG, GIF or WebP images are accepted");
        }

        Path directory = Paths.get(folder).toAbsolutePath().normalize();
        Files.createDirectories(directory);
        String fileName = UUID.randomUUID() + extension;
        Path target = directory.resolve(fileName).normalize();
        if (!target.startsWith(directory)) {
            throw new IllegalArgumentException("Invalid file name");
        }
        try (InputStream in = file.getInputStream()) {
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }
        return fileName;
    }

    /**
     * Resolves {@code relativeName} inside {@code folder}; empty when it escapes the folder or does not exist.
     */
    public Optional<Path> resolveExisting(String folder, String relativeName) {
        if (folder == null || relativeName == null || relativeName.isBlank()) {
            return Optional.empty();
        }
        Path directory = Paths.get(folder).toAbsolutePath().normalize();
        Path candidate = directory.resolve(relativeName).normalize();
        if (!candidate.startsWith(directory) || !Files.isRegularFile(candidate)) {
            return Optional.empty();
        }
        return Optional.of(candidate);
    }

    private static String detectImageType(MultipartFile file) throws IOException {
        byte[] head = new byte[12];
        int read;
        try (InputStream in = file.getInputStream()) {
            read = in.readNBytes(head, 0, head.length);
        }
        if (read >= 8 && (head[0] & 0xFF) == 0x89 && head[1] == 'P' && head[2] == 'N' && head[3] == 'G') {
            return "image/png";
        }
        if (read >= 3 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8 && (head[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (read >= 6 && head[0] == 'G' && head[1] == 'I' && head[2] == 'F' && head[3] == '8') {
            return "image/gif";
        }
        if (read >= 12 && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F'
                && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P') {
            return "image/webp";
        }
        return String.valueOf(file.getContentType()).toLowerCase(Locale.ROOT) + ";unverified";
    }
}
