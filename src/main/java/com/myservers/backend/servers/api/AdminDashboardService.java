package com.myservers.backend.servers.api;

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

    public record Period(double revenue, double profit, long sales, long salesWithoutCost, double onDemandRevenue, long onDemandApproved) {
    }

    public record DayPoint(String date, double revenue, long sales) {
    }

    public record ServerFigure(Long serverId, String name, double revenue, long sales) {
    }

    public record StockLine(Long serverId, String name, long available, boolean low) {
    }

    public record RecentSale(Long purchaseId, String customer, String serverName, Integer durationMonths, double amount, Date date) {
    }

    public record Queues(long onDemandPending, long quotesPending, long unpaidTopUps, double unpaidTopUpsAmount, long reservationsPending) {
    }

    public record Customers(long total, long active, long newInPeriod, double balancesTotal) {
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

        return new Dashboard(
                span,
                period(current, approved.stream().filter(r -> !r.getProcessedDate().before(currentFrom)).toList()),
                period(previous, approved.stream().filter(r -> r.getProcessedDate().before(currentFrom)).toList()),
                customers(currentFrom),
                queues(),
                salesByDay(current, today, span),
                topServers(current),
                stock(),
                recentSales());
    }

    private Period period(List<Subscription> sales, List<OnDemandRequest> onDemand) {
        double revenue = 0;
        double profit = 0;
        long withoutCost = 0;
        for (Subscription s : sales) {
            double paid = paid(s);
            revenue += paid;
            Float cost = s.getRelatedCode() != null ? s.getRelatedCode().getCost() : null;
            if (cost == null) {
                withoutCost++;
            } else {
                profit += paid - cost;
            }
        }
        double onDemandRevenue = onDemand.stream()
                .mapToDouble(r -> r.getPriceAfterDiscount() != null ? r.getPriceAfterDiscount() : r.getPrice())
                .sum();
        return new Period(round(revenue), round(profit), sales.size(), withoutCost, round(onDemandRevenue), onDemand.size());
    }

    private Customers customers(Date from) {
        List<User> customers = userRepository.findAll().stream().filter(u -> u.getRole() == Role.USER).toList();
        long active = customers.stream().filter(User::isState).count();
        long recent = customers.stream().filter(u -> u.getDate_creation() != null && !u.getDate_creation().before(from)).count();
        double balances = customers.stream().map(User::getBalance).reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add).doubleValue();
        return new Customers(customers.size(), active, recent, round(balances));
    }

    private Queues queues() {
        Double unpaid = balanceChangeHistoryRepository.sumUnpaidAmounts();
        long quotesPending = quoteRequestRepository.findAll().stream().filter(q -> q.getStatus() == QuoteRequestStatus.PENDING).count();
        return new Queues(
                onDemandRequestRepository.countByStatus(RequestStatus.PENDING),
                quotesPending,
                balanceChangeHistoryRepository.countUnpaidChanges(),
                unpaid != null ? round(unpaid) : 0.0,
                subscriptionRepository.findByState(SubscrptionState.INPROCESS).size());
    }

    private List<DayPoint> salesByDay(List<Subscription> sales, LocalDate today, int span) {
        Map<LocalDate, double[]> byDay = new LinkedHashMap<>();
        for (int i = span - 1; i >= 0; i--) {
            byDay.put(today.minusDays(i), new double[2]);
        }
        for (Subscription s : sales) {
            LocalDate day = s.getDateLatestUpdate().toInstant().atZone(ZONE).toLocalDate();
            double[] bucket = byDay.get(day);
            if (bucket != null) {
                bucket[0] += paid(s);
                bucket[1]++;
            }
        }
        List<DayPoint> points = new ArrayList<>();
        byDay.forEach((day, bucket) -> points.add(new DayPoint(day.toString(), round(bucket[0]), (long) bucket[1])));
        return points;
    }

    private List<ServerFigure> topServers(List<Subscription> sales) {
        Map<Long, List<Subscription>> byServer = sales.stream()
                .filter(s -> s.getRelatedCode() != null && s.getRelatedCode().getOriginServer() != null)
                .collect(Collectors.groupingBy(s -> s.getRelatedCode().getOriginServer().getId()));
        return byServer.values().stream()
                .map(list -> {
                    Server server = list.get(0).getRelatedCode().getOriginServer();
                    return new ServerFigure(server.getId(), server.getName_serv(), round(list.stream().mapToDouble(this::paid).sum()), list.size());
                })
                .sorted(Comparator.comparingDouble(ServerFigure::revenue).reversed())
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
                        round(paid(s)),
                        s.getDateLatestUpdate()))
                .toList();
    }

    private double paid(Subscription s) {
        if (s.getPriceAfterDiscount() != null) {
            return s.getPriceAfterDiscount();
        }
        return s.getRelatedCode() != null && s.getRelatedCode().getPrice() != null ? s.getRelatedCode().getPrice() : 0.0;
    }

    private static Date toDate(LocalDate day) {
        return Date.from(day.atStartOfDay(ZONE).toInstant());
    }

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
