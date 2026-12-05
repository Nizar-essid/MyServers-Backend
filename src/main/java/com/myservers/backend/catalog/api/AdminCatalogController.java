package com.myservers.backend.catalog.api;

import com.myservers.backend.catalog.api.CatalogDtos.BlockChange;
import com.myservers.backend.catalog.api.CatalogDtos.CategoryInput;
import com.myservers.backend.catalog.api.CatalogDtos.CategoryNode;
import com.myservers.backend.catalog.api.CatalogDtos.ProductInput;
import com.myservers.backend.catalog.api.CatalogDtos.ProductRow;
import com.myservers.backend.catalog.api.CatalogDtos.RestrictedItem;
import com.myservers.backend.catalog.api.CatalogDtos.StoredImage;
import com.myservers.backend.exceptions.ApiErrorException;
import com.myservers.backend.files.services.FilesService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;

/** Catalog administration (API v2: real HTTP statuses, {@code {code, message}} errors). */
@Slf4j
@RestController
@RequestMapping("/api/v1/catalog/admin")
@PreAuthorize("hasAuthority('ADMIN')")
@RequiredArgsConstructor
public class AdminCatalogController {

    private final AdminCategoriesService categories;
    private final AdminProductsService products;
    private final AdminRestrictionsService restrictions;
    private final FilesService files;
    private final Environment env;

    // ---- Categories ------------------------------------------------------------------------------

    @GetMapping("/categories")
    public List<CategoryNode> categories(@RequestParam(defaultValue = "SERVER") String type) {
        return categories.tree(type);
    }

    @PostMapping("/categories")
    @ResponseStatus(HttpStatus.CREATED)
    public CategoryNode createCategory(@RequestBody CategoryInput input) {
        return categories.create(input);
    }

    @PutMapping("/categories/{id}")
    public CategoryNode updateCategory(@PathVariable Long id, @RequestBody CategoryInput input) {
        return categories.update(id, input);
    }

    @DeleteMapping("/categories/{id}")
    public ResponseEntity<Void> deleteCategory(@PathVariable Long id) {
        categories.delete(id);
        return ResponseEntity.noContent().build();
    }

    // ---- Products --------------------------------------------------------------------------------

    @GetMapping("/products")
    public List<ProductRow> products() {
        return products.list();
    }

    @PostMapping("/products")
    @ResponseStatus(HttpStatus.CREATED)
    public ProductRow createProduct(@RequestBody ProductInput input) {
        return products.create(input);
    }

    @PutMapping("/products/{id}")
    public ProductRow updateProduct(@PathVariable Long id, @RequestBody ProductInput input) {
        return products.update(id, input);
    }

    @DeleteMapping("/products/{id}")
    public ResponseEntity<Void> deleteProduct(@PathVariable Long id) {
        products.delete(id);
        return ResponseEntity.noContent().build();
    }

    // ---- Images ----------------------------------------------------------------------------------

    /** Logos and product images: PNG, JPEG, GIF or WebP up to 5 MB, checked by content, stored under a random name. */
    @PostMapping("/images")
    @ResponseStatus(HttpStatus.CREATED)
    public StoredImage upload(@RequestPart(value = "file", required = false) MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw ApiErrorException.badRequest("EMPTY_FILE", "Choose an image");
        }
        if (file.getSize() > FilesService.MAX_UPLOAD_BYTES) {
            throw new ApiErrorException(HttpStatus.PAYLOAD_TOO_LARGE, "TOO_LARGE", "The image is larger than 5 MB");
        }
        try {
            return new StoredImage(files.uploadDocument(file, env.getProperty("webApplication.imagesPath")));
        } catch (IllegalArgumentException e) {
            throw ApiErrorException.badRequest("UNSUPPORTED_IMAGE", "Only PNG, JPEG, GIF or WebP images are accepted");
        } catch (IOException e) {
            log.error("Image upload failed", e);
            throw new ApiErrorException(HttpStatus.INTERNAL_SERVER_ERROR, "UPLOAD_FAILED", "The image could not be stored");
        }
    }

    // ---- Restrictions ----------------------------------------------------------------------------

    @GetMapping("/restrictions/servers")
    public List<RestrictedItem> restrictedServers() {
        return restrictions.servers();
    }

    @GetMapping("/restrictions/products")
    public List<RestrictedItem> restrictedProducts() {
        return restrictions.products();
    }

    @PutMapping("/restrictions/servers/{id}/groups/{groupId}")
    public ResponseEntity<Void> blockServer(@PathVariable Long id, @PathVariable Long groupId, @RequestBody BlockChange change) {
        restrictions.setServerBlocked(id, groupId, change == null ? null : change.blocked());
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/restrictions/products/{id}/groups/{groupId}")
    public ResponseEntity<Void> blockProduct(@PathVariable Long id, @PathVariable Long groupId, @RequestBody BlockChange change) {
        restrictions.setProductBlocked(id, groupId, change == null ? null : change.blocked());
        return ResponseEntity.noContent().build();
    }
}
