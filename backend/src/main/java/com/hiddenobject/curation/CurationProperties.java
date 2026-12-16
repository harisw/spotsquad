package com.hiddenobject.curation;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.ZoneId;

/**
 * @param draftsBucket  where the pipeline leaves its levels
 * @param bundlesBucket where approved bundles are kept: the import job reads them
 * @param traceUrl      a link to a trace, with {@code {traceId}} in it. Empty: no link
 */
@ConfigurationProperties(prefix = "curation")
public record CurationProperties(Admin admin, Daily daily, String draftsBucket, String bundlesBucket, String traceUrl) {

    /**
     * @param username     empty, like {@code passwordHash}: then nobody can log in
     * @param passwordHash bcrypt
     * @param rpId         the domain that passkeys belong to. After a change, the old ones no longer work
     * @param origin       where the browser opens the admin pages
     */
    public record Admin(String username, String passwordHash, String rpId, String origin) {}

    /**
     * @param enabled      whether runs for the coming days start by themselves
     * @param zone         whose midnight starts a new day: the game's
     * @param leadDays     how many days ahead there should be something to review
     * @param style        one of the pipeline's styles. Empty: a random one for each level
     * @param levelsPerRun how many levels to pick the day's puzzle from
     */
    public record Daily(boolean enabled, ZoneId zone, int leadDays, int difficulty, String style, int levelsPerRun) {}
}
