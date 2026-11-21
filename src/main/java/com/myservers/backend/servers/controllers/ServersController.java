package com.myservers.backend.servers.controllers;

import com.myservers.backend.email.EmailService;
import com.myservers.backend.exceptions.ApiRequestException;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.security.encryption_decryption.EncryptionUtil;
import com.myservers.backend.servers.classes.AllServersResponse;
import com.myservers.backend.servers.classes.CodeType;
import com.myservers.backend.servers.classes.GeneralResponse;
import com.myservers.backend.servers.entities.*;
import com.myservers.backend.servers.repositories.CodeRepository;
import com.myservers.backend.servers.repositories.SubscriptionRepository;
import com.myservers.backend.servers.responsesDataType.AllServersRequestResponse;
import com.myservers.backend.servers.services.CodesService;
import com.myservers.backend.servers.services.ServerAccessRestrictionService;
import com.myservers.backend.servers.services.ServersService;
import com.myservers.backend.servers.services.SubscriptionService;
import com.myservers.backend.servers.services.VerificationCodeService;
import com.myservers.backend.servers.services.OnDemandRequestService;
import com.myservers.backend.notifications.services.NotificationService;
import com.myservers.backend.notifications.enums.NotificationType;
import com.myservers.backend.notifications.enums.NotificationDisplayType;
import com.myservers.backend.notifications.enums.NotificationTargetType;
import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.servers.classes.OnDemandRequestResponse;
import com.myservers.backend.statistics.classes.GetStatisticsRequest;
import com.myservers.backend.statistics.classes.GetStatisticsResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.thymeleaf.context.Context;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.HashSet;


@RestController
@RequestMapping("/api/v1/servers/basic")
public class ServersController {
    @Autowired
    private ServersService serversService;
    @Autowired
    private JwtService authService;
    @Autowired
    private VerificationCodeService verifCodeService;
    @Autowired
    private EmailService emailService;
    @Autowired
    private Environment env;
    @Autowired
    private CodesService codesService;
    @Autowired
    private VerificationCodeService verificationCodeService;
    @Autowired
    private SubscriptionRepository subscriptionRepository;

    @Autowired
    private com.myservers.backend.servers.services.ServerAccessService serverAccessService;

    @Autowired
    private ServerAccessRestrictionService serverAccessRestrictionService;
    @Autowired
    private SubscriptionService subscriptionService;
    @Autowired
    private CodeRepository codeRepository;
    @Autowired
    private OnDemandRequestService onDemandRequestService;

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private UserRepository userRepository;
//
    @Autowired
    private com.myservers.backend.servers.services.DiscountsService discountsService;

    @GetMapping("/get_servers")
    public AllServersRequestResponse getAllServers() {
        User user = authService.getUser();
        if (!serverAccessService.hasServerAccess(user)) {
            return AllServersRequestResponse.builder()
                    .status(403)
                    .message("Server access denied")
                    .data(new ArrayList<>())
                    .build();
        }
        var visibleServers = new ArrayList<AllServersResponse>();
        var hiddenServerIds = new ArrayList<Long>();
        var visibleServerIds = new ArrayList<Long>();
        serversService.getAllServers().forEach(server -> {
            if (!serverAccessRestrictionService.hasServerAccessForUser(user, server.getId())) {
                hiddenServerIds.add(server.getId());
                return;
            }
            var serverResponse = AllServersResponse.builder()
                    .id(server.getId())
                    .name_serv(server.getName_serv())
                    .logo(server.getLogo())
                    .serverType(server.getServerType() != null ? server.getServerType().toString() : "CODE_BASED")
                    .description(server.getDescription())
                    .price(server.getPrice())
                    .duration_months(server.getDuration_months())
                    .active(server.getActive())
                    .state(server.isState())
                    .categoryId(server.getCategory() != null ? server.getCategory().getId() : null)
                    .categoryName(server.getCategory() != null ? server.getCategory().getName() : null)
                    .build();
            var codes = new ArrayList<CodeType>();

            codesService.getCodesByServerID(Math.toIntExact(server.getId())).forEach(code -> {
                codes.add(CodeType.builder()
                        .price(code.getPrice())
                        .duration(code.getSubscriptionDuration())
                        .build());
            });

            if (codes.isEmpty()) {
                var allCodes = codeRepository.findByOriginServer_Id(server.getId());
                var uniquePricing = new HashSet<String>();

                allCodes.forEach(code -> {
                    String pricingKey = code.getPrice() + "_" + code.getSubscriptionDuration();
                    if (!uniquePricing.contains(pricingKey)) {
                        uniquePricing.add(pricingKey);
                        codes.add(CodeType.builder()
                                .price(code.getPrice())
                                .duration(code.getSubscriptionDuration())
                                .build());
                    }
                });
            }

            serverResponse.setCodes(codes);
            visibleServers.add(serverResponse);
            visibleServerIds.add(server.getId());
        });
        return AllServersRequestResponse.builder()
                .status(200)
                .message("success")
                .data(visibleServers)
                .hiddenServerIds(hiddenServerIds)
                .visibleServerIds(visibleServerIds)
                .build();
    }

    @GetMapping("/check-access")
    public GeneralResponse checkServersAccess() {
        try {
            User user = authService.getUser();
            boolean hasAccess = serverAccessService.hasServerAccess(user);
            GeneralResponse response = GeneralResponse.builder()
                    .status(200L)
                    .result("Success")
                    .build();
            response.setTrueFalse(hasAccess);
            return response;
        } catch (Exception e) {
            return GeneralResponse.builder()
                    .status(500L)
                    .result("Error: " + e.getMessage())
                    .build();
        }
    }

    @PostMapping("/buy_code")
    public GeneralResponse buyCode(@RequestBody Map<String, Object> requestBody) {
        User user = authService.getUser();
        if (!serverAccessService.hasServerAccess(user)) {
            return serverAccessDeniedResponse();
        }

        if (!(requestBody.get("server_id") instanceof Number serverIdValue)
                || !(requestBody.get("duration") instanceof Number durationValue)
                || !(requestBody.get("price") instanceof Number priceValue)) {
            throw new ApiRequestException("server_id, duration and price are required", HttpStatus.BAD_REQUEST);
        }
        long server_id = serverIdValue.longValue();
        Integer duration = durationValue.intValue();
        Float price = priceValue.floatValue();

        Server server = serversService.getServer(server_id).orElseThrow(
                () -> new ApiRequestException("Server does not exist", HttpStatus.NOT_FOUND)
        );
        if (!serverAccessRestrictionService.hasServerAccessForUser(user, server.getId())) {
            return serverAccessDeniedResponse();
        }

        // Atomically reserves an AVAILABLE code (the old lookup ignored the state and re-sold sold codes).
        var code = codesService.reserveAvailableCode(server.getId(), duration, price).orElseThrow(
                () -> new ApiRequestException("No available code Found", HttpStatus.NOT_FOUND)
        );

        // Compute discount server-side as MAX among: default group discount and per-server discounts
        Double priceAfterDiscountComputed = null;
        Double discountPercentageComputed = null;
        try {
            double base = code.getPrice() != null ? code.getPrice().doubleValue() : (price != null ? price.doubleValue() : 0.0);
            double maxDiscount = 0.0;

            var perServerEff = discountsService.computeEffectiveDiscount(user.getId(), server.getId());
            if (perServerEff.isPresent() && perServerEff.get() > 0) {
                maxDiscount = Math.max(maxDiscount, perServerEff.get());
            }
            var defaultGroup = discountsService.computeDefaultGroupDiscount(user.getId());
            if (defaultGroup.isPresent() && defaultGroup.get() > 0) {
                maxDiscount = Math.max(maxDiscount, defaultGroup.get());
            }
            if (maxDiscount > 0) {
                priceAfterDiscountComputed = Math.round(base * (1 - maxDiscount / 100.0) * 100.0) / 100.0;
                discountPercentageComputed = maxDiscount;
            }
        } catch (Exception e) {
            // Ignore discount computation errors, proceed without discount
        }

        Subscription s = Subscription.builder()
                .date_creation(new Date())
                .state(SubscrptionState.INPROCESS)
                .relatedCode(code)
                .dateLatestUpdate(new Date())
                .purchaser(user)
                .verificationCode(verifCodeService.generateToken(code.getId()))
                .priceAfterDiscount(priceAfterDiscountComputed)
                .discountPercentage(discountPercentageComputed)
                .build();
        subscriptionRepository.save(s);
        try {
            this.sendCodeBuyerVerificationEmail(user.getFirstname()+" "+user.getLastname(), user.getEmail(), "Validation d'achat d'un code " + server.getName_serv(), s.getVerificationCode(), server.getName_serv(),code.getSubscriptionDuration()+" mois");
        } catch (Exception e) {
            System.out.println(e.getMessage());
        }
        //System.out.println(code.getId());
        if (code.getId() >= 0)
            return GeneralResponse.builder()
                    .result("Success")
                    .status(200L)
                    .build();

        return GeneralResponse.builder()
                .result("An error has occurred")
                .status(500L)
                .build();


    }

    @PostMapping("/verifyPurchaseValidity")
    public GeneralResponse verifyPurchaseValidity(@RequestBody Map<String, Object> requestBody) {
        try {

          String verificationCode = (String) requestBody.get("verificationCode");
            User user = authService.getUser();
            if (verificationCodeService.isTokenExpired(verificationCode)) {
              System.out.println("Verification code expired: " );
                return GeneralResponse.builder()
                        .result("Verification code expired")
                        .status(501L)
                        .trueFalse(false)
                        .build();
            }
            boolean isValid = this.subscriptionService.isSubscriptionValid(verificationCode, Long.valueOf(user.getId()));

            // Check if subscription exists in COMPLETED state (already paid)
            var completedSubscription = subscriptionService.getSubscription(verificationCode, Long.valueOf(user.getId()));
            if (completedSubscription.isPresent() && completedSubscription.get().getState() == SubscrptionState.COMPLETED) {
                return GeneralResponse.builder()
                        .result("Ce code est déjà payé. Vous pouvez le retrouver dans la page des achats.")
                        .trueFalse(false)
                        .status(200L)
                        .build();
            }

            if (!isValid) {
                System.out.println("There is no valid subscription for code: " );
                return GeneralResponse.builder()
                        .result("There is no valid subscription")
                        .trueFalse(false)
                        .status(406L)
                        .build();
            }


            return GeneralResponse.builder()
                    .result("Success")
                    .status(200L)
                    .trueFalse(true)
                    .build();
        } catch (Exception e) {
System.out.println(e.getMessage());

if(e.getMessage().contains("expired"))
    return GeneralResponse.builder()
            .result("Erreur serveur"+e.getMessage())
            .status(501L)
            .trueFalse(false)
            .build();

return GeneralResponse.builder()
                    .result("Erreur serveur"+e.getMessage())
                    .status(500L)
                    .trueFalse(false)
                    .build();
        }


    }



    @PostMapping("/getCodeShortDetails")
    public GeneralResponse getCodeShortDetails(@RequestBody Map<String, Object> requestBody) {
        try {
            String verificationCode = (String) requestBody.get("verificationCode");
            User user = authService.getUser();
            if (verificationCodeService.isTokenExpired(verificationCode)) {
                return GeneralResponse.builder()
                        .result("Verification code expired")
                        .status(501L)
                        .trueFalse(false)
                        .build();
            }
            var subscription=this.subscriptionService.getSubscription(verificationCode, Long.valueOf(user.getId()))
                    .orElseThrow(()-> new ApiRequestException("invalid Code", HttpStatus.NOT_ACCEPTABLE));


            return GeneralResponse.builder()
                    .result("Success")
                    .status(200L)
                    .trueFalse(true)
                    .singleData(
                            CodeType.builder().server_name(subscription.getRelatedCode().getOriginServer().getName_serv())
                                            .price(subscription.getPriceAfterDiscount() != null ? subscription.getPriceAfterDiscount().floatValue() : subscription.getRelatedCode().getPrice())
                                                    .duration(subscription.getRelatedCode().getSubscriptionDuration())
                                                            .build())
                    .build();
        } catch (Exception e) {
            System.out.println(e.getMessage());

            if(e.getMessage().contains("expired"))
                return GeneralResponse.builder()
                        .result("Erreur serveur"+e.getMessage())
                        .status(501L)
                        .trueFalse(false)
                        .build();

            return GeneralResponse.builder()
                    .result("Erreur serveur"+e.getMessage())
                    .status(500L)
                    .trueFalse(false)
                    .build();
        }


    }

    @PostMapping("/payServerCodeByAccount")
    public GeneralResponse payServerCodeByAccount(@RequestBody Map<String, Object> requestBody) {
        try {
            String verificationCode = (String) requestBody.get("verificationCode");
            User user = authService.getUser();
            if (verificationCodeService.isTokenExpired(verificationCode)) {
                return GeneralResponse.builder()
                        .result("Verification code expired")
                        .status(501L)
                        .trueFalse(false)
                        .build();
            }

            var subscription=this.subscriptionService.getSubscription(verificationCode, Long.valueOf(user.getId()))
                    .orElseThrow(()-> new ApiRequestException("invalid Code", HttpStatus.NOT_ACCEPTABLE));

            double payable;
            try {
                // Atomic: refuses completed purchases (no more double charge), locks the buyer's balance,
                // and rolls everything back on failure.
                payable = codesService.payCode(user.getId(), subscription.getIdSubscription());
            } catch (CodesService.PurchaseAlreadyCompletedException e) {
                return GeneralResponse.builder()
                        .result(e.getMessage())
                        .status(200L)
                        .trueFalse(false)
                        .build();
            } catch (com.myservers.backend.users.services.WalletService.InsufficientBalanceException e) {
                return GeneralResponse.builder()
                        .result("insufficient balance")
                        .status(400L)
                        .trueFalse(false)
                        .build();
            } catch (CodesService.CodeNoLongerAvailableException e) {
                return GeneralResponse.builder()
                        .result(e.getMessage())
                        .status(409L)
                        .trueFalse(false)
                        .build();
            }

            try {

                // Create a user-specific notification about successful purchase and balance deduction
                String title = "Achat confirmé";
                String content = String.format("Votre achat a été confirmé. Un montant de %.2f DT a été déduit de votre solde.", payable);
                String link = "/client/purchases";
                notificationService.createAutomaticNotification(
                        title,
                        content,
                        NotificationType.CODE_PURCHASED,
                        link,
                        NotificationDisplayType.DROPDOWN_NOTIFICATION,
                        NotificationTargetType.SPECIFIC_USERS,
                        List.of(user.getId()),
                        null
                );

                // Notify admins about completed purchase
                List<Integer> adminIds = new ArrayList<>();
                userRepository.findByRoleAndState(Role.ADMIN, true).forEach(admin -> adminIds.add(admin.getId()));
                String adminTitle = "Code acheté";
                String adminContent = String.format("L'utilisateur %s a acheté un code sur le serveur %s (%d mois). Montant: %.2f DT.",
                        user.getEmail(),
                        subscription.getRelatedCode().getOriginServer().getName_serv(),
                        subscription.getRelatedCode().getSubscriptionDuration(),
                        payable);
                notificationService.createAutomaticNotification(
                        adminTitle,
                        adminContent,
                        NotificationType.CODE_PURCHASED,
                        "/admin/purchases",
                        NotificationDisplayType.DROPDOWN_NOTIFICATION,
                        NotificationTargetType.SPECIFIC_USERS,
                        adminIds,
                        null
                );
            } catch (RuntimeException e) {
                // The payment is already committed: a notification failure must not report it as failed.
                System.err.println("Purchase notifications failed: " + e.getMessage());
            }

            return GeneralResponse.builder()
                    .result("Success")
                    .status(200L)
                    .trueFalse(true)
                    .build();

        } catch (Exception e) {
            System.out.println(e.getMessage());

            if(e.getMessage().contains("expired"))
                return GeneralResponse.builder()
                        .result("Erreur serveur"+e.getMessage())
                        .status(501L)
                        .trueFalse(false)
                        .build();

            return GeneralResponse.builder()
                    .result("Erreur serveur"+e.getMessage())
                    .status(500L)
                    .trueFalse(false)
                    .build();
        }


    }


    @GetMapping("/getPurshasedCodes")
    public GeneralResponse getPurshasedCodes() {
        try {
            User user = authService.getUser();
            List<Subscription> subscriptions=subscriptionService.findByPurchaser_IdAndState(user.getId());

            ArrayList<Object> codes = new ArrayList<Object>();
            subscriptions.forEach(s -> {
                CodeType codetype = null;
                try {
                    Float finalPrice = s.getPriceAfterDiscount() != null ? s.getPriceAfterDiscount().floatValue() : s.getRelatedCode().getPrice();
                    Float originalPrice = s.getRelatedCode().getPrice();
                    Float discountPercentage = s.getDiscountPercentage() != null ? s.getDiscountPercentage().floatValue() : null;

                    codetype = CodeType.builder()
                            // Only a paid purchase reveals its code (pending and cancelled ones used to leak it).
                            .code_value(s.getState() == SubscrptionState.COMPLETED
                                    ? verificationCodeService.generateTokenForCodeValue(generateTwoDigitNumber() + s.getRelatedCode().getCode_value() + generateTwoDigitNumber())
                                    : null)
                            .price(finalPrice)
                            .originalPrice(originalPrice)
                            .discountPercentage(discountPercentage)
                            .duration(s.getRelatedCode().getSubscriptionDuration())
                            .dateOfPurchase(s.getDateLatestUpdate())
                      .purchase_state(s.getState())
                            .build();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
                var server = AllServersResponse.builder()
                        .id(s.getRelatedCode().getOriginServer().getId())
                        .name_serv(s.getRelatedCode().getOriginServer().getName_serv())
                        .logo(s.getRelatedCode().getOriginServer().getLogo())
                        .build();
                codetype.setServer(server);

                    codes.add(codetype);
            });

            return GeneralResponse.builder()
                    .result("success")
                    .status(200L)
                    .data(codes)
                    .build();




        } catch (Exception e) {
            System.out.println(e.getMessage());

            if(e.getMessage().contains("expired"))
                return GeneralResponse.builder()
                        .result("Erreur serveur"+e.getMessage())
                        .status(501L)
                        .trueFalse(false)
                        .build();

            return GeneralResponse.builder()
                    .result("Erreur serveur"+e.getMessage())
                    .status(500L)
                    .trueFalse(false)
                    .build();
        }


    }

    @PostMapping("/stat")
    public GetStatisticsResponse getStatistics() {
      //  System.out.println("hello from statistics controller");


        return GetStatisticsResponse.builder()
                .status(200)
                .message("test etst tes ").build();
    }


















    public String sendCodeBuyerVerificationEmail(String name, String email, String subject, String verificationCode, String server_name, String duration) {

        String codePurchaiseValidation = env.getProperty("webApplication.codePurchaiseValidation");
        var date = new Date();
        LocalDateTime dateTime = LocalDateTime.now()
                .atZone(ZoneId.of("Europe/Paris")).toLocalDateTime();

        Context context = new Context();
        // Set variables for the template from the POST request data
        context.setVariable("name", name);
        context.setVariable("email", email);
        context.setVariable("verificationCode", verificationCode);
        context.setVariable("subject", subject);
        if (dateTime.getHour() < 12) {
            context.setVariable("greetings", "Bonjour cher(e) ");
        } else {
            context.setVariable("greetings", "Bonsoir cher(e) ");
        }
        context.setVariable("server_name", server_name);
        context.setVariable("duration", duration);
        context.setVariable("lien_activation", codePurchaiseValidation);
        context.setVariable("verification_code", verificationCode);
        try {
            emailService.sendHtmlEmail(email, subject, "CodeSellerVerificationEmailTemplate", context);
            return "Email sent successfully!";
        } catch (Exception e) {
            return "Error sending email: " + e.getMessage();
        }
    }
    public int generateTwoDigitNumber() {
        Random random = new Random();
        return 10 + random.nextInt(90); // Generates a number between 10 and 99
    }

    private GeneralResponse serverAccessDeniedResponse() {
        return GeneralResponse.builder()
                .status(403L)
                .result("Server access denied")
                .trueFalse(false)
                .build();
    }

    // ==================== ON-DEMAND ENDPOINTS ====================

    @PostMapping("/create_on_demand_request")
    public GeneralResponse createOnDemandRequest(@RequestBody Map<String, Object> requestBody) {
        try {
            User user = authService.getUser();
            if (!serverAccessService.hasServerAccess(user)) {
                return serverAccessDeniedResponse();
            }

            Long serverId = Long.valueOf(requestBody.get("serverId").toString());
            String macAddress = (String) requestBody.get("macAddress");
            String deviceKey = (String) requestBody.get("deviceKey");
            Integer durationMonths = (Integer) requestBody.get("durationMonths");

            // Extract priceAfterDiscount from request (optional)
            Float priceAfterDiscount = null;
            if (requestBody.containsKey("priceAfterDiscount") && requestBody.get("priceAfterDiscount") != null) {
                priceAfterDiscount = Float.valueOf(requestBody.get("priceAfterDiscount").toString());
            }

            GeneralResponse response = onDemandRequestService.createOnDemandRequest(user, serverId, macAddress, deviceKey, durationMonths, priceAfterDiscount);

            // Notify admins about new on-demand request
            if (response != null && (response.getStatus() == 200L || response.getStatus() == 200)) {
                List<Integer> adminIds = new ArrayList<>();
                userRepository.findByRoleAndState(Role.ADMIN, true).forEach(admin -> adminIds.add(admin.getId()));
                String title = "Nouvelle demande à la demande";
                String content = String.format("L'utilisateur %s a créé une demande pour le serveur %d (%d mois).", user.getEmail(), serverId, durationMonths);
                String link = "/admin/on-demand-requests";
                notificationService.createAutomaticNotification(
                        title,
                        content,
                        NotificationType.SYSTEM_ANNOUNCEMENT,
                        link,
                        NotificationDisplayType.DROPDOWN_NOTIFICATION,
                        NotificationTargetType.SPECIFIC_USERS,
                        adminIds,
                        null
                );
            }

            return response;

        } catch (Exception e) {
            return GeneralResponse.builder()
                    .status(500L)
                    .result("Error creating on-demand request: " + e.getMessage())
                    .trueFalse(false)
                    .build();
        }
    }

    @GetMapping("/get_my_on_demand_requests")
    public GeneralResponse getMyOnDemandRequests() {
        try {
            User user = authService.getUser();
            if (!serverAccessService.hasServerAccess(user)) {
                return serverAccessDeniedResponse();
            }

            List<OnDemandRequestResponse> requests = onDemandRequestService.getUserRequests(user.getId().longValue());

            return GeneralResponse.builder()
                    .status(200L)
                    .result("success")
                    .data((ArrayList<Object>) (ArrayList<?>) requests)
                    .trueFalse(true)
                    .build();

        } catch (Exception e) {
            return GeneralResponse.builder()
                    .status(500L)
                    .result("Error getting on-demand requests: " + e.getMessage())
                    .trueFalse(false)
                    .build();
        }
    }

    @PostMapping("/cancel_on_demand_request")
    public GeneralResponse cancelOnDemandRequest(@RequestBody Map<String, Object> requestBody) {
        try {
            User user = authService.getUser();
            if (!serverAccessService.hasServerAccess(user)) {
                return serverAccessDeniedResponse();
            }

            Long requestId = Long.valueOf(requestBody.get("requestId").toString());
            String cancellationReason = (String) requestBody.get("cancellationReason");

            GeneralResponse response = onDemandRequestService.cancelOnDemandRequest(requestId, cancellationReason, user);

            // Notify admins about cancelled on-demand request
            if (response != null && (response.getStatus() == 200L || response.getStatus() == 200)) {
                List<Integer> adminIds = new ArrayList<>();
                userRepository.findByRoleAndState(Role.ADMIN, true).forEach(admin -> adminIds.add(admin.getId()));
                String title = "Demande du serverur à la demande annulée";
                String content = String.format("L'utilisateur %s a annulé sa demande #%d.", user.getEmail(), requestId);
                String link = "/admin/on-demand-requests";
                notificationService.createAutomaticNotification(
                        title,
                        content,
                        NotificationType.SYSTEM_ANNOUNCEMENT,
                        link,
                        NotificationDisplayType.DROPDOWN_NOTIFICATION,
                        NotificationTargetType.SPECIFIC_USERS,
                        adminIds,
                        null
                );
            }

            return response;

        } catch (Exception e) {
            return GeneralResponse.builder()
                    .status(500L)
                    .result("Error cancelling on-demand request: " + e.getMessage())
                    .trueFalse(false)
                    .build();
        }
    }
}
