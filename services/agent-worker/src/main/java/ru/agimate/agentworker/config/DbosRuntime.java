package ru.agimate.agentworker.config;

import dev.dbos.transact.DBOS;
import dev.dbos.transact.config.DBOSConfig;
import dev.dbos.transact.workflow.QueueOptions;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import ru.agimate.agentworker.agent.ResponseTemplates;
import ru.agimate.agentworker.grpc.AgentWorkerClient;
import ru.agimate.agentworker.llm.LlmMessageMapper;
import ru.agimate.agentworker.llm.ModelFactory;
import ru.agimate.agentworker.workers.run.AgentRunner;
import ru.agimate.agentworker.workers.run.LlmCall;
import ru.agimate.agentworker.workers.run.ToolCallSteps;
import ru.agimate.agentworker.workers.AgentRunWorkflow;
import ru.agimate.agentworker.workers.Queues;

/**
 * Composition root for the DBOS surface. Builds the {@link DBOS} instance, registers the workflow
 * proxies (matching control-api's producer contract — {@code AgentRunWorkflow}/{@code run_agent}/
 * {@code default} on the partitioned {@code agent_exec}), and launches/stops the executor via
 * Spring's lifecycle. The proxy is registered at construction; the database-backed queue is
 * registered in {@link #start()} right after launch, as that API requires.
 */
@Slf4j
@Component
public class DbosRuntime implements SmartLifecycle {

    private final DBOS dbos;
    private volatile boolean running = false;

    public DbosRuntime(AgentProperties props, AgentWorkerClient client, ModelFactory modelFactory,
                       LlmMessageMapper mapper, ResponseTemplates templates) {
        AgentProperties.Dbos d = props.getDbos();
        if (d.getDatabaseUrl() == null || d.getDatabaseUrl().isBlank()) {
            throw new IllegalStateException(
                    "agent.dbos.database-url is not set — provide AGENT_DBOS_DATABASE_URL (the shared DBOS Postgres)");
        }

        DBOSConfig config = DBOSConfig.defaults(d.getAppName())
                .withDatabaseUrl(d.getDatabaseUrl())
                .withDatabaseSchema(d.getSchema())
                .withListenQueues(Queues.RUN_QUEUE)
                .withMigrate(true);
        if (d.getUsername() != null) {
            config = config.withDbUser(d.getUsername());
        }
        if (d.getPassword() != null) {
            config = config.withDbPassword(d.getPassword());
        }
        if (d.getApplicationVersion() != null && !d.getApplicationVersion().isBlank()) {
            config = config.withAppVersion(d.getApplicationVersion());
        }
        this.dbos = new DBOS(config);

        AgentRunner runner = new AgentRunner(dbos, client,
                new LlmCall(client, modelFactory, mapper, templates, props.getConcurrency().getLlm(),
                        props.getLlm()),
                new ToolCallSteps(client, props.getTool()), templates, props.getAgent().getMaxTurns(),
                props.getContext().getMicrocompactAtTokens(), props.getContext().getKeepToolTurns());
        dbos.registerProxy(AgentRunWorkflow.class, runner, Queues.INSTANCE);
    }

    /** The launched DBOS instance — for infra jobs using its public admin API (retention). */
    public DBOS dbos() {
        return dbos;
    }

    @Override
    public void start() {
        dbos.launch();

        // Database-backed queues are registered after launch. partitionConcurrency applies per
        // partition key, and the producer partitions by session, so this is exactly one executing
        // run per session across the fleet. A queue-wide concurrency would bound the fleet instead,
        // which the session contract does not ask for; per-worker load on the model provider is
        // bounded by the LlmCall semaphore, a run waiting on a model or a tool parks a virtual
        // thread (DBOS executes workflows on virtual threads), and memory per run is bounded by the
        // tool-output cap.
        //
        // This is about DBOS internals, not our code, and nothing fails loudly if it stops
        // holding — a lost single-writer guarantee shows up as interleaved history, not as an
        // exception. Read off dev.dbos:transact 1.4.0: QueuesDAO.startQueuedWorkflows enforces the
        // limit per partition and takes an advisory lock on the scope it spends, and the batched
        // partitioned dequeue locks each partition it claims, so the limit is exact across
        // executors; re-read on the next version bump.
        dbos.registerQueue(Queues.RUN_QUEUE, new QueueOptions().withPartitionConcurrency(1));

        running = true;
        log.info("DBOS launched; listening on queue {} (workflow {})", Queues.RUN_QUEUE, Queues.RUN_WORKFLOW);
    }

    @Override
    public void stop() {
        if (running) {
            dbos.shutdown();
            running = false;
            log.info("DBOS shut down");
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        // Start last / stop first.
        return Integer.MAX_VALUE;
    }
}
