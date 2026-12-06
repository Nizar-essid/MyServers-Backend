package com.myservers.backend.servers.api;

import java.math.BigDecimal;
import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.servers.entities.CodeState;
import com.myservers.backend.servers.entities.OnDemandRequest;
import com.myservers.backend.servers.entities.RequestStatus;
import com.myservers.backend.servers.entities.Server;
import com.myservers.backend.servers.entities.Subscription;
import com.myservers.backend.servers.entities.SubscrptionState;
import com.myservers.backend.servers.repositories.CodeRepository;
import com.myservers.backend.servers.repositories.OnDemandRequestRepository;
import com.myservers.backend.servers.repositories.ServerRepository;
import com.myservers.backend.servers.repositories.SubscriptionRepository;
import com.myservers.backend.shop.entities.QuoteRequestStatus;
import com.myservers.backend.shop.repositories.QuoteRequestRepository;
import com.myservers.backend.users.repositories.BalanceChangeHistoryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import com.myservers.backend.users.services.Money;

/**
 * Real figures for the admin dashboard (the legacy dashboard displayed Math.random() values).
 */
@Service
@RequiredArgsConstructor
public class AdminDashboardService {

    public static final int LOW_STOCK_THRESHOLD = 5;
    private static final ZoneId ZONE = ZoneId.of("Africa/Tunis");

    private final SubscriptionRepository subscriptionRepository;
    private final OnDemandRequestRepository onDemandRequestRepository;
    private final CodeRepository codeRepository;
    private final ServerRepository serverRepository;
    private final UserRepository userRepository;
    private final QuoteRequestRepository quoteRequestRepository;
    private final BalanceChangeHistoryRepository balanceChangeHistoryRepository;

    public record Period(BigDecimal revenue, BigDecimal profit, long sales, long salesWithoutCost, BigDecimal onDemandRevenue, long onDemandApproved) {
    }

    public record DayPoint(String date, BigDecimal revenue, long sales) {
    }

    public record ServerFigure(Long serverId, String name, BigDecimal revenue, long sales) {
    }

    public record StockLine(Long serverId, String name, long available, boolean low) {
    }

    public record RecentSale(Long purchaseId, String customer, String serverName, Integer durationMonths, BigDecimal amount, Date date) {
    }

    /** Work waiting for an administrator; also served alone, light enough to poll, for the menu's counters. */
    public record Queues(long onDemandPending, long quotesPending, long unpaidTopUps, BigDecimal unpaidTopUpsAmount, long reservationsPending,
                         long outOfStock, long lowStock) {
    }

    public record Customers(long total, long active, long newInPeriod, BigDecimal balancesTotal) {
    }

    public record Dashboard(int days, Period current, Period previous, Customers customers, Queues queues,
                            List<DayPoint> salesByDay, List<ServerFigure> topServers, List<StockLine> stock,
                            List<RecentSale> recentSales) {
    }

    @Transactional(readOnly = true)
    public Dashboard build(int days) {
        int span = Math.max(1, Math.min(days, 365));
        LocalDate today = LocalDate.now(ZONE);
        Date currentFrom = toDate(today.minusDays(span - 1L));
        Date previousFrom = toDate(today.minusDays(2L * span - 1));

        List<Subscription> sales = subscriptionRepository.findByState(SubscrptionState.COMPLETED).stream()
                .filter(s -> s.getDateLatestUpdate() != null && !s.getDateLatestUpdate().before(previousFrom))
                .toList();
        List<Subscription> current = sales.stream().filter(s -> !s.getDateLatestUpdate().before(currentFrom)).toList();
        List<Subscription> previous = sales.stream().filter(s -> s.getDateLatestUpdate().before(currentFrom)).toList();

        List<OnDemandRequest> approved = onDemandRequestRepository.findAll().stream()
                .filter(r -> r.getStatus() == RequestStatus.APPROVED && r.getProcessedDate() != null
                        && !r.getProcessedDate().before(previousFrom))
                .toList();

        List<StockLine> stock = stock();
        return new Dashboard(
                span,
                period(current, approved.stream().filter(r -> !r.getProcessedDate().before(currentFrom)).toList()),
                period(previous, approved.stream().filter(r -> r.getProcessedDate().before(currentFrom)).toList()),
                customers(currentFrom),
                queues(stock),
                salesByDay(current, today, span),
                topServers(current),
                stock,
                recentSales());
    }

    private Period period(List<Subscription> sales, List<OnDemandRequest> onDemand) {
        BigDecimal revenue = Money.ZERO;
        BigDecimal profit = Money.ZERO;
        long withoutCost = 0;
        for (Subscription s : sales) {
            BigDecimal paid = paid(s);
            revenue = revenue.add(paid);
            BigDecimal cost = s.getRelatedCode() != null ? s.getRelatedCode().getCost() : null;
            if (cost == null) {
                withoutCost++;
            } else {
                profit = profit.add(paid).subtract(cost);
            }
        }
        BigDecimal onDemandRevenue = onDemand.stream()
                .map(r -> Money.of(r.getPriceAfterDiscount() != null ? r.getPriceAfterDiscount() : r.getPrice()))
                .reduce(Money.ZERO, BigDecimal::add);
        return new Period(revenue, profit, sales.size(), withoutCost, onDemandRevenue, onDemand.size());
    }

    private Customers customers(Date from) {
        List<User> customers = userRepository.findAll().stream().filter(u -> u.getRole() == Role.USER).toList();
        long active = customers.stream().filter(User::isState).count();
        long recent = customers.stream().filter(u -> u.getDate_creation() != null && !u.getDate_creation().before(from)).count();
        BigDecimal balances = customers.stream().map(u -> Money.of(u.getBalance())).reduce(Money.ZERO, BigDecimal::add);
        return new Customers(customers.size(), active, recent, balances);
    }

    @Transactional(readOnly = true)
    public Queues queues() {
        return queues(stock());
    }

    private Queues queues(List<StockLine> stock) {
        long outOfStock = stock.stream().filter(line -> line.available() == 0).count();
        long lowStock = stock.stream().filter(line -> line.available() > 0 && line.low()).count();
        BigDecimal unpaid = balanceChangeHistoryRepository.sumUnpaidAmounts();
        long quotesPending = quoteRequestRepository.findAll().stream().filter(q -> q.getStatus() == QuoteRequestStatus.PENDING).count();
        return new Queues(
                onDemandRequestRepository.countByStatus(RequestStatus.PENDING),
                quotesPending,
                balanceChangeHistoryRepository.countUnpaidChanges(),
                Money.of(unpaid),
                subscriptionRepository.findByState(SubscrptionState.INPROCESS).size(),
                outOfStock,
                lowStock);
    }

    private List<DayPoint> salesByDay(List<Subscription> sales, LocalDate today, int span) {
        Map<LocalDate, BigDecimal> revenue = new LinkedHashMap<>();
        Map<LocalDate, Long> count = new LinkedHashMap<>();
        for (int i = span - 1; i >= 0; i--) {
            revenue.put(today.minusDays(i), Money.ZERO);
            count.put(today.minusDays(i), 0L);
        }
        for (Subscription s : sales) {
            LocalDate day = s.getDateLatestUpdate().toInstant().atZone(ZONE).toLocalDate();
            if (revenue.containsKey(day)) {
                revenue.merge(day, paid(s), BigDecimal::add);
                count.merge(day, 1L, Long::sum);
            }
        }
        List<DayPoint> points = new ArrayList<>();
        revenue.forEach((day, amount) -> points.add(new DayPoint(day.toString(), amount, count.get(day))));
        return points;
    }

    private List<ServerFigure> topServers(List<Subscription> sales) {
        Map<Long, List<Subscription>> byServer = sales.stream()
                .filter(s -> s.getRelatedCode() != null && s.getRelatedCode().getOriginServer() != null)
                .collect(Collectors.groupingBy(s -> s.getRelatedCode().getOriginServer().getId()));
        return byServer.values().stream()
                .map(list -> {
                    Server server = list.get(0).getRelatedCode().getOriginServer();
                    BigDecimal revenue = list.stream().map(this::paid).reduce(Money.ZERO, BigDecimal::add);
                    return new ServerFigure(server.getId(), server.getName_serv(), revenue, list.size());
                })
                .sorted(Comparator.comparing(ServerFigure::revenue).reversed())
                .limit(5)
                .toList();
    }

    private List<StockLine> stock() {
        Map<Long, Long> available = codeRepository.stockSummary().stream()
                .filter(row -> row.state() == CodeState.AVAILABLE)
                .collect(Collectors.groupingBy(CodeStockRow::serverId, Collectors.summingLong(CodeStockRow::count)));
        Map<Long, Server> servers = serverRepository.findAll().stream().collect(Collectors.toMap(Server::getId, Function.identity()));
        return servers.values().stream()
                .filter(s -> s.getServerType() == null || s.getServerType().name().equals("CODE_BASED"))
                .filter(Server::isState)
                .map(s -> {
                    long count = available.getOrDefault(s.getId(), 0L);
                    return new StockLine(s.getId(), s.getName_serv(), count, count <= LOW_STOCK_THRESHOLD);
                })
                .sorted(Comparator.comparingLong(StockLine::available))
                .toList();
    }

    private List<RecentSale> recentSales() {
        return subscriptionRepository.findByState(SubscrptionState.COMPLETED).stream()
                .filter(s -> s.getDateLatestUpdate() != null)
                .sorted(Comparator.comparing(Subscription::getDateLatestUpdate).reversed())
                .limit(8)
                .map(s -> new RecentSale(
                        s.getIdSubscription(),
                        s.getPurchaser() != null ? s.getPurchaser().getEmail() : null,
                        s.getRelatedCode() != null && s.getRelatedCode().getOriginServer() != null ? s.getRelatedCode().getOriginServer().getName_serv() : null,
                        s.getRelatedCode() != null ? s.getRelatedCode().getSubscriptionDuration() : null,
                        paid(s),
                        s.getDateLatestUpdate()))
                .toList();
    }

    /** What the customer paid: the discounted price when there was a discount, else the code's price. */
    private BigDecimal paid(Subscription s) {
        if (s.getPriceAfterDiscount() != null) {
            return Money.of(s.getPriceAfterDiscount());
        }
        return Money.of(s.getRelatedCode() != null ? s.getRelatedCode().getPrice() : null);
    }

    private static Date toDate(LocalDate day) {
        return Date.from(day.atStartOfDay(ZONE).toInstant());
    }
}
