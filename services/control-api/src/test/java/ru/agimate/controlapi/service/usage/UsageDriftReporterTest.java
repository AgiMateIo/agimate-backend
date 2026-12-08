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
import ru.agimate.controlapi.database.entities.UsageBalance;
import ru.agimate.controlapi.database.entities.UsageLog;
import ru.agimate.controlapi.database.entities.UsageWindow;
import ru.agimate.controlapi.database.enums.UsagePayer;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.repositories.UsageBalanceRepository;
import ru.agimate.controlapi.database.repositories.UsageLogRepository;
import ru.agimate.controlapi.database.repositories.UsageWindowRepository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UsageDriftReporter: расхождение баланса с журналом только логируется")
class UsageDriftReporterTest {

    private static final LocalDateTime FROM = LocalDateTime.of(2026, 12, 5, 0, 0);
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 5, 12, 0);
    private static final LocalDateTime ANCHOR = LocalDateTime.of(2026, 12, 5, 9, 0);

    private static final UUID BALANCE_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID PROVIDER_ID = UUID.randomUUID();
    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final String PURPOSE = "CHAT";

    @Mock
    private UsageBalanceRepository balanceRepository;
    @Mock
    private UsageWindowRepository windowRepository;
    @Mock
    private UsageLogRepository logRepository;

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
            balances(balance(UsageWindowKind.WEEK, new BigDecimal("5.000000"), 10L));
            anchors(window(UsageWindowKind.WEEK));
            journal(journalRow(new BigDecimal("5.000000"), 4, 6, ANCHOR.plusMinutes(5)));

            assertEquals(0, reporter.report(FROM, NOW));
            assertTrue(warnMessages().isEmpty(), warnMessages());
            verify(balanceRepository, never()).save(any());
        }

        @Test
        @DisplayName("очки разошлись: warn с id строки и суммами, строка не перезаписана")
        void pointsMismatchIsLoggedAndBalanceIsUntouched() {
            balances(balance(UsageWindowKind.WEEK, new BigDecimal("5.000000"), 10L));
            anchors(window(UsageWindowKind.WEEK));
            journal(journalRow(new BigDecimal("4.000000"), 4, 6, ANCHOR.plusMinutes(5)));

            int mismatches = reporter.report(FROM, NOW);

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
            balances(balance(UsageWindowKind.WEEK, new BigDecimal("5.000000"), 10L));
            anchors(window(UsageWindowKind.WEEK));
            journal(journalRow(new BigDecimal("5.000000"), 4, 5, ANCHOR.plusMinutes(5)));

            assertEquals(1, reporter.report(FROM, NOW));
        }

        @Test
        @DisplayName("запись журнала до якоря окна ложного расхождения не даёт")
        void journalBeforeAnchorIsOutsideTheWindow() {
            balances(balance(UsageWindowKind.WEEK, new BigDecimal("5.000000"), 10L));
            anchors(window(UsageWindowKind.WEEK));
            journal(
                    journalRow(new BigDecimal("4.000000"), 4, 4, ANCHOR.minusMinutes(5)),
                    journalRow(new BigDecimal("5.000000"), 4, 6, ANCHOR.plusMinutes(5)));

            assertEquals(0, reporter.report(FROM, NOW));
            assertTrue(warnMessages().isEmpty(), warnMessages());
        }
    }

    @Nested
    @DisplayName("выборка")
    class Selection {

        @Test
        @DisplayName("балансов нет — ноль без чтения окон и журнала")
        void noBalancesIsZero() {
            when(balanceRepository.findByUpdatedAtGreaterThanEqual(FROM)).thenReturn(List.of());

            assertEquals(0, reporter.report(FROM, NOW));

            verify(windowRepository, never()).findByUserIdIn(anyCollection());
            verify(logRepository, never()).findByUserIdInAndCreatedAtGreaterThanEqual(anyCollection(), any());
        }

        @Test
        @DisplayName("у строки нет якоря окна — она пропускается")
        void balanceWithoutAnchorIsSkipped() {
            balances(balance(UsageWindowKind.WEEK, new BigDecimal("5.000000"), 10L));
            anchors();

            assertEquals(0, reporter.report(FROM, NOW));

            verify(logRepository, never()).findByUserIdInAndCreatedAtGreaterThanEqual(anyCollection(), any());
        }
    }

    private void balances(UsageBalance... rows) {
        when(balanceRepository.findByUpdatedAtGreaterThanEqual(FROM)).thenReturn(List.of(rows));
    }

    private void anchors(UsageWindow... rows) {
        when(windowRepository.findByUserIdIn(anyCollection())).thenReturn(List.of(rows));
    }

    private void journal(UsageLog... rows) {
        when(logRepository.findByUserIdInAndCreatedAtGreaterThanEqual(anyCollection(), any()))
                .thenReturn(List.of(rows));
    }

    private String warnMessages() {
        return appender.list.stream()
                .filter(event -> event.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .collect(Collectors.joining("\n"));
    }

    private static UsageBalance balance(UsageWindowKind window, BigDecimal points, long tokens) {
        return UsageBalance.builder()
                .id(BALANCE_ID)
                .userId(USER_ID)
                .window(window)
                .payer(UsagePayer.PLATFORM)
                .resource(UsageResource.LLM)
                .modelPurpose(PURPOSE)
                .providerId(PROVIDER_ID)
                .points(points)
                .tokens(tokens)
                .requests(1)
                .build();
    }

    private static UsageWindow window(UsageWindowKind window) {
        return UsageWindow.builder()
                .userId(USER_ID)
                .window(window)
                .openedAt(ANCHOR)
                .build();
    }

    private static UsageLog journalRow(BigDecimal points, int input, int output, LocalDateTime at) {
        UsageLog row = UsageLog.builder()
                .userId(USER_ID)
                .agentId(AGENT_ID)
                .resource(UsageResource.LLM)
                .providerId(PROVIDER_ID)
                .modelPurpose(PURPOSE)
                .model("gpt-5-mini")
                .payer(UsagePayer.PLATFORM)
                .inputTokens(input)
                .outputTokens(output)
                .points(points)
                .build();
        row.setCreatedAt(at);
        return row;
    }
}
