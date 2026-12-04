package com.myservers.backend.notifications.repositories;

import com.myservers.backend.notifications.entities.Notification;
import com.myservers.backend.notifications.enums.NotificationDisplayType;
import com.myservers.backend.notifications.enums.NotificationTargetType;
import java.util.Collection;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Date;
import java.util.List;

@Repository
public interface NotificationRepository extends JpaRepository<Notification, Long> {
    
    @Query("SELECT n FROM Notification n WHERE n.expiresAt > :currentDate ORDER BY n.createdAt DESC")
    List<Notification> findActiveNotifications(@Param("currentDate") Date currentDate);
    
    @Query("SELECT n FROM Notification n WHERE n.targetType = 'ALL_USERS' AND n.expiresAt > :currentDate ORDER BY n.createdAt DESC")
    List<Notification> findActiveNotificationsForAllUsers(@Param("currentDate") Date currentDate);
    
    @Query("SELECT n FROM Notification n JOIN n.targetUsers u WHERE u.id = :userId AND n.expiresAt > :currentDate ORDER BY n.createdAt DESC")
    List<Notification> findActiveNotificationsForUser(@Param("userId") Long userId, @Param("currentDate") Date currentDate);
    
    @Query("SELECT n FROM Notification n JOIN n.targetUserGroups ug WHERE ug = :userGroupId AND n.expiresAt > :currentDate ORDER BY n.createdAt DESC")
    List<Notification> findActiveNotificationsForUserGroup(@Param("userGroupId") Long userGroupId, @Param("currentDate") Date currentDate);
    
    @Query("SELECT n FROM Notification n WHERE n.displayType = :displayType AND n.expiresAt > :currentDate ORDER BY n.createdAt DESC")
    List<Notification> findActiveNotificationsByDisplayType(@Param("displayType") NotificationDisplayType displayType, @Param("currentDate") Date currentDate);
    
    @Query("SELECT COUNT(n) FROM Notification n WHERE n.targetType = 'ALL_USERS' AND n.expiresAt > :currentDate")
    long countActiveNotificationsForAllUsers(@Param("currentDate") Date currentDate);
    
    @Query("SELECT COUNT(n) FROM Notification n JOIN n.targetUsers u WHERE u.id = :userId AND n.expiresAt > :currentDate")
    long countActiveNotificationsForUser(@Param("userId") Long userId, @Param("currentDate") Date currentDate);
    
    @Query("SELECT COUNT(n) FROM Notification n JOIN n.targetUserGroups ug WHERE ug = :userGroupId AND n.expiresAt > :currentDate")
    long countActiveNotificationsForUserGroup(@Param("userGroupId") Long userGroupId, @Param("currentDate") Date currentDate);

    // ---- Audience of running notifications (NotificationAudience) ----

    @Query("SELECT n.id FROM Notification n WHERE n.expiresAt > :now")
    List<Long> findRunningIdsAll(@Param("now") Date now);

    @Query("SELECT n.id FROM Notification n WHERE n.targetType = :type AND n.expiresAt > :now")
    List<Long> findRunningIdsByTargetType(@Param("type") NotificationTargetType type, @Param("now") Date now);

    @Query("SELECT n.id FROM Notification n JOIN n.targetUsers u WHERE n.targetType = :type AND u.id = :userId AND n.expiresAt > :now")
    List<Long> findRunningIdsForUser(@Param("type") NotificationTargetType type, @Param("userId") Integer userId, @Param("now") Date now);

    @Query("SELECT DISTINCT n.id FROM Notification n JOIN n.targetUserGroups g WHERE n.targetType = :type AND g IN :groupIds AND n.expiresAt > :now")
    List<Long> findRunningIdsForGroups(@Param("type") NotificationTargetType type, @Param("groupIds") Collection<Long> groupIds, @Param("now") Date now);

    /** Per running notification aimed at chosen accounts: how many of them are enabled. */
    @Query("SELECT n.id, COUNT(u) FROM Notification n JOIN n.targetUsers u WHERE n.targetType = :type AND u.state = true AND n.expiresAt > :now GROUP BY n.id")
    List<Object[]> countRunningTargetUsers(@Param("type") NotificationTargetType type, @Param("now") Date now);

    /** Per running notification aimed at groups: enabled accounts with an active membership in one of them. */
    @Query("SELECT n.id, COUNT(DISTINCT a.user.id) FROM Notification n JOIN n.targetUserGroups g, UserGroupAssignment a " +
           "WHERE n.targetType = :type AND n.expiresAt > :now AND a.userGroup.id = g AND a.isActive = true AND a.user.state = true GROUP BY n.id")
    List<Object[]> countRunningGroupAudience(@Param("type") NotificationTargetType type, @Param("now") Date now);
} 