package ru.agimate.agentworker.llm;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import ru.agimate.agentworker.agent.model.AgentChatMessage;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Collects a streamed chat response into the single turn the loop expects, so nothing above the
 * transport can tell the answer arrived in pieces.
 *
 * <p>Stateful and single-threaded by construction: one instance per streaming attempt, fed from the
 * subscriber. Text arrives as deltas and is concatenated here. Reasoning arrives the same way:
 * Spring AI 2.1 carries it in {@code ReasoningPart} deltas, so they are appended. The 2.0.x
 * metadata key is the fallback and holds the running total instead — there the latest value
 * supersedes, because appending the same total on every chunk would repeat it quadratically. Tool
 * calls arrive whole: the module drops the partial argument deltas before {@code getToolCalls()}.
 *
 * <p>Everything it holds is the answer being written, and it holds only that: no chunk is retained
 * past {@link #accept}, so what stays in memory is the size of the turn, not of the stream.
 */
public final class StreamAssembler {

    private final LlmMessageMapper mapper;

    private final long startedAt = System.nanoTime();
    private int chunks;
    private int empty;
    private long firstChunkAt;

    private final StringBuilder text = new StringBuilder();
    private String reasoning;
    private final List<AssistantMessage.ToolCall> toolCalls = new ArrayList<>();
    private String finishReason;
    private Usage usage;

    public StreamAssembler(LlmMessageMapper mapper) {
        this.mapper = mapper;
    }

    /**
     * Fold one chunk in and say whether it carried anything: text, reasoning beyond what was already
     * there, a tool call, a finish reason or usage. An element that carries nothing — the role
     * prelude OpenAI-style providers open with, a gateway's empty keepalive delta — is a chunk on the
     * wire but not the model producing, and the waiting budgets are reset by the latter only:
     * counted as progress, a prelude sent at once would hand «the model is still thinking» to the
     * idle budget instead of the first-chunk one, and a keepalive every half minute would carry a
     * silent attempt all the way to the call ceiling.
     *
     * @return whether the chunk carried anything of the answer or its metadata
     */
    public boolean accept(ChatResponse chunk) {
        chunks++;
        boolean carried = false;
        Generation result = chunk.getResult();
        if (result != null && result.getOutput() != null) {
            AssistantMessage delta = result.getOutput();
            if (delta.getText() != null && !delta.getText().isEmpty()) {
                text.append(delta.getText());
                carried = true;
            }
            String thoughtDelta = mapper.reasoningDelta(chunk);
            if (thoughtDelta != null) {
                // A delta (see the class javadoc): append, or a chunk in the middle of the sequence
                // would overwrite everything before it. Whitespace inside the reasoning is kept, but
                // a delta that is only whitespace is not reasoning on its own.
                String appended = reasoning == null ? thoughtDelta : reasoning + thoughtDelta;
                if (!appended.isBlank()) {
                    reasoning = appended;
                    carried = true;
                }
            } else {
                String thought = mapper.reasoning(chunk);
                if (thought != null && !thought.equals(reasoning)) {
                    // 2.0.x fallback: the running total, so the latest chunk supersedes and a repeat
                    // of the total on a later chunk is nothing new.
                    reasoning = thought;
                    carried = true;
                }
            }
            for (AssistantMessage.ToolCall call : delta.getToolCalls()) {
                // A merged tool-call chunk repeats nothing, but a stray nameless delta would produce a
                // call the backend cannot dispatch — the name is what the tool is addressed by.
                if (call.name() != null && !call.name().isBlank()) {
                    toolCalls.add(call);
                    carried = true;
                }
            }
        }
        String reason = mapper.finishReason(chunk);
        if (reason != null && !reason.isBlank()) {
            finishReason = reason;
            carried = true;
        }
        Usage counted = chunk.getMetadata() != null ? chunk.getMetadata().getUsage() : null;
        if (counted != null && counted.getTotalTokens() != null && counted.getTotalTokens() > 0) {
            // Last non-empty wins: with include_usage the counts ride the tail chunk, but a gateway
            // that repeats a running total on every chunk must not leave us with the first one.
            usage = counted;
            carried = true;
        }
        if (carried && firstChunkAt == 0) {
            firstChunkAt = System.nanoTime();
        } else if (!carried) {
            empty++;
        }
        return carried;
    }

    /** Has anything at all arrived — the line the waiting budgets' error text is judged by. */
    public boolean started() {
        return hasAnswer() || reasoning != null;
    }

    /**
     * Has the model produced any part of the answer itself — text or a tool call? Reasoning alone is
     * not an answer: nothing was shown and no tool was invoked, so a broken attempt can be re-asked;
     * after text or a call a repeat would buy the same generation twice.
     */
    public boolean hasAnswer() {
        return !text.isEmpty() || !toolCalls.isEmpty();
    }

    /** The provider's {@code finish_reason}, or {@code null} if the stream ended without one. */
    public String finishReason() {
        return finishReason;
    }

    /** Token counts from the tail chunk, or {@code null} when the provider sent none. */
    public Usage usage() {
        return usage;
    }

    /** Elements received so far, empty and metadata-only ones included. */
    public int chunks() {
        return chunks;
    }

    /**
     * What has arrived, for the log: how many chunks, how many of them carried nothing, how long the
     * first one that did took, and how much of the turn they add up to. The first-chunk figure is
     * the number the waiting budgets are tuned by — it is the model's thinking time on a provider
     * that streams, and the whole generation on one that buffers.
     */
    public String summary() {
        StringBuilder out = new StringBuilder().append(chunks).append(" chunks (");
        if (empty > 0) {
            out.append(empty).append(" empty, ");
        }
        out.append(firstChunkAt == 0 ? "none"
                        : "first after " + TimeUnit.NANOSECONDS.toMillis(firstChunkAt - startedAt) + " ms")
                .append("), ").append(text.length()).append(" chars text, ")
                .append(reasoning == null ? 0 : reasoning.length()).append(" chars reasoning, ")
                .append(toolCalls.size()).append(" tool calls");
        return out.toString();
    }

    /**
     * The assembled turn.
     *
     * @param callId the LLM call's id — the seed tool call ids are minted from, exactly as on the
     *               non-streaming path, because the backend keys tool call idempotency on them
     */
    public AgentChatMessage message(String callId) {
        List<AgentChatMessage.ToolCall> calls = new ArrayList<>(toolCalls.size());
        for (AssistantMessage.ToolCall call : toolCalls) {
            calls.add(new AgentChatMessage.ToolCall(
                    LlmMessageMapper.mintToolCallId(callId, calls.size()), call.name(), call.arguments()));
        }
        return AgentChatMessage.assistant(text.toString(), reasoning, calls);
    }
}
