package com.yippilo.studio.api.security;

import jakarta.servlet.DispatcherType;
import com.yippilo.studio.application.identity.port.UserRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.header.HeaderWriter;

/**
 * Web security for the API: database-backed sessions in HttpOnly cookies, cookie-based CSRF for SPA
 * clients, and problem-detail responses for authentication/authorization failures.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfiguration {

  @Bean
  public SecurityFilterChain apiSecurityFilterChain(
      HttpSecurity http, SecurityContextRepository securityContextRepository,
      FirebaseProperties firebaseProperties, UserRepository users) throws Exception {
    CsrfTokenRequestAttributeHandler csrfRequestHandler = new CsrfTokenRequestAttributeHandler();

    http.csrf(csrf ->
            csrf.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                .csrfTokenRequestHandler(csrfRequestHandler)
                .ignoringRequestMatchers("/actuator/**"))
        .headers(headers ->
            headers
                .contentTypeOptions(Customizer.withDefaults())
                .frameOptions(frame -> frame.deny())
                .cacheControl(Customizer.withDefaults())
                .addHeaderWriter(
                    (request, response) -> response.setHeader("Referrer-Policy", "no-referrer"))
                .addHeaderWriter((request, response) ->
                    response.setHeader(
                        "Permissions-Policy", "camera=(), microphone=(), geolocation=()"))
                .addHeaderWriter(apiContentSecurityPolicy()))
        .securityContext(context -> context.securityContextRepository(securityContextRepository))
        .addFilterBefore(
            new FirebaseSessionFilter(firebaseProperties, users),
            org.springframework.security.web.access.intercept.AuthorizationFilter.class)
        .authorizeHttpRequests(authorize ->
            authorize
                .dispatcherTypeMatchers(DispatcherType.ERROR)
                .permitAll()
                .requestMatchers(
                    "/actuator/health/**",
                    "/actuator/info",
                    "/v3/api-docs/**",
                    "/swagger-ui/**",
                    "/swagger-ui.html")
                .permitAll()
                .requestMatchers(
                    HttpMethod.GET,
                    "/api/v1/system/info",
                    "/api/v1/auth/session",
                    "/api/v1/social/*/callback",
                    // Token-gated media relay for publishing platforms (mirrors/Instagram fetch the
                    // video themselves; the signed token is the credential and expires).
                    "/api/v1/public/media/*")
                .permitAll()
                .requestMatchers(
                    HttpMethod.POST,
                    "/api/v1/auth/login",
                    "/api/v1/auth/register",
                    "/api/v1/auth/verify-email",
                    "/api/v1/auth/password-reset/request",
                    "/api/v1/auth/password-reset/confirm")
                .access((authentication, context) ->
                    new org.springframework.security.authorization.AuthorizationDecision(
                        !firebaseProperties.enabled()))
                .requestMatchers(
                    HttpMethod.POST,
                    "/api/v1/auth/logout",
                    "/api/v1/auth/firebase-login")
                .permitAll()
                .anyRequest()
                .authenticated())
        .formLogin(AbstractHttpConfigurer::disable)
        .httpBasic(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .exceptionHandling(exceptions ->
            exceptions
                .authenticationEntryPoint(ProblemSecurityHandlers.authenticationEntryPoint())
                .accessDeniedHandler(ProblemSecurityHandlers.accessDeniedHandler()));
    return http.build();
  }

  @Bean
  public SecurityContextRepository securityContextRepository() {
    return new HttpSessionSecurityContextRepository();
  }

  /**
   * Strict CSP for API responses (documents and API JSON never load resources). The Swagger UI
   * documentation endpoints keep their own policy so the reference page stays usable.
   */
  static HeaderWriter apiContentSecurityPolicy() {
    return (request, response) -> {
      String path = request.getRequestURI() == null ? "" : request.getRequestURI();
      if (path.startsWith("/swagger-ui") || path.startsWith("/v3/api-docs")) {
        return;
      }
      response.setHeader(
          "Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'; base-uri 'none'");
    };
  }

  @Bean
  public PasswordEncoder passwordEncoder() {
    return PasswordEncoderFactories.createDelegatingPasswordEncoder();
  }
}
