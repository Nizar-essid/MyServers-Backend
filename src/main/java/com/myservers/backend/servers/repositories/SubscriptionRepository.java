package com.myservers.backend.servers.repositories;

import com.myservers.backend.servers.entities.Subscription;
import com.myservers.backend.servers.entities.SubscrptionState;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Optional;

public interface SubscriptionRepository extends CrudRepository<Subscription, Long> {

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Subscription s where s.idSubscription = :id")
    Optional<Subscription> findByIdForUpdate(@Param("id") Long id);

    @Query("select s from Subscription s where s.state = :state and s.date_creation < :cutoff")
    List<Subscription> findStaleByState(@Param("state") SubscrptionState state, @Param("cutoff") Date cutoff);

    boolean existsByRelatedCode_IdAndState(Long codeId, SubscrptionState state);

    /** Moves a purchase from {@code expected} to {@code target} only if nobody changed it first. */
    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true)
    @Query("update Subscription s set s.state = :target, s.dateLatestUpdate = :now where s.idSubscription = :id and s.state = :expected")
    int compareAndSetState(@Param("id") Long id, @Param("expected") SubscrptionState expected,
                           @Param("target") SubscrptionState target, @Param("now") Date now);
    Optional<Subscription> findByVerificationCodeAndPurchaser_IdAndState(String verification_code, Integer id, SubscrptionState state);

    List<Subscription> findByPurchaser_IdAndState(Integer id, SubscrptionState state);

  List<Subscription> findByPurchaser_IdAndStateIn(Integer id, Collection<SubscrptionState> states);

  List<Subscription> findByState(SubscrptionState state);

    long countByStateAndDateLatestUpdateBefore(SubscrptionState state, Date date_latest_update);

    List<Subscription> findByStateAndDateLatestUpdateLessThanEqual(SubscrptionState state, Date date_latest_update);


    //  long countSubscriptionsCreatedBeforeOrIn(Date endDate);

    // Compter les abonnements par serveur
    @Query("SELECT COUNT(s) FROM Subscription s WHERE s.relatedCode.originServer.id = :serverId AND s.state = :state")
    long countByRelatedCode_OriginServer_IdAndState(@Param("serverId") Long serverId, @Param("state") SubscrptionState state);

    // Compter tous les abonnements par serveur
    @Query("SELECT COUNT(s) FROM Subscription s WHERE s.relatedCode.originServer.id = :serverId")
    long countByRelatedCode_OriginServer_Id(@Param("serverId") Long serverId);

    // Trouver les abonnements par serveur et état
    @Query("SELECT s FROM Subscription s WHERE s.relatedCode.originServer.id = :serverId AND s.state = :state")
    List<Subscription> findByRelatedCode_OriginServer_IdAndState(@Param("serverId") Long serverId, @Param("state") SubscrptionState state);
}
