package com.hiddenobject.game;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "game")
public record GameProperties(List<String> allowedOrigins, String defaultLocale) {}
