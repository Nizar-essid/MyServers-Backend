package com.myservers.backend.shop.classes;

import lombok.*;

import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProductAccessGroupRequest {
    private String name;
    private List<Integer> userIds;
}
