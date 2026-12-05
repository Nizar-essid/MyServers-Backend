package com.myservers.backend.shop.api;

import com.myservers.backend.exceptions.ApiErrorException;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.services.AttemptLimiter;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.shop.entities.Product;
import com.myservers.backend.shop.entities.QuoteRequest;
import com.myservers.backend.shop.entities.QuoteRequestStatus;
import com.myservers.backend.shop.repositories.ProductRepository;
import com.myservers.backend.shop.repositories.QuoteRequestRepository;
import com.myservers.backend.shop.services.ProductAccessRestrictionService;
import com.myservers.backend.shop.services.ProductAccessService;
import com.myservers.backend.shop.services.ShopAccessService;
import com.myservers.backend.users.services.Money;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Shop for customers (API v2): the products they may see and their quote requests. Replaces
 * shop/products, shop/check-access, shop/quote-request and shop/quote-requests/my, which answered
 * 200 with a status field, showed administrators' ids and restriction details, and accepted any
 * contact details.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/shop")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class CustomerShopController {

    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern PHONE = Pattern.compile("^[+0-9 ().-]{6,30}$");

    public record ProductRow(Long id, Long categoryId, String categoryName, String name, String description,
                             BigDecimal price, String image, boolean available) {
    }

    public record QuoteRow(Long id, Long productId, String productName, String productImage, String contactName,
                           String contactEmail, String contactPhone, String message, String status, Date createdAt,
                           Date processedAt, String adminNotes) {
    }

    public record NewQuote(Long productId, String contactName, String contactEmail, String contactPhone, String message) {
    }

    private final JwtService jwtService;
    private final ShopAccessService shopAccess;
    private final ProductAccessRestrictionService visibility;
    private final ProductAccessService productAccess;
    private final ProductRepository products;
    private final QuoteRequestRepository quotes;
    private final AttemptLimiter limiter;

    @GetMapping("/catalog")
    @Transactional(readOnly = true)
    public List<ProductRow> catalog() {
        User user = requireShop();
        // Same rule as a quote request: a product limited to some customers is listed to them only.
        return visibility.getVisibleProductsForUser(user).stream()
                .filter(p -> productAccess.canUserAccessProduct(user, p.getId()))
                .sorted(Comparator.comparing(Product::getName, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)))
                .map(CustomerShopController::productRow)
                .toList();
    }

    @GetMapping("/quotes")
    @Transactional(readOnly = true)
    public List<QuoteRow> myQuotes() {
        User user = requireShop();
        return quotes.findByUserIdOrderByDateCreationDesc(user.getId()).stream().map(CustomerShopController::quoteRow).toList();
    }

    @PostMapping("/quotes")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public QuoteRow requestQuote(@RequestBody(required = false) NewQuote input) {
        User user = requireShop();
        if (input == null || input.productId() == null) {
            throw ApiErrorException.badRequest("INVALID_REQUEST", "A product is required");
        }
        String name = text(input.contactName(), 100, true, "NAME_REQUIRED");
        String email = text(input.contactEmail(), 255, true, "INVALID_EMAIL");
        if (!EMAIL.matcher(email).matches()) {
            throw ApiErrorException.badRequest("INVALID_EMAIL", "The e-mail address is not valid");
        }
        String phone = text(input.contactPhone(), 30, false, "INVALID_PHONE");
        if (phone != null && !PHONE.matcher(phone).matches()) {
            throw ApiErrorException.badRequest("INVALID_PHONE", "The phone number is not valid");
        }
        String message = text(input.message(), 2000, false, "TOO_LONG");

        Product product = products.findById(input.productId())
                .filter(p -> productAccess.canUserAccessProduct(user, p.getId()))
                .orElseThrow(() -> ApiErrorException.notFound("PRODUCT_NOT_FOUND", "Product not found"));
        if (Boolean.FALSE.equals(product.getIsAvailable())) {
            throw ApiErrorException.conflict("PRODUCT_UNAVAILABLE", "This product is not available");
        }
        if (!limiter.tryAcquire("quote:" + user.getId(), 10, Duration.ofHours(1))) {
            throw new ApiErrorException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS", "Too many requests, try again later");
        }
        QuoteRequest saved = quotes.save(QuoteRequest.builder()
                .product(product)
                .user(user)
                .contactName(name)
                .contactEmail(email)
                .contactPhone(phone)
                .message(message)
                .status(QuoteRequestStatus.PENDING)
                .dateCreation(new Date())
                .build());
        log.info("Quote request {} created by account {}", saved.getId(), user.getId());
        return quoteRow(saved);
    }

    private User requireShop() {
        User user = jwtService.getUser();
        if (!shopAccess.hasShopAccess(user)) {
            throw new ApiErrorException(HttpStatus.FORBIDDEN, "NO_SHOP_ACCESS", "Shop access denied");
        }
        return user;
    }

    private static String text(String value, int max, boolean required, String code) {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.isEmpty()) {
            if (required) {
                throw ApiErrorException.badRequest(code, "This field is required");
            }
            return null;
        }
        if (trimmed.length() > max) {
            throw ApiErrorException.badRequest("TOO_LONG", "A field is too long");
        }
        return trimmed;
    }

    static ProductRow productRow(Product p) {
        return new ProductRow(p.getId(), p.getCategory() != null ? p.getCategory().getId() : null,
                p.getCategory() != null ? p.getCategory().getName() : null, p.getName(), p.getDescription(),
                p.getPrice() != null ? Money.of(p.getPrice()) : null, p.getImage(), !Boolean.FALSE.equals(p.getIsAvailable()));
    }

    static QuoteRow quoteRow(QuoteRequest q) {
        Product p = q.getProduct();
        return new QuoteRow(q.getId(), p != null ? p.getId() : null, p != null ? p.getName() : null, p != null ? p.getImage() : null,
                q.getContactName(), q.getContactEmail(), q.getContactPhone(), q.getMessage(),
                q.getStatus() != null ? q.getStatus().name() : null, q.getDateCreation(), q.getDateProcessed(), q.getAdminNotes());
    }
}
