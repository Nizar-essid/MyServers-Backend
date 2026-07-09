package com.myservers.backend.servers.repositories;

import com.myservers.backend.servers.entities.ServerAccess;
import com.myservers.backend.users.entities.UserGroup;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ServerAccessRepository extends JpaRepository<ServerAccess, Long> {
    Optional<ServerAccess> findByUserGroup(UserGroup userGroup);
    List<ServerAccess> findByHasAccessTrue();
}

