package ru.agimate.controlapi.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;
import ru.agimate.common.security.jwt.AgimateUserPrincipal;
import ru.agimate.common.security.jwt.JwtAuthenticationToken;
import ru.agimate.common.security.jwt.JwtService;
import ru.agimate.controlapi.service.activity.UserActivityTracker;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@Component
@RequiredArgsConstructor
@Slf4j
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final UserActivityTracker activityTracker;

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {

        String jwt = parseJwt(request);

        if (jwt != null) {
            jwtService.extractClaimsFromValidAccessToken(jwt)
                    .ifPresent(wrappedJwt -> {
                        // Extract roles from JWT claims
                        @SuppressWarnings("unchecked")
                        List<String> roles = wrappedJwt.claims().get("roles", List.class);

                        var authorities = roles != null
                                ? roles.stream().map(SimpleGrantedAuthority::new).toList()
                                : AgimateUserPrincipal.DEFAULT_ROLES;

                        // Create principal with subject (userId)
                        String subject = wrappedJwt.claims().getSubject();
                        var principal = new AgimateUserPrincipal(subject, authorities,
                                JwtService.authSessionId(wrappedJwt.claims()));

                        SecurityContextHolder.getContext().setAuthentication(
                                new JwtAuthenticationToken(principal)
                        );

                        log.debug("JWT authenticated for user: {}", subject);

                        UUID userId = uuidOrNull(subject);
                        if (userId != null) {
                            activityTracker.touch(userId);
                        }
                    });
        }

        filterChain.doFilter(request, response);
    }

    private String parseJwt(HttpServletRequest request) {
        String headerAuth = request.getHeader("Authorization");

        if (StringUtils.hasText(headerAuth) && headerAuth.startsWith("Bearer ")) {
            return headerAuth.substring(7);
        }

        return null;
    }

    /** A malformed or absent subject must not break authentication over an activity mark. */
    static UUID uuidOrNull(String value) {
        if (value == null) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String servletPath = request.getServletPath();
        return !servletPath.startsWith("/manage");
    }

}
