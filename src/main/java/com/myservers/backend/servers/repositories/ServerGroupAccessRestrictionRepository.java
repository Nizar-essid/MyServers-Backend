package com.myservers.backend.servers.repositories;

import com.myservers.backend.servers.entities.Server;
import com.myservers.backend.servers.entities.ServerGroupAccessRestriction;
import com.myservers.backend.users.entities.UserGroup;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ServerGroupAccessRestrictionRepository extends JpaRepository<ServerGroupAccessRestriction, Long> {
    Optional<ServerGroupAccessRestriction> findByServerAndUserGroup(Server server, UserGroup userGroup);
    List<ServerGroupAccessRestriction> findByServerId(Long serverId);
    List<ServerGroupAccessRestriction> findByUserGroupId(Long userGroupId);
    boolean existsByServerIdAndUserGroupIdAndBlockedTrue(Long serverId, Long userGroupId);
    List<ServerGroupAccessRestriction> findByServerIdAndBlockedTrue(Long serverId);

    /** Every block at once: [serverId, groupId]. */
    @org.springframework.data.jpa.repository.Query("select r.server.id, r.userGroup.id from ServerGroupAccessRestriction r where r.blocked = true")
    List<Object[]> findAllBlockedPairs();
}
