package com.myservers.backend.catalog.api;

import com.myservers.backend.exceptions.ApiErrorException;
import com.myservers.backend.servers.entities.Category;
import com.myservers.backend.servers.entities.CategoryType;
import com.myservers.backend.servers.repositories.CategoryRepository;
import com.myservers.backend.users.services.Money;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.regex.Pattern;

/** Field checks shared by the catalog screens (servers, categories, products). */
public final class CatalogRules {

    public static final int MAX_NAME = 100;
    public static final int MAX_DESCRIPTION = 5000;
    public static final BigDecimal MAX_PRICE = BigDecimal.valueOf(1_000_000);
    private static final int MAX_IMAGE_URL = 500;
    /** What the upload endpoint stores: a random name with an image extension, never a path. */
    private static final Pattern STORED_FILE = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,199}$");

    private CatalogRules() {
    }

    public static String name(String value) {
        String name = value == null ? "" : value.trim();
        if (name.isEmpty()) {
            throw ApiErrorException.badRequest("NAME_REQUIRED", "A name is required");
        }
        if (name.length() > MAX_NAME) {
            throw ApiErrorException.badRequest("TOO_LONG", "The name is too long");
        }
        return name;
    }

    public static String description(String value) {
        String text = value == null ? "" : value.trim();
        if (text.length() > MAX_DESCRIPTION) {
            throw ApiErrorException.badRequest("TOO_LONG", "The description is too long");
        }
        return text.isEmpty() ? null : text;
    }

    /** A price between 0 and 1,000,000 (strictly positive when {@code positive}), rounded to 3 decimals. */
    public static BigDecimal price(BigDecimal value, boolean positive) {
        if (value == null || value.signum() < 0 || (positive && value.signum() == 0) || value.compareTo(MAX_PRICE) > 0) {
            throw ApiErrorException.badRequest("INVALID_PRICE", "The price must be between 0 and 1,000,000");
        }
        return Money.of(value);
    }

    /**
     * A logo or product image: an uploaded file name or an https address. The value already stored is
     * accepted as it is, so records written by the legacy screens can still be edited.
     */
    public static String image(String value, String current) {
        String image = value == null ? "" : value.trim();
        if (image.isEmpty()) {
            return null;
        }
        if (Objects.equals(image, current)) {
            return image;
        }
        boolean url = image.regionMatches(true, 0, "https://", 0, 8) && image.length() <= MAX_IMAGE_URL
                && image.chars().noneMatch(c -> c <= ' ' || c == '"' || c == '\'' || c == '<' || c == '>');
        if (!url && !STORED_FILE.matcher(image).matches()) {
            throw ApiErrorException.badRequest("INVALID_IMAGE", "Upload the image or give an https address");
        }
        return image;
    }

    /** A category that may hold servers or products of {@code type}: it exists, has that type and no children. */
    public static Category leafCategory(CategoryRepository categories, Long id, CategoryType type) {
        if (id == null) {
            return null;
        }
        Category category = categories.findById(id)
                .orElseThrow(() -> ApiErrorException.notFound("CATEGORY_NOT_FOUND", "Category not found"));
        if (category.getType() != type) {
            throw ApiErrorException.badRequest("INVALID_CATEGORY", "The category is of another kind");
        }
        if (categories.existsByParentId(id)) {
            throw ApiErrorException.badRequest("CATEGORY_NOT_LEAF", "Only categories without sub-categories hold items");
        }
        return category;
    }
}
