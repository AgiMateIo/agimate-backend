package ru.agimate.userapi.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("OAuthProperties — два списка адресов возврата")
class OAuthPropertiesTest {

    private static final String WEB_URL = "https://www.agimate.io/login-check";
    private static final String LOCAL_URL = "http://www.agimate.lc:8000/login-check";
    private static final String NATIVE_URL = "agimate://auth";
    private static final String APP_LINK_URL = "https://www.agimate.io/app/auth";
    private static final String LOOPBACK_CALLBACK = "/callback";

    private OAuthProperties properties;

    @BeforeEach
    void setUp() {
        properties = new OAuthProperties();
        properties.setCookieDomain("agimate.io");
        properties.setFrontendRedirectUrl("https://www.agimate.io/login");
        properties.setAllowedRedirectUrls(List.of(WEB_URL));
        properties.setNativeRedirectUrls(List.of(NATIVE_URL));
    }

    @Nested
    @DisplayName("разделение веба и натива")
    class Separation {

        @Test
        @DisplayName("нативный адрес узнаётся точным совпадением")
        void recognisesNativeRedirect() {
            assertTrue(properties.isNativeRedirect(NATIVE_URL));
            assertFalse(properties.isNativeRedirect(WEB_URL));
            assertFalse(properties.isNativeRedirect(null));
        }

        @Test
        @DisplayName("префикс нативного адреса не считается своим — так заводится открытый редирект")
        void refusesPrefixMatch() {
            assertFalse(properties.isNativeRedirect("agimate://auth.evil.example"));
        }

        @Test
        @DisplayName("нативный адрес не проходит через веб-ветку и не даёт домена cookie")
        void nativeUrlFallsBackToDefaults() {
            OAuthProperties.ResolvedDomain resolved =
                    properties.resolveFromRedirectUrl(NATIVE_URL, callbackTo("api.example.com"));

            assertEquals("agimate.io", resolved.cookieDomain());
            assertEquals("https://www.agimate.io/login", resolved.frontendRedirectUrl());
        }
    }

    @Nested
    @DisplayName("фолбэк, когда redirect_to не пригодился")
    class Fallback {

        @BeforeEach
        void twoInstallations() {
            properties.setAllowedRedirectUrls(List.of(WEB_URL, LOCAL_URL));
        }

        @Test
        @DisplayName("без redirect_to адрес берётся у установки, на которую пришёл колбэк")
        void followsCallbackHost() {
            OAuthProperties.ResolvedDomain resolved =
                    properties.resolveFromRedirectUrl(null, callbackTo("api.agimate.lc"));

            assertEquals("agimate.lc", resolved.cookieDomain());
            assertEquals(LOCAL_URL, resolved.frontendRedirectUrl());
        }

        @Test
        @DisplayName("чужой redirect_to отбрасывается и установку узнать не мешает")
        void ignoresUnlistedRedirectUrl() {
            OAuthProperties.ResolvedDomain resolved = properties.resolveFromRedirectUrl(
                    "https://evil.example/login-check", callbackTo("api.agimate.lc"));

            assertEquals(LOCAL_URL, resolved.frontendRedirectUrl());
        }

        @Test
        @DisplayName("хост колбэка ни на что не похож — только тогда общий дефолт")
        void fallsBackToDefaults() {
            OAuthProperties.ResolvedDomain resolved =
                    properties.resolveFromRedirectUrl(null, callbackTo("api.example.com"));

            assertEquals("agimate.io", resolved.cookieDomain());
            assertEquals("https://www.agimate.io/login", resolved.frontendRedirectUrl());
        }
    }

    @Nested
    @DisplayName("проверка на старте")
    class Startup {

        @Test
        @DisplayName("нативный адрес в веб-списке роняет старт, а не логин")
        void refusesNativeUrlAmongWebOnes() {
            properties.setAllowedRedirectUrls(List.of(WEB_URL, NATIVE_URL));

            assertThrows(IllegalStateException.class, () -> properties.validateRedirectLists());
        }

        @Test
        @DisplayName("один адрес в обоих списках — тоже ошибка конфигурации")
        void refusesDuplicateAcrossLists() {
            properties.setNativeRedirectUrls(List.of(WEB_URL));

            assertThrows(IllegalStateException.class, () -> properties.validateRedirectLists());
        }

        /** Досюда доходит каждый вход: домен cookie вычисляется из хоста, и без него это NPE в 500. */
        @Test
        @DisplayName("веб-адрес без хоста роняет старт")
        void refusesUrlWithoutHost() {
            properties.setAllowedRedirectUrls(List.of("http:///login-check"));

            assertThrows(IllegalStateException.class, () -> properties.validateRedirectLists());
        }

        @Test
        @DisplayName("правильно разложенные списки проходят")
        void acceptsWellFormedLists() {
            properties.validateRedirectLists();
        }

        @Test
        @DisplayName("loopback в веб-списке роняет старт, а не логин")
        void refusesLoopbackAmongWebOnes() {
            for (String url : List.of(
                    "http://127.0.0.1:8000/login-check",
                    "http://localhost:8000/login-check",
                    "https://localhost/login-check",
                    "http://[::1]:8000/login-check")) {
                properties.setAllowedRedirectUrls(List.of(WEB_URL, url));

                assertThrows(IllegalStateException.class, () -> properties.validateRedirectLists());
            }
        }

        @Test
        @DisplayName("loopback в нативном списке роняет старт — ему место в loopback-redirect-paths")
        void refusesLoopbackAmongNativeOnes() {
            for (String url : List.of(
                    "http://127.0.0.1/callback",
                    "http://127.0.0.1:51234/callback",
                    "http://localhost/callback",
                    "https://127.0.0.1/callback",
                    "http://[::1]/callback",
                    "http://127.0.0.1")) {
                properties.setNativeRedirectUrls(List.of(NATIVE_URL, url));

                assertThrows(IllegalStateException.class, () -> properties.validateRedirectLists());
            }
        }

        @Test
        @DisplayName("шаблон loopback — только путь; порт, query и fragment роняют старт")
        void refusesMalformedLoopbackPaths() {
            for (String path : List.of("callback", "/callback?state=1", "/callback#f", "/call back", "")) {
                properties.setLoopbackRedirectPaths(List.of(path));

                assertThrows(IllegalStateException.class, () -> properties.validateRedirectLists());
            }
        }

        @Test
        @DisplayName("шаблон loopback в своём свойстве проходит старт")
        void acceptsLoopbackPath() {
            properties.setLoopbackRedirectPaths(List.of(LOOPBACK_CALLBACK));

            properties.validateRedirectLists();
        }
    }

    @Nested
    @DisplayName("desktop loopback по RFC 8252")
    class Loopback {

        @BeforeEach
        void configureLoopback() {
            properties.setNativeRedirectUrls(List.of(APP_LINK_URL, NATIVE_URL));
            properties.setLoopbackRedirectPaths(List.of(LOOPBACK_CALLBACK));
        }

        @Test
        @DisplayName("127.0.0.1 с портом и state — нативный редирект")
        void acceptsLoopback() {
            String url = loopbackUrl(51234, state(43));

            assertTrue(properties.isNativeRedirect(url));
            assertTrue(properties.isLoopbackRedirect(url));
        }

        @Test
        @DisplayName("границы порта и длины state")
        void acceptsBoundaries() {
            assertTrue(properties.isLoopbackRedirect(loopbackUrl(1, state(16))));
            assertTrue(properties.isLoopbackRedirect(loopbackUrl(65535, state(128))));
            assertTrue(properties.isLoopbackRedirect(loopbackUrl(51234, "a.b~cdefghijklmn")));
        }

        @Test
        @DisplayName("чужой хост, схема или порт вне диапазона — отказ")
        void refusesForeignHostSchemeAndPort() {
            String state = state(43);
            for (String url : List.of(
                    "http://localhost:51234" + LOOPBACK_CALLBACK + "?state=" + state,
                    "http://127.0.0.2:51234" + LOOPBACK_CALLBACK + "?state=" + state,
                    "https://127.0.0.1:51234" + LOOPBACK_CALLBACK + "?state=" + state,
                    "http://127.0.0.1" + LOOPBACK_CALLBACK + "?state=" + state,
                    loopbackUrl(0, state),
                    loopbackUrl(65536, state),
                    loopbackUrl(99999, state))) {
                assertFalse(properties.isNativeRedirect(url), url);
                assertFalse(properties.isLoopbackRedirect(url), url);
            }
        }

        @Test
        @DisplayName("чужой путь, userinfo и fragment — отказ")
        void refusesForeignPathUserInfoAndFragment() {
            String state = state(43);
            for (String url : List.of(
                    "http://127.0.0.1:51234/other?state=" + state,
                    "http://127.0.0.1:51234" + LOOPBACK_CALLBACK + "/x?state=" + state,
                    "http://127.0.0.1:51234/?state=" + state,
                    "http://user@127.0.0.1:51234" + LOOPBACK_CALLBACK + "?state=" + state,
                    loopbackUrl(51234, state) + "#f")) {
                assertFalse(properties.isNativeRedirect(url), url);
                assertFalse(properties.isLoopbackRedirect(url), url);
            }
        }

        @Test
        @DisplayName("state обязателен, один и без кодирования")
        void refusesBadState() {
            String state = state(43);
            for (String url : List.of(
                    "http://127.0.0.1:51234" + LOOPBACK_CALLBACK,
                    "http://127.0.0.1:51234" + LOOPBACK_CALLBACK + "?state=",
                    loopbackUrl(51234, state(15)),
                    loopbackUrl(51234, "a%20b" + state.substring(3)),
                    loopbackUrl(51234, "a b" + state.substring(2)),
                    loopbackUrl(51234, "a&b" + state.substring(2)),
                    loopbackUrl(51234, state) + "&state=" + state,
                    loopbackUrl(51234, state) + "&code=c1",
                    loopbackUrl(51234, state) + "&error=access_denied",
                    loopbackUrl(51234, state) + "&link_proof=p",
                    loopbackUrl(51234, state) + "&provider=google",
                    loopbackUrl(51234, state) + "&next=https://evil.example")) {
                assertFalse(properties.isNativeRedirect(url), url);
                assertFalse(properties.isLoopbackRedirect(url), url);
            }
        }

        @Test
        @DisplayName("голый шаблон без порта и state нативным адресом не считается")
        void refusesBareTemplate() {
            assertFalse(properties.isNativeRedirect("http://127.0.0.1" + LOOPBACK_CALLBACK));
            assertFalse(properties.isLoopbackRedirect("http://127.0.0.1:51234" + LOOPBACK_CALLBACK));
        }

        @Test
        @DisplayName("без настроенного шаблона loopback не признаётся")
        void refusesWhenTemplateNotConfigured() {
            properties.setLoopbackRedirectPaths(List.of());
            String url = loopbackUrl(51234, state(43));

            assertFalse(properties.isNativeRedirect(url));
            assertFalse(properties.isLoopbackRedirect(url));
        }

        @Test
        @DisplayName("прежние нативные адреса работают как раньше")
        void keepsExistingNativeAddresses() {
            assertTrue(properties.isNativeRedirect(NATIVE_URL));
            assertTrue(properties.isNativeRedirect(APP_LINK_URL));
            assertFalse(properties.isLoopbackRedirect(NATIVE_URL));
            assertFalse(properties.isLoopbackRedirect(APP_LINK_URL));
            assertFalse(properties.isNativeRedirect(WEB_URL));
            assertFalse(properties.isLoopbackRedirect(WEB_URL));
        }
    }

    private static String loopbackUrl(int port, String state) {
        return "http://127.0.0.1:" + port + LOOPBACK_CALLBACK + "?state=" + state;
    }

    private static String state(int length) {
        return "A".repeat(length);
    }

    private static MockHttpServletRequest callbackTo(String host) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setServerName(host);
        return request;
    }
}
