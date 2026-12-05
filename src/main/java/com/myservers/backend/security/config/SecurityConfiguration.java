package com.myservers.backend.security.config;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

/**
 * HTTP security rules.
 *
 * <p>Order matters: the first matching rule wins. Rules are grouped as
 * public &rarr; self-service (any signed-in account) &rarr; administration &rarr; customer features.
 * Admin controllers additionally carry {@code @PreAuthorize("hasAuthority('ADMIN')")} so a
 * mistake in a URL pattern cannot expose them.</p>
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfiguration {

  private static final String ADMIN = "ADMIN";
  private static final String USER = "USER";

  private final JwtAuthenticationFilter jwtAuthFilter;
  private final AuthenticationProvider authenticationProvider;

  @Value("${app.cors.allowed-origins:http://localhost:4200,https://e-satstore.com}")
  private List<String> allowedOrigins;

  @Bean
  public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
    http
      // Requests are authenticated with a bearer header. The only cookies are those of /api/v1/auth/session/**,
      // which are SameSite, take JSON only and check the Origin (SessionController): no CSRF token needed.
      .csrf(AbstractHttpConfigurer::disable)
      .cors(cors -> cors.configurationSource(corsConfigurationSource()))
      .authorizeHttpRequests(auth -> auth
        // A long response (the live updates stream) finishes on an async dispatch of a request that was
        // authorized when it started; the bearer token is not read again there.
        .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ASYNC).permitAll()
        // ---- Public -------------------------------------------------------------------------
        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
        .requestMatchers(HttpMethod.POST,
          "/api/v1/auth/login_mfa_user",
          "/api/v1/auth/login_mfa_admin",
          "/api/v1/auth/verify_mfa",
          "/api/v1/auth/password/forgot",
          "/api/v1/auth/password/link",
          "/api/v1/auth/password/set",
          "/api/v1/auth/session/**").permitAll()
        // Images are rendered through <img src>, which cannot send an Authorization header.
        .requestMatchers(HttpMethod.GET,
          "/api/v1/files/basic/open/**",
          "/api/v1/files/basic/applications/icons/**",
          "/api/v1/applications/icons/**").permitAll()
        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
        // Let Spring Boot render the real error status instead of masking every failure as 403.
        .requestMatchers("/error").permitAll()

        // ---- Self-service: any signed-in account ----------------------------------------------
        .requestMatchers("/api/v1/auth/**").authenticated()
        .requestMatchers(HttpMethod.GET,
          "/api/v1/users/basic/get_user_details",
          "/api/v1/users/basic/get_user_server_discounts",
          "/api/v1/users/balances/my-balance",
          "/api/v1/applications/active",
          "/api/v1/applications/available").hasAnyAuthority(USER, ADMIN)
        .requestMatchers(HttpMethod.POST,
          "/api/v1/users/basic/changeUserPassword",
          "/api/v1/applications/*/download",
          "/api/v1/applications/*/downloads").hasAnyAuthority(USER, ADMIN)
        .requestMatchers("/api/v1/notifications/user/**").hasAnyAuthority(USER, ADMIN)
        // API v2: the signed-in account (profile, access, notifications).
        .requestMatchers("/api/v1/me", "/api/v1/me/**").hasAnyAuthority(USER, ADMIN)

        // ---- Administration -------------------------------------------------------------------
        .requestMatchers(
          "/api/v1/servers/admin/**",
          "/api/v1/shop/admin/**",
          "/api/v1/catalog/admin/**",
          "/api/v1/statistics/**",
          "/api/v1/notifications/admin/**",
          "/api/v1/applications/**",
          "/api/v1/users/**",
          "/api/v1/user-group-assignments/**",
          "/api/v1/balance-history/**",
          "/api/v1/files/**",
          "/api/v1/demo/**",
          "/actuator/**").hasAuthority(ADMIN)

        // ---- Customer features ----------------------------------------------------------------
        .requestMatchers(
          "/api/v1/servers/basic/**",
          "/api/v1/servers/categories/**",
          "/api/v1/shop/**").hasAnyAuthority(USER, ADMIN)

        .anyRequest().authenticated()
      )
      .sessionManagement(sess -> sess.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
      .authenticationProvider(authenticationProvider)
      .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
      .headers(headers -> headers
        .frameOptions(HeadersConfigurer.FrameOptionsConfig::deny)
        .contentTypeOptions(contentTypeOptions -> {})
        .httpStrictTransportSecurity(hstsConfig -> hstsConfig
          .maxAgeInSeconds(31536000)
          .includeSubDomains(true))
      );

    return http.build();
  }

  @Bean
  public CorsConfigurationSource corsConfigurationSource() {
    CorsConfiguration configuration = new CorsConfiguration();
    configuration.setAllowedOrigins(allowedOrigins.stream().map(String::trim).filter(o -> !o.isEmpty()).toList());
    configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
    configuration.setAllowedHeaders(List.of("authorization", "content-type", "x-auth-token", "x-access-token",
      "cache-control", "pragma", "expires", "x-xsrf-token", "accept-language"));
    configuration.setExposedHeaders(List.of("content-disposition"));
    configuration.setAllowCredentials(false);
    configuration.setMaxAge(3600L);
    // The session endpoints are the only ones that use cookies: only they accept credentials.
    CorsConfiguration sessions = new CorsConfiguration(configuration);
    sessions.setAllowCredentials(true);
    UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/api/v1/auth/session/**", sessions);
    source.registerCorsConfiguration("/**", configuration);
    return source;
  }
}
