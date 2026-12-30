package ru.agimate.agentworker.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Worker configuration, bound from {@code application.yaml} under the {@code agent}
 * prefix. Defaults live in the yaml (plain values); every value is overridable via
 * environment variables through Spring's relaxed binding (e.g. {@code agent.grpc.target}
 * ← {@code AGENT_GRPC_TARGET}). Secrets (auth token, DB url) are supplied via env only.
 */
@Component
@ConfigurationProperties(prefix = "agent")
@Getter
@Setter
public class AgentProperties {

    private Grpc grpc = new Grpc();
    private Agent agent = new Agent();
    private Context context = new Context();
    private Llm llm = new Llm();
    private Concurrency concurrency = new Concurrency();
    private App app = new App();
    private Tool tool = new Tool();
    private Dbos dbos = new Dbos();
    private Response response = new Response();
    private Net net = new Net();

    /**
     * Outbound network policy. The worker calls exactly one address it did not choose — the LLM
     * provider's {@code base_url}, which belongs to whoever created the provider — and that call
     * carries a prompt an attacker may have written and answers back into the agent's history.
     */
    @Getter
    @Setter
    public static class Net {
        /** Private, loopback and link-local providers allowed. Local development only. */
        private boolean allowPrivateTargets = false;

        /** Extra root certificates for outbound TLS: Spring resource locations, comma-separated. */
        private String trustedCa = "";

        private ProxySettings proxy = new ProxySettings();
    }

    /** The egress proxy — the same pair as control-api's {@code app.net.proxy}. */
    @Getter
    @Setter
    public static class ProxySettings {
        /** {@code http://user:password@host:port}; empty — no proxy. */
        private String url = "";

        /** Exact names or {@code *.domain}; only these go through the proxy. */
        private List<String> hosts = new ArrayList<>();
    }

    /** gRPC channel to control-api's worker protocol (:9091, TLS). */
    @Getter
    @Setter
    public static class Grpc {
        private String target = "localhost:9091";
        private boolean useTls = false;
        /** PEM CA cert path for TLS verification; null → system trust store. */
        private String caCert;
        /** Bearer token (worker-pool authkey) sent in the "authorization" metadata; empty disables auth. */
        private String authToken = "";
        private Duration requestTimeout = Duration.ofSeconds(10);
        private Duration connectTimeout = Duration.ofSeconds(5);
    }

    /** Identity of this worker/agent deployment. */
    @Getter
    @Setter
    public static class Agent {
        private String id = "agent-default";
        /**
         * Cap on agent-loop turns per run (one turn = one LLM call). Near the cap the loop
         * soft-lands: a wrap-up notice is injected and the final turn runs tool-less, so the
         * run ends with a degraded answer instead of a hard failure.
         */
        private int maxTurns = 30;
    }

    /**
     * The run's own context budget. Tool outputs ride in every later call of a run, so a long
     * run grows linearly unless old ones are cleared. The estimate of the next request comes from
     * the previous provider usage (prompt + completion) plus the new tool output; only when usage
     * is missing is a char-based estimate of messages and tool schemas used.
     */
    @Getter
    @Setter
    public static class Context {
        /**
         * Estimated prompt tokens of the next request above which old tool results are replaced with
         * a placeholder before the call. Default sits below common windows with room for the output
         * cap; zero or less disables microcompaction.
         */
        private int microcompactAtTokens = 80_000;
        /** How many newest tool-result turns stay verbatim when older ones are cleared. */
        private int keepToolTurns = 2;
    }

    /**
     * Budgets around one model request. Three, because they answer different questions: the first
     * two measure <b>waiting</b> and are the only thing that tells «the model is thinking» apart
     * from «the connection is dead», the third bounds the whole answer. Configurable rather than
     * constant because the right values are a property of the provider in front of us — the first
     * chunk arrives after a very different pause on a reasoning model than on a flash one, and a
     * gateway that buffers changes both.
     *
     * <p>Whatever they are set to, the arithmetic must hold: up to
     * {@code LlmCall.MAX_REASONING_RETRIES + 1} attempts may run to {@code callTimeout} (a stream
     * that only reasons is re-asked at most once), the remaining attempts are bounded by
     * {@code firstChunkTimeout} — so
     * {@code (MAX_REASONING_RETRIES + 1) × callTimeout + (MAX_ATTEMPTS − 1 − MAX_REASONING_RETRIES)
     * × firstChunkTimeout} plus backoff has to stay below control-api's
     * {@code RunActivityService.STALE_AFTER} (15 min). With defaults that is 2 × 5m + 2 × 90s + 7s
     * = 13m07s. The model call is the one long operation of a run that makes no RPC, so it is the
     * only stretch where the run looks silent to the sweeper.
     */
    @Getter
    @Setter
    public static class Llm {
        /**
         * How long the model may think before the first chunk that carries anything — an empty role
         * prelude or a keepalive delta does not count. A legitimate pause on a reasoning model, so it
         * is the most generous of the waiting budgets; nothing has been paid for yet when it expires,
         * which is why an attempt that hits it is the one that may be retried. Doubles as the HTTP
         * read timeout ({@code ModelFactory}): the longest silence on the wire any budget tolerates,
         * and the one timer that actually closes the socket.
         */
        private Duration firstChunkTimeout = Duration.ofSeconds(90);
        /**
         * Silence between chunks that counts as a dead stream. Gateway keepalives — SSE comments,
         * which never become elements, or empty deltas, which are filtered before the timer — do
         * not reset it: «the gateway is alive» is not «the model is producing».
         */
        private Duration idleTimeout = Duration.ofSeconds(60);
        /**
         * Ceiling on the whole call, handed to the HTTP client ({@code callTimeout} in OkHttp), so
         * it counts wall clock and is not reset by arriving bytes. Not a diagnostic — a stop for a
         * generation that streams forever.
         */
        private Duration callTimeout = Duration.ofMinutes(5);
    }

    /**
     * Per-queue {@code worker_concurrency} — the per-worker (per-executor) cap. The
     * cluster-wide ceiling is the value × the number of workers sharing the same
     * DBOS application version.
     */
    @Getter
    @Setter
    public static class Concurrency {
        /** Concurrent model requests per worker (the {@code LlmCall} semaphore). */
        private int llm = 3;
    }

    /** Identity advertised to LLM providers (User-Agent + OpenRouter app attribution). */
    @Getter
    @Setter
    public static class App {
        private String url = "https://agimate.io";
        private String title = "AgiMate";
        private String category = "cloud-agent";
        private String userAgent = "AgiMate managed agent (agimate.io)";
    }

    /** Backend tool execution settings. */
    @Getter
    @Setter
    public static class Tool {
        /**
         * Default wait budget for one backend tool call: how long the run blocks on it before
         * detaching — not how long the backend job may run, and not how long the run may stay
         * silent (that is the reconcile tick). A tool spec may declare its own
         * {@code timeout_seconds} (clamped to 30 min), which overrides this default.
         */
        private Duration pollTimeout = Duration.ofSeconds(60);
        /**
         * Cap on one tool output, in chars; longer output is cut with an explicit truncation
         * marker. Bounds the model context: the output rides in every following turn.
         */
        private int maxOutputChars = 64_000;
        /**
         * After this much waiting a call is detached ({@code DetachTool}) if a new input has
         * arrived in the session meanwhile: the next turn absorbs that input anyway, so the model
         * gets a task handle instead of the result and the result comes back later as a
         * {@code tool_completed} trigger. Without an incoming message the wait goes on to
         * {@link #maxWait}. Zero or negative disables detaching altogether — the whole budget
         * applies, as before the feature (a debugging and rollback switch).
         */
        private Duration detachAfter = Duration.ofSeconds(10);
        /**
         * Ceiling on how long one turn may hold its session's queue partition on a single tool
         * call: a call still running here is detached even without an incoming message. Liveness
         * does not constrain the value — the wait re-reads the backend at least once a minute
         * ({@code ToolCallSteps.RECV_TIMEOUT_MS}), and that read is what stamps the run alive.
         */
        private Duration maxWait = Duration.ofSeconds(120);
    }

    /**
     * User-facing response notices. {@code language} is a BCP-47 tag selecting the
     * {@code messages_<lang>.properties} bundle; unknown tags fall back to the base bundle
     * (English). Per-deployment for now — a per-agent locale from the run is the eventual axis.
     */
    @Getter
    @Setter
    public static class Response {
        private String language = "en";
    }

    /**
     * DBOS system database + versioning. Must point at the same Postgres/schema the producer
     * (control-api) enqueues into. Credentials are supplied via env (AGENT_DBOS_USERNAME/PASSWORD).
     */
    @Getter
    @Setter
    public static class Dbos {
        private String appName = "agent-worker";
        /** JDBC URL of the shared DBOS Postgres; supplied via AGENT_DBOS_DATABASE_URL. */
        private String databaseUrl;
        private String username;
        private String password;
        private String schema = "dbos";
        /** Explicit DBOS application version; null → DBOS auto-hashes the code. */
        private String applicationVersion;
        /**
         * How long finished workflows (checkpoints included) are kept in the system database;
         * zero or negative disables the purge. Business data is persisted in control-api
         * synchronously with the run, so this bounds only the operational/recovery window.
         */
        private Duration retention = Duration.ofDays(7);
    }
}
