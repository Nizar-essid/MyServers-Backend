package com.myservers.backend.servers.api;

import com.myservers.backend.catalog.api.CatalogRules;
import com.myservers.backend.exceptions.ApiErrorException;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.servers.api.ServerDtos.DiscountChange;
import com.myservers.backend.servers.api.ServerDtos.GroupDiscount;
import com.myservers.backend.servers.api.ServerDtos.ServerDiscounts;
import com.myservers.backend.servers.api.ServerDtos.ServerInput;
import com.myservers.backend.servers.api.ServerDtos.ServerSaved;
import com.myservers.backend.servers.api.ServerDtos.UserDiscount;
import com.myservers.backend.servers.entities.CategoryType;
import com.myservers.backend.servers.entities.Code;
import com.myservers.backend.servers.entities.CodeState;
import com.myservers.backend.servers.entities.RequestStatus;
import com.myservers.backend.servers.entities.Server;
import com.myservers.backend.servers.entities.ServerType;
import com.myservers.backend.servers.repositories.CategoryRepository;
import com.myservers.backend.servers.repositories.CodeRepository;
import com.myservers.backend.servers.repositories.OnDemandRequestRepository;
import com.myservers.backend.servers.repositories.ServerRepository;
import com.myservers.backend.users.repositories.UserGroupRepository;
import com.myservers.backend.servers.services.DiscountsService;
import com.myservers.backend.users.services.Money;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Servers, codes and per-server discounts (API v2). Compared with the legacy endpoints: names, prices,
 * durations and images are checked, two live servers cannot share a name, an on-demand server with
 * requests waiting cannot be deleted, a reserved or sold code cannot be deleted, and every failure has
 * a code the screen translates.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminServersService {

    private static final int MAX_DURATION_MONTHS = 60;

    private final ServerRepository servers;
    private final CodeRepository codes;
    private final OnDemandRequestRepository onDemandRequests;
    private final CategoryRepository categories;
    private final UserRepository users;
    private final UserGroupRepository groups;
    private final DiscountsService discounts;
    private final JwtService jwtService;

    @Transactional
    public ServerSaved create(ServerInput input) {
        if (input == null) {
            throw ApiErrorException.badRequest("INVALID_REQUEST", "A body is required");
        }
        ServerType type = parseType(input.type());
        String name = CatalogRules.name(input.name());
        requireFreeName(name, null);
        Server server = Server.builder()
                .name_serv(name)
                .logo(CatalogRules.image(input.logo(), null))
                .serverType(type)
                .category(CatalogRules.leafCategory(categories, input.categoryId(), CategoryType.SERVER))
                .active(input.active() == null || input.active())
                .added_by(jwtService.getAdmin())
                .date_creation(new Date())
                .state(true)
                .build();
        if (type == ServerType.ONDEMAND) {
            applyOnDemand(server, input);
        }
        Server saved = servers.save(server);
        log.info("{} server {} created", type, saved.getId());
        return new ServerSaved(saved.getId(), type.name(), saved.getName_serv());
    }

    @Transactional
    public ServerSaved update(Long id, ServerInput input) {
        Server server = find(id);
        if (input == null) {
            throw ApiErrorException.badRequest("INVALID_REQUEST", "A body is required");
        }
        String name = CatalogRules.name(input.name());
        requireFreeName(name, id);
        server.setName_serv(name);
        server.setLogo(CatalogRules.image(input.logo(), server.getLogo()));
        Long currentCategory = server.getCategory() == null ? null : server.getCategory().getId();
        if (input.categoryId() == null || !input.categoryId().equals(currentCategory)) {
            server.setCategory(CatalogRules.leafCategory(categories, input.categoryId(), CategoryType.SERVER));
        }
        if (input.active() != null) {
            server.setActive(input.active());
        }
        if (server.getServerType() == ServerType.ONDEMAND) {
            applyOnDemand(server, input);
        }
        server.setUpdated_by(jwtService.getAdmin());
        servers.save(server);
        return new ServerSaved(server.getId(), type(server).name(), server.getName_serv());
    }

    /** Hides the server for good (the row stays for the purchase history). */
    @Transactional
    public void delete(Long id) {
        Server server = find(id);
        if (type(server) == ServerType.ONDEMAND) {
            if (!onDemandRequests.findByServer_IdAndStatusOrderByRequestDateDesc(id, RequestStatus.PENDING).isEmpty()) {
                throw ApiErrorException.conflict("REQUESTS_PENDING", "Approve or reject the waiting requests first");
            }
        } else if (!codes.findByOriginServer_IdAndStateIn(id, List.of(CodeState.REQUESTED, CodeState.PURCHASED)).isEmpty()) {
            throw ApiErrorException.conflict("SERVER_IN_USE", "This server has reserved or sold codes: hide it instead");
        }
        server.setState(false);
        server.setUpdated_by(jwtService.getAdmin());
        servers.save(server);
        log.info("Server {} deleted", id);
    }

    /** Only a code still on sale can be deleted. */
    @Transactional
    public void deleteCode(Long codeId) {
        Code code = codes.findById(codeId)
                .filter(c -> c.getState() != CodeState.DELETED)
                .orElseThrow(() -> ApiErrorException.notFound("CODE_NOT_FOUND", "Code not found"));
        if (code.getState() != CodeState.AVAILABLE) {
            throw ApiErrorException.conflict("CODE_IN_USE", "This code is reserved or sold");
        }
        code.setState(CodeState.DELETED);
        codes.save(code);
        log.info("Code {} deleted", codeId);
    }

    // ---- Discounts -------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public ServerDiscounts discounts(Long serverId) {
        find(serverId);
        var dto = discounts.getServerDiscounts(serverId);
        return new ServerDiscounts(serverId,
                dto.getUserDiscounts().stream()
                        .map(d -> new UserDiscount(d.getUserId(), d.getDiscountPercentage()))
                        .sorted(Comparator.comparing(UserDiscount::userId))
                        .toList(),
                dto.getGroupDiscounts().stream()
                        .map(d -> new GroupDiscount(d.getGroupId(), d.getDiscountPercentage()))
                        .sorted(Comparator.comparing(GroupDiscount::groupId))
                        .toList());
    }

    @Transactional
    public void setUserDiscount(Long serverId, Integer userId, DiscountChange change) {
        find(serverId);
        requireUser(userId);
        discounts.setUserServerDiscount(jwtService.getAdmin(), serverId, userId, percent(change));
    }

    @Transactional
    public void removeUserDiscount(Long serverId, Integer userId) {
        find(serverId);
        requireUser(userId);
        discounts.removeUserServerDiscount(jwtService.getAdmin(), serverId, userId);
    }

    @Transactional
    public void setGroupDiscount(Long serverId, Long groupId, DiscountChange change) {
        find(serverId);
        requireGroup(groupId);
        discounts.setGroupServerDiscount(jwtService.getAdmin(), serverId, groupId, percent(change));
    }

    @Transactional
    public void removeGroupDiscount(Long serverId, Long groupId) {
        find(serverId);
        requireGroup(groupId);
        discounts.removeGroupServerDiscount(jwtService.getAdmin(), serverId, groupId);
    }

    // ---- Helpers ---------------------------------------------------------------------------------

    private Server find(Long id) {
        return servers.findById(id)
                .filter(Server::isState)
                .orElseThrow(() -> ApiErrorException.notFound("SERVER_NOT_FOUND", "Server not found"));
    }

    private void applyOnDemand(Server server, ServerInput input) {
        server.setDescription(CatalogRules.description(input.description()));
        server.setPrice(CatalogRules.price(input.price(), true));
        Integer months = input.durationMonths();
        if (months == null || months < 1 || months > MAX_DURATION_MONTHS) {
            throw ApiErrorException.badRequest("INVALID_DURATION", "The duration must be between 1 and 60 months");
        }
        server.setDuration_months(months);
    }

    private void requireFreeName(String name, Long self) {
        String wanted = name.toLowerCase(Locale.ROOT);
        boolean taken = servers.findByState(true).stream()
                .anyMatch(s -> !Objects.equals(s.getId(), self) && s.getName_serv() != null
                        && s.getName_serv().trim().toLowerCase(Locale.ROOT).equals(wanted));
        if (taken) {
            throw ApiErrorException.conflict("NAME_TAKEN", "Another server already has this name");
        }
    }

    private void requireUser(Integer userId) {
        if (userId == null || users.findById(userId).filter(u -> u.getDeletedAt() == null).isEmpty()) {
            throw ApiErrorException.notFound("USER_NOT_FOUND", "Account not found");
        }
    }

    private void requireGroup(Long groupId) {
        if (groupId == null || !groups.existsById(groupId)) {
            throw ApiErrorException.notFound("GROUP_NOT_FOUND", "Group not found");
        }
    }

    private static BigDecimal percent(DiscountChange change) {
        BigDecimal value = change == null ? null : change.discountPercentage();
        if (value == null || value.signum() <= 0 || value.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw ApiErrorException.badRequest("INVALID_DISCOUNT", "The discount must be above 0 and at most 100 %");
        }
        return Money.percent(value);
    }

    private static ServerType type(Server server) {
        return server.getServerType() == null ? ServerType.CODE_BASED : server.getServerType();
    }

    private static ServerType parseType(String type) {
        if (type == null || type.isBlank()) {
            return ServerType.CODE_BASED;
        }
        try {
            return ServerType.valueOf(type.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiErrorException.badRequest("INVALID_TYPE", "The type must be CODE_BASED or ONDEMAND");
        }
    }
}
