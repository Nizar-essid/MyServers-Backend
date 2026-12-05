package com.myservers.backend.shop.classes;

import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProductResponse {
    private Long id;
    private Long categoryId;
    private String categoryName;
    private String name;
    private String description;
    private BigDecimal price;
    private String image;
    private Boolean isAvailable;
    private Boolean isActive;
    private Date dateCreation;
    private Date latestUpdate;
    private Long createdById;
    private Long updatedById;
    private Boolean hiddenByRestriction;
    private List<Long> blockedGroupIds;
}

