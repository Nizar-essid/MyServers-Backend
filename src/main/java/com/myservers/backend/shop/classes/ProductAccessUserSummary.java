package com.myservers.backend.shop.classes;

import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProductAccessUserSummary {
    private Integer id;
    private String firstname;
    private String lastname;
    private String email;
}
