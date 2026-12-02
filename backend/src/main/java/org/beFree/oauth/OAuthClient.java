package org.beFree.oauth;

import io.quarkus.hibernate.orm.panache.PanacheEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * An app that registered itself to ask for access (RFC 7591). Registering
 * proves nothing and grants nothing: it only records where the app may be
 * sent back to, so that the owner's yes can never be redirected elsewhere.
 */
@Entity
@Table(name = "oauth_clients")
public class OAuthClient extends PanacheEntity {

    @Column(name = "client_id", nullable = false, unique = true, length = 64)
    public String clientId;

    /** What the app calls itself. Shown to the owner, never trusted. */
    @Column(nullable = false)
    public String name;

    /** One per line. */
    @Column(name = "redirect_uris", nullable = false, columnDefinition = "text")
    public String redirectUris;

    @Column(name = "created_at", nullable = false)
    public Instant createdAt;

    public List<String> redirects() {
        return redirectUris.lines().toList();
    }

    public static Optional<OAuthClient> byClientId(String clientId) {
        return clientId == null ? Optional.empty() : find("clientId", clientId).firstResultOptional();
    }
}
