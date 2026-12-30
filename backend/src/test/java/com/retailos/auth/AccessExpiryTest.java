package com.retailos.auth;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;

import static org.junit.jupiter.api.Assertions.*;

class AccessExpiryTest {
    @Test
    void enforcesExactExpiryAndRejectsTokensWithoutAnExpiry() {
        var configuration = new AuthConfiguration();
        var key = new SecretKeySpec(new byte[32], "HmacSHA256");
        Instant now = Instant.now();
        var decoder = configuration.jwtDecoder(key, Clock.fixed(now, ZoneOffset.UTC));
        var encoder = configuration.jwtEncoder(key);
        String active = encode(encoder, now, now.plusSeconds(60));
        assertEquals("123", decoder.decode(active).getSubject());
        assertThrows(JwtValidationException.class, () -> decoder.decode(encode(encoder, now, now.minusSeconds(1))));
        assertThrows(JwtValidationException.class, () -> decoder.decode(encode(encoder, now, null)));
    }

    private String encode(JwtEncoder encoder, Instant now, Instant expiry) {
        var claims = JwtClaimsSet.builder().issuer(AuthConfiguration.ISSUER).subject("123").issuedAt(now.minusSeconds(30));
        if (expiry != null) claims.expiresAt(expiry);
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims.build()))
            .getTokenValue();
    }
}
