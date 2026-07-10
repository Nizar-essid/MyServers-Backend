package com.myservers.backend.shop.responsesDataType;

import com.myservers.backend.users.dto.UserGroupDto;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProductListItem {
    private Long id;
    private String name;
    private String image;
    private List<UserGroupDto> blockedGroups;
}
