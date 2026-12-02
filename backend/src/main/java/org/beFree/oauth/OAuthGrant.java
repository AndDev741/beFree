package org.beFree.oauth;

import io.quarkus.hibernate.orm.panache.PanacheEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * The owner's yes to one app: the row behind "connected apps". Its tokens come
 * and go every hour; the grant stays until the owner disconnects the app or
 * the app stops coming back.
 */
@Entity
@Table(name = "oauth_grants")
public class OAuthGrant extends PanacheEntity {

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "client_id")
    public OAuthClient client;

    /** Whose data the app acts on. */
    @Column(nullable = false, length = 64)
    public String owner;

    /** False when the owner allowed looking only. */
    @Column(name = "write_access", nullable = false)
    public boolean writeAccess;

    @Column(name = "created_at", nullable = false)
    public Instant createdAt;

    @Column(name = "last_used_at")
    public Instant lastUsedAt;
}
