package com.myservers.backend.notifications.repositories;

import com.myservers.backend.notifications.entities.NotificationRecipient;
import com.myservers.backend.notifications.enums.NotificationTargetType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Date;
import java.util.List;
import java.util.Optional;

@Repository
public interface NotificationRecipientRepository extends JpaRepository<NotificationRecipient, Long> {

    @Query("SELECT nr FROM NotificationRecipient nr WHERE nr.user.id = :userId AND nr.notification.id = :notificationId")
    Optional<NotificationRecipient> findByUserIdAndNotificationId(@Param("userId") Integer userId, @Param("notificationId") Long notificationId);

    @Query("SELECT nr FROM NotificationRecipient nr WHERE nr.notification.id = :notificationId")
    List<NotificationRecipient> findByNotificationId(@Param("notificationId") Long notificationId);

    /** Per notification: recipients, read, clicked. */
    @Query("SELECT nr.notification.id, COUNT(nr), SUM(CASE WHEN nr.isRead = true THEN 1 ELSE 0 END), " +
           "SUM(CASE WHEN nr.clickedAt IS NOT NULL THEN 1 ELSE 0 END) FROM NotificationRecipient nr GROUP BY nr.notification.id")
    List<Object[]> recipientStats();

    /** The account's rows for notifications still running. */
    @Query("SELECT nr FROM NotificationRecipient nr WHERE nr.user.id = :userId AND nr.notification.expiresAt > :now")
    List<NotificationRecipient> findRunningByUserId(@Param("userId") Integer userId, @Param("now") Date now);

    /** Per running notification: read and clicked among the accounts it is aimed at now. */
    @Query("SELECT n.id, SUM(CASE WHEN nr.isRead = true THEN 1 ELSE 0 END), SUM(CASE WHEN nr.clickedAt IS NOT NULL THEN 1 ELSE 0 END) " +
           "FROM NotificationRecipient nr JOIN nr.notification n JOIN nr.user u WHERE n.expiresAt > :now AND u.state = true AND (" +
           "n.targetType = :all" +
           " OR (n.targetType = :users AND EXISTS (SELECT t FROM Notification n2 JOIN n2.targetUsers t WHERE n2 = n AND t = u))" +
           " OR (n.targetType = :groups AND EXISTS (SELECT a FROM UserGroupAssignment a WHERE a.user = u AND a.isActive = true" +
           " AND a.userGroup.id IN (SELECT g FROM Notification n3 JOIN n3.targetUserGroups g WHERE n3 = n)))) GROUP BY n.id")
    List<Object[]> runningAudienceStats(@Param("all") NotificationTargetType all, @Param("users") NotificationTargetType users,
                                        @Param("groups") NotificationTargetType groups, @Param("now") Date now);

    @Query("SELECT nr FROM NotificationRecipient nr WHERE nr.user.id = :userId ORDER BY nr.receivedAt DESC")
    List<NotificationRecipient> findByUserId(@Param("userId") Integer userId);

    @Query("SELECT nr FROM NotificationRecipient nr WHERE nr.user.id = :userId AND nr.isRead = false ORDER BY nr.receivedAt DESC")
    List<NotificationRecipient> findUnreadByUserId(@Param("userId") Integer userId);

    /** Unread notifications the bell can still show (the legacy count also included expired ones). */
    @Query("SELECT COUNT(nr) FROM NotificationRecipient nr WHERE nr.user.id = :userId AND nr.isRead = false"
            + " AND nr.notification.displayType = :displayType AND nr.notification.expiresAt > CURRENT_TIMESTAMP")
    long countUnreadShown(@Param("userId") Integer userId,
                          @Param("displayType") com.myservers.backend.notifications.enums.NotificationDisplayType displayType);

    @Query("SELECT COUNT(nr) FROM NotificationRecipient nr WHERE nr.user.id = :userId AND nr.isRead = false")
    long countUnreadByUserId(@Param("userId") Integer userId);

    @Query("SELECT nr FROM NotificationRecipient nr WHERE nr.user.id = :userId AND nr.notification.displayType = :displayType AND nr.notification.expiresAt > CURRENT_TIMESTAMP ORDER BY nr.receivedAt DESC")
    List<NotificationRecipient> findByUserIdAndDisplayType(@Param("userId") Integer userId, @Param("displayType") com.myservers.backend.notifications.enums.NotificationDisplayType displayType);

    @Modifying
    @Query("UPDATE NotificationRecipient nr SET nr.isRead = true, nr.readAt = :readAt WHERE nr.user.id = :userId AND nr.notification.id = :notificationId")
    void markAsRead(@Param("userId") Integer userId, @Param("notificationId") Long notificationId, @Param("readAt") Date readAt);

    @Modifying
    @Query("UPDATE NotificationRecipient nr SET nr.isRead = true, nr.readAt = :readAt WHERE nr.user.id = :userId")
    void markAllAsRead(@Param("userId") Integer userId, @Param("readAt") Date readAt);

    @Modifying
    @Query("UPDATE NotificationRecipient nr SET nr.clickedAt = :clickedAt, nr.clickedLink = :clickedLink WHERE nr.user.id = :userId AND nr.notification.id = :notificationId")
    void recordClick(@Param("userId") Integer userId, @Param("notificationId") Long notificationId, @Param("clickedAt") Date clickedAt, @Param("clickedLink") String clickedLink);
}
