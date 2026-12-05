package ru.agimate.controlapi.service.usage;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import ru.agimate.controlapi.database.entities.UsageCounter;
import ru.agimate.controlapi.database.entities.UsageLog;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.repositories.UsageCounterRepository;
import ru.agimate.controlapi.database.repositories.UsageQueryRepository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("CounterDriftReporter: расхождение счётчика с журналом только логируется")
class CounterDriftReporterTest {

    private static final LocalDateTime FROM = LocalDateTime.of(2026, 12, 5, 0, 0);
    private static final LocalDateTime TO = LocalDateTime.of(2026, 12, 6, 0, 0);
    private static final LocalDateTime BUCKET = LocalDateTime.of(2026, 12, 5, 9, 0);

    private static final UUID COUNTER_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID PROVIDER_ID = UUID.randomUUID();
    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final String PURPOSE = "CHAT";

    @Mock
    private UsageCounterRepository counterRepository;
    @Mock
    private UsageQueryRepository queryRepository;

    @InjectMocks
    private CounterDriftReporter reporter;

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void attachAppender() {
        logger = (Logger) LoggerFactory.getLogger(CounterDriftReporter.class);
        // Assert on the event, not on console noise: an additive logger still sends it to root.
        logger.setAdditive(false);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detachAppender() {
        logger.detachAppender(appender);
        logger.setAdditive(true);
    }

    @Nested
    @DisplayName("сверка бакета")
    class Compare {

        @Test
        @DisplayName("очки разошлись: warn с id счётчика и суммами, счётчик не перезаписан")
        void pointsMismatchIsLoggedAndCounterIsUntouched() {
            counters(llmCounter(COUNTER_ID, USER_ID, new BigDecimal("5.000000"), 10L));
            journal(llmJournal(USER_ID, new BigDecimal("4.000000"), 4, 6));

            int mismatches = reporter.report(FROM, TO);

            assertEquals(1, mismatches);
            String warn = warnMessages();
            assertTrue(warn.contains(COUNTER_ID.toString()), warn);
            assertTrue(warn.contains("5.000000"), warn);
            assertTrue(warn.contains("4.000000"), warn);
            verify(counterRepository, never()).save(any());
            verify(counterRepository, never()).deleteOldBuckets(any(), anyInt());
        }

        @Test
        @DisplayName("токены разошлись — тоже расхождение")
        void tokensMismatchIsReported() {
            counters(llmCounter(COUNTER_ID, USER_ID, new BigDecimal("5.000000"), 10L));
            journal(llmJournal(USER_ID, new BigDecimal("5.000000"), 4, 5));

            assertEquals(1, reporter.report(FROM, TO));
        }

        @Test
        @DisplayName("совпавший бакет — ни warn, ни записи")
        void matchingBucketIsSilent() {
            counters(llmCounter(COUNTER_ID, USER_ID, new BigDecimal("5.000000"), 10L));
            journal(llmJournal(USER_ID, new BigDecimal("5.000000"), 4, 6));

            assertEquals(0, reporter.report(FROM, TO));
            assertTrue(warnMessages().isEmpty(), warnMessages());
            verify(counterRepository, never()).save(any());
        }

        @Test
        @DisplayName("счётчик без строк журнала — расхождение")
        void counterWithoutJournalIsMismatch() {
            counters(llmCounter(COUNTER_ID, USER_ID, new BigDecimal("5.000000"), 10L));
            journal();

            assertEquals(1, reporter.report(FROM, TO));
        }

        @Test
        @DisplayName("битая строка не обрывает отчёт об остальных")
        void badRowDoesNotStopTheRest() {
            UUID brokenUser = UUID.randomUUID();
            UUID driftedUser = UUID.randomUUID();
            UsageCounter broken = llmCounter(UUID.randomUUID(), brokenUser, new BigDecimal("1"), 1L);
            broken.setPoints(null);
            counters(broken,
                    llmCounter(UUID.randomUUID(), driftedUser, new BigDecimal("5.000000"), 10L));
            journal(llmJournal(driftedUser, new BigDecimal("4.000000"), 4, 6));

            assertEquals(1, reporter.report(FROM, TO));
        }
    }

    private void counters(UsageCounter... rows) {
        when(counterRepository.findByBucketStartGreaterThanEqualAndBucketStartLessThan(FROM, TO))
                .thenReturn(List.of(rows));
    }

    private void journal(UsageLog... rows) {
        when(queryRepository.findByCreatedAtGreaterThanEqualAndCreatedAtLessThan(
                FROM, TO.plus(UsageBucket.SIZE))).thenReturn(List.of(rows));
    }

    private String warnMessages() {
        return appender.list.stream()
                .filter(event -> event.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .collect(Collectors.joining("\n"));
    }

    private static UsageCounter llmCounter(UUID id, UUID userId, BigDecimal points, long tokens) {
        return UsageCounter.builder()
                .id(id)
                .resource(UsageResource.LLM)
                .modelPurpose(PURPOSE)
                .providerId(PROVIDER_ID)
                .userId(userId)
                .bucketStart(BUCKET)
                .points(points)
                .tokens(tokens)
                .requests(1)
                .build();
    }

    private static UsageLog llmJournal(UUID userId, BigDecimal points, int input, int output) {
        UsageLog row = UsageLog.builder()
                .userId(userId)
                .agentId(AGENT_ID)
                .resource(UsageResource.LLM)
                .providerId(PROVIDER_ID)
                .modelPurpose(PURPOSE)
                .model("gpt-5-mini")
                .inputTokens(input)
                .outputTokens(output)
                .points(points)
                .build();
        row.setCreatedAt(BUCKET.plusMinutes(5));
        return row;
    }
}
