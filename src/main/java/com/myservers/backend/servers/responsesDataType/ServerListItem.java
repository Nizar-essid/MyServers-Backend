package com.myservers.backend.servers.responsesDataType;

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
public class ServerListItem {
    private Long id;
    private String name_serv;
    private String logo;
    private List<UserGroupDto> blockedGroups;
}
