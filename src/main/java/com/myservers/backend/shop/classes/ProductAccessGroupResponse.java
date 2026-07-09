package com.myservers.backend.shop.classes;

import lombok.*;

import java.util.Date;
import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProductAccessGroupResponse {
    private Long id;
    private Long productId;
    private String name;
    private Date dateCreation;
    private List<Integer> userIds;
    private List<ProductAccessUserSummary> users;
}
