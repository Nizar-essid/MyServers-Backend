package com.myservers.backend.catalog.api;

import com.myservers.backend.catalog.api.CatalogDtos.CategoryInput;
import com.myservers.backend.catalog.api.CatalogDtos.CategoryNode;
import com.myservers.backend.exceptions.ApiErrorException;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.servers.entities.Category;
import com.myservers.backend.servers.entities.CategoryType;
import com.myservers.backend.servers.repositories.CategoryRepository;
import com.myservers.backend.servers.repositories.ServerRepository;
import com.myservers.backend.shop.repositories.ProductRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Server and shop categories (API v2). Compared with the legacy endpoints: the whole tree is read in one
 * query, a category can be moved back to the root, a category that holds items cannot receive
 * sub-categories (items only live in leaf categories), and deleted servers or products no longer block
 * deleting their category.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminCategoriesService {

    private static final int MAX_SORT_ORDER = 100_000;
    private static final long ROOT = -1L;

    private final CategoryRepository categories;
    private final ServerRepository servers;
    private final ProductRepository products;
    private final JwtService jwtService;

    @Transactional(readOnly = true)
    public List<CategoryNode> tree(String type) {
        CategoryType kind = parseType(type);
        List<Category> all = categories.findByType(kind);
        Set<Long> ids = new HashSet<>();
        all.forEach(c -> ids.add(c.getId()));
        Map<Long, List<Category>> byParent = new HashMap<>();
        for (Category c : all) {
            Long parent = parentId(c);
            // A parent of another kind (inconsistent data) would hide the category: show it at the root.
            byParent.computeIfAbsent(parent != null && ids.contains(parent) ? parent : ROOT, k -> new ArrayList<>()).add(c);
        }
        return nodes(byParent, ROOT, itemCounts(kind), new HashSet<>());
    }

    @Transactional
    public CategoryNode create(CategoryInput input) {
        if (input == null) {
            throw ApiErrorException.badRequest("INVALID_REQUEST", "A body is required");
        }
        CategoryType kind = parseType(input.type());
        String name = CatalogRules.name(input.name());
        Category parent = parent(input.parentId(), kind, null);
        requireFreeName(kind, parent, name, null);
        var admin = jwtService.getAdmin();
        Date now = new Date();
        Category saved = categories.save(Category.builder()
                .type(kind)
                .name(name)
                .description(CatalogRules.description(input.description()))
                .parent(parent)
                .dateCreation(now)
                .latestUpdate(now)
                .createdBy(admin)
                .updatedBy(admin)
                .isActive(input.active() == null || input.active())
                .sortOrder(sortOrder(input.sortOrder(), 0))
                .build());
        log.info("Category {} created", saved.getId());
        return node(saved, 0, List.of());
    }

    /** Replaces the category's fields; its kind never changes. */
    @Transactional
    public CategoryNode update(Long id, CategoryInput input) {
        Category category = find(id);
        if (input == null) {
            throw ApiErrorException.badRequest("INVALID_REQUEST", "A body is required");
        }
        String name = CatalogRules.name(input.name());
        Category parent = Objects.equals(input.parentId(), parentId(category))
                ? category.getParent()
                : parent(input.parentId(), category.getType(), category);
        requireFreeName(category.getType(), parent, name, id);
        category.setName(name);
        category.setDescription(CatalogRules.description(input.description()));
        category.setParent(parent);
        if (input.active() != null) {
            category.setIsActive(input.active());
        }
        category.setSortOrder(sortOrder(input.sortOrder(), category.getSortOrder() == null ? 0 : category.getSortOrder()));
        category.setLatestUpdate(new Date());
        category.setUpdatedBy(jwtService.getAdmin());
        categories.save(category);
        return node(category, items(category), List.of());
    }

    @Transactional
    public void delete(Long id) {
        Category category = find(id);
        if (categories.existsByParentId(id)) {
            throw ApiErrorException.conflict("HAS_CHILDREN", "Delete or move the sub-categories first");
        }
        if (items(category) > 0) {
            throw ApiErrorException.conflict("HAS_ITEMS", "Move or delete the servers or products of this category first");
        }
        int detached = category.getType() == CategoryType.SERVER
                ? servers.detachDeletedFromCategory(id)
                : products.detachDeletedFromCategory(id);
        categories.delete(category);
        log.info("Category {} deleted ({} deleted items detached)", id, detached);
    }

    // ---- Helpers ---------------------------------------------------------------------------------

    private Category find(Long id) {
        return categories.findById(id).orElseThrow(() -> ApiErrorException.notFound("CATEGORY_NOT_FOUND", "Category not found"));
    }

    /** The new parent of a category: same kind, not the category or one of its descendants, holding no items. */
    private Category parent(Long parentId, CategoryType kind, Category moved) {
        if (parentId == null) {
            return null;
        }
        Category parent = categories.findById(parentId)
                .orElseThrow(() -> ApiErrorException.notFound("PARENT_NOT_FOUND", "Parent category not found"));
        if (parent.getType() != kind) {
            throw ApiErrorException.badRequest("INVALID_PARENT", "The parent category is of another kind");
        }
        if (moved != null) {
            Set<Long> seen = new HashSet<>();
            for (Category c = parent; c != null && seen.add(c.getId()); c = c.getParent()) {
                if (Objects.equals(c.getId(), moved.getId())) {
                    throw ApiErrorException.badRequest("INVALID_PARENT", "A category cannot be placed under itself");
                }
            }
        }
        if (items(parent) > 0) {
            throw ApiErrorException.conflict("PARENT_HAS_ITEMS", "The parent category holds servers or products");
        }
        return parent;
    }

    private void requireFreeName(CategoryType kind, Category parent, String name, Long self) {
        List<Category> siblings = parent == null ? categories.findByParentIsNullAndType(kind) : categories.findByParentIdAndType(parent.getId(), kind);
        String wanted = name.toLowerCase(Locale.ROOT);
        if (siblings.stream().anyMatch(c -> !Objects.equals(c.getId(), self) && c.getName() != null
                && c.getName().trim().toLowerCase(Locale.ROOT).equals(wanted))) {
            throw ApiErrorException.conflict("NAME_TAKEN", "A category with this name already exists here");
        }
    }

    private long items(Category category) {
        return category.getType() == CategoryType.SERVER
                ? servers.countByCategory_IdAndState(category.getId(), true)
                : products.countByCategory_IdAndIsActiveTrue(category.getId());
    }

    private Map<Long, Long> itemCounts(CategoryType kind) {
        Map<Long, Long> counts = new HashMap<>();
        for (Object[] row : kind == CategoryType.SERVER ? servers.countLiveByCategory() : products.countLiveByCategory()) {
            counts.put((Long) row[0], ((Number) row[1]).longValue());
        }
        return counts;
    }

    private static List<CategoryNode> nodes(Map<Long, List<Category>> byParent, Long parent, Map<Long, Long> counts, Set<Long> seen) {
        List<Category> level = new ArrayList<>(byParent.getOrDefault(parent, List.of()));
        level.sort(Comparator.comparing((Category c) -> c.getSortOrder() == null ? 0 : c.getSortOrder())
                .thenComparing(c -> c.getName() == null ? "" : c.getName(), String.CASE_INSENSITIVE_ORDER));
        List<CategoryNode> result = new ArrayList<>();
        for (Category c : level) {
            if (seen.add(c.getId())) {
                result.add(node(c, counts.getOrDefault(c.getId(), 0L), nodes(byParent, c.getId(), counts, seen)));
            }
        }
        return result;
    }

    private static CategoryNode node(Category c, long items, List<CategoryNode> children) {
        return new CategoryNode(c.getId(), c.getType().name(), c.getName(), c.getDescription(), parentId(c),
                c.getIsActive() == null || c.getIsActive(), c.getSortOrder() == null ? 0 : c.getSortOrder(), items, children);
    }

    private static Long parentId(Category c) {
        return c.getParent() == null ? null : c.getParent().getId();
    }

    private static CategoryType parseType(String type) {
        if (type == null || type.isBlank()) {
            return CategoryType.SERVER;
        }
        try {
            return CategoryType.valueOf(type.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiErrorException.badRequest("INVALID_TYPE", "The type must be SERVER or SHOP");
        }
    }

    private static int sortOrder(Integer value, int fallback) {
        if (value == null) {
            return fallback;
        }
        if (value < 0 || value > MAX_SORT_ORDER) {
            throw ApiErrorException.badRequest("INVALID_SORT_ORDER", "The order must be between 0 and 100000");
        }
        return value;
    }
}
