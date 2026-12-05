package com.myservers.backend.shop.classes;

import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProductRequest {
    private Long categoryId;
    private String name;
    private String description;
    private BigDecimal price;
    private String image;
    private Boolean isAvailable;
    private Boolean isActive;
}

