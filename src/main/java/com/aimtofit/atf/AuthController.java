package com.aimtofit.atf;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/auth")
class AuthController {
    private static final Duration TOKEN_LIFETIME = Duration.ofMinutes(15);

    private final JdbcClient jdbc;
    private final BCryptPasswordEncoder passwords;
    private final JwtEncoder tokens;
    private final boolean registrationEnabled;
    private final String dummyHash;

    AuthController(JdbcClient jdbc, BCryptPasswordEncoder passwords, JwtEncoder tokens,
                   @Value("${ATF_REGISTRATION_ENABLED:false}") boolean registrationEnabled) {
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.tokens = tokens;
        this.registrationEnabled = registrationEnabled;
        dummyHash = passwords.encode(UUID.randomUUID().toString());
    }

    @GetMapping("/csrf")
    ResponseEntity<Map<String, String>> csrf(CsrfToken token) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(Map.of("header", token.getHeaderName(), "token", token.getToken()));
    }

    @PostMapping("/register")
    ResponseEntity<Void> register(@Valid @RequestBody Credentials credentials) {
        if (!registrationEnabled) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        validatePassword(credentials.password());
        if (credentials.password().length() < 12) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        int rows = jdbc.sql("""
                INSERT INTO atf_service.account (email, password_hash) VALUES (:email, :password)
                ON CONFLICT (email) DO NOTHING
                """)
                .param("email", credentials.normalizedEmail())
                .param("password", passwords.encode(credentials.password()))
                .update();
        if (rows == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        return ResponseEntity.status(HttpStatus.CREATED).build();
    }

    @PostMapping("/login")
    ResponseEntity<Void> login(@Valid @RequestBody Credentials credentials) {
        validatePassword(credentials.password());
        String email = credentials.normalizedEmail();
        var hash = jdbc.sql("SELECT password_hash FROM atf_service.account WHERE email = :email")
                .param("email", email).query(String.class).optional();
        if (!passwords.matches(credentials.password(), hash.orElse(dummyHash)) || hash.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer(SecurityConfiguration.ISSUER)
                .subject(email).issuedAt(now).expiresAt(now.plus(TOKEN_LIFETIME)).build();
        String token = tokens.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),
                claims)).getTokenValue();
        return cookieResponse(token, TOKEN_LIFETIME);
    }

    @GetMapping("/me")
    ResponseEntity<Map<String, String>> me(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(Map.of("email", jwt.getSubject()));
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout() {
        return cookieResponse("", Duration.ZERO);
    }

    private static ResponseEntity<Void> cookieResponse(String token, Duration duration) {
        ResponseCookie cookie = ResponseCookie.from(SecurityConfiguration.COOKIE, token)
                .secure(true).httpOnly(true).sameSite("Lax").path("/").maxAge(duration).build();
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie.toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }

    private static void validatePassword(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

    record Credentials(@NotBlank @Email @Size(max = 254) String email, @NotBlank String password) {
        String normalizedEmail() {
            return email.strip().toLowerCase(Locale.ROOT);
        }

        @Override
        public String toString() {
            return "Credentials[redacted]";
        }
    }
}
