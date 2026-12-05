package com.myservers.backend.users.api;

import com.myservers.backend.users.api.UserDtos.BalanceChangeRow;
import com.myservers.backend.users.api.UserDtos.BalanceChangeTotals;
import com.myservers.backend.users.api.UserDtos.Cancellation;
import com.myservers.backend.users.api.UserDtos.Created;
import com.myservers.backend.users.api.UserDtos.LinkSent;
import com.myservers.backend.users.api.UserDtos.NewBalanceChange;
import com.myservers.backend.users.api.UserDtos.NewUser;
import com.myservers.backend.users.api.UserDtos.PageOf;
import com.myservers.backend.users.api.UserDtos.PasswordChange;
import com.myservers.backend.users.api.UserDtos.PaymentStatusChange;
import com.myservers.backend.users.api.UserDtos.UserChange;
import com.myservers.backend.users.api.UserDtos.UserRow;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Accounts and top-ups (API v2: real HTTP statuses, {@code {code, message}} errors, pages). */
@RestController
@RequestMapping("/api/v1/users/admin")
@PreAuthorize("hasAuthority('ADMIN')")
@RequiredArgsConstructor
public class AdminUsersController {

    private final AdminUsersService users;
    private final AdminBalanceChangesService balanceChanges;

    @GetMapping("/users")
    public PageOf<UserRow> users(@RequestParam(required = false) String q,
                                 @RequestParam(defaultValue = "all") String status,
                                 @RequestParam(required = false) String role,
                                 @RequestParam(defaultValue = "0") int page,
                                 @RequestParam(defaultValue = "25") int size) {
        return users.list(q, status, role, page, size);
    }

    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    public Created create(@RequestBody NewUser input) {
        return users.create(input);
    }

    @PatchMapping("/users/{id}")
    public UserRow update(@PathVariable Integer id, @RequestBody UserChange change) {
        return users.update(id, change);
    }

    @PutMapping("/users/{id}/password")
    public ResponseEntity<Void> password(@PathVariable Integer id, @RequestBody PasswordChange change) {
        users.setPassword(id, change == null ? null : change.password());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/users/{id}/password-link")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public LinkSent passwordLink(@PathVariable Integer id) {
        return users.sendPasswordLink(id);
    }

    @DeleteMapping("/users/{id}/two-factor")
    public UserRow turnOffTwoFactor(@PathVariable Integer id) {
        return users.turnOffTwoFactor(id);
    }

    @DeleteMapping("/users/{id}")
    public ResponseEntity<Void> delete(@PathVariable Integer id) {
        users.delete(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/balance-changes")
    public PageOf<BalanceChangeRow> balanceChanges(@RequestParam(required = false) Integer userId,
                                                   @RequestParam(required = false) String status,
                                                   @RequestParam(required = false) String q,
                                                   @RequestParam(defaultValue = "0") int page,
                                                   @RequestParam(defaultValue = "25") int size) {
        return balanceChanges.list(userId, status, q, page, size);
    }

    @GetMapping("/balance-changes/totals")
    public BalanceChangeTotals totals() {
        return balanceChanges.totals();
    }

    @PostMapping("/balance-changes")
    @ResponseStatus(HttpStatus.CREATED)
    public BalanceChangeRow createBalanceChange(@RequestBody NewBalanceChange input) {
        return balanceChanges.create(input);
    }

    @PutMapping("/balance-changes/{id}/payment-status")
    public BalanceChangeRow paymentStatus(@PathVariable Long id, @RequestBody PaymentStatusChange change) {
        return balanceChanges.setPaymentStatus(id, change == null ? null : change.paymentStatus());
    }

    @PostMapping("/balance-changes/{id}/cancel")
    public BalanceChangeRow cancel(@PathVariable Long id, @RequestBody(required = false) Cancellation cancellation) {
        return balanceChanges.cancel(id, cancellation == null ? null : cancellation.reason());
    }
}
