package com.myservers.backend.shop.entities;

import com.myservers.backend.users.entities.UserGroup;
import jakarta.persistence.*;
import lombok.*;

import java.util.Date;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Entity
@Table(name = "product_group_access_restrictions", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"product_id", "user_group_id"})
})
public class ProductGroupAccessRestriction {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_group_id", nullable = false)
    private UserGroup userGroup;

    @Column(name = "is_blocked", nullable = false)
    @Builder.Default private Boolean blocked = true;

    @Column(name = "date_creation")
    private Date dateCreation;

    @Column(name = "latest_update")
    private Date latestUpdate;
}
