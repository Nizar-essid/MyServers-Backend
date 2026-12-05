package com.myservers.backend.catalog.api;

import com.myservers.backend.applications.entities.Application;
import com.myservers.backend.applications.repositories.ApplicationRepository;
import com.myservers.backend.catalog.api.CatalogDtos.ApplicationInput;
import com.myservers.backend.catalog.api.CatalogDtos.ApplicationRow;
import com.myservers.backend.exceptions.ApiErrorException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Applications offered for download (API v2). Compared with the legacy endpoints: the request body is a DTO
 * (the download count and dates cannot be set), names are unique whatever the case, the download link must be
 * an https address, the icon an uploaded file or an https address, the rating stays between 0 and 5, and every
 * failure has a code the screen translates.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminApplicationsService {

    private static final double MAX_RATING = 5;

    private final ApplicationRepository applications;

    @Transactional(readOnly = true)
    public List<ApplicationRow> list() {
        return applications.findAll(Sort.by("name")).stream().map(AdminApplicationsService::row).toList();
    }

    @Transactional
    public ApplicationRow create(ApplicationInput input) {
        Application application = new Application();
        application.setDownloadCount(0L);
        application.setRating(0.0);
        application.setActive(true);
        apply(application, input);
        LocalDateTime now = LocalDateTime.now();
        application.setCreatedAt(now);
        application.setUpdatedAt(now);
        Application saved = applications.save(application);
        log.info("Application {} created", saved.getId());
        return row(saved);
    }

    @Transactional
    public ApplicationRow update(Long id, ApplicationInput input) {
        Application application = applications.findById(id)
                .orElseThrow(() -> ApiErrorException.notFound("APPLICATION_NOT_FOUND", "Application not found"));
        apply(application, input);
        application.setUpdatedAt(LocalDateTime.now());
        return row(applications.save(application));
    }

    private void apply(Application application, ApplicationInput input) {
        if (input == null) {
            throw ApiErrorException.badRequest("INVALID_REQUEST", "A body is required");
        }
        String name = CatalogRules.name(input.name());
        requireFreeName(name, application.getId());
        String icon = CatalogRules.image(input.icon(), application.getIcon());
        if (icon == null) {
            throw ApiErrorException.badRequest("ICON_REQUIRED", "An icon is required");
        }
        application.setName(name);
        application.setDescription(CatalogRules.description(input.description()));
        application.setVersion(CatalogRules.shortText(input.version(), "VERSION_REQUIRED"));
        application.setSize(CatalogRules.shortText(input.size(), "SIZE_REQUIRED"));
        application.setIcon(icon);
        application.setDownloadUrl(CatalogRules.downloadUrl(input.downloadUrl(), application.getDownloadUrl()));
        application.setCategory(category(input.category()));
        if (input.popular() != null) {
            application.setPopular(input.popular());
        }
        if (input.rating() != null) {
            double rating = input.rating();
            if (Double.isNaN(rating) || rating < 0 || rating > MAX_RATING) {
                throw ApiErrorException.badRequest("INVALID_RATING", "The rating must be between 0 and 5");
            }
            application.setRating(rating);
        }
        if (input.active() != null) {
            application.setActive(input.active());
        }
    }

    private void requireFreeName(String name, Long self) {
        String wanted = name.toLowerCase(Locale.ROOT);
        boolean taken = applications.findAll().stream()
                .anyMatch(a -> !Objects.equals(a.getId(), self) && a.getName() != null
                        && a.getName().trim().toLowerCase(Locale.ROOT).equals(wanted));
        if (taken) {
            throw ApiErrorException.conflict("NAME_TAKEN", "Another application already has this name");
        }
    }

    private static Application.ApplicationCategory category(String value) {
        try {
            return Application.ApplicationCategory.valueOf(String.valueOf(value).trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiErrorException.badRequest("INVALID_TYPE", "Unknown application category");
        }
    }

    static ApplicationRow row(Application a) {
        return new ApplicationRow(a.getId(), a.getName(), a.getDescription(), a.getVersion(), a.getSize(), a.getIcon(),
                a.getDownloadUrl(), a.getCategory() == null ? null : a.getCategory().name(), a.isPopular(),
                a.getDownloadCount() == null ? 0 : a.getDownloadCount(), a.getRating() == null ? 0 : a.getRating(),
                a.isActive(), a.getCreatedAt(), a.getUpdatedAt());
    }
}
