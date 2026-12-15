package com.hiddenobject.curation;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "curation")
public record CurationProperties(Admin admin) {

    /**
     * @param username     empty, like {@code passwordHash}: then nobody can log in
     * @param passwordHash bcrypt
     * @param rpId         the domain that passkeys belong to. After a change, the old ones no longer work
     * @param origin       where the browser opens the admin pages
     */
    public record Admin(String username, String passwordHash, String rpId, String origin) {}
}
