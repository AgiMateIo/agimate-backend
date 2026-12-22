package ru.agimate.userapi.config;

import jakarta.annotation.Nullable;
import jakarta.annotation.PostConstruct;
import jakarta.servlet.http.HttpServletRequest;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

@ConfigurationProperties(prefix = "app.oauth")
@Getter
@Setter
public class OAuthProperties {

    private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "::1");

    /** The desktop listener's state, validated by its shape only — the value itself stays the client's. */
    private static final Pattern LOOPBACK_STATE_QUERY = Pattern.compile("^state=[A-Za-z0-9._~-]{16,128}$");

    private static final Pattern LOOPBACK_PATH = Pattern.compile("^/[A-Za-z0-9._~/-]*$");

    private boolean cookieSecure;
    private String cookieDomain;
    private String frontendRedirectUrl;
    private List<String> allowedRedirectUrls = List.of();

    /**
     * Where an installed application may be sent back to — App Links, Universal Links, or a custom
     * scheme. Deliberately a second list rather than more entries in the first: the web branch
     * derives a cookie domain from its addresses, and there is no such thing for {@code agimate://}.
     */
    private List<String> nativeRedirectUrls = List.of();

    /**
     * Paths of the desktop loopback listener (RFC 8252). The app listens on 127.0.0.1 at an ephemeral
     * port, so only the path is configured here; the port and {@code ?state=...} are checked on every
     * redirect instead of being listed as addresses.
     */
    private List<String> loopbackRedirectPaths = List.of();

    public record ResolvedDomain(String cookieDomain, boolean cookieSecure, String frontendRedirectUrl) {}

    /**
     * Fails the startup rather than the login: an address in the wrong list produces a cookie
     * scoped to a domain that does not exist, and the only symptom is that signing in stops working
     * on one of the two clients.
     */
    @PostConstruct
    void validateRedirectLists() {
        for (String url : allowedRedirectUrls) {
            URI uri = URI.create(url);
            String scheme = uri.getScheme();
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                throw new IllegalStateException(
                        "app.oauth.allowed-redirect-urls is the web list and takes http(s) addresses only; "
                                + url + " belongs in app.oauth.native-redirect-urls");
            }
            // Every login reads this list to find the installation it arrived at, and the cookie
            // domain comes out of the host — an address without one fails the login, not the boot.
            if (uri.getHost() == null) {
                throw new IllegalStateException(
                        "app.oauth.allowed-redirect-urls: " + url + " has no host to take a cookie domain from");
            }
            if (isLoopbackHost(uri)) {
                throw new IllegalStateException(
                        "app.oauth.allowed-redirect-urls is the web list and takes no loopback address; "
                                + url + " belongs in app.oauth.loopback-redirect-paths");
            }
        }
        for (String url : nativeRedirectUrls) {
            if (allowedRedirectUrls.contains(url)) {
                throw new IllegalStateException(
                        "app.oauth redirect " + url + " is listed as both web and native");
            }
            URI uri = URI.create(url);
            if (isHttp(uri) && isLoopbackHost(uri)) {
                throw new IllegalStateException(
                        "app.oauth.native-redirect-urls holds exact addresses only; loopback " + url
                                + " belongs in app.oauth.loopback-redirect-paths");
            }
        }
        for (String path : loopbackRedirectPaths) {
            if (path == null || !LOOPBACK_PATH.matcher(path).matches()) {
                throw new IllegalStateException(
                        "app.oauth.loopback-redirect-paths takes paths like /callback, got: " + path);
            }
        }
    }

    /**
     * Where the browser branch of a login ends up. Three sources in order: {@code redirect_to} when
     * it is on the list, then the installation the callback itself arrived at, and only then the
     * fixed default — that one holds a single installation's address, so every other installation
     * used to send its people to somebody else's frontend.
     *
     * @param redirectToUrl what the client asked for, or null; honoured only on an exact match
     */
    public ResolvedDomain resolveFromRedirectUrl(@Nullable String redirectToUrl, HttpServletRequest request) {
        if (redirectToUrl != null && allowedRedirectUrls.contains(redirectToUrl)) {
            return new ResolvedDomain(extractBaseDomain(redirectToUrl), cookieSecure, redirectToUrl);
        }
        return resolveFromRequest(request);
    }

    /**
     * Exact string match for configured addresses, and only through {@link #isLoopbackRedirect} for
     * the loopback form: a prefix rule is how an open redirect gets in.
     */
    public boolean isNativeRedirect(@Nullable String redirectToUrl) {
        return redirectToUrl != null
                && (nativeRedirectUrls.contains(redirectToUrl) || isLoopbackRedirect(redirectToUrl));
    }

    /**
     * The desktop redirect from RFC 8252: {@code http://127.0.0.1:<port>} with a configured path and
     * exactly one {@code state} parameter. Anything else — other hosts, schemes, extra parameters,
     * a missing port — is refused so the browser falls back to the web branch.
     */
    public boolean isLoopbackRedirect(@Nullable String redirectToUrl) {
        if (redirectToUrl == null || loopbackRedirectPaths.isEmpty()) {
            return false;
        }
        URI uri;
        try {
            uri = URI.create(redirectToUrl);
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (!"http".equals(uri.getScheme()) || !"127.0.0.1".equals(normalizedHost(uri))) {
            return false;
        }
        if (uri.getPort() < 1 || uri.getPort() > 65535) {
            return false;
        }
        if (uri.getRawUserInfo() != null || uri.getRawFragment() != null) {
            return false;
        }
        String path = uri.getRawPath();
        if (path == null || !loopbackRedirectPaths.contains(path)) {
            return false;
        }
        String query = uri.getRawQuery();
        return query != null && LOOPBACK_STATE_QUERY.matcher(query).matches();
    }

    public ResolvedDomain resolveFromRequest(HttpServletRequest request) {
        String host = request.getServerName();
        for (String url : allowedRedirectUrls) {
            String domain = extractBaseDomain(url);
            if (host.equals(domain) || host.endsWith("." + domain)) {
                return new ResolvedDomain(domain, cookieSecure, url);
            }
        }
        return defaults();
    }

    /**
     * Scheme, host and port of the frontend this request belongs to — the base a link inside a letter
     * is built on. Derived from the same whitelist the login redirects use, rather than configured
     * separately: a second setting naming the frontend would be a second truth about one address, and
     * the two would drift. A letter then always points at the installation the person is using, which
     * is the difference between a familiar page and something that reads as phishing.
     */
    public String frontendOrigin(HttpServletRequest request) {
        return origin(resolveFromRequest(request).frontendRedirectUrl());
    }

    /**
     * Who may call this API from a browser. Derived from the same white list the login redirects
     * use rather than configured separately: a frontend that may not be redirected to is not a
     * frontend, and a second setting naming the same addresses would drift from the first.
     *
     * <p>The native list is not here on purpose — an application sends no {@code Origin} and CORS
     * has nothing to say about it. Neither does the service-to-service surface.
     */
    public List<String> allowedOrigins() {
        return Stream.concat(allowedRedirectUrls.stream(), Stream.of(frontendRedirectUrl))
                .filter(url -> url != null && !url.isBlank())
                .map(OAuthProperties::origin)
                .distinct()
                .toList();
    }

    /** Scheme, host and port — everything a browser puts in {@code Origin} and nothing else. */
    private static String origin(String url) {
        URI uri = URI.create(url);
        String origin = uri.getScheme() + "://" + uri.getHost();
        return uri.getPort() == -1 ? origin : origin + ":" + uri.getPort();
    }

    private ResolvedDomain defaults() {
        return new ResolvedDomain(cookieDomain, cookieSecure, frontendRedirectUrl);
    }

    private String extractBaseDomain(String url) {
        String host = URI.create(url).getHost();
        return host.startsWith("www.") ? host.substring(4) : host;
    }

    private static boolean isHttp(URI uri) {
        String scheme = uri.getScheme();
        return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
    }

    private static boolean isLoopbackHost(URI uri) {
        String host = normalizedHost(uri);
        return host != null && LOOPBACK_HOSTS.contains(host);
    }

    /** {@code URI.getHost()} keeps IPv6 brackets and the case it was written in. */
    private static String normalizedHost(URI uri) {
        String host = uri.getHost();
        if (host == null) {
            return null;
        }
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        return host.toLowerCase(Locale.ROOT);
    }
}
