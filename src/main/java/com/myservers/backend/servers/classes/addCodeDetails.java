package com.myservers.backend.servers.classes;

import lombok.*;

import java.util.Date;

@Setter
@Getter
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class addCodeDetails {
    private Integer id;
    public  String value;
    // Was a long: decimal prices such as 12.5 were cut to 12.
    public java.math.BigDecimal price;
    public java.math.BigDecimal cost;
    public long subscription_duration;
    }
