package com.retailos.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("retailos.auth")
public record AuthSettings(String jwtSecret, boolean secureCookie, String bootstrapPassword) {}
