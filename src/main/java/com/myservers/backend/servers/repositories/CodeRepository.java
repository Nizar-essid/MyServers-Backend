package com.myservers.backend.servers.repositories;


import java.math.BigDecimal;
import com.myservers.backend.servers.entities.Code;
import com.myservers.backend.servers.entities.CodeState;
import com.myservers.backend.servers.entities.Server;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Optional;

public interface CodeRepository extends JpaRepository<Code, Long> {

    @Query("select new com.myservers.backend.servers.api.CodeStockRow(c.originServer.id, c.subscriptionDuration, c.price, c.state, count(c)) " +
           "from Code c where c.state <> com.myservers.backend.servers.entities.CodeState.DELETED " +
           "group by c.originServer.id, c.subscriptionDuration, c.price, c.state")
    List<com.myservers.backend.servers.api.CodeStockRow> stockSummary();

    /** Rows of [serverId, duration, price, min cost, max cost] for AVAILABLE codes with a cost. */
    @Query("select c.originServer.id, c.subscriptionDuration, c.price, min(c.cost), max(c.cost) from Code c " +
           "where c.state = com.myservers.backend.servers.entities.CodeState.AVAILABLE and c.cost is not null " +
           "group by c.originServer.id, c.subscriptionDuration, c.price")
    List<Object[]> availableCostRanges();

    /** Candidates for a purchase: only AVAILABLE codes, oldest first. */
    List<Code> findByOriginServer_IdAndSubscriptionDurationAndPriceAndStateOrderByDateCreationAsc(
            Long serverId, Integer subscriptionDuration, BigDecimal price, CodeState state,
            org.springframework.data.domain.Pageable pageable);

    /**
     * Atomically moves a code from {@code expected} to {@code target}. Returns 1 when this caller won,
     * 0 when another transaction changed the code first.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Code c set c.state = :target, c.lastest_Update = :now where c.id = :id and c.state = :expected")
    int compareAndSetState(@Param("id") Long id, @Param("expected") CodeState expected,
                           @Param("target") CodeState target, @Param("now") Date now);

    @Modifying(flushAutomatically = true)
    @Query("update Code c set c.purchasedOn = :now where c.id = :id")
    int markPurchasedOn(@Param("id") Long id, @Param("now") Date now);

    @Query("select c from Code c where c.state = :requested " +
           "and (c.lastest_Update is null or c.lastest_Update < :graceCutoff) and not exists " +
           "(select s from Subscription s where s.relatedCode = c and s.state = :inProcess)")
    List<Code> findReservedWithoutPendingPurchase(@Param("requested") CodeState requested,
                                                  @Param("inProcess") com.myservers.backend.servers.entities.SubscrptionState inProcess,
                                                  @Param("graceCutoff") Date graceCutoff);

//    @Query("select c.price,c.subscription_duration,COUNT(c.id) from Code c  GROUP BY c.subscription_duration")
    List<Code> findByOriginServerId(Long id);

    List<Code> findByOriginServer_Id(Long id);

    Code findFirstByOriginServer_IdAndSubscriptionDurationAndPriceOrderByDateCreationAsc(Long id, Integer subscription_duration, BigDecimal price);

    List<Code> findByOriginServer_IdAndState(Long id, CodeState state);

    Optional<Code> findByIdAndState(Long id, CodeState state);

    @Transactional
    @Modifying
    @Query("update Code c set c.state = ?1 where c.state not in ?2 and c.id = ?3 and c.originServer = ?4")
    int updateStateByStateNotInAndIdAndOriginServer(CodeState state, Collection<CodeState> states, Long id, Server originServer);

    List<Code> findByOriginServer_IdAndStateIn(Long id, Collection<CodeState> states);



    List<Code> findByStateNotAndOriginServer_State(CodeState state, boolean state1);

    long countByStateNotAndOriginServer_StateAndDateCreationLessThanEqual(CodeState state, boolean state1, Date dateCreation);

    // ---- Key rotation (CodeKeyRotation) ----------------------------------------------------------

    @Query("select count(c) from Code c where c.code_value is not null")
    long countEncryptedValues();

    @Query("select count(c) from Code c where c.code_value like :pattern")
    long countValuesLike(@Param("pattern") String pattern);

    /** Rows of [id, code_value] after {@code afterId} whose value does not match {@code pattern}, by id. */
    @Query("select c.id, c.code_value from Code c where c.id > :afterId and c.code_value is not null " +
           "and c.code_value not like :pattern order by c.id")
    List<Object[]> findValuesNotLike(@Param("afterId") Long afterId, @Param("pattern") String pattern,
                                     org.springframework.data.domain.Pageable page);

    /** Compare-and-set: changes nothing when the value was changed meanwhile. */
    @Transactional
    @Modifying
    @Query("update Code c set c.code_value = :next where c.id = :id and c.code_value = :previous")
    int replaceValue(@Param("id") Long id, @Param("previous") String previous, @Param("next") String next);


}
