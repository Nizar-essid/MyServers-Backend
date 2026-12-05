package com.myservers.backend.security.passwords;

import com.myservers.backend.security.passwords.PasswordLinks.LinkInfo;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public password endpoints (no session). Tokens travel in request bodies, never in URLs, so they do
 * not end up in access logs.
 */
@RestController
@RequestMapping("/api/v1/auth/password")
@RequiredArgsConstructor
public class PasswordLinkController {

    public record ForgotRequest(String email, String recaptchaToken) {
    }

    public record LinkRequest(String token) {
    }

    public record SetRequest(String token, String password, String code) {
    }

    public record Done(String audience) {
    }

    private final PasswordLinks passwordLinks;

    /** Always 202, whether the address has an account or not. */
    @PostMapping("/forgot")
    public ResponseEntity<Void> forgot(@RequestBody(required = false) ForgotRequest request) {
        passwordLinks.forgot(request == null ? null : request.email(), request == null ? null : request.recaptchaToken());
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/link")
    public LinkInfo link(@RequestBody(required = false) LinkRequest request) {
        return passwordLinks.check(request == null ? null : request.token());
    }

    @PostMapping("/set")
    public Done set(@RequestBody(required = false) SetRequest request) {
        if (request == null) {
            return new Done(passwordLinks.complete(null, null, null));
        }
        return new Done(passwordLinks.complete(request.token(), request.password(), request.code()));
    }
}
