package com.myservers.backend.servers.api;

import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.security.encryption_decryption.EncryptionUtil;
import com.myservers.backend.servers.entities.Code;
import com.myservers.backend.servers.entities.CodeState;
import com.myservers.backend.servers.entities.Server;
import com.myservers.backend.servers.entities.ServerType;
import com.myservers.backend.servers.entities.Subscription;
import com.myservers.backend.servers.entities.SubscrptionState;
import com.myservers.backend.servers.repositories.CodeRepository;
import com.myservers.backend.servers.repositories.ServerRepository;
import com.myservers.backend.servers.repositories.SubscriptionRepository;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import com.myservers.backend.users.services.Money;
import java.math.BigDecimal;

/**
 * Code inventory for administrators: stock per price point, code lists, bulk import with duplicate
 * detection, price-point edits and server-side code reveal.
 *
 * <p>Replaces the legacy flow in which the admin screen received every available code wrapped in a
 * token and decrypted it in the browser with the AES key shipped in the bundle (finding S7), and in
 * which editing a price group sent one request per code (finding B1).</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminInventoryService {

    /** Same rule as the legacy admin forms: shorter values are typing mistakes, not codes. */
    static final int MIN_CODE_LENGTH = 5;
    static final int MAX_CODE_LENGTH = 2000;
    static final int MAX_IMPORT = 5000;

    private final ServerRepository serverRepository;
    private final CodeRepository codeRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final JwtService jwtService;

    @Value("${security.AESKEY}")
    private String aesKey;

    // ------------------------------------------------------------------------------------------
    // Reading
    // ------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<InventoryDtos.InventoryServer> servers() {
        Map<Long, List<CodeStockRow>> stock = codeRepository.stockSummary().stream()
                .collect(Collectors.groupingBy(CodeStockRow::serverId));
        Map<Long, Map<String, BigDecimal[]>> costs = availableCostRanges();
        return serverRepository.findByState(true).stream()
                .map(server -> toInventoryServer(server, stock.getOrDefault(server.getId(), List.of()),
                        costs.getOrDefault(server.getId(), Map.of())))
                .sorted(Comparator.comparing(InventoryDtos.InventoryServer::name, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<InventoryDtos.InventoryCode> codes(Long serverId) {
        requireServer(serverId);
        Map<Long, Subscription> sales = subscriptionRepository
                .findByRelatedCode_OriginServer_IdAndState(serverId, SubscrptionState.COMPLETED).stream()
                .filter(s -> s.getRelatedCode() != null)
                .collect(Collectors.toMap(s -> s.getRelatedCode().getId(), Function.identity(), (a, b) -> a));
        return codeRepository.findByOriginServer_Id(serverId).stream()
                .sorted(Comparator.comparing(Code::getDateCreation, Comparator.nullsLast(Comparator.reverseOrder())))
                .map(code -> {
                    Subscription sale = sales.get(code.getId());
                    return new InventoryDtos.InventoryCode(
                            code.getId(),
                            code.getState() != null ? code.getState().name() : null,
                            code.getSubscriptionDuration(),
                            code.getPrice(),
                            code.getCost(),
                            code.getDateCreation(),
                            code.getLastest_Update(),
                            code.getPurchasedOn(),
                            sale != null ? sale.getIdSubscription() : null,
                            sale != null && sale.getPurchaser() != null ? sale.getPurchaser().getEmail() : null);
                })
                .toList();
    }

    /** Decrypts one code for support. The value is never logged; the access is. */
    @Transactional(readOnly = true)
    public InventoryDtos.RevealedCode reveal(Long codeId) {
        Code code = codeRepository.findById(codeId)
                .orElseThrow(() -> new InventoryException(HttpStatus.NOT_FOUND, "CODE_NOT_FOUND", "Code not found"));
        String plain = decrypt(code.getCode_value());
        if (plain == null) {
            throw new InventoryException(HttpStatus.INTERNAL_SERVER_ERROR, "CODE_UNREADABLE", "The code cannot be decrypted");
        }
        log.info("Code {} of server {} revealed by {}", codeId,
                code.getOriginServer() != null ? code.getOriginServer().getId() : null, currentAdminEmail());
        return new InventoryDtos.RevealedCode(codeId, plain);
    }

    // ------------------------------------------------------------------------------------------
    // Writing
    // ------------------------------------------------------------------------------------------

    /**
     * Adds codes to a code-based server. Rejects values that are too short, repeated in the batch, or
     * already present on the server in any state but DELETED, so a sold code is never put on sale twice.
     * With {@code dryRun} nothing is saved: the administrator sees what would happen first.
     */
    @Transactional
    public InventoryDtos.ImportResult importCodes(Long serverId, InventoryDtos.ImportRequest request, boolean dryRun) {
        Server server = requireCodeBasedServer(serverId);
        if (request == null || request.codes() == null || request.codes().isEmpty()) {
            throw invalid("No codes to import");
        }
        if (request.codes().size() > MAX_IMPORT) {
            throw new InventoryException(HttpStatus.BAD_REQUEST, "TOO_MANY_CODES", "At most " + MAX_IMPORT + " codes per import");
        }
        int duration = requireDuration(request.durationMonths());
        BigDecimal price = requirePrice(request.price());
        BigDecimal cost = optionalCost(request.cost());

        Set<String> existing = new HashSet<>();
        for (Code code : codeRepository.findByOriginServer_Id(serverId)) {
            if (code.getState() != CodeState.DELETED) {
                String value = decrypt(code.getCode_value());
                if (value != null) {
                    existing.add(value.trim());
                }
            }
        }

        Set<String> seen = new LinkedHashSet<>();
        List<String> accepted = new ArrayList<>();
        List<String> invalid = new ArrayList<>();
        List<String> duplicatesInBatch = new ArrayList<>();
        List<String> alreadyInStock = new ArrayList<>();
        int received = 0;
        for (String raw : request.codes()) {
            String value = raw == null ? "" : raw.trim();
            if (value.isEmpty()) {
                continue;
            }
            received++;
            if (value.length() < MIN_CODE_LENGTH || value.length() > MAX_CODE_LENGTH) {
                invalid.add(value);
            } else if (!seen.add(value)) {
                duplicatesInBatch.add(value);
            } else if (existing.contains(value)) {
                alreadyInStock.add(value);
            } else {
                accepted.add(value);
            }
        }

        if (!dryRun && !accepted.isEmpty()) {
            Admin admin = jwtService.getAdmin();
            Date now = new Date();
            List<Code> codes = new ArrayList<>(accepted.size());
            for (String value : accepted) {
                codes.add(Code.builder()
                        .code_value(encrypt(value))
                        .state(CodeState.AVAILABLE)
                        .added_by(admin)
                        .originServer(server)
                        .price(price)
                        .cost(cost)
                        .subscriptionDuration(duration)
                        .dateCreation(now)
                        .build());
            }
            codeRepository.saveAll(codes);
            log.info("{} code(s) imported on server {} by {}", codes.size(), serverId, admin.getEmail());
        }
        return new InventoryDtos.ImportResult(dryRun, received, accepted.size(), dryRun ? 0 : accepted.size(),
                invalid, duplicatesInBatch, alreadyInStock);
    }

    /**
     * Moves every AVAILABLE code of one price point to a new duration, price and cost (a null cost keeps
     * each code's own cost), in one transaction. Reserved and sold codes keep the price point their
     * purchase was made at.
     */
    @Transactional
    public InventoryDtos.GroupUpdateResult updateGroup(Long serverId, InventoryDtos.GroupUpdateRequest request) {
        requireCodeBasedServer(serverId);
        if (request == null || request.fromDurationMonths() == null || request.fromPrice() == null) {
            throw invalid("The group to change is missing");
        }
        int duration = requireDuration(request.durationMonths());
        BigDecimal price = requirePrice(request.price());
        BigDecimal cost = optionalCost(request.cost());
        BigDecimal fromPrice = Money.of(request.fromPrice());
        int fromDuration = request.fromDurationMonths();

        Admin admin = jwtService.getAdmin();
        Date now = new Date();
        int updated = 0;
        long reserved = 0;
        long sold = 0;
        for (Code code : codeRepository.findByOriginServer_Id(serverId)) {
            if (code.getSubscriptionDuration() == null || code.getSubscriptionDuration() != fromDuration
                    || code.getPrice() == null || code.getPrice().compareTo(fromPrice) != 0) {
                continue;
            }
            if (code.getState() == CodeState.AVAILABLE) {
                code.setSubscriptionDuration(duration);
                code.setPrice(price);
                if (cost != null) {
                    code.setCost(cost);
                }
                code.setLastest_Update(now);
                code.setUpdated_by(admin);
                updated++;
            } else if (code.getState() == CodeState.REQUESTED) {
                reserved++;
            } else if (code.getState() == CodeState.PURCHASED) {
                sold++;
            }
        }
        return new InventoryDtos.GroupUpdateResult(updated, reserved, sold);
    }

    /** Shows or hides a server in the customer catalog without deleting it. */
    @Transactional
    public void setActive(Long serverId, Boolean active) {
        if (active == null) {
            throw invalid("active is required");
        }
        Server server = requireServer(serverId);
        server.setActive(active);
        server.setUpdated_by(jwtService.getAdmin());
        serverRepository.save(server);
    }

    // ------------------------------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------------------------------

    private InventoryDtos.InventoryServer toInventoryServer(Server server, List<CodeStockRow> rows, Map<String, BigDecimal[]> costs) {
        boolean onDemand = server.getServerType() == ServerType.ONDEMAND;
        List<InventoryDtos.StockGroup> groups = onDemand ? null : stockGroups(rows, costs);
        long available = groups == null ? 0 : groups.stream().mapToLong(InventoryDtos.StockGroup::available).sum();
        return new InventoryDtos.InventoryServer(
                server.getId(),
                server.getName_serv(),
                server.getLogo(),
                onDemand ? "ONDEMAND" : "CODE_BASED",
                !Boolean.FALSE.equals(server.getActive()),
                server.getDescription(),
                server.getCategory() != null ? server.getCategory().getId() : null,
                server.getCategory() != null ? server.getCategory().getName() : null,
                server.getDate_creation(),
                onDemand ? server.getPrice() : null,
                onDemand ? server.getDuration_months() : null,
                available,
                !onDemand && available <= AdminDashboardService.LOW_STOCK_THRESHOLD,
                groups);
    }

    private static List<InventoryDtos.StockGroup> stockGroups(List<CodeStockRow> rows, Map<String, BigDecimal[]> costs) {
        Map<String, long[]> counts = new LinkedHashMap<>();
        Map<String, CodeStockRow> keys = new LinkedHashMap<>();
        for (CodeStockRow row : rows) {
            if (row.price() == null || row.durationMonths() == null) {
                continue;
            }
            String key = groupKey(row.durationMonths(), row.price());
            keys.putIfAbsent(key, row);
            long[] c = counts.computeIfAbsent(key, k -> new long[3]);
            switch (row.state()) {
                case AVAILABLE -> c[0] += row.count();
                case REQUESTED -> c[1] += row.count();
                case PURCHASED -> c[2] += row.count();
                default -> {
                }
            }
        }
        return keys.entrySet().stream()
                .map(entry -> {
                    long[] c = counts.get(entry.getKey());
                    BigDecimal[] range = costs.get(entry.getKey());
                    return new InventoryDtos.StockGroup(entry.getValue().durationMonths(), Money.of(entry.getValue().price()),
                            c[0], c[1], c[2], range != null ? range[0] : null, range != null ? range[1] : null);
                })
                .sorted(Comparator.comparingInt(InventoryDtos.StockGroup::durationMonths)
                        .thenComparing(InventoryDtos.StockGroup::price))
                .toList();
    }

    /** Cost range of the AVAILABLE codes of each price point, per server. */
    private Map<Long, Map<String, BigDecimal[]>> availableCostRanges() {
        Map<Long, Map<String, BigDecimal[]>> result = new HashMap<>();
        for (Object[] row : codeRepository.availableCostRanges()) {
            if (row[0] == null || row[1] == null || row[2] == null || row[3] == null || row[4] == null) {
                continue;
            }
            result.computeIfAbsent((Long) row[0], k -> new HashMap<>())
                    .put(groupKey((Integer) row[1], (Number) row[2]),
                            new BigDecimal[]{Money.of((Number) row[3]), Money.of((Number) row[4])});
        }
        return result;
    }

    private static String groupKey(Integer duration, Number price) {
        return duration + "|" + Money.of(price).toPlainString();
    }

    private Server requireServer(Long serverId) {
        Server server = serverRepository.findById(serverId).orElse(null);
        if (server == null || !server.isState()) {
            throw new InventoryException(HttpStatus.NOT_FOUND, "SERVER_NOT_FOUND", "Server not found");
        }
        return server;
    }

    private Server requireCodeBasedServer(Long serverId) {
        Server server = requireServer(serverId);
        if (server.getServerType() == ServerType.ONDEMAND) {
            throw new InventoryException(HttpStatus.BAD_REQUEST, "NOT_CODE_BASED", "On-demand servers have no codes");
        }
        return server;
    }

    private static int requireDuration(Integer months) {
        if (months == null || months < 1 || months > 120) {
            throw invalid("The duration must be between 1 and 120 months");
        }
        return months;
    }

    private static final BigDecimal MAX_AMOUNT = BigDecimal.valueOf(1_000_000);

    private static BigDecimal requirePrice(BigDecimal price) {
        if (price == null || price.signum() <= 0 || price.compareTo(MAX_AMOUNT) > 0) {
            throw invalid("The price must be greater than 0");
        }
        return Money.of(price);
    }

    private static BigDecimal optionalCost(BigDecimal cost) {
        if (cost == null) {
            return null;
        }
        if (cost.signum() < 0 || cost.compareTo(MAX_AMOUNT) > 0) {
            throw invalid("The cost cannot be negative");
        }
        return Money.of(cost);
    }

    private static InventoryException invalid(String message) {
        return new InventoryException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", message);
    }

    private String decrypt(String stored) {
        if (stored == null) {
            return null;
        }
        try {
            return EncryptionUtil.decrypt1(stored, aesKey);
        } catch (Exception cbc) {
            try {
                return EncryptionUtil.decrypt(stored, aesKey);
            } catch (Exception ecb) {
                return null;
            }
        }
    }

    private String encrypt(String value) {
        try {
            return EncryptionUtil.encrypt1(value, aesKey);
        } catch (Exception e) {
            throw new IllegalStateException("Code encryption failed", e);
        }
    }

    private String currentAdminEmail() {
        try {
            return jwtService.getAdmin().getEmail();
        } catch (RuntimeException e) {
            return "unknown";
        }
    }

    @Getter
    public static class InventoryException extends RuntimeException {
        private final HttpStatus status;
        private final String code;

        public InventoryException(HttpStatus status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
    }
}
