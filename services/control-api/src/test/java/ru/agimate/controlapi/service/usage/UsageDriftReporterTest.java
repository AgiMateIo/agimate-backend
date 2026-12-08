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
import ru.agimate.controlapi.database.projections.UsageDriftRowProjection;
import ru.agimate.controlapi.database.repositories.UsageBalanceRepository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UsageDriftReporter: расхождение баланса с журналом только логируется")
class UsageDriftReporterTest {

    private static final LocalDateTime FROM = LocalDateTime.of(2026, 12, 5, 0, 0);

    private static final UUID BALANCE_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();

    @Mock
    private UsageBalanceRepository balanceRepository;

    @InjectMocks
    private UsageDriftReporter reporter;

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void attachAppender() {
        logger = (Logger) LoggerFactory.getLogger(UsageDriftReporter.class);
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
    @DisplayName("сверка баланса с журналом")
    class Compare {

        @Test
        @DisplayName("совпавшая строка — ни warn, ни записи")
        void matchingBalanceIsSilent() {
            rows(llmRow(new BigDecimal("5.000000"), 10L, new BigDecimal("5.000000"), 10L));

            assertEquals(0, reporter.report(FROM));
            assertTrue(warnMessages().isEmpty(), warnMessages());
            verify(balanceRepository, never()).save(any());
        }

        @Test
        @DisplayName("очки разошлись: warn с id строки и суммами, строка не перезаписана")
        void pointsMismatchIsLoggedAndBalanceIsUntouched() {
            rows(llmRow(new BigDecimal("5.000000"), 10L, new BigDecimal("4.000000"), 10L));

            int mismatches = reporter.report(FROM);

            assertEquals(1, mismatches);
            String warn = warnMessages();
            assertTrue(warn.contains(BALANCE_ID.toString()), warn);
            assertTrue(warn.contains("5.000000"), warn);
            assertTrue(warn.contains("4.000000"), warn);
            verify(balanceRepository, never()).save(any());
        }

        @Test
        @DisplayName("токены разошлись — тоже расхождение")
        void tokensMismatchIsReported() {
            rows(llmRow(new BigDecimal("5.000000"), 10L, new BigDecimal("5.000000"), 9L));

            assertEquals(1, reporter.report(FROM));
        }

        @Test
        @DisplayName("нет строк журнала — сумма ноль, расхождения нет")
        void journalAbsentIsZero() {
            rows(llmRow(BigDecimal.ZERO, 0L, BigDecimal.ZERO, 0L));

            assertEquals(0, reporter.report(FROM));
            assertTrue(warnMessages().isEmpty(), warnMessages());
        }

        @Test
        @DisplayName("битая строка не обрывает отчёт об остальных")
        void badRowDoesNotStopTheRest() {
            rows(
                    new DriftRow(UUID.randomUUID(), USER_ID, "WEEK", "LLM", null, 1L, null, null,
                            BigDecimal.ZERO, 0L),
                    llmRow(new BigDecimal("5.000000"), 10L, new BigDecimal("4.000000"), 10L));

            assertEquals(1, reporter.report(FROM));
            assertTrue(warnMessages().contains("Failed to compare"), warnMessages());
        }

        @Test
        @DisplayName("имя тула с переводом строки обезвреживается в логе")
        void toolNameWithNewlineIsSanitized() {
            rows(toolRow("run\nInjected: fake", new BigDecimal("5.000000"), 10L,
                    new BigDecimal("4.000000"), 10L));

            assertEquals(1, reporter.report(FROM));

            String warn = warnMessages();
            assertFalse(warn.contains("run\nInjected"), warn);
            assertTrue(warn.contains("run_Injected: fake"), warn);
        }
    }

    @Nested
    @DisplayName("выборка")
    class Selection {

        @Test
        @DisplayName("строк нет — ноль")
        void noRowsIsZero() {
            when(balanceRepository.findDriftRows(FROM)).thenReturn(List.of());

            assertEquals(0, reporter.report(FROM));
        }
    }

    private void rows(UsageDriftRowProjection... rows) {
        when(balanceRepository.findDriftRows(FROM)).thenReturn(List.of(rows));
    }

    private String warnMessages() {
        return appender.list.stream()
                .filter(event -> event.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .collect(Collectors.joining("\n"));
    }

    private static UsageDriftRowProjection llmRow(BigDecimal points, long tokens,
                                                  BigDecimal journalPoints, long journalTokens) {
        return new DriftRow(BALANCE_ID, USER_ID, "WEEK", "LLM", points, tokens, null, null,
                journalPoints, journalTokens);
    }

    private static UsageDriftRowProjection toolRow(String toolName, BigDecimal points, long tokens,
                                                   BigDecimal journalPoints, long journalTokens) {
        return new DriftRow(BALANCE_ID, USER_ID, "WEEK", "TOOL", points, tokens, "mcp", toolName,
                journalPoints, journalTokens);
    }

    private record DriftRow(
            UUID id,
            UUID userId,
            String windowKind,
            String resource,
            BigDecimal points,
            Long tokens,
            String connectorCode,
            String toolName,
            BigDecimal journalPoints,
            Long journalTokens) implements UsageDriftRowProjection {

        @Override
        public UUID getId() {
            return id;
        }

        @Override
        public UUID getUserId() {
            return userId;
        }

        @Override
        public String getWindowKind() {
            return windowKind;
        }

        @Override
        public String getResource() {
            return resource;
        }

        @Override
        public BigDecimal getPoints() {
            return points;
        }

        @Override
        public Long getTokens() {
            return tokens;
        }

        @Override
        public String getConnectorCode() {
            return connectorCode;
        }

        @Override
        public String getToolName() {
            return toolName;
        }

        @Override
        public BigDecimal getJournalPoints() {
            return journalPoints;
        }

        @Override
        public Long getJournalTokens() {
            return journalTokens;
        }
    }
}
