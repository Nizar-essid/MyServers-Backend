package com.myservers.backend.catalog.api;

import com.myservers.backend.catalog.api.CatalogDtos.ProductInput;
import com.myservers.backend.catalog.api.CatalogDtos.ProductRow;
import com.myservers.backend.exceptions.ApiErrorException;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.servers.entities.Category;
import com.myservers.backend.servers.entities.CategoryType;
import com.myservers.backend.servers.repositories.CategoryRepository;
import com.myservers.backend.shop.entities.Product;
import com.myservers.backend.shop.repositories.ProductRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.List;

/**
 * Shop products (API v2). {@code available} shows or hides a product in the shop; deleting keeps the row
 * (quote requests point to it) and removes it from every list.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminProductsService {

    private final ProductRepository products;
    private final CategoryRepository categories;
    private final JwtService jwtService;

    @Transactional(readOnly = true)
    public List<ProductRow> list() {
        return products.findByIsActiveTrueOrderByDateCreationDesc().stream().map(AdminProductsService::row).toList();
    }

    @Transactional
    public ProductRow create(ProductInput input) {
        if (input == null) {
            throw ApiErrorException.badRequest("INVALID_REQUEST", "A body is required");
        }
        var admin = jwtService.getAdmin();
        Date now = new Date();
        Product saved = products.save(Product.builder()
                .name(CatalogRules.name(input.name()))
                .description(CatalogRules.description(input.description()))
                .price(CatalogRules.price(input.price(), false))
                .image(orEmpty(CatalogRules.image(input.image(), null)))
                .category(CatalogRules.leafCategory(categories, input.categoryId(), CategoryType.SHOP))
                .isAvailable(input.available() == null || input.available())
                .isActive(true)
                .dateCreation(now)
                .latestUpdate(now)
                .createdBy(admin)
                .updatedBy(admin)
                .build());
        log.info("Product {} created", saved.getId());
        return row(saved);
    }

    /** Replaces the product's fields; {@code available} is kept when not given. */
    @Transactional
    public ProductRow update(Long id, ProductInput input) {
        Product product = find(id);
        if (input == null) {
            throw ApiErrorException.badRequest("INVALID_REQUEST", "A body is required");
        }
        product.setName(CatalogRules.name(input.name()));
        product.setDescription(CatalogRules.description(input.description()));
        product.setPrice(CatalogRules.price(input.price(), false));
        product.setImage(orEmpty(CatalogRules.image(input.image(), product.getImage())));
        Long currentCategory = product.getCategory() == null ? null : product.getCategory().getId();
        if (input.categoryId() == null || !input.categoryId().equals(currentCategory)) {
            product.setCategory(CatalogRules.leafCategory(categories, input.categoryId(), CategoryType.SHOP));
        }
        if (input.available() != null) {
            product.setIsAvailable(input.available());
        }
        product.setLatestUpdate(new Date());
        product.setUpdatedBy(jwtService.getAdmin());
        return row(products.save(product));
    }

    @Transactional
    public void delete(Long id) {
        Product product = find(id);
        product.setIsActive(false);
        product.setLatestUpdate(new Date());
        product.setUpdatedBy(jwtService.getAdmin());
        products.save(product);
        log.info("Product {} deleted", id);
    }

    private Product find(Long id) {
        return products.findById(id)
                .filter(p -> !Boolean.FALSE.equals(p.getIsActive()))
                .orElseThrow(() -> ApiErrorException.notFound("PRODUCT_NOT_FOUND", "Product not found"));
    }

    static ProductRow row(Product p) {
        Category c = p.getCategory();
        return new ProductRow(p.getId(), c == null ? null : c.getId(), c == null ? null : c.getName(), p.getName(),
                p.getDescription(), p.getPrice(), p.getImage() == null || p.getImage().isEmpty() ? null : p.getImage(),
                !Boolean.FALSE.equals(p.getIsAvailable()), p.getDateCreation(), p.getLatestUpdate());
    }

    /** The image column is NOT NULL: no image is stored as an empty string. */
    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }
}
