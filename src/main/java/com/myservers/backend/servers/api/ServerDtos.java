package com.myservers.backend.servers.api;

import java.math.BigDecimal;
import java.util.List;

/** Servers, codes and per-server discounts for administrators (API v2). */
public final class ServerDtos {

    private ServerDtos() {
    }

    /**
     * A code-based server only reads name, logo, category and active; an on-demand server also its
     * description, price and duration. {@code type} (CODE_BASED or ONDEMAND) is only read on creation.
     */
    public record ServerInput(String type, String name, String logo, Long categoryId, String description,
                              BigDecimal price, Integer durationMonths, Boolean active) {
    }

    public record ServerSaved(Long id, String type, String name) {
    }

    public record UserDiscount(Integer userId, BigDecimal discountPercentage) {
    }

    public record GroupDiscount(Long groupId, BigDecimal discountPercentage) {
    }

    public record ServerDiscounts(Long serverId, List<UserDiscount> userDiscounts, List<GroupDiscount> groupDiscounts) {
    }

    public record DiscountChange(BigDecimal discountPercentage) {
    }
}
