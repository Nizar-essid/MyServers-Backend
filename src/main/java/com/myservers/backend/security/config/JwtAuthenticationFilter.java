package com.myservers.backend.security.config;

import tools.jackson.databind.json.JsonMapper;
import com.myservers.backend.exceptions.ErrorResponse;
import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.sessions.SignInSessionService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * Authenticates requests carrying {@code Authorization: Bearer <access token>}.
 *
 * <p>Invalid, forged or non-access tokens are rejected with 401 (they used to be silently
 * ignored, producing empty 200 responses). Tokens and headers are never logged.</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    /** Public endpoints: never evaluate a bearer header there, even a stale one. */
    private static final List<String> PUBLIC_PREFIXES = List.of(
            "/api/v1/auth/login_mfa_",
            "/api/v1/auth/verify_mfa",
            "/api/v1/auth/reset_password",
            "/api/v1/auth/changePassword",
            // Cookie sessions: sign-in, refresh and sign-out never look at a bearer header.
            "/api/v1/auth/session/",
            "/api/v1/files/basic/open/",
            "/api/v1/files/basic/applications/icons/",
            "/api/v1/applications/icons/");

    private final JwtService jwtService;
    private final UserDetailsService userDetailsService;
    private final SignInSessionService sessions;
    private final JsonMapper objectMapper = JsonMapper.builder().build();

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return PUBLIC_PREFIXES.stream().anyMatch(path::startsWith);
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        final String authHeader = request.getHeader("Authorization");
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            filterChain.doFilter(request, response);
            return;
        }

        final String jwt = authHeader.substring(7).trim();
        try {
            Claims claims = jwtService.extractAllClaims(jwt);
            if (!jwtService.isAccessToken(claims) || claims.getSubject() == null) {
                reject(response, HttpStatus.UNAUTHORIZED, "Invalid token");
                return;
            }
            // Tokens of a cookie session die with it (sign-out, password change, account disabled...).
            Number sessionId = claims.get(JwtService.SESSION_CLAIM, Number.class);
            if (sessionId != null) {
                if (!sessions.isLive(sessionId.longValue())) {
                    reject(response, HttpStatus.UNAUTHORIZED, "Session ended");
                    return;
                }
                request.setAttribute(JwtService.SESSION_CLAIM, sessionId.longValue());
            }

            if (SecurityContextHolder.getContext().getAuthentication() == null) {
                UserDetails userDetails = userDetailsService.loadUserByUsername(claims.getSubject());

                if (userDetails instanceof User user && (user.getDeletedAt() != null || (user.getRole() == Role.USER && !user.isState()))) {
                    reject(response, HttpStatus.FORBIDDEN, "Account disabled");
                    return;
                }

                var authToken = new UsernamePasswordAuthenticationToken(userDetails, null, userDetails.getAuthorities());
                authToken.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                SecurityContextHolder.getContext().setAuthentication(authToken);
            }
        } catch (ExpiredJwtException ex) {
            reject(response, HttpStatus.UNAUTHORIZED, "Token expired");
            return;
        } catch (JwtException | IllegalArgumentException ex) {
            reject(response, HttpStatus.UNAUTHORIZED, "Invalid token");
            return;
        } catch (UsernameNotFoundException | NoSuchElementException ex) {
            reject(response, HttpStatus.UNAUTHORIZED, "Unknown account");
            return;
        }

        filterChain.doFilter(request, response);
    }

    private void reject(HttpServletResponse response, HttpStatus status, String message) throws IOException {
        SecurityContextHolder.clearContext();
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(objectMapper.writeValueAsString(
                ErrorResponse.builder().message(message).error(status.getReasonPhrase()).build()));
    }
}
