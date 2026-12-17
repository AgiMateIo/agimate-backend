package ru.agimate.controlapi.config;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;
import ru.agimate.controlapi.acp.AcpHandshakeInterceptor;
import ru.agimate.controlapi.acp.AcpWebSocketHandler;

/**
 * The ACP (Agent Client Protocol) WebSocket endpoint for IDE clients. The path is part of the
 * api-key security chain ({@code SecurityConfig}): the handshake is authenticated by the agent's
 * {@code X-Api-Key}, and {@link AcpHandshakeInterceptor} carries the principal into the session.
 */
@Configuration
@EnableWebSocket
@RequiredArgsConstructor
public class AcpWebSocketConfig implements WebSocketConfigurer {

    public static final String PATH = "/acp";

    /**
     * Limit on a single text message. The container's default is 8 KB, which is not enough: an
     * IDE's answers to server→client requests ({@code terminal/output}, {@code fs/read_text_file}
     * with a file body) easily exceed it — and on overflow the container tears the connection down
     * with close 1009 «Message Too Big». Kept at 2 MiB rather than raised to megabytes of headroom:
     * Tomcat allocates the whole {@code char} buffer (two bytes per limit byte) per connection up
     * front, so an 8 MiB limit cost ~16 MiB of heap per idle IDE plus the binary buffer.
     */
    public static final int MAX_TEXT_MESSAGE_BYTES = 2 * 1024 * 1024;

    private final AcpWebSocketHandler acpWebSocketHandler;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // The client is not a browser (the bridge or the IDE), there is no Origin header; an Origin policy does not apply.
        registry.addHandler(acpWebSocketHandler, PATH)
                .addInterceptors(new AcpHandshakeInterceptor())
                .setAllowedOrigins("*");
    }

    /**
     * Raises the container's inbound text limit (JSR-356) for large IDE responses. The binary limit
     * stays at the container default (8 KB): ACP is JSON-RPC over text frames, and the buffer is
     * allocated per connection whether or not binary frames are ever used.
     */
    @Bean
    public ServletServerContainerFactoryBean acpServletServerContainer() {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        container.setMaxTextMessageBufferSize(MAX_TEXT_MESSAGE_BYTES);
        return container;
    }
}
