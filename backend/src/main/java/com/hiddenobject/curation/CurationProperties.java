package com.hiddenobject.curation;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.ZoneId;

/** @param traceUrl with {@code {traceId}} in it. Empty: no link */
@ConfigurationProperties(prefix = "curation")
public record CurationProperties(Admin admin, Daily daily, String draftsBucket, String bundlesBucket, String traceUrl) {

    /** Without a username and a bcrypt password hash, nobody can log in. After a change of rpId, old passkeys stop working. */
    public record Admin(String username, String passwordHash, String rpId, String origin) {}

    /** @param style empty: a random one for each level */
    public record Daily(boolean enabled, ZoneId zone, int leadDays, int difficulty, String style, int levelsPerRun) {}
}
