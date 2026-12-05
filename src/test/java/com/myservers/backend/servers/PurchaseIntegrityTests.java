package com.myservers.backend.servers;

import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.servers.classes.CodeDetails;
import com.myservers.backend.servers.entities.Code;
import com.myservers.backend.servers.entities.CodeState;
import com.myservers.backend.servers.entities.Server;
import com.myservers.backend.servers.entities.ServerType;
import com.myservers.backend.servers.entities.Subscription;
import com.myservers.backend.servers.entities.SubscrptionState;
import com.myservers.backend.servers.repositories.CodeRepository;
import com.myservers.backend.servers.repositories.ServerRepository;
import com.myservers.backend.servers.repositories.SubscriptionRepository;
import com.myservers.backend.servers.services.CodesService;
import com.myservers.backend.servers.services.ReservationExpiryJob;
import com.myservers.backend.servers.services.VerificationCodeService;
import com.myservers.backend.users.entities.BalanceChangeHistory;
import com.myservers.backend.users.entities.UserBalance;
import com.myservers.backend.users.repositories.UserBalanceRepository;
import com.myservers.backend.users.services.BalanceChangeHistoryService;
import com.myservers.backend.users.services.WalletService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.Date;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Regression tests for the Phase 0 money and inventory fixes (docs/REBUILD_PLAN.md, section 4.2).
 */
@SpringBootTest
@ActiveProfiles("test")
class PurchaseIntegrityTests {

    private static final int DURATION = 12;

    @Autowired private CodesService codesService;
    @Autowired private CodeRepository codeRepository;
    @Autowired private ServerRepository serverRepository;
    @Autowired private SubscriptionRepository subscriptionRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserBalanceRepository userBalanceRepository;
    @Autowired private VerificationCodeService verificationCodeService;
    @Autowired private BalanceChangeHistoryService balanceChangeHistoryService;
    @Autowired private ReservationExpiryJob reservationExpiryJob;

    private Server server;
    private User buyer;

    @BeforeEach
    void setUp() {
        server = serverRepository.save(Server.builder()
                .name_serv("Test server " + UUID.randomUUID())
                .state(true)
                .active(true)
                .date_creation(new Date())
                .serverType(ServerType.CODE_BASED)
                .build());
        buyer = userRepository.save(User.builder()
                .email("buyer-" + UUID.randomUUID() + "@example.com")
                .firstname("Test")
                .lastname("Buyer")
                .password("not-used")
                .role(Role.USER)
                .state(true)
                .balance(new java.math.BigDecimal("50"))
                .build());
    }

    @Test
    void soldAndDeletedCodesAreNeverSoldAgain() {
        Code sold = code(CodeState.PURCHASED, 20f, minutesAgo(30));
        Code deleted = code(CodeState.DELETED, 20f, minutesAgo(20));
        Code available = code(CodeState.AVAILABLE, 20f, minutesAgo(10));

        assertThat(codesService.reserveAvailableCode(server.getId(), DURATION, new java.math.BigDecimal("20")))
                .map(Code::getId).contains(available.getId());
        assertThat(codesService.reserveAvailableCode(server.getId(), DURATION, new java.math.BigDecimal("20"))).isEmpty();

        assertThat(state(sold)).isEqualTo(CodeState.PURCHASED);
        assertThat(state(deleted)).isEqualTo(CodeState.DELETED);
        assertThat(state(available)).isEqualTo(CodeState.REQUESTED);
    }

    @Test
    void concurrentBuyersNeverReceiveTheSameCode() throws Exception {
        for (int i = 0; i < 5; i++) {
            code(CodeState.AVAILABLE, 15f, minutesAgo(10 - i));
        }
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            Callable<Long> reserve = () -> codesService.reserveAvailableCode(server.getId(), DURATION, new java.math.BigDecimal("15")).map(Code::getId).orElse(-1L);
            var futures = new java.util.ArrayList<Future<Long>>();
            for (int i = 0; i < 8; i++) {
                futures.add(pool.submit(reserve));
            }
            var ids = new java.util.ArrayList<Long>();
            for (Future<Long> f : futures) {
                ids.add(f.get(30, TimeUnit.SECONDS));
            }
            var granted = ids.stream().filter(id -> id > 0).toList();
            assertThat(granted).hasSize(5).doesNotHaveDuplicates();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aPurchaseIsChargedExactlyOnce() {
        Subscription purchase = reserveAndStartPurchase(20f);

        assertThat(codesService.payCode(buyer.getId(), purchase.getIdSubscription())).isEqualByComparingTo("20");
        assertThatThrownBy(() -> codesService.payCode(buyer.getId(), purchase.getIdSubscription()))
                .isInstanceOf(CodesService.PurchaseAlreadyCompletedException.class);

        assertThat(balanceOf(buyer)).isEqualTo(30f);
        assertThat(state(purchase.getRelatedCode())).isEqualTo(CodeState.PURCHASED);
        assertThat(subscriptionRepository.findById(purchase.getIdSubscription()).orElseThrow().getState())
                .isEqualTo(SubscrptionState.COMPLETED);
    }

    @Test
    void aFailedPaymentChangesNothing() {
        Subscription purchase = reserveAndStartPurchase(80f);

        assertThatThrownBy(() -> codesService.payCode(buyer.getId(), purchase.getIdSubscription()))
                .isInstanceOf(WalletService.InsufficientBalanceException.class);

        assertThat(balanceOf(buyer)).isEqualTo(50f);
        assertThat(state(purchase.getRelatedCode())).isEqualTo(CodeState.REQUESTED);
        assertThat(subscriptionRepository.findById(purchase.getIdSubscription()).orElseThrow().getState())
                .isEqualTo(SubscrptionState.INPROCESS);
    }

    @Test
    void editingAPriceGroupNeverPutsSoldCodesBackOnSale() {
        Code sold = code(CodeState.PURCHASED, 20f, minutesAgo(5));
        Code reserved = code(CodeState.REQUESTED, 20f, minutesAgo(5));

        for (Code code : new Code[]{sold, reserved}) {
            codesService.updateCode(CodeDetails.builder()
                    .id(Math.toIntExact(code.getId()))
                    .value("")
                    .price(new java.math.BigDecimal("30"))
                    .subscription_duration(DURATION)
                    .build(), null);
        }

        Code soldAfter = codeRepository.findById(sold.getId()).orElseThrow();
        assertThat(soldAfter.getState()).isEqualTo(CodeState.PURCHASED);
        assertThat(soldAfter.getPrice()).isEqualByComparingTo("20");
        assertThat(state(reserved)).isEqualTo(CodeState.REQUESTED);
    }

    @Test
    void anAdminTopUpStartsFromTheSpendableBalance() {
        // The customer spent 30 of an earlier 50 top-up: the legacy mirror still says 50.
        buyer.setBalance(new java.math.BigDecimal("20"));
        userRepository.save(buyer);
        userBalanceRepository.save(UserBalance.builder()
                .user(buyer).balance(new java.math.BigDecimal("50.0")).totalDeposited(new java.math.BigDecimal("50.0")).totalSpent(new java.math.BigDecimal("0.0"))
                .lastUpdated(new Date()).isActive(true).build());

        BalanceChangeHistory change = balanceChangeHistoryService.createBalanceChange(
                buyer, null, new java.math.BigDecimal("10.0"), BalanceChangeHistory.ChangeType.ADD,
                BalanceChangeHistory.PaymentStatus.PAID, "top-up");

        assertThat(change.getPreviousBalance()).isEqualByComparingTo("20.0");
        assertThat(change.getNewBalance()).isEqualByComparingTo("30.0");
        assertThat(balanceOf(buyer)).isEqualTo(30f);
        assertThat(userBalanceRepository.findByUser(buyer).orElseThrow().getBalance()).isEqualByComparingTo("30.0");
    }

    @Test
    void abandonedReservationsAreReleasedAndOrphanedSoldCodesRepaired() {
        // An abandoned reservation whose purchase link expired long ago.
        Code abandoned = code(CodeState.REQUESTED, 25f, minutesAgo(60 * 24 * 10));
        Subscription stale = subscriptionRepository.save(Subscription.builder()
                .date_creation(minutesAgo(60 * 24 * 10))
                .dateLatestUpdate(minutesAgo(60 * 24 * 10))
                .state(SubscrptionState.INPROCESS)
                .relatedCode(abandoned)
                .purchaser(buyer)
                .verificationCode(verificationCodeService.generateToken(abandoned.getId()))
                .build());
        // A code left in REQUESTED by the old selection bug although a completed purchase owns it.
        Code orphanedSold = code(CodeState.REQUESTED, 25f, minutesAgo(60 * 24 * 10));
        subscriptionRepository.save(Subscription.builder()
                .date_creation(minutesAgo(60 * 24 * 11))
                .dateLatestUpdate(minutesAgo(60 * 24 * 11))
                .state(SubscrptionState.COMPLETED)
                .relatedCode(orphanedSold)
                .purchaser(buyer)
                .verificationCode(verificationCodeService.generateToken(orphanedSold.getId()))
                .build());

        reservationExpiryJob.releaseExpiredReservations();

        assertThat(subscriptionRepository.findById(stale.getIdSubscription()).orElseThrow().getState())
                .isEqualTo(SubscrptionState.CANCELED);
        assertThat(state(abandoned)).isEqualTo(CodeState.AVAILABLE);
        assertThat(state(orphanedSold)).isEqualTo(CodeState.PURCHASED);
    }

    private Subscription reserveAndStartPurchase(float price) {
        code(CodeState.AVAILABLE, price, minutesAgo(1));
        Code reserved = codesService.reserveAvailableCode(server.getId(), DURATION, com.myservers.backend.users.services.Money.of(price)).orElseThrow();
        return subscriptionRepository.save(Subscription.builder()
                .date_creation(new Date())
                .dateLatestUpdate(new Date())
                .state(SubscrptionState.INPROCESS)
                .relatedCode(reserved)
                .purchaser(buyer)
                .verificationCode(verificationCodeService.generateToken(reserved.getId()))
                .build());
    }

    private Code code(CodeState state, float price, Date createdAt) {
        return codeRepository.save(Code.builder()
                .code_value("encrypted")
                .dateCreation(createdAt)
                .lastest_Update(createdAt)
                .state(state)
                .subscriptionDuration(DURATION)
                .price(com.myservers.backend.users.services.Money.of(price))
                .originServer(server)
                .build());
    }

    private CodeState state(Code code) {
        return codeRepository.findById(code.getId()).orElseThrow().getState();
    }

    private float balanceOf(User user) {
        return userRepository.findById(user.getId()).orElseThrow().getBalance().floatValue();
    }

    private static Date minutesAgo(long minutes) {
        return new Date(System.currentTimeMillis() - minutes * 60_000);
    }
}
