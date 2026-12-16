package ru.agimate.controlapi.config;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import ru.agimate.common.rest.ErrorResponse;
import ru.agimate.common.security.SecurityUtils;
import ru.agimate.common.util.JsonUtils;
import ru.agimate.controlapi.controller.agent.AgentController;
import ru.agimate.controlapi.controller.app.AppRegistrationController;
import ru.agimate.controlapi.controller.manage.ManageAgentController;
import ru.agimate.controlapi.controller.manage.ManageAgentPresetController;
import ru.agimate.controlapi.controller.manage.ManageAgentSkillController;
import ru.agimate.controlapi.controller.manage.ManageAgentStarterController;
import ru.agimate.controlapi.controller.manage.ManageAgenticTeamController;
import ru.agimate.controlapi.controller.manage.ManageBoardController;
import ru.agimate.controlapi.controller.manage.ManageCentrifugoTokenController;
import ru.agimate.controlapi.controller.manage.ManageChannelController;
import ru.agimate.controlapi.controller.manage.ManageFilesController;
import ru.agimate.controlapi.controller.manage.ManageAppsController;
import ru.agimate.controlapi.controller.manage.ManageToolCallLogsController;
import ru.agimate.controlapi.controller.manage.ManageRunController;
import ru.agimate.controlapi.controller.manage.ManageTriggerLogsController;
import ru.agimate.controlapi.controller.manage.ManageAgentConnectionPolicyController;
import ru.agimate.controlapi.controller.manage.ManageConnectorController;
import ru.agimate.controlapi.controller.manage.ManageConnectorJobController;
import ru.agimate.controlapi.controller.manage.ManageConnectorPresetController;
import ru.agimate.controlapi.controller.manage.ManageConnectionController;
import ru.agimate.controlapi.controller.manage.ManageLlmProviderController;
import ru.agimate.controlapi.controller.manage.ManageLlmUsageController;
import ru.agimate.controlapi.controller.manage.ManageMcpOAuthController;
import ru.agimate.controlapi.controller.manage.ManageSkillController;
import ru.agimate.controlapi.controller.manage.ManageTaxonomyController;
import ru.agimate.controlapi.controller.manage.ManageSessionController;
import ru.agimate.controlapi.controller.manage.ManageUsageBreakdownController;
import ru.agimate.controlapi.controller.manage.ManageUsagePlanController;
import ru.agimate.controlapi.controller.manage.ManageWebchatController;
import ru.agimate.controlapi.controller.manage.ManageWebhookDeliveryLogsController;
import ru.agimate.controlapi.controller.manage.admin.ManageAdminPaths;
import ru.agimate.controlapi.controller.mcp.McpController;
import ru.agimate.controlapi.controller.publicapi.PublicCatalogController;
import ru.agimate.controlapi.controller.publicapi.PublicUsagePlanController;
import ru.agimate.controlapi.controller.files.FileDownloadController;
import ru.agimate.controlapi.controller.webhook.ConnectionWebhookController;
import ru.agimate.controlapi.security.AgentAuthFilter;
import ru.agimate.controlapi.security.AppAuthFilter;
import ru.agimate.controlapi.security.JwtAuthenticationFilter;
import ru.agimate.controlapi.security.McpAuthenticationEntryPoint;
import ru.agimate.controlapi.service.mcp.oauth.McpOAuthEndpoints;
import org.springframework.security.web.authentication.DelegatingAuthenticationEntryPoint;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.UNAUTHORIZED;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity(prePostEnabled = true)
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final AppAuthFilter appAuthFilter;
    private final AgentAuthFilter agentAuthFilter;
    private final McpOAuthEndpoints mcpOAuthEndpoints;

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOriginPatterns(List.of("*"));
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("*"));
        configuration.setAllowCredentials(true);
        // A browser-based MCP client reads the OAuth challenge of a 401 from here; without exposing it,
        // the script sees the status but not where the metadata is.
        configuration.setExposedHeaders(List.of(HttpHeaders.WWW_AUTHENTICATE));

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }

    @Bean
    public UserDetailsService userDetailsService() {
        return new InMemoryUserDetailsManager();
    }

    @Bean
    public AuthenticationEntryPoint authenticationEntryPoint() {
        return (request, response, authException) -> {
            response.setStatus(UNAUTHORIZED.value());
            response.setContentType("application/json");
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());

            var writer = response.getWriter();
            writer.write(JsonUtils.writeValueAsString(
                    new ErrorResponse("Authentication credentials not found or invalid")));
            writer.flush();
        };
    }

    @Bean
    public AccessDeniedHandler accessDeniedHandler() {
        return (request, response, accessDeniedException) -> {
            response.setStatus(FORBIDDEN.value());
            response.setContentType("application/json");
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());

            var writer = response.getWriter();
            writer.write(JsonUtils.writeValueAsString(
                    new ErrorResponse(SecurityUtils.accessDeniedMessage())));
            writer.flush();
        };
    }

    /**
     * Paths of the user-JWT chain. A list rather than a plain {@code /manage/**}: sub-resource
     * controllers ride on their parent's prefix, and a forgotten entry answers 403 to the rightful
     * owner — fail-closed but baffling. {@code ManagePathsSecurityTest} keeps the list complete.
     */
    static final String[] JWT_CHAIN_PATHS = {
            ManageAppsController.PATH + "/**",
            ManageTriggerLogsController.PATH + "/**",
            ManageRunController.PATH + "/**",
            ManageToolCallLogsController.PATH + "/**",
            ManageAgentController.PATH + "/**",
            ManageAgentPresetController.PATH + "/**",
            ManageAgentSkillController.PATH + "/**",
            ManageAgentStarterController.PATH + "/**",
            ManageAgentConnectionPolicyController.PATH + "/**",
            ManageAgenticTeamController.PATH + "/**",
            ManageWebhookDeliveryLogsController.PATH + "/**",
            ManageConnectionController.PATH + "/**",
            ManageBoardController.PATH + "/**",
            ManageSkillController.PATH + "/**",
            ManageTaxonomyController.PATH + "/**",
            ManageConnectorController.PATH + "/**",
            ManageConnectorJobController.PATH + "/**",
            ManageConnectorPresetController.PATH + "/**",
            ManageCentrifugoTokenController.PATH + "/**",
            ManageLlmProviderController.PATH + "/**",
            ManageLlmUsageController.PATH + "/**",
            ManageUsageBreakdownController.PATH + "/**",
            ManageUsagePlanController.PATH + "/**",
            ManageChannelController.PATH + "/**",
            ManageWebchatController.PATH + "/**",
            ManageSessionController.PATH + "/**",
            ManageFilesController.PATH + "/**",
            ManageMcpOAuthController.PATH + "/**",
            // The whole admin area by prefix, not per controller: adding one there must not require
            // an edit here, or the next admin endpoint ships ungated.
            ManageAdminPaths.PREFIX + "/**"
    };

    @Bean
    @Order(1)
    public SecurityFilterChain jwtSecurityFilterChain(HttpSecurity http) throws Exception {
        http.securityMatcher(JWT_CHAIN_PATHS);

        applyCommonSecurityConfig(http);

        http.authorizeHttpRequests(authz -> authz
                        .requestMatchers(ManageAdminPaths.PREFIX + "/**").hasRole("ADMIN")
                        .anyRequest().hasAnyRole("USER", "ADMIN"))
                .userDetailsService(userDetailsService())
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain appAuthKeySecurityFilterChain(HttpSecurity http) throws Exception {
        http.securityMatcher(
                AppRegistrationController.PATH + "/**"
        );

        applyCommonSecurityConfig(http);

        http.authorizeHttpRequests(authz -> authz.anyRequest().authenticated())
                .userDetailsService(userDetailsService())
                .addFilterBefore(appAuthFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    @Order(3)
    public SecurityFilterChain apiKeySecurityFilterChain(HttpSecurity http) throws Exception {
        http.securityMatcher(
                AgentController.PATH + "/**",
                AcpWebSocketConfig.PATH,
                McpController.PATH
        );

        applyCommonSecurityConfig(http);

        // One key, but not one surface: the agent's type decides which of them it opens (see
        // AgentAuthFilter#authorities). A valid key on a foreign surface is a 403, not a 401.
        http.authorizeHttpRequests(authz -> authz
                        .requestMatchers(AgentController.PATH + "/**").hasRole(AgentAuthFilter.ROLE_AGENT)
                        .requestMatchers(AcpWebSocketConfig.PATH).hasRole(AgentAuthFilter.ROLE_AGENT_CLIENT)
                        .requestMatchers(McpController.PATH).hasRole(AgentAuthFilter.ROLE_MCP_AGENT)
                        .anyRequest().authenticated())
                .userDetailsService(userDetailsService())
                .addFilterBefore(agentAuthFilter, UsernamePasswordAuthenticationFilter.class)
                // /mcp alone answers 401 with the OAuth challenge; /agent/** and /acp keep the plain one.
                .exceptionHandling(exceptionHandling -> exceptionHandling
                        .authenticationEntryPoint(mcpAwareEntryPoint()));

        return http.build();
    }

    private AuthenticationEntryPoint mcpAwareEntryPoint() {
        AuthenticationEntryPoint plain = authenticationEntryPoint();
        return DelegatingAuthenticationEntryPoint.builder()
                .addEntryPointFor(new McpAuthenticationEntryPoint(mcpOAuthEndpoints, plain),
                        PathPatternRequestMatcher.withDefaults().matcher(McpController.PATH))
                .defaultEntryPoint(plain)
                .build();
    }

    @Bean
    @Order(4)
    public SecurityFilterChain publicSecurityFilterChain(HttpSecurity http) throws Exception {
        applyCommonSecurityConfig(http);

        http.authorizeHttpRequests(authz -> authz
                .requestMatchers(
                        "/",
                        "/error",
                        "/favicon.ico",
                        "/docs/**",
                        "/actuator/health",
                        // Liveness/readiness groups; the management port runs this chain too.
                        "/actuator/health/**",
                        ConnectionWebhookController.PATH + "/**",
                        // The MCP server's authorization server: metadata, token and revocation endpoints.
                        "/.well-known/**",
                        "/oauth/**",
                        // Authentication is the HMAC signature in the query (exp+sig), not Spring Security.
                        FileDownloadController.PATH + "/**",
                        // The site's catalogue pages: descriptions only, see PublicCatalogService.
                        PublicCatalogController.PATH + "/**",
                        // The tariff plans shown to anonymous visitors on the pricing page.
                        PublicUsagePlanController.PATH + "/**"
                ).permitAll()
                .anyRequest().authenticated()
        );

        return http.build();
    }

    @Bean
    public FilterRegistrationBean<AppAuthFilter> disableAppAuthFilterAutoRegistration() {
        FilterRegistrationBean<AppAuthFilter> registration = new FilterRegistrationBean<>(appAuthFilter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public FilterRegistrationBean<AgentAuthFilter> disableAgentAuthFilterAutoRegistration() {
        FilterRegistrationBean<AgentAuthFilter> registration = new FilterRegistrationBean<>(agentAuthFilter);
        registration.setEnabled(false);
        return registration;
    }

    private void applyCommonSecurityConfig(HttpSecurity http) throws Exception {
        http.cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(exceptionHandling ->
                        exceptionHandling
                                .authenticationEntryPoint(authenticationEntryPoint())
                                .accessDeniedHandler(accessDeniedHandler())
                );
    }
}
