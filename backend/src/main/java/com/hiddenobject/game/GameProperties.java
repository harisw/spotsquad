package com.hiddenobject.game;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.ZoneId;
import java.util.List;

@ConfigurationProperties(prefix = "game")
public record GameProperties(List<String> allowedOrigins, String defaultLocale, Daily daily) {

    /** @param zone whose midnight starts a new day, and with it a new daily puzzle */
    public record Daily(ZoneId zone) {}
}
