package ru.agimate.userapi.security.oauth2;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.util.UriComponentsBuilder;
import ru.agimate.userapi.config.OAuthProperties;

import java.io.IOException;
import java.util.regex.Pattern;

/** Shared last step of an OAuth round trip: building the redirect and reporting failures to it. */
final class OAuth2Redirects {

    private static final Pattern SAFE_ERROR_CODE = Pattern.compile("^[A-Za-z0-9_]{1,64}$");
    private static final String DEFAULT_ERROR = "authentication_failed";

    private OAuth2Redirects() {
    }

    /**
     * The desktop listener is the only thing looking at an error response, and it cannot read a
     * JSON page — it waits for its callback. Anything that is not a configured loopback redirect
     * keeps the old JSON answer for the browser and Android clients.
     *
     * @return true when the error was redirected to the loopback listener
     */
    static boolean redirectErrorToLoopback(HttpServletRequest request, HttpServletResponse response,
                                           OAuthProperties oAuthProperties) throws IOException {
        String redirectToUrl = CookieOAuth2AuthorizationRequestRepository.cookieValue(
                request, CookieOAuth2AuthorizationRequestRepository.OAUTH2_REDIRECT_TO_COOKIE_NAME);
        if (!oAuthProperties.isLoopbackRedirect(redirectToUrl)) {
            return false;
        }
        response.sendRedirect(withQueryParam(redirectToUrl, "error", safeErrorCode(request)));
        return true;
    }

    /** The provider's code when it is a plain identifier; anything else says only that login failed. */
    private static String safeErrorCode(HttpServletRequest request) {
        String error = request.getParameter("error");
        return error != null && SAFE_ERROR_CODE.matcher(error).matches() ? error : DEFAULT_ERROR;
    }

    /** Keeps the existing query (the client's {@code state}) ahead of the appended parameter. */
    static String withQueryParam(String url, String name, String value) {
        return UriComponentsBuilder.fromUriString(url)
                .queryParam(name, value)
                .build()
                .toUriString();
    }
}
