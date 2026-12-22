package ru.agimate.userapi.security.oauth2;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.AuthenticationException;
import ru.agimate.userapi.config.OAuthProperties;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("OAuth2FailureHandler — ошибка входа и возврат на desktop loopback")
class OAuth2FailureHandlerTest {

    private static final String STATE = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE";
    private static final String LOOPBACK_REDIRECT = "http://127.0.0.1:51234/callback?state=" + STATE;
    private static final String WEB_URL = "https://www.agimate.io/login-check";
    private static final String NATIVE_URL = "agimate://auth";

    private OAuthProperties properties;
    private OAuth2FailureHandler handler;

    @BeforeEach
    void setUp() {
        properties = new OAuthProperties();
        properties.setCookieDomain("agimate.io");
        properties.setFrontendRedirectUrl("https://www.agimate.io/login");
        properties.setAllowedRedirectUrls(List.of(WEB_URL));
        properties.setNativeRedirectUrls(List.of("https://www.agimate.io/app/auth", NATIVE_URL));
        properties.setLoopbackRedirectPaths(List.of("/callback"));
        handler = new OAuth2FailureHandler(properties);
    }

    @Test
    @DisplayName("ошибка провайдера с loopback-адресом уходит 302 с error и state, без JSON")
    void redirectsProviderErrorToLoopback() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationFailure(
                request(LOOPBACK_REDIRECT, "access_denied"), response, failure());

        assertEquals(302, response.getStatus());
        assertEquals(LOOPBACK_REDIRECT + "&error=access_denied", response.getRedirectedUrl());
        assertEquals("", response.getContentAsString());
        assertNull(response.getContentType());
    }

    @Test
    @DisplayName("без error в запросе приложение получает authentication_failed")
    void fallsBackToDefaultErrorCode() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationFailure(request(LOOPBACK_REDIRECT, null), response, failure());

        assertEquals(LOOPBACK_REDIRECT + "&error=authentication_failed", response.getRedirectedUrl());
    }

    @Test
    @DisplayName("error небезопасной формы не попадает в URL")
    void refusesUnsafeErrorCode() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationFailure(
                request(LOOPBACK_REDIRECT, "bad code<script>"), response, failure());

        assertEquals(LOOPBACK_REDIRECT + "&error=authentication_failed", response.getRedirectedUrl());
    }

    @Test
    @DisplayName("веб-адрес и Android-адрес получают прежний JSON 400")
    void keepsJsonForNonLoopbackTargets() throws Exception {
        for (String redirectTo : List.of(WEB_URL, NATIVE_URL, "https://www.agimate.io/app/auth")) {
            MockHttpServletResponse response = new MockHttpServletResponse();

            handler.onAuthenticationFailure(
                    request(redirectTo, "access_denied"), response, failure());

            assertEquals(400, response.getStatus(), redirectTo);
            assertNull(response.getRedirectedUrl(), redirectTo);
            assertTrue(response.getContentAsString().contains("OAuth2 authentication failed"), redirectTo);
            assertTrue(response.getContentType().startsWith("application/json"), redirectTo);
        }
    }

    @Test
    @DisplayName("без cookie и без настроенного шаблона loopback остаётся JSON")
    void keepsJsonWithoutLoopbackCookieOrTemplate() throws Exception {
        MockHttpServletResponse noCookie = new MockHttpServletResponse();
        handler.onAuthenticationFailure(request(null, "access_denied"), noCookie, failure());
        assertEquals(400, noCookie.getStatus());

        properties.setLoopbackRedirectPaths(List.of());
        MockHttpServletResponse noTemplate = new MockHttpServletResponse();
        handler.onAuthenticationFailure(
                request(LOOPBACK_REDIRECT, "access_denied"), noTemplate, failure());
        assertEquals(400, noTemplate.getStatus());
    }

    private static MockHttpServletRequest request(String redirectTo, String error) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (redirectTo != null) {
            request.setCookies(new Cookie(
                    CookieOAuth2AuthorizationRequestRepository.OAUTH2_REDIRECT_TO_COOKIE_NAME, redirectTo));
        }
        if (error != null) {
            request.setParameter("error", error);
        }
        return request;
    }

    private static AuthenticationException failure() {
        return new InsufficientAuthenticationException("provider rejected the login");
    }
}
