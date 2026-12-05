package com.myservers.backend.catalog.api;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.List;

/** Catalog administration (API v2): categories, products, images and per-group restrictions. */
public final class CatalogDtos {

    private CatalogDtos() {
    }

    /** A category with its sub-categories and the live servers or products it holds directly. */
    public record CategoryNode(Long id, String type, String name, String description, Long parentId, boolean active,
                               int sortOrder, long itemCount, List<CategoryNode> children) {
    }

    /** {@code parentId} null puts the category at the root. {@code type} is only read on creation. */
    public record CategoryInput(String type, String name, String description, Long parentId, Boolean active,
                                Integer sortOrder) {
    }

    public record ProductRow(Long id, Long categoryId, String categoryName, String name, String description,
                             BigDecimal price, String image, boolean available, Date createdAt, Date updatedAt) {
    }

    public record ProductInput(Long categoryId, String name, String description, BigDecimal price, String image,
                               Boolean available) {
    }

    /** Name of an uploaded image, to store as a logo or product image. */
    public record StoredImage(String name) {
    }

    /** A server or product and the groups that may not see it. */
    public record RestrictedItem(Long id, String name, String image, boolean active, List<Long> blockedGroupIds) {
    }

    public record BlockChange(Boolean blocked) {
    }

    /** An application offered for download; {@code active} publishes it to customers. */
    public record ApplicationRow(Long id, String name, String description, String version, String size, String icon,
                                 String downloadUrl, String category, boolean popular, long downloadCount,
                                 double rating, boolean active, LocalDateTime createdAt, LocalDateTime updatedAt) {
    }

    /** {@code popular}, {@code rating} and {@code active} are kept when not given. */
    public record ApplicationInput(String name, String description, String version, String size, String icon,
                                   String downloadUrl, String category, Boolean popular, Double rating,
                                   Boolean active) {
    }
}
