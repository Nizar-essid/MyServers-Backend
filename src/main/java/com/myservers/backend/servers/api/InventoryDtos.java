package com.myservers.backend.servers.api;

import java.math.BigDecimal;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Date;
import java.util.List;

/**
 * Request and response shapes of the administration inventory API v2
 * (`/api/v1/servers/admin/inventory`, `/servers/{id}/codes`, `/codes/{id}/value`).
 * Code values never appear here except in {@link RevealedCode}, which is served with `no-store`.
 */
public final class InventoryDtos {

    private InventoryDtos() {
    }

    /** Stock of one price point of a server: AVAILABLE, reserved (REQUESTED) and sold (PURCHASED) codes. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StockGroup(int durationMonths, BigDecimal price, long available, long reserved, long sold,
                             BigDecimal costMin, BigDecimal costMax) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record InventoryServer(
            Long id,
            String name,
            String logo,
            String type,
            boolean active,
            String description,
            Long categoryId,
            String categoryName,
            Date createdAt,
            /* on-demand servers */
            BigDecimal price,
            Integer durationMonths,
            /* code-based servers */
            long available,
            boolean lowStock,
            List<StockGroup> groups) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record InventoryCode(Long id, String state, Integer durationMonths, BigDecimal price, BigDecimal cost,
                                Date createdAt, Date updatedAt, Date purchasedOn,
                                Long purchaseId, String customerEmail) {
    }

    public record RevealedCode(Long codeId, String code) {
    }

    /** Bulk import: the same price point for every code; one code per entry. */
    public record ImportRequest(Integer durationMonths, BigDecimal price, BigDecimal cost, List<String> codes) {
    }

    /**
     * Result of an import or of its dry run. {@code toAdd} codes passed every check; on a real run they
     * are all {@code added}. Rejected entries are returned so the administrator can fix them.
     */
    public record ImportResult(boolean dryRun, int received, int toAdd, int added,
                               List<String> invalid, List<String> duplicatesInBatch, List<String> alreadyInStock) {
    }

    /**
     * Changes the price point of every AVAILABLE code of a group (reserved and sold codes keep theirs).
     * A null {@code cost} keeps each code's cost.
     */
    public record GroupUpdateRequest(Integer fromDurationMonths, BigDecimal fromPrice,
                                     Integer durationMonths, BigDecimal price, BigDecimal cost) {
    }

    public record GroupUpdateResult(int updated, long untouchedReserved, long untouchedSold) {
    }

    public record VisibilityRequest(Boolean active) {
    }
}
