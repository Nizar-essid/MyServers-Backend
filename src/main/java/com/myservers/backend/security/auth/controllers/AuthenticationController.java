package com.myservers.backend.security.auth.controllers;


import com.myservers.backend.security.auth.dataTypes.AuthenticationRequest;
import com.myservers.backend.security.auth.dataTypes.AuthenticationResponse;
import com.myservers.backend.security.auth.dataTypes.ResetPasswordRequest;
import com.myservers.backend.security.auth.dataTypes.ResetPasswordResponse;
import com.myservers.backend.security.auth.dataTypes.VerificationRequest;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.services.AuthenticationService;
import com.myservers.backend.security.config.JwtService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Authentication endpoints.
 *
 * <p>Removed in the security hotfix: {@code /register} (public, created an ADMIN account),
 * {@code /login}, {@code /login_admin} and {@code /login_mfa} (issued sessions without the
 * second factor). The frontend never used them.</p>
 */
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthenticationController {

    private final AuthenticationService service;
    private final JwtService jwtService;

    @PostMapping("/login_mfa_user")
    public ResponseEntity<AuthenticationResponse> loginWithMfaUser(@RequestBody AuthenticationRequest request) {
        return ResponseEntity.ok(service.loginAdminWith2FAUser(request));
    }

    @PostMapping("/login_mfa_admin")
    public ResponseEntity<AuthenticationResponse> loginWithMfaAdmin(@RequestBody AuthenticationRequest request) {
        return ResponseEntity.ok(service.loginAdminWith2FAAdmin(request));
    }

    @PostMapping("/verify_mfa")
    public ResponseEntity<AuthenticationResponse> verifyMfa(@RequestBody VerificationRequest request) {
        return ResponseEntity.ok(service.verifyMfa(request));
    }

    @GetMapping("/get_2fa_qr_code")
    public AuthenticationResponse get2faQrCode() {
        return service.GenerateMfaQr(jwtService.getUser());
    }

    @PostMapping("/register_mfa")
    public ResponseEntity<AuthenticationResponse> registerMfa(@RequestBody VerificationRequest request) {
        User user = jwtService.getUser();
        return ResponseEntity.ok(service.confirmMfaEnrollment(user, request.getCode()));
    }

    @GetMapping("/isMfaEnabled")
    public AuthenticationResponse isMfaEnabled() {
        User user = jwtService.getUser();
        return AuthenticationResponse.builder()
                .isMfaEnabled(user.isMfaEnabled())
                .build();
    }

    @PostMapping("/disable_mfa")
    public ResponseEntity<?> disableMfa(@RequestBody VerificationRequest request) {
        User user = jwtService.getUser();
        return ResponseEntity.ok(service.disableMfa(user, request.getCode()));
    }

    @PostMapping("/reset_password")
    public ResponseEntity<ResetPasswordResponse> resetPassword(@RequestBody ResetPasswordRequest request) {
        return ResponseEntity.ok(service.resetPassword(request));
    }

    @PostMapping("/changePassword")
    public ResponseEntity<ResetPasswordResponse> changePassword(@RequestBody ResetPasswordRequest request) {
        return ResponseEntity.ok(service.changePassword(request));
    }

    @PostMapping("/verify_mfa_password_change")
    public ResponseEntity<?> verifyMfaPasswordChange(@RequestBody VerificationRequest request) {
        return ResponseEntity.ok(service.verifyMfaPasswordChange(request));
    }
}
