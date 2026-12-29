package com.aimtofit.atf;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Set;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.web.util.WebUtils;

@Configuration
class SecurityConfiguration {
    static final String ISSUER = "https://aimtofit-service.com";
    static final String COOKIE = "__Host-atf_token";

    private static final Set<String> PUBLIC_PATHS = Set.of(
            "/actuator/health", "/api/test", "/api/auth/csrf", "/api/auth/register", "/api/auth/login", "/api/auth/logout");

    @Bean
    BCryptPasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    SecretKey jwtKey(@Value("${ATF_JWT_SECRET:}") String value, Environment environment) {
        byte[] bytes;
        if (value.isBlank() && !environment.acceptsProfiles(Profiles.of("oci"))) {
            bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
        } else {
            bytes = Base64.getDecoder().decode(value);
        }
        if (bytes.length < 32) {
            throw new IllegalArgumentException("ATF_JWT_SECRET must contain at least 32 random bytes");
        }
        return new SecretKeySpec(bytes, "HmacSHA256");
    }

    @Bean
    JwtEncoder jwtEncoder(SecretKey key) {
        return NimbusJwtEncoder.withSecretKey(key).build();
    }

    @Bean
    JwtDecoder jwtDecoder(SecretKey key) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key).build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(ISSUER));
        return decoder;
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http) throws Exception {
        CookieCsrfTokenRepository csrf = new CookieCsrfTokenRepository();
        csrf.setCookieName("__Host-atf_csrf");
        csrf.setCookiePath("/");
        csrf.setCookieCustomizer(cookie -> cookie.secure(true).sameSite("Lax"));
        return http
                .sessionManagement(config -> config.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .logout(config -> config.disable())
                .csrf(config -> config.csrfTokenRepository(csrf))
                .authorizeHttpRequests(config -> config
                        .requestMatchers(PUBLIC_PATHS.toArray(String[]::new)).permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(config -> config
                        .bearerTokenResolver(request -> {
                            if (PUBLIC_PATHS.contains(request.getServletPath())) {
                                return null;
                            }
                            var cookie = WebUtils.getCookie(request, COOKIE);
                            return cookie == null ? null : cookie.getValue();
                        })
                        .jwt(jwt -> {}))
                .build();
    }
}
