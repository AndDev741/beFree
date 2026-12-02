package org.beFree.oauth;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The authorization server behind the MCP endpoint: OAuth 2.1 for public
 * clients, which is what Claude, ChatGPT and coding agents speak.
 *
 * An app registers itself, sends the owner to the consent screen, gets a
 * one-time code back and trades it, with its PKCE verifier, for an access
 * token that lasts an hour and a refresh token that renews it. There are no
 * client secrets: PKCE and an exact redirect address are what tie a code to
 * the app that asked for it.
 *
 * Only hashes are stored. Every refresh hands out a new refresh token and
 * retires the old one, so a stolen copy stops working the first time either
 * side uses theirs, and using a retired one ends the connection.
 */
@ApplicationScoped
public class OAuthService {

    private static final Logger LOG = Logger.getLogger(OAuthService.class);

    /** Long enough for a browser redirect and one token call. */
    static final Duration CODE_TTL = Duration.ofMinutes(2);

    /**
     * How long a traded-in refresh token keeps working. A lost response or two
     * refreshes racing each other would otherwise cut a healthy connection.
     */
    static final Duration REFRESH_GRACE = Duration.ofSeconds(60);

    /** Retired refresh tokens are kept this long so that reuse can still be told from a typo. */
    private static final Duration RETIRED_KEPT = Duration.ofDays(30);

    /** Registration is open to anyone, so the table has a ceiling and unused rows a short life. */
    static final int MAX_CLIENTS = 200;
    private static final Duration UNUSED_CLIENT_TTL = Duration.ofDays(1);

    /** "Last used" is for the owner's eyes; once a minute is plenty and saves a write per call. */
    private static final Duration LAST_USED_STEP = Duration.ofMinutes(1);

    private static final Pattern PKCE_VALUE = Pattern.compile("[A-Za-z0-9\\-._~]{43,128}");
    private static final int MAX_REDIRECTS = 10;
    private static final int MAX_URI_LENGTH = 2000;
    private static final int MAX_NAME_LENGTH = 80;

    @ConfigProperty(name = "befree.oauth.access-token-ttl", defaultValue = "PT1H")
    Duration accessTtl;

    @ConfigProperty(name = "befree.oauth.refresh-token-ttl", defaultValue = "P90D")
    Duration refreshTtl;

    /**
     * Where a code may be sent besides this machine. An app outside this list
     * cannot even register, so nobody can be walked through a consent screen
     * that ends at a stranger's server.
     */
    @ConfigProperty(name = "befree.oauth.allowed-redirect-uris")
    List<String> allowedRedirects;

    private final SecureRandom random = new SecureRandom();

    /** What an authorization request carries, under the names RFC 6749 gives them. */
    public record Authorization(String clientId, String redirectUri, String responseType,
                                String codeChallenge, String codeChallengeMethod, String state) {
    }

    /** Whose data an access token opens, and whether it may change it. */
    public record Access(String owner, boolean write) {
    }

    // --- registration ---------------------------------------------------

    @Transactional
    public OAuthDto.Registered register(OAuthDto.Registration request) {
        if (request == null || request.redirectUris() == null || request.redirectUris().isEmpty()) {
            throw OAuthError.invalidRedirect("redirect_uris is required");
        }
        if (request.redirectUris().size() > MAX_REDIRECTS) {
            throw OAuthError.invalidRedirect("at most " + MAX_REDIRECTS + " redirect_uris");
        }
        for (String uri : request.redirectUris()) {
            if (!allowed(uri)) {
                throw OAuthError.invalidRedirect("this server does not send codes to that redirect_uri");
            }
        }
        makeRoom();

        OAuthClient client = new OAuthClient();
        client.clientId = "client_" + secret();
        client.name = name(request.clientName());
        client.redirectUris = String.join("\n", request.redirectUris());
        client.createdAt = Instant.now();
        client.persist();
        LOG.infof("OAuth client registered: %s", client.name);
        return new OAuthDto.Registered(client.clientId, client.name, client.redirects(),
                List.of("authorization_code", "refresh_token"), List.of("code"), "none",
                client.createdAt.getEpochSecond());
    }

    private boolean allowed(String uri) {
        if (uri == null || uri.length() > MAX_URI_LENGTH) {
            return false;
        }
        return allowedRedirects.contains(uri) || loopback(uri) != null;
    }

    /**
     * A redirect to a program on this machine, reduced to what must match:
     * host, path and query. The port is left out, because such a program
     * listens on whichever port was free that time (RFC 8252, section 7.3).
     * Null when the address is not a loopback one.
     */
    static String loopback(String uri) {
        try {
            URI parsed = new URI(uri);
            String host = parsed.getHost();
            if (!"http".equals(parsed.getScheme()) || host == null
                    || parsed.getRawFragment() != null || parsed.getRawUserInfo() != null) {
                return null;
            }
            if (!host.equals("localhost") && !host.equals("127.0.0.1") && !host.equals("[::1]")) {
                return null;
            }
            return host + " " + parsed.getRawPath() + " " + parsed.getRawQuery();
        } catch (URISyntaxException e) {
            return null;
        }
    }

    static boolean sameRedirect(String registered, String requested) {
        if (registered.equals(requested)) {
            return true;
        }
        String local = loopback(registered);
        return local != null && local.equals(loopback(requested));
    }

    private static String name(String given) {
        String clean = given == null ? "" : given.replaceAll("\\p{Cntrl}", " ").trim();
        if (clean.isEmpty()) {
            return "App sem nome";
        }
        return clean.length() > MAX_NAME_LENGTH ? clean.substring(0, MAX_NAME_LENGTH) : clean;
    }

    /**
     * Drops registrations nobody approved, then makes sure a flood of them
     * can only push out its own kind: an app the owner connected is never
     * evicted.
     */
    private void makeRoom() {
        OAuthClient.delete("createdAt < ?1 and id not in (select g.client.id from OAuthGrant g)",
                Instant.now().minus(UNUSED_CLIENT_TTL));
        long over = OAuthClient.count() - MAX_CLIENTS + 1;
        if (over > 0) {
            OAuthClient.<OAuthClient>find("id not in (select g.client.id from OAuthGrant g) order by createdAt, id")
                    .page(0, (int) over).list()
                    .forEach(OAuthClient::delete);
        }
    }

    // --- consent --------------------------------------------------------

    /** Who is asking and where the answer would go, once the request is known to be sound. */
    @Transactional
    public OAuthDto.Consent consent(Authorization request) {
        OAuthClient client = check(request);
        URI to = URI.create(request.redirectUri());
        String host = to.getPort() < 0 ? to.getHost() : to.getHost() + ":" + to.getPort();
        return new OAuthDto.Consent(client.name, host, loopback(request.redirectUri()) != null);
    }

    /** The owner said yes. Returns where to send the browser, code attached. */
    @Transactional
    public String approve(String owner, Authorization request, boolean write) {
        OAuthClient client = check(request);
        OAuthGrant grant = new OAuthGrant();
        grant.client = client;
        grant.owner = owner;
        grant.writeAccess = write;
        grant.createdAt = Instant.now();
        grant.persist();
        String code = issue(grant, OAuthToken.Kind.CODE, CODE_TTL, request.codeChallenge(), request.redirectUri());
        LOG.infof("%s allowed %s to %s beFree", owner, client.name, write ? "read and change" : "read");
        return redirect(request.redirectUri(), "code", code, request.state());
    }

    /** The owner said no. The app is told so, at the same address. */
    @Transactional
    public String deny(Authorization request) {
        check(request);
        return redirect(request.redirectUri(), "error", "access_denied", request.state());
    }

    /**
     * Everything that must hold before the owner is asked anything. A request
     * that fails here is shown to the owner as an error and goes nowhere: the
     * redirect address is exactly the part that cannot be trusted yet.
     */
    private OAuthClient check(Authorization request) {
        OAuthClient client = OAuthClient.byClientId(request.clientId())
                .orElseThrow(() -> OAuthError.invalidClient("this app is not registered here"));
        String redirect = request.redirectUri();
        if (redirect == null || client.redirects().stream().noneMatch(r -> sameRedirect(r, redirect))) {
            throw OAuthError.invalidRedirect("redirect_uri is not the one this app registered");
        }
        if (!"code".equals(request.responseType())) {
            throw OAuthError.invalidRequest("response_type must be code");
        }
        if (!"S256".equals(request.codeChallengeMethod())) {
            throw OAuthError.invalidRequest("code_challenge_method must be S256");
        }
        if (request.codeChallenge() == null || !PKCE_VALUE.matcher(request.codeChallenge()).matches()) {
            throw OAuthError.invalidRequest("code_challenge is required");
        }
        return client;
    }

    static String redirect(String uri, String key, String value, String state) {
        StringBuilder out = new StringBuilder(uri)
                .append(uri.contains("?") ? '&' : '?')
                .append(key).append('=').append(URLEncoder.encode(value, StandardCharsets.UTF_8));
        if (state != null && !state.isEmpty()) {
            out.append("&state=").append(URLEncoder.encode(state, StandardCharsets.UTF_8));
        }
        return out.toString();
    }

    // --- tokens ---------------------------------------------------------

    /**
     * Trades the one-time code for tokens. The code is spent the moment it is
     * presented, right or wrong, so a failed guess at the verifier cannot be
     * followed by a second one; that is why an error here does not roll back.
     */
    @Transactional(dontRollbackOn = OAuthError.class)
    public OAuthDto.Tokens exchange(String code, String clientId, String redirectUri, String verifier) {
        if (blank(code) || blank(verifier)) {
            throw OAuthError.invalidRequest("code and code_verifier are required");
        }
        OAuthToken found = OAuthToken.byHash(OAuthToken.Kind.CODE, hash(code))
                .orElseThrow(() -> OAuthError.invalidGrant("unknown or already used code"));
        OAuthGrant grant = found.grant;
        found.delete();

        if (!found.expiresAt.isAfter(Instant.now())) {
            throw OAuthError.invalidGrant("the code expired");
        }
        if (!grant.client.clientId.equals(clientId)) {
            throw OAuthError.invalidGrant("the code was issued to another client");
        }
        // OAuth 2.1 no longer asks for it here; when it is sent it still has to be the same one
        if (redirectUri != null && !redirectUri.equals(found.redirectUri)) {
            throw OAuthError.invalidGrant("redirect_uri is not the one the code was sent to");
        }
        if (!PKCE_VALUE.matcher(verifier).matches()
                || !MessageDigest.isEqual(ascii(challenge(verifier)), ascii(found.codeChallenge))) {
            throw OAuthError.invalidGrant("code_verifier does not match");
        }

        // The same app signing in again replaces its earlier sign-in instead of piling up beside it
        OAuthGrant.<OAuthGrant>list("client = ?1 and owner = ?2 and id <> ?3", grant.client, grant.owner, grant.id)
                .forEach(this::drop);
        return sweepAfter(tokens(grant));
    }

    /**
     * Renews a connection. The refresh token presented is retired and a new
     * one issued with the new access token. A retired token turning up after
     * its grace means a second party holds a copy, and since there is no
     * telling which of the two is the owner's app, the connection ends.
     */
    @Transactional(dontRollbackOn = OAuthError.class)
    public OAuthDto.Tokens refresh(String refreshToken, String clientId) {
        if (blank(refreshToken)) {
            throw OAuthError.invalidRequest("refresh_token is required");
        }
        OAuthToken found = OAuthToken.byHash(OAuthToken.Kind.REFRESH, hash(refreshToken))
                .orElseThrow(() -> OAuthError.invalidGrant("unknown refresh token"));
        OAuthGrant grant = found.grant;
        if (clientId != null && !grant.client.clientId.equals(clientId)) {
            throw OAuthError.invalidGrant("the refresh token was issued to another client");
        }
        Instant now = Instant.now();
        if (!found.expiresAt.isAfter(now)) {
            if (found.superseded) {
                LOG.warnf("A retired refresh token for %s was presented again; ending that connection", grant.client.name);
            }
            drop(grant);
            throw OAuthError.invalidGrant("the refresh token is no longer valid; sign in again");
        }
        if (!found.superseded) {
            found.superseded = true;
            Instant graceEnds = now.plus(REFRESH_GRACE);
            if (found.expiresAt.isAfter(graceEnds)) {
                found.expiresAt = graceEnds;
            }
        }
        return sweepAfter(tokens(grant));
    }

    /** RFC 7009. Handing back either token ends the whole connection; an unknown token is not an error. */
    @Transactional
    public void revoke(String token) {
        if (blank(token)) {
            return;
        }
        OAuthToken.<OAuthToken>find("tokenHash = ?1 and kind <> ?2", hash(token), OAuthToken.Kind.CODE)
                .firstResultOptional()
                .ifPresent(t -> drop(t.grant));
    }

    /** Who an access token speaks for, or nothing when it is unknown or past its hour. */
    @Transactional
    public Optional<Access> authenticate(String accessToken) {
        if (blank(accessToken) || accessToken.length() > 200) {
            return Optional.empty();
        }
        Instant now = Instant.now();
        return OAuthToken.byHash(OAuthToken.Kind.ACCESS, hash(accessToken))
                .filter(t -> t.expiresAt.isAfter(now))
                .map(t -> {
                    OAuthGrant grant = t.grant;
                    if (grant.lastUsedAt == null || grant.lastUsedAt.isBefore(now.minus(LAST_USED_STEP))) {
                        grant.lastUsedAt = now;
                    }
                    return new Access(grant.owner, grant.writeAccess);
                });
    }

    // --- connected apps -------------------------------------------------

    /** Apps that can still get in: the ones holding a token that has not run out. */
    @Transactional
    public List<OAuthDto.Connection> connections(String owner) {
        return OAuthGrant.<OAuthGrant>list(
                        "owner = ?1 and id in (select t.grant.id from OAuthToken t where t.kind <> ?2 and t.expiresAt > ?3) "
                                + "order by createdAt desc, id desc",
                        owner, OAuthToken.Kind.CODE, Instant.now())
                .stream()
                .map(g -> new OAuthDto.Connection(g.id, g.client.name, g.writeAccess, g.createdAt, g.lastUsedAt))
                .toList();
    }

    @Transactional
    public boolean disconnect(String owner, long grantId) {
        OAuthGrant grant = OAuthGrant.findById(grantId);
        if (grant == null || !grant.owner.equals(owner)) {
            return false;
        }
        LOG.infof("%s disconnected %s", owner, grant.client.name);
        drop(grant);
        return true;
    }

    // --- internals ------------------------------------------------------

    private OAuthDto.Tokens tokens(OAuthGrant grant) {
        String access = issue(grant, OAuthToken.Kind.ACCESS, accessTtl, null, null);
        String refresh = issue(grant, OAuthToken.Kind.REFRESH, refreshTtl, null, null);
        return new OAuthDto.Tokens(access, "Bearer", accessTtl.toSeconds(), refresh,
                grant.writeAccess ? "read write" : "read");
    }

    private String issue(OAuthGrant grant, OAuthToken.Kind kind, Duration ttl, String challenge, String redirectUri) {
        String value = switch (kind) {
            case CODE -> "bfc_";
            case ACCESS -> "bfa_";
            case REFRESH -> "bfr_";
        } + secret();
        OAuthToken token = new OAuthToken();
        token.grant = grant;
        token.kind = kind;
        token.tokenHash = hash(value);
        token.expiresAt = Instant.now().plus(ttl);
        token.superseded = false;
        token.codeChallenge = challenge;
        token.redirectUri = redirectUri;
        token.persist();
        return value;
    }

    /**
     * Token by token, not in one bulk delete: the token that led here is
     * loaded in this session, and a loaded row still pointing at a deleted
     * grant fails the flush.
     */
    private void drop(OAuthGrant grant) {
        OAuthToken.<OAuthToken>list("grant", grant).forEach(OAuthToken::delete);
        grant.delete();
    }

    /**
     * Sweeps what has run out, once the new tokens exist. A grant with no live
     * token left is a code nobody redeemed or an app that stopped coming back,
     * and its retired tokens go with it through the foreign key. Run before
     * the new tokens were written, it would take the grant being renewed for
     * one of those: its code is spent and nothing else points at it yet.
     */
    private OAuthDto.Tokens sweepAfter(OAuthDto.Tokens issued) {
        Instant now = Instant.now();
        OAuthToken.delete("expiresAt < ?1 and (superseded = false or expiresAt < ?2)", now, now.minus(RETIRED_KEPT));
        OAuthGrant.delete("id not in (select t.grant.id from OAuthToken t where t.expiresAt > ?1)", now);
        return issued;
    }

    /** 256 random bits, URL-safe. */
    private String secret() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String hash(String value) {
        return HexFormat.of().formatHex(sha256(value));
    }

    /** PKCE S256: the challenge an app sends first is the hash of the verifier it sends last. */
    static String challenge(String verifier) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(sha256(verifier));
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] ascii(String value) {
        return value.getBytes(StandardCharsets.US_ASCII);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
