package com.myservers.backend.servers.services;


import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.UserRepository;
import com.myservers.backend.security.encryption_decryption.CodeCipher;
import com.myservers.backend.security.encryption_decryption.EncryptionUtil;
import com.myservers.backend.servers.classes.CodeBasicResponse;
import com.myservers.backend.servers.classes.CodeDetails;
import com.myservers.backend.servers.classes.CodeResponse;
import com.myservers.backend.servers.classes.GeneralResponse;
import com.myservers.backend.servers.entities.Code;
import com.myservers.backend.servers.entities.CodeState;
import com.myservers.backend.servers.entities.Subscription;
import com.myservers.backend.servers.entities.SubscrptionState;
import com.myservers.backend.servers.repositories.CodeRepository;
import com.myservers.backend.servers.repositories.ServerRepository;
import com.myservers.backend.servers.repositories.SubscriptionRepository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.domain.PageRequest;
import com.myservers.backend.users.services.Money;
import com.myservers.backend.users.services.WalletService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class CodesService {
    @Autowired
    private CodeCipher codeCipher;
    @Autowired
    private CodeRepository codeRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private SubscriptionRepository subscriptionRepository;
    @Autowired
    private ServerRepository serverRepository;
    @Autowired
    private Environment env;
    @Autowired
    private VerificationCodeService verificationCodeService;
    @Autowired
    private WalletService walletService;
    public Code saveCode(Code p)
    {

        return codeRepository.save(p);
    }
    public List<Code> getCode() {
        return codeRepository.findAll();
    }

    public Optional<Code> findByIdAndState(Long codeId){
    return codeRepository.findByIdAndState( codeId,CodeState.REQUESTED);

    }
    public List<Code> getCodesByServerID(Integer serverID) {
        //return codeRepository.findByOriginServerId(Long.valueOf(serverID));
        return codeRepository.findByOriginServer_IdAndState(Long.valueOf(serverID),CodeState.AVAILABLE);
    }
    public ArrayList<Object> getCodesResponsesByServerID(Integer serverID) {
        //return codeRepository.findByOriginServerId(Long.valueOf(serverID));
        var codesList=new ArrayList<Object>();
         var codes=codeRepository.findByOriginServer_IdAndState(Long.valueOf(serverID),CodeState.AVAILABLE);
       codes.forEach(code->{
           try {
               codesList.add(CodeResponse.builder()
                               .id(Math.toIntExact(code.getId()))
                               .code_value(verificationCodeService.generateTokenForCodeValue(generateTwoDigitNumber() + EncryptionUtil.encrypt1(codeCipher.toLegacy(code.getCode_value()), Objects.requireNonNull(env.getProperty("security.AESKEY")))+ generateTwoDigitNumber()))
                               .date_creation(code.getDateCreation())
                               .latest_update(code.getLastest_Update())
                               .state(code.getState())
                               .duration(code.getSubscriptionDuration())
                               .price(code.getPrice())
                               .cost(code.getCost())
                               .purchased_on(code.getPurchasedOn())
                               .build());
           } catch (Exception e) {
               throw new RuntimeException(e);
           }
       });
         return codesList;
    }

    public ArrayList<CodeBasicResponse> getAllCodesResponsesByServerID(Integer serverID) {
        var codesList=new ArrayList<CodeBasicResponse>();
         var codes=codeRepository.findByOriginServer_Id(Long.valueOf(serverID));
       codes.forEach(code->{
           try {
               codesList.add(CodeBasicResponse.builder()
                               .id(Math.toIntExact(code.getId()))
                               .date_creation(code.getDateCreation())
                               .latest_update(code.getLastest_Update())
                               .state(code.getState())
                               .duration(code.getSubscriptionDuration())
                               .price(code.getPrice())
                               .cost(code.getCost())
                               .purchased_on(code.getPurchasedOn())
                               .build());
           } catch (Exception e) {
               throw new RuntimeException(e);
           }
       });
         return codesList;
    }

    public CodeResponse getCodeWithValueById(Integer codeId) {
        var code = codeRepository.findById(Long.valueOf(codeId));
        if (code.isPresent()) {
            try {
                return CodeResponse.builder()
                        .id(Math.toIntExact(code.get().getId()))
                        .code_value(verificationCodeService.generateTokenForCodeValue(generateTwoDigitNumber() + codeCipher.toLegacy(code.get().getCode_value()) + generateTwoDigitNumber()))
                        .date_creation(code.get().getDateCreation())
                        .latest_update(code.get().getLastest_Update())
                        .state(code.get().getState())
                        .duration(code.get().getSubscriptionDuration())
                        .price(code.get().getPrice())
                        .cost(code.get().getCost())
                        .purchased_on(code.get().getPurchasedOn())
                        .build();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
        return null;
    }



    // deletetudiant
    public void delete(long id) {
        codeRepository.deleteById(id);
    }

    /**
     * Reserves one AVAILABLE code matching the server, duration and price.
     *
     * <p>The previous lookup ignored the code state, so it always returned the oldest matching code,
     * even one already sold or deleted, and several customers could receive the same code. The
     * reservation is now a conditional update, so two concurrent buyers never get the same code.</p>
     */
    @Transactional
    public Optional<Code> reserveAvailableCode(long serverId, Integer duration, BigDecimal price) {
        List<Code> candidates = codeRepository.findByOriginServer_IdAndSubscriptionDurationAndPriceAndStateOrderByDateCreationAsc(
                serverId, duration, price, CodeState.AVAILABLE, PageRequest.of(0, 10));
        for (Code candidate : candidates) {
            if (codeRepository.compareAndSetState(candidate.getId(), CodeState.AVAILABLE, CodeState.REQUESTED, new Date()) == 1) {
                return codeRepository.findById(candidate.getId());
            }
        }
        return Optional.empty();
    }

    /**
     * Pays a pending purchase from the balance of the buyer, atomically.
     *
     * <p>Fixes: completed purchases could be paid again (double charge); every exception, including
     * "insufficient balance", was swallowed so callers reported success; balance and code updates
     * were not atomic and not protected against concurrent requests.</p>
     *
     * @return the amount debited
     */
    @Transactional
    public BigDecimal payCode(Integer userId, Long subscriptionId) {
        User buyer = walletService.lock(userId);
        Subscription subscription = subscriptionRepository.findByIdForUpdate(subscriptionId)
                .orElseThrow(() -> new IllegalArgumentException("Purchase not found"));
        if (subscription.getPurchaser() == null || !subscription.getPurchaser().getId().equals(userId)) {
            throw new IllegalArgumentException("Purchase not found");
        }
        if (subscription.getState() == SubscrptionState.COMPLETED) {
            throw new PurchaseAlreadyCompletedException();
        }
        if (subscription.getState() != SubscrptionState.INPROCESS) {
            throw new CodeNoLongerAvailableException();
        }

        Code code = subscription.getRelatedCode();
        BigDecimal payable = Money.of(subscription.getPriceAfterDiscount() != null ? subscription.getPriceAfterDiscount() : code.getPrice());

        Date now = new Date();
        // Claim the reserved code atomically: fails when it was released, sold or deleted meanwhile,
        // so a customer is never charged for a code they will not receive.
        if (codeRepository.compareAndSetState(code.getId(), CodeState.REQUESTED, CodeState.PURCHASED, now) != 1) {
            throw new CodeNoLongerAvailableException();
        }
        codeRepository.markPurchasedOn(code.getId(), now);

        // Throws InsufficientBalanceException, which rolls the whole purchase back.
        if (payable.signum() > 0) {
            walletService.debit(buyer, payable, WalletService.Movement.purchase(subscription.getIdSubscription()));
        }

        if (subscriptionRepository.compareAndSetState(subscription.getIdSubscription(),
                SubscrptionState.INPROCESS, SubscrptionState.COMPLETED, now) != 1) {
            throw new PurchaseAlreadyCompletedException();
        }
        return payable;
    }

    public static class PurchaseAlreadyCompletedException extends RuntimeException {
        public PurchaseAlreadyCompletedException() {
            super("Ce code est déjà payé. Vous pouvez le retrouver dans la page des achats.");
        }
    }

    public static class CodeNoLongerAvailableException extends RuntimeException {
        public CodeNoLongerAvailableException() {
            super("This code is no longer available. Please start a new purchase.");
        }
    }

    /**
     * Updates a code without ever changing its state.
     *
     * <p>This method used to force {@code state = AVAILABLE}. Editing a price group in the admin screen
     * sends every code of the group here, so sold, reserved and deleted codes went back on sale.
     * Now sold codes only accept a corrected value, deleted codes are left untouched, and the state
     * of every code is preserved.</p>
     */
    @Transactional
    public GeneralResponse updateCode(CodeDetails codeDetails, User user) {
        try {
            Code code = codeRepository.findById(Long.valueOf(codeDetails.getId()))
                    .orElseThrow(() -> new IllegalArgumentException("Code not found"));

            if (code.getState() == CodeState.DELETED) {
                return GeneralResponse.builder()
                        .result("unchanged: the code is deleted")
                        .status(200L)
                        .build();
            }

            String newValue = codeDetails.getValue();
            boolean hasNewValue = newValue != null && !newValue.isBlank() && newValue.length() > 4;
            if (hasNewValue) {
                code.setCode_value(codeCipher.encrypt(newValue));
            }

            if (code.getState() == CodeState.PURCHASED) {
                // Price, cost and duration of a sold code belong to the sale record.
                if (hasNewValue) {
                    code.setLastest_Update(new Date());
                    codeRepository.save(code);
                }
                return GeneralResponse.builder()
                        .result(hasNewValue ? "success" : "unchanged: the code is already sold")
                        .status(200L)
                        .build();
            }

            code.setPrice(Money.of(codeDetails.getPrice()));
            code.setCost(Money.ofNullable(codeDetails.getCost()));
            code.setSubscriptionDuration((int) codeDetails.getSubscription_duration());
            code.setLastest_Update(new Date());
            codeRepository.save(code);
            return GeneralResponse.builder()
                    .result("success")
                    .status(200L)
                    .build();
        } catch (Exception e) {
            return GeneralResponse.builder()
                    .status(500L)
                    .result("erreur serveur: " + e.getMessage())
                    .trueFalse(false)
                    .build();
        }
    }



    public GeneralResponse deleteCode(Integer id,Integer id_server){
        try{
            var server = serverRepository.getReferenceById(Long.valueOf(id_server));
            //var code=codeRepository.
           if( codeRepository.updateStateByStateNotInAndIdAndOriginServer(CodeState.DELETED, List.of(CodeState.REQUESTED, CodeState.PURCHASED),Long.valueOf(id),server)>0)
            return GeneralResponse.builder()
                    .result("success")
                    .status(200L)
                    .build();
           else
               return GeneralResponse.builder()
                       .result("code not existing or is used")
                       .status(404L)
                       .build();
        }
        catch (Exception e){
            return GeneralResponse.builder()
                    .status(500L)
                    .result("erreur serveur: " + e.getMessage())
                    .trueFalse(false)
                    .build();}
    }

    public List<Code>getCodesREquestedorPurshasedWithinServer(Long id_server){
        return codeRepository.findByOriginServer_IdAndStateIn(id_server,List.of(CodeState.PURCHASED,CodeState.REQUESTED));

    }

    public int generateTwoDigitNumber() {
        Random random = new Random();
        return 10 + random.nextInt(90); // Generates a number between 10 and 99
    }



    public List<Integer> getCodesCountByMonth() {

        List<Code> codes = codeRepository.findByStateNotAndOriginServer_State(CodeState.DELETED, false);
        Map<YearMonth, Long> codesCountPerMonth =codes.stream()
                .collect(Collectors.groupingBy(
                        code -> YearMonth.from(code.getDateCreation().toInstant().atZone(ZoneId.systemDefault()).toLocalDate()),
                        Collectors.counting()
                ));

        // Ensure all months are included (Jan to Dec of the current year)
        Map<YearMonth, Long> completeCodesCount = ensureMonths(codesCountPerMonth);

        // Convert to a list of integers (user count per month)
        List<Integer> codesCounts = new ArrayList<>(12);  // 12 months in a year
        for (Month month : Month.values()) {
            YearMonth yearMonth = YearMonth.of(YearMonth.now().getYear(), month);
            codesCounts.add(completeCodesCount.get(yearMonth).intValue());
        }

        return codesCounts;

    }
    public List<Integer> getcodesCountPerYear(int startYear, int endYear) {


        List<Code> codes = codeRepository.findByStateNotAndOriginServer_State(CodeState.DELETED, false);
        // Group users by year of creation
        Map<Year, Long> codesCountsPerYear = codes.stream()
                .collect(Collectors.groupingBy(
                        object -> Year.from(object.getDateCreation().toInstant().atZone(ZoneId.systemDefault()).toLocalDate()),
                        Collectors.counting()
                ));

        // Ensure all years are included in the result (from startYear to endYear)
        Map<Year, Long> availableCodesCounts = ensureYears(codesCountsPerYear, startYear, endYear);

        // Convert to a list of integers (user count per year)
        List<Integer> objectsCounts = new ArrayList<>();
        for (int year = startYear; year <= endYear; year++) {
            objectsCounts.add(availableCodesCounts.get(Year.of(year)).intValue());
        }

        return objectsCounts;
    }
    private Map<Year, Long> ensureYears(Map<Year, Long> objectsCountPerYear, int startYear, int endYear) {
        // Create a map for each year from startYear to endYear
        Map<Year, Long> result = new TreeMap<>();

        // Loop through the range of years and ensure each one is present in the map
        for (int year = startYear; year <= endYear; year++) {
            result.put(Year.of(year), objectsCountPerYear.getOrDefault(Year.of(year), 0L));
        }

        return result;
    }


    private Map<YearMonth, Long> ensureMonths(Map<YearMonth, Long> objectsCountPerMonth) {
        // Create a map for each month of the current year
        Map<YearMonth, Long> result = new TreeMap<>();
        YearMonth currentMonth = YearMonth.now();

        // Loop through all months of the current year
        for (Month month : Month.values()) {
            YearMonth yearMonth = YearMonth.of(currentMonth.getYear(), month);
            result.put(yearMonth, objectsCountPerMonth.getOrDefault(yearMonth, 0L));
        }
        for( var i=1; i<result.size(); i++){
            if(result.containsKey(YearMonth.of(currentMonth.getYear(), Month.of(i+1)))){
                result.replace(YearMonth.of(currentMonth.getYear(), Month.of(i+1)),result.get(YearMonth.of(currentMonth.getYear(), Month.of(i)))+result.get(YearMonth.of(currentMonth.getYear(), Month.of(i+1))));
            }
        }
        return result;
    }


    ///////////////////////////////////////////
    public List<Integer> getCumulativeCodesCountByMonth() {
        List<Integer> result = new ArrayList<>();
        LocalDate now = LocalDate.now();
        int year = now.getYear();

        for (int month = 1; month <= 12; month++) {
            // Get the last day of the month
            LocalDate endOfMonth = LocalDate.of(year, month, YearMonth.of(year, month).lengthOfMonth());

            // If month is in the future, use current date to avoid counting future codes
            if (month > now.getMonthValue()) {
                endOfMonth = now;
            }

            Date endDate = Date.from(endOfMonth.atStartOfDay(ZoneId.systemDefault()).toInstant());

            long count = codeRepository.countByStateNotAndOriginServer_StateAndDateCreationLessThanEqual(
                    CodeState.DELETED,
                    true,
                    endDate
            );
            result.add((int) count);
        }

        return result;
    }
}
