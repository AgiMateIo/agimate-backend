package ru.agimate.userapi.security.oauth2;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.user.OAuth2User;
import ru.agimate.userapi.config.OAuthProperties;
import ru.agimate.userapi.database.entities.OAuthProviderType;
import ru.agimate.userapi.database.entities.UserEntity;
import ru.agimate.userapi.security.jwt.RefreshTokenService;
import ru.agimate.userapi.security.oauth2.providers.OAuthUserAdapter;
import ru.agimate.userapi.security.oauth2.providers.OAuthUserAdapters;
import ru.agimate.userapi.security.oauth2.providers.OAuthUserInfo;
import ru.agimate.userapi.service.auth.AuthSessionService;
import ru.agimate.userapi.service.auth.NativeAuthService;
import ru.agimate.userapi.service.auth.ProviderIdentityService;
import ru.agimate.userapi.service.auth.ProviderLinkProofService;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("OAuth2SuccessHandler — desktop loopback и прежние ветки")
class OAuth2SuccessHandlerTest {

    private static final String STATE = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE";
    private static final String LOOPBACK_REDIRECT = "http://127.0.0.1:51234/callback?state=" + STATE;
    private static final String CODE_CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";
    private static final String WEB_URL = "https://www.agimate.io/login-check";
    private static final String NATIVE_URL = "agimate://auth";

    @Mock
    private RefreshTokenService refreshTokenService;
    @Mock
    private OAuthUserAdapters adapters;
    @Mock
    private AuthSessionService authSessionService;
    @Mock
    private NativeAuthService nativeAuthService;
    @Mock
    private ProviderIdentityService providerIdentityService;
    @Mock
    private ProviderLinkProofService linkProofService;

    private OAuth2SuccessHandler handler;
    private OAuthProperties properties;

    @BeforeEach
    void setUp() {
        properties = new OAuthProperties();
        properties.setCookieDomain("agimate.io");
        properties.setFrontendRedirectUrl("https://www.agimate.io/login");
        properties.setAllowedRedirectUrls(List.of(WEB_URL));
        properties.setNativeRedirectUrls(List.of("https://www.agimate.io/app/auth", NATIVE_URL));
        properties.setLoopbackRedirectPaths(List.of("/callback"));
        handler = new OAuth2SuccessHandler(
                refreshTokenService, properties, adapters, authSessionService,
                nativeAuthService, providerIdentityService, linkProofService);
    }

    @Test
    @DisplayName("OAuthLoginException с loopback-адресом уводит 302 с error, а не JSON")
    void redirectsLoginRejectionToLoopback() throws Exception {
        OAuthUserAdapter adapter = adapter();
        OAuthUserInfo info = userInfo();
        when(adapters.require("google")).thenReturn(adapter);
        when(adapter.extract(any())).thenReturn(info);
        when(providerIdentityService.resolve(adapter, info, null))
                .thenThrow(new OAuthLoginException("no email"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(
                request(LOOPBACK_REDIRECT, null, null), response, authentication());

        assertEquals(302, response.getStatus());
        assertEquals(LOOPBACK_REDIRECT + "&error=authentication_failed", response.getRedirectedUrl());
        assertEquals("", response.getContentAsString());
    }

    @Test
    @DisplayName("неожиданная ошибка с loopback-адресом тоже уводит 302, а не 500")
    void redirectsUnexpectedErrorToLoopback() throws Exception {
        when(adapters.require("google")).thenThrow(new IllegalStateException("boom"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(
                request(LOOPBACK_REDIRECT, null, null), response, authentication());

        assertEquals(302, response.getStatus());
        assertEquals(LOOPBACK_REDIRECT + "&error=authentication_failed", response.getRedirectedUrl());
        assertEquals("", response.getContentAsString());
    }

    @Test
    @DisplayName("веб- и Android-адреса по-прежнему получают JSON")
    void keepsJsonForNonLoopbackTargets() throws Exception {
        OAuthUserAdapter adapter = adapter();
        OAuthUserInfo info = userInfo();
        when(adapters.require("google")).thenReturn(adapter);
        when(adapter.extract(any())).thenReturn(info);
        when(providerIdentityService.resolve(adapter, info, null))
                .thenThrow(new OAuthLoginException("no email"));

        for (String redirectTo : List.of(WEB_URL, NATIVE_URL)) {
            MockHttpServletResponse response = new MockHttpServletResponse();

            handler.onAuthenticationSuccess(
                    request(redirectTo, null, null), response, authentication());

            assertEquals(400, response.getStatus(), redirectTo);
            assertNull(response.getRedirectedUrl(), redirectTo);
            assertTrue(response.getContentAsString().contains("no email"), redirectTo);
        }
    }

    @Test
    @DisplayName("успешный нативный вход сохраняет state первым и дописывает code")
    void redirectsCodeAfterState() throws Exception {
        OAuthUserAdapter adapter = adapter();
        OAuthUserInfo info = userInfo();
        UserEntity user = user();
        when(adapters.require("google")).thenReturn(adapter);
        when(adapter.extract(any())).thenReturn(info);
        when(providerIdentityService.resolve(adapter, info, null)).thenReturn(user);
        when(nativeAuthService.issueCode(user.getId(), CODE_CHALLENGE, LOOPBACK_REDIRECT)).thenReturn("c1");
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(
                request(LOOPBACK_REDIRECT, CODE_CHALLENGE, null), response, authentication());

        assertEquals(302, response.getStatus());
        assertEquals(LOOPBACK_REDIRECT + "&code=c1", response.getRedirectedUrl());
        assertNull(response.getHeader("Set-Cookie"));
    }

    @Test
    @DisplayName("привязка с loopback-адресом сохраняет state и дописывает link_proof и provider")
    void redirectsLinkProofAfterState() throws Exception {
        OAuthUserAdapter adapter = adapter();
        OAuthUserInfo info = userInfo();
        when(adapters.require("google")).thenReturn(adapter);
        when(adapter.extract(any())).thenReturn(info);
        when(adapter.providerType()).thenReturn(OAuthProviderType.GOOGLE);
        when(linkProofService.issue(OAuthProviderType.GOOGLE, info)).thenReturn("proof");
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(
                request(LOOPBACK_REDIRECT, null, "1"), response, authentication());

        assertEquals(302, response.getStatus());
        assertEquals(LOOPBACK_REDIRECT + "&link_proof=proof&provider=google",
                response.getRedirectedUrl());
        assertNull(response.getHeader("Set-Cookie"));
    }

    @Test
    @DisplayName("отсутствие code_challenge возвращается на loopback как error=invalid_request")
    void reportsMissingChallengeToLoopback() throws Exception {
        OAuthUserAdapter adapter = adapter();
        OAuthUserInfo info = userInfo();
        UserEntity user = user();
        when(adapters.require("google")).thenReturn(adapter);
        when(adapter.extract(any())).thenReturn(info);
        when(providerIdentityService.resolve(adapter, info, null)).thenReturn(user);
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(
                request(LOOPBACK_REDIRECT, null, null), response, authentication());

        assertEquals(302, response.getStatus());
        assertEquals(LOOPBACK_REDIRECT + "&error=invalid_request", response.getRedirectedUrl());
        assertFalse(response.getContentAsString().contains("{"));
    }

    private static Authentication authentication() {
        OAuth2AuthenticationToken token = mock(OAuth2AuthenticationToken.class);
        OAuth2User principal = mock(OAuth2User.class);
        when(token.getAuthorizedClientRegistrationId()).thenReturn("google");
        when(token.getPrincipal()).thenReturn(principal);
        return token;
    }

    private static OAuthUserAdapter adapter() {
        return mock(OAuthUserAdapter.class);
    }

    private static OAuthUserInfo userInfo() {
        return new OAuthUserInfo("u1", "ivan@example.com", true, "Иван", "Петров", "ivan");
    }

    private static UserEntity user() {
        UserEntity user = new UserEntity("ivan@example.com", "Иван", "Петров", "ivan");
        user.setId(UUID.randomUUID());
        return user;
    }

    private static MockHttpServletRequest request(String redirectTo, String codeChallenge, String link) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        List<Cookie> cookies = new java.util.ArrayList<>();
        cookies.add(new Cookie(
                CookieOAuth2AuthorizationRequestRepository.OAUTH2_REDIRECT_TO_COOKIE_NAME, redirectTo));
        if (codeChallenge != null) {
            cookies.add(new Cookie(
                    CookieOAuth2AuthorizationRequestRepository.OAUTH2_CODE_CHALLENGE_COOKIE_NAME,
                    codeChallenge));
        }
        if (link != null) {
            cookies.add(new Cookie(
                    CookieOAuth2AuthorizationRequestRepository.OAUTH2_LINK_COOKIE_NAME, link));
        }
        request.setCookies(cookies.toArray(Cookie[]::new));
        return request;
    }
}
