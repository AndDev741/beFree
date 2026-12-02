package org.beFree.oauth;

import io.vertx.core.http.HttpServerRequest;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The origin the outside world reaches beFree on, for the URLs written into
 * the OAuth documents. A client compares those with the address it was given,
 * so they have to be the public ones, and the backend only ever sees the
 * inside of the proxy chain.
 *
 * befree.public-url settles it when set. Otherwise it is read off the
 * request: the Host header, which every proxy in front passes on, and the
 * scheme the first proxy saw, which arrives as X-Forwarded-Proto.
 */
@ApplicationScoped
public class PublicUrl {

    /** A host and an optional port, nothing that could break out of a header or a JSON string. */
    private static final Pattern HOST = Pattern.compile("[A-Za-z0-9.\\-]+(:[0-9]{1,5})?|\\[[0-9A-Fa-f:.]+](:[0-9]{1,5})?");

    @ConfigProperty(name = "befree.public-url")
    Optional<String> configured;

    public String of(HttpServerRequest request) {
        Optional<String> fixed = configured.map(String::trim).filter(s -> !s.isEmpty());
        if (fixed.isPresent()) {
            return stripSlash(fixed.get());
        }
        String scheme = request.scheme() == null ? "http" : request.scheme();
        String forwarded = request.getHeader("X-Forwarded-Proto");
        if (forwarded != null) {
            String first = forwarded.split(",")[0].trim().toLowerCase();
            if (first.equals("https") || first.equals("http")) {
                scheme = first;
            }
        }
        String host = request.getHeader("Host");
        if (host == null || !HOST.matcher(host).matches()) {
            host = "localhost";
        }
        return scheme + "://" + host;
    }

    private static String stripSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
