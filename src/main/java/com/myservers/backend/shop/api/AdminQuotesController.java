package com.myservers.backend.shop.api;

import com.myservers.backend.exceptions.ApiErrorException;
import com.myservers.backend.security.config.JwtService;
import com.myservers.backend.shop.classes.QuoteRequestResponse;
import com.myservers.backend.shop.entities.QuoteRequestStatus;
import com.myservers.backend.shop.repositories.QuoteRequestRepository;
import com.myservers.backend.shop.services.QuoteRequestService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Locale;

/** Quote requests for administrators (API v2). */
@RestController
@RequestMapping("/api/v1/shop/admin")
@PreAuthorize("hasAuthority('ADMIN')")
@RequiredArgsConstructor
public class AdminQuotesController {

    private static final int MAX_NOTES = 1000;

    private final QuoteRequestService quotes;
    private final QuoteRequestRepository repository;
    private final JwtService jwtService;

    public record StatusChange(String status, String adminNotes) {
    }

    @GetMapping("/quotes")
    public List<QuoteRequestResponse> list() {
        return quotes.getAllQuoteRequests();
    }

    @PutMapping("/quotes/{id}/status")
    public QuoteRequestResponse setStatus(@PathVariable Long id, @RequestBody StatusChange change) {
        if (!repository.existsById(id)) {
            throw ApiErrorException.notFound("QUOTE_NOT_FOUND", "Quote request not found");
        }
        QuoteRequestStatus status;
        try {
            status = QuoteRequestStatus.valueOf(change == null || change.status() == null ? "" : change.status().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiErrorException.badRequest("INVALID_STATUS", "Unknown status");
        }
        String notes = change.adminNotes() == null || change.adminNotes().isBlank() ? null : change.adminNotes().trim();
        if (notes != null && notes.length() > MAX_NOTES) {
            throw ApiErrorException.badRequest("TOO_LONG", "The note is too long");
        }
        return quotes.updateQuoteRequestStatus(id, status, notes, jwtService.getAdmin());
    }
}
