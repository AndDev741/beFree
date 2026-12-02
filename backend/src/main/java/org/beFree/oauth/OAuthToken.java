package org.beFree.oauth;

import io.quarkus.hibernate.orm.panache.PanacheEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Optional;

/**
 * A secret handed to an app: the one-time code, an access token or a refresh
 * token. Only the SHA-256 is stored. The secrets are 256 random bits, so a
 * plain hash is enough and a lookup stays one indexed read.
 */
@Entity
@Table(name = "oauth_tokens")
public class OAuthToken extends PanacheEntity {

    public enum Kind {
        CODE, ACCESS, REFRESH
    }

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "grant_id")
    public OAuthGrant grant;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    public Kind kind;

    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    public String tokenHash;

    @Column(name = "expires_at", nullable = false)
    public Instant expiresAt;

    /** A refresh token already traded for a newer one. */
    @Column(nullable = false)
    public boolean superseded;

    /** Codes only: the PKCE challenge the app must answer to redeem it. */
    @Column(name = "code_challenge", length = 128)
    public String codeChallenge;

    /** Codes only: where the code was sent, which the app must repeat. */
    @Column(name = "redirect_uri", columnDefinition = "text")
    public String redirectUri;

    public static Optional<OAuthToken> byHash(Kind kind, String hash) {
        return find("kind = ?1 and tokenHash = ?2", kind, hash).firstResultOptional();
    }
}
