package com.myservers.backend.servers.api;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Date;
import java.util.List;

/**
 * Response and request shapes of the customer API v2 (`/api/v1/servers/basic/catalog`,
 * `/api/v1/servers/basic/purchases`). Plain, explicit DTOs: no entity is ever serialized.
 */
public final class CustomerDtos {

    private CustomerDtos() {
    }

    /** One price/duration option of a code-based server. */
    public record Offer(int durationMonths, double price, Double discountedPrice, Double discountPercentage, long inStock) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CatalogServer(
            Long id,
            String name,
            String logo,
            String description,
            String type,
            boolean active,
            Long categoryId,
            String categoryName,
            /* on-demand servers */
            Double price,
            Double discountedPrice,
            Integer durationMonths,
            /* code-based servers */
            List<Offer> offers) {
    }

    public record Catalog(Double discountPercentage, List<CatalogServer> servers) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Purchase(
            Long id,
            String state,
            Long serverId,
            String serverName,
            String serverLogo,
            Integer durationMonths,
            double price,
            Double originalPrice,
            Double discountPercentage,
            Date createdAt,
            Date updatedAt) {
    }

    public record CheckoutRequest(Long serverId, Integer durationMonths, Double price) {
    }

    public record CheckoutResult(Long purchaseId, double amountPaid, double balance) {
    }

    public record RevealedCode(Long purchaseId, String code) {
    }

    public record ApiError(String code, String message) {
    }

}
