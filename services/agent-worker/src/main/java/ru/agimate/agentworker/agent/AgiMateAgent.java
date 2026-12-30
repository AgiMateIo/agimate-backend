package ru.agimate.agentworker.agent;

import lombok.extern.slf4j.Slf4j;
import ru.agimate.agentworker.agent.error.EmptyAnswerExhausted;
import ru.agimate.agentworker.agent.error.LlmCallError;
import ru.agimate.agentworker.agent.error.LlmResponseIncomplete;
import ru.agimate.agentworker.agent.error.MaxTurnsExceeded;
import ru.agimate.agentworker.agent.error.RunCancelled;
import ru.agimate.agentworker.agent.model.AgentChatMessage;
import ru.agimate.agentworker.agent.model.LlmMeta;
import ru.agimate.agentworker.agent.model.LlmUsage;
import ru.agimate.agentworker.agent.model.ToolDef;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Minimal agent turn-loop over {@link AgentChatMessage}. Drives a model conversation manually so
 * the LLM call and tool calls can be dispatched on separate DBOS queues. The agent knows nothing
 * about DBOS, credentials, transport, or history — the LLM call and the tool dispatcher are
 * injected, and the initial message list is built by the caller.
 *
 * <p>Each turn asks the model, {@link #classify classifies} the reply and acts on the verdict. A
 * tool turn notifies twice — the calls before the dispatch, the results after — so the backend can
 * show a call the moment it is made, ahead of its possibly slow execution.
 *
 * <p>Four policies keep a degenerate turn from passing for an answer: cancellation (two cooperative
 * checks below), steering ({@link #absorbSteering}), the turn budget and its soft landing
 * ({@link TurnBudget}), and the empty-reply guard. The last exists
 * because reasoning models behind OpenAI-compatible gateways can spend the whole generation on
 * {@code reasoning_content} and return an empty {@code content} with {@code finish_reason: stop};
 * nothing marks that as a failure, so without the guard a run ends «successfully» into silence.
 */
@Slf4j
public class AgiMateAgent {

    /** One, not several: a re-ask usually clears the hiccup, and each costs a full call the user waits through. */
    static final int MAX_EMPTY_RETRIES = 1;

    /** How many turns before the cap the wrap-up notice is injected; the last turn runs without tools. */
    static final int WRAP_UP_TURNS = 2;

    /**
     * Without a cap a chatty session would keep one run alive — and RUNNING — forever, with nothing
     * but a manual stop to end it. Past it the seam stops polling and queued messages run on their own.
     */
    static final int MAX_STEERING_RESETS = 5;

    /** Injected single-model-request call; throws {@link LlmCallError} on HTTP/API failure. */
    @FunctionalInterface
    public interface LlmCaller {
        LlmReply call(List<AgentChatMessage> messages, List<ToolDef> toolDefs);
    }

    /**
     * How the model ended the turn. Provider dialects are mapped to this in the dispatcher, so the
     * loop never sees a raw {@code finish_reason}. {@code UNKNOWN} covers absent and unrecognised
     * values ({@code end_turn}, {@code eos}, null), where the message's own shape decides instead.
     */
    public enum Completion {TOOL_CALLS, STOP, UNKNOWN}

    /**
     * An LLM reply. {@code meta} is the provenance the turn ledger keeps, {@code usage} the call's
     * tokens ({@code null} when there is nothing to account), {@code incompleteReason} the terminal
     * truncation reason ({@code null} on a normal finish). The loop surfaces {@code usage}
     * <b>before</b> acting on {@code incompleteReason}: a truncated call has already spent them.
     */
    public record LlmReply(AgentChatMessage message, LlmMeta meta, LlmUsage usage,
                           LlmResponseIncomplete.Reason incompleteReason, Completion completion) {

        public LlmReply {
            completion = completion != null ? completion : Completion.UNKNOWN;
        }

        public static LlmReply of(AgentChatMessage message) {
            return new LlmReply(message, null, null, null, Completion.UNKNOWN);
        }
    }

    /**
     * Injected tool dispatch: enqueue every call (deterministic order) and return results in order.
     * Never throws for tool failures — a failed call comes back as a failed {@link AgentChatMessage.ToolResult}.
     */
    @FunctionalInterface
    public interface ToolDispatcher {
        List<AgentChatMessage.ToolResult> dispatchAll(List<AgentChatMessage.ToolCall> calls);
    }

    /** Synthetic result for a call stopped before it was made. */
    private static final String CANCELLED_RESULT_JSON = "{\"error\":\"cancelled by the user\"}";

    /**
     * Rough chars-per-token for tool output and for the usage-less fallback estimate: provider
     * usage stays authoritative, this only fills the gap between calls and the no-usage case.
     */
    private static final int CHARS_PER_TOKEN = 3;

    private final LlmCaller llmCaller;
    private final ToolDispatcher toolDispatcher;
    private final Supplier<List<ToolDef>> toolDefs;
    private final int maxTurns;
    private final String wrapUpNotice;
    private final RunRecorder recorder;
    private final int microcompactAtTokens;
    private final int keepToolTurns;

    /** @param toolDefs     the tools the model may call, read afresh every turn: a disclosure
     *                      result grows the set mid-run ({@link ToolRegistry#disclose})
     *  @param wrapUpNotice the soft landing's «finish with what you have», resolved by the caller
     *                      ({@code ResponseTemplates.wrapUp}) — the model reads it, so it follows
     *                      the dialogue's language, not this class */
    public AgiMateAgent(LlmCaller llmCaller, ToolDispatcher toolDispatcher, Supplier<List<ToolDef>> toolDefs,
                       int maxTurns, String wrapUpNotice, RunRecorder recorder) {
        this(llmCaller, toolDispatcher, toolDefs, maxTurns, wrapUpNotice, recorder, 0, 2);
    }

    /**
     * @param microcompactAtTokens prompt tokens of the previous call above which old tool results
     *                             are cleared before the next call; zero or less disables it
     * @param keepToolTurns        how many newest tool-result turns stay verbatim
     */
    public AgiMateAgent(LlmCaller llmCaller, ToolDispatcher toolDispatcher, Supplier<List<ToolDef>> toolDefs,
                       int maxTurns, String wrapUpNotice, RunRecorder recorder,
                       int microcompactAtTokens, int keepToolTurns) {
        this.llmCaller = llmCaller;
        this.toolDispatcher = toolDispatcher;
        this.toolDefs = toolDefs;
        this.maxTurns = maxTurns;
        this.wrapUpNotice = wrapUpNotice;
        this.recorder = recorder != null ? recorder : RunRecorder.NOOP;
        this.microcompactAtTokens = microcompactAtTokens;
        this.keepToolTurns = keepToolTurns;
    }

    /**
     * Drive the loop starting from {@code messages} (mutated in place). Returns the final text.
     * Throws {@link MaxTurnsExceeded} if no final reply is produced.
     */
    public String run(List<AgentChatMessage> messages) {
        TurnBudget turnBudget = new TurnBudget(maxTurns);
        int emptyRetries = 0;
        boolean started = false;
        // Tracked so an absorption can pull it back out of the list.
        AgentChatMessage injectedWrapUp = null;
        // Collected as we go rather than scanned off `messages`, which opens with earlier runs' history.
        LinkedHashSet<String> executed = new LinkedHashSet<>();
        // Budget state: the previous call's exact prompt/completion, plus the chars of tool results
        // appended after it — together an estimate of the next request before it is sent.
        Integer lastPromptTokens = null;
        int lastCompletionTokens = 0;
        long toolCharsAfterCall = 0;
        boolean reask = false;
        while (turnBudget.next()) {
            // The seam: the message list is whole here, so the run can be left loadable. Cancellation
            // goes first — a stop must not absorb new work on its way out.
            if (recorder.cancelRequested()) {
                log.info("turn {}: cancelled — stopping at the seam", turnBudget.current());
                throw new RunCancelled(List.copyOf(executed));
            }
            // «Finish now» contradicts fresh work; the re-armed soft landing injects it again if needed.
            if (absorbSteering(messages, turnBudget) && injectedWrapUp != null) {
                messages.remove(injectedWrapUp);
                injectedWrapUp = null;
            }
            // The seam is behind us — the turn's number cannot change for the rest of the body.
            final int turn = turnBudget.current();
            // After the first seam's poll, so messages steered in while the run sat queued land in
            // the snapshot: it must be exactly what the first LLM call sees.
            if (!started) {
                notifyStart(messages);
                started = true;
            }
            if (turnBudget.wrapUpTurn()) {
                // Ephemeral: no notify, so it reaches the model but neither history nor the channel.
                log.info("turn {}/{}: injecting wrap-up notice", turn, turnBudget.max());
                injectedWrapUp = AgentChatMessage.user(wrapUpNotice);
                messages.add(injectedWrapUp);
            }
            List<ToolDef> tools = turnBudget.toolless() ? List.of() : toolDefs.get();
            if (reask) {
                reask = false;
            } else {
                compactIfNeeded(messages,
                        estimateNextPrompt(messages, tools, lastPromptTokens, lastCompletionTokens,
                                toolCharsAfterCall),
                        turn);
            }
            log.info("turn {}/{}: requesting LLM{}", turn, turnBudget.max(), turnBudget.toolless() ? " (tool-less final)" : "");
            LlmReply reply = llmCaller.call(messages, tools);
            // Before any decision: a truncated call has already spent its tokens while the turn is
            // about to break off.
            notifyUsage(reply.usage());
            LlmUsage usage = reply.usage();
            if (usage != null && usage.promptTokens() > 0) {
                lastPromptTokens = usage.promptTokens();
                lastCompletionTokens = Math.max(0, usage.completionTokens());
            } else {
                lastPromptTokens = null;
                lastCompletionTokens = 0;
            }
            toolCharsAfterCall = 0;
            if (reply.incompleteReason() != null) {
                throw new LlmResponseIncomplete(reply.incompleteReason());
            }
            AgentChatMessage assistant = reply.message();
            messages.add(assistant);

            switch (classify(reply)) {
                case EMPTY -> {
                    if (emptyRetries >= MAX_EMPTY_RETRIES) {
                        log.warn("turn {}: still empty after {} retry(-ies), aborting", turn, MAX_EMPTY_RETRIES);
                        throw new EmptyAnswerExhausted("model returned no text after "
                                + MAX_EMPTY_RETRIES + " retry(-ies)");
                    }
                    emptyRetries++;
                    log.warn("turn {}: empty reply, re-asking ({}/{})",
                            turn, emptyRetries, MAX_EMPTY_RETRIES);
                    // Nothing takes the empty turn's place, so the re-ask is byte-for-byte the request
                    // that produced it — that is the hypothesis: a provider hiccup a re-roll clears.
                    // Keeping the turn is not an option either, strict gateways reject empty content.
                    messages.remove(messages.size() - 1);
                    reask = true;
                }
                case ANSWER -> {
                    String answer = text(assistant);
                    notify(List.of(assistant), reply.meta());
                    log.info("turn {}: final answer ({} chars)", turn, answer.length());
                    return answer;
                }
                case CALLS_LOST -> {
                    // The turn keeps its text, so the model sees its own attempt and can repeat it as a
                    // structural call; the turn cap ends the run if it never does.
                    log.warn("turn {}: finish_reason says tool calls, none parsed — re-asking", turn);
                    notify(List.of(assistant), reply.meta());
                }
                case DISPATCH -> {
                    // Calls now, results after the dispatch: the channel shows a call the moment it is made.
                    notify(List.of(assistant), reply.meta());
                    // The cheapest place to stop: decided, but nothing sent yet — later it is irreversible.
                    if (recorder.cancelRequested()) {
                        log.info("turn {}: cancelled — {} call(s) not made", turn, assistant.toolCalls().size());
                        toolCharsAfterCall += recordResults(messages, cancelledResults(assistant.toolCalls()));
                        throw new RunCancelled(List.copyOf(executed));
                    }
                    toolCharsAfterCall += dispatchTools(messages, assistant, executed, turn);
                }
            }
        }
        throw new MaxTurnsExceeded("agent loop exceeded " + maxTurns + " turns without a final reply");
    }

    /**
     * Runs the assistant's calls and appends the single tool-result message they produce, collecting
     * the names that actually returned — the receipt a stop reports. Non-terminal by construction: a
     * failed call comes back as a failed result, so the loop, not this method, decides what ends a run.
     */
    private long dispatchTools(List<AgentChatMessage> messages, AgentChatMessage assistant,
                               Set<String> executed, int turn) {
        log.info("turn {}: dispatching {} tool call(s): {}", turn, assistant.toolCalls().size(),
                assistant.toolCalls().stream().map(AgentChatMessage.ToolCall::name).toList());
        List<AgentChatMessage.ToolResult> results = toolDispatcher.dispatchAll(assistant.toolCalls());
        long chars = recordResults(messages, results);
        for (AgentChatMessage.ToolResult result : results) {
            if (!result.failed() && result.name() != null) {
                executed.add(result.name());
            }
        }
        return chars;
    }

    /**
     * Microcompaction before a call, against an estimate of the request about to be sent — not the
     * previous prompt: between the two calls the previous completion and new tool outputs were
     * appended, and checking only the old prompt would send one oversized request first. Above the
     * budget, old tool outputs are replaced with a placeholder — newer turns and disclosed material
     * stay. Replay-safe: the previous reply's usage comes from the step checkpoint.
     */
    private void compactIfNeeded(List<AgentChatMessage> messages, int estimatedPromptTokens, int turn) {
        if (microcompactAtTokens <= 0 || estimatedPromptTokens <= microcompactAtTokens) {
            return;
        }
        int cleared = ToolResultCompactor.clearOlder(messages, keepToolTurns);
        if (cleared > 0) {
            log.info("turn {}: cleared {} old tool result(s) — estimated next prompt {} tokens (budget {})",
                    turn, cleared, estimatedPromptTokens, microcompactAtTokens);
        }
    }

    /**
     * Prompt tokens of the next request: the previous provider-reported prompt plus its completion
     * (the assistant turn appended next) and an estimate of the tool outputs added since. When usage
     * is missing (a gateway that omits it, or prompt_tokens = 0) the messages and tool schemas are
     * estimated by characters instead, so the budget degrades rather than disappears.
     */
    private static int estimateNextPrompt(List<AgentChatMessage> messages, List<ToolDef> tools,
                                          Integer lastPromptTokens, int lastCompletionTokens,
                                          long toolCharsAfterCall) {
        if (lastPromptTokens != null) {
            long tokens = (long) lastPromptTokens + lastCompletionTokens
                    + (toolCharsAfterCall + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN;
            return (int) Math.min(Integer.MAX_VALUE, tokens);
        }
        long chars = 0;
        for (ToolDef tool : tools) {
            chars += length(tool.name()) + length(tool.description()) + length(tool.parametersJsonSchema());
        }
        for (AgentChatMessage message : messages) {
            chars += charsOf(message);
        }
        return (int) Math.min(Integer.MAX_VALUE, (chars + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN);
    }

    private static long charsOf(AgentChatMessage message) {
        long chars = length(message.text()) + length(message.reasoning());
        for (AgentChatMessage.ToolCall call : message.toolCalls()) {
            chars += length(call.name()) + length(call.argumentsJson());
        }
        for (AgentChatMessage.ToolResult result : message.toolResults()) {
            chars += length(result.name()) + length(result.contentJson());
        }
        return chars;
    }

    private static int length(String value) {
        return value == null ? 0 : value.length();
    }

    /**
     * The steering half of the seam: messages of the session that arrived while this run was working.
     * Absorbing them resets the turn budget — the new message deserves the full allowance — which
     * also re-arms the soft landing. Never terminal, unlike the cancellation check that precedes it.
     *
     * @return whether anything was absorbed
     */
    private boolean absorbSteering(List<AgentChatMessage> messages, TurnBudget budget) {
        if (!budget.canSteer()) {
            return false;
        }
        List<AgentChatMessage> absorbed = recorder.pollSteering();
        if (absorbed.isEmpty()) {
            return false;
        }
        int at = budget.current();
        budget.reset();
        messages.addAll(absorbed);
        log.info("turn {}: absorbed {} steered message(s), turn budget reset ({}/{})",
                at, absorbed.size(), budget.resets(), MAX_STEERING_RESETS);
        return true;
    }

    /** What the loop does with a reply — see {@link #classify}. */
    enum Verdict {
        /** No text and no calls: not a final answer, whatever {@code finish_reason} claims. */
        EMPTY,
        /** The turn is done and its text is the run's answer. */
        ANSWER,
        /** The model went for a tool and the call was lost — a gateway dropped it, arguments failed to parse. */
        CALLS_LOST,
        /** The assistant's calls are ready to dispatch. */
        DISPATCH
    }

    /**
     * The whole {@code finish_reason} × tool-calls × text table in one place. The order is the policy,
     * not an accident: EMPTY comes first, so a «tool calls» finish whose calls did not survive the
     * gateway and left no text lands there rather than being re-sent as empty assistant content,
     * which strict gateways reject.
     */
    static Verdict classify(LlmReply reply) {
        boolean hasCalls = reply.message().hasToolCalls();
        if (!hasCalls && text(reply.message()).isBlank()) {
            return Verdict.EMPTY;
        }
        if (!continues(reply)) {
            return Verdict.ANSWER;
        }
        return hasCalls ? Verdict.DISPATCH : Verdict.CALLS_LOST;
    }

    private static String text(AgentChatMessage message) {
        return message.text() != null ? message.text() : "";
    }

    /**
     * Does the turn continue? The provider's {@code finish_reason} decides: {@code TOOL_CALLS} — the
     * model is mid-work, {@code STOP} — it is done and the message is the answer. Only when the
     * provider said nothing recognisable does the message's own shape decide.
     */
    private static boolean continues(LlmReply reply) {
        return switch (reply.completion()) {
            case TOOL_CALLS -> true;
            case STOP -> false;
            case UNKNOWN -> reply.message().hasToolCalls();
        };
    }

    private long recordResults(List<AgentChatMessage> messages, List<AgentChatMessage.ToolResult> results) {
        AgentChatMessage toolMsg = AgentChatMessage.toolResults(results);
        messages.add(toolMsg);
        notify(List.of(toolMsg), null);
        long chars = 0;
        for (AgentChatMessage.ToolResult result : results) {
            chars += length(result.contentJson());
        }
        return chars;
    }

    /** Answers every call without making it: a {@code tool_use} with no {@code tool_result} is rejected next run. */
    private static List<AgentChatMessage.ToolResult> cancelledResults(List<AgentChatMessage.ToolCall> calls) {
        return calls.stream()
                .map(c -> new AgentChatMessage.ToolResult(c.id(), c.name(), CANCELLED_RESULT_JSON, true))
                .toList();
    }

    private void notify(List<AgentChatMessage> newMessages, LlmMeta meta) {
        recorder.onMessages(newMessages, meta);
    }

    private void notifyUsage(LlmUsage usage) {
        if (usage != null) {
            recorder.onUsage(usage);
        }
    }

    /** Immutable copy — the loop mutates {@code messages}, the snapshot must be turn-1 state. */
    private void notifyStart(List<AgentChatMessage> messages) {
        recorder.onStart(List.copyOf(messages));
    }
}
