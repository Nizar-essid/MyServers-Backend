package com.myservers.backend.users.api;

import com.myservers.backend.users.services.WalletService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Wallet ledger for administrators (API v2). */
@RestController
@RequestMapping("/api/v1/users/admin")
@PreAuthorize("hasAuthority('ADMIN')")
@RequiredArgsConstructor
public class AdminWalletController {

    private final WalletStatements statements;

    /** Every movement of an account's balance, newest first. */
    @GetMapping("/users/{userId}/wallet")
    public WalletStatements.Statement wallet(@PathVariable Integer userId,
                                             @RequestParam(name = "page", defaultValue = "0") int page,
                                             @RequestParam(name = "size", defaultValue = "20") int size) {
        return statements.forAdmin(userId, page, size);
    }

    /** Accounts whose balance is not the sum of their entries; empty when the ledger is consistent. */
    @GetMapping("/wallet/check")
    public List<WalletService.Mismatch> check() {
        return statements.mismatches();
    }
}
