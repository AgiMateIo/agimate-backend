package ru.agimate.controlapi.service.board;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.controlapi.database.entities.Agent;
import ru.agimate.controlapi.database.entities.AgenticTeam;
import ru.agimate.controlapi.database.entities.Board;
import ru.agimate.controlapi.database.entities.BoardTask;
import ru.agimate.controlapi.database.entities.BoardTaskComment;
import ru.agimate.controlapi.database.entities.Connection;
import ru.agimate.controlapi.database.enums.BoardTaskStatus;
import ru.agimate.controlapi.database.enums.BoardTaskType;
import ru.agimate.controlapi.database.repositories.*;
import ru.agimate.controlapi.realtime.RealtimePublisher;
import ru.agimate.controlapi.service.dto.board.BoardTaskCommentCreateCommand;
import ru.agimate.controlapi.service.dto.board.BoardTaskCreateCommand;
import ru.agimate.controlapi.service.dto.board.BoardTaskEditCommand;
import ru.agimate.controlapi.service.dto.board.BoardTaskStatusChangeCommand;
import ru.agimate.controlapi.service.team.TeamCircleService;
import ru.agimate.controlapi.service.trigger.Trigger;
import ru.agimate.controlapi.service.trigger.TriggerRouterService;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Эмиссия board-триггеров: connection-строка общая на пользователя, сужение получателей —
 * только через audience, поэтому targets обязаны быть заполнены всегда.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("BoardService — эмиссия триггеров")
class BoardServiceTriggerTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID TEAM_ID = UUID.randomUUID();
    private static final UUID BOARD_ID = UUID.randomUUID();
    private static final UUID CONNECTION_ID = UUID.randomUUID();
    private static final UUID LEAD_ID = UUID.randomUUID();
    private static final UUID WORKER_ID = UUID.randomUUID();
    private static final UUID OUTSIDER_ID = UUID.randomUUID();

    @Mock private BoardRepository boardRepository;
    @Mock private BoardTaskRepository boardTaskRepository;
    @Mock private BoardTaskCommentRepository boardTaskCommentRepository;
    @Mock private AgenticTeamRepository agenticTeamRepository;
    @Mock private AgentRepository agentRepository;
    @Mock private ConnectionRepository connectionRepository;
    @Mock private TriggerRouterService triggerRouterService;
    @Mock private RealtimePublisher realtime;
    @Mock private TeamCircleService teamCircleService;

    @InjectMocks
    private BoardService service;

    private Board board;
    private Agent lead;
    private Agent worker;
    private Agent outsider;

    @BeforeEach
    void setUp() {
        AgenticTeam team = AgenticTeam.builder().id(TEAM_ID).userId(USER_ID).build();
        board = Board.builder().id(BOARD_ID).userId(USER_ID).agenticTeam(team).name("b").build();
        lead = Agent.builder().id(LEAD_ID).userId(USER_ID).agenticTeamId(TEAM_ID).name("lead").build();
        worker = Agent.builder().id(WORKER_ID).userId(USER_ID).agenticTeamId(TEAM_ID).name("worker").build();
        outsider = Agent.builder().id(OUTSIDER_ID).userId(USER_ID).name("outsider").build();

        lenient().when(boardRepository.findById(BOARD_ID)).thenReturn(Optional.of(board));
        // Membership is a pure check; the mock only has to answer it the real way.
        lenient().when(teamCircleService.isMember(any(), any())).thenCallRealMethod();
        lenient().when(agentRepository.findById(LEAD_ID)).thenReturn(Optional.of(lead));
        lenient().when(agentRepository.findById(WORKER_ID)).thenReturn(Optional.of(worker));
        lenient().when(agentRepository.findById(OUTSIDER_ID)).thenReturn(Optional.of(outsider));
        lenient().when(agentRepository.findAllById(any())).thenReturn(List.of(lead, worker, outsider));
        lenient().when(boardTaskRepository.save(any())).thenAnswer(inv -> {
            BoardTask t = inv.getArgument(0);
            if (t.getId() == null) {
                t.setId(UUID.randomUUID());
            }
            return t;
        });
        lenient().when(boardTaskCommentRepository.save(any())).thenAnswer(inv -> {
            BoardTaskComment c = inv.getArgument(0);
            c.setId(UUID.randomUUID());
            return c;
        });
    }

    private void modeConnectionExists() {
        when(connectionRepository.findByUserIdAndConnectorCodeNotDeleted(USER_ID, "board"))
                .thenReturn(List.of(Connection.builder().id(CONNECTION_ID).userId(USER_ID)
                        .connectorCode("board").build()));
    }

    /** The connection row exists, but the guard under test may return before consulting it. */
    private void lenientModeConnectionExists() {
        lenient().when(connectionRepository.findByUserIdAndConnectorCodeNotDeleted(USER_ID, "board"))
                .thenReturn(List.of(Connection.builder().id(CONNECTION_ID).userId(USER_ID)
                        .connectorCode("board").build()));
    }

    private Trigger routedTrigger() {
        ArgumentCaptor<Trigger> captor = ArgumentCaptor.forClass(Trigger.class);
        verify(triggerRouterService).routeTrigger(eq(USER_ID), captor.capture());
        return captor.getValue();
    }

    @Nested
    @DisplayName("createTask")
    class CreateTask {

        @Test
        @DisplayName("с assignee: connectionId = строка-режим, actor = createdBy, target = assignee, boardId в data")
        void withAssignee() {
            modeConnectionExists();

            service.createTask(BOARD_ID, USER_ID, new BoardTaskCreateCommand(
                    BoardTaskType.TASK, "t", "d", LEAD_ID, WORKER_ID, null));

            Trigger trigger = routedTrigger();
            assertEquals(CONNECTION_ID.toString(), trigger.connectionId());
            assertEquals("task_created", trigger.name());
            assertEquals(BOARD_ID.toString(), trigger.data().get("boardId"));
            assertEquals(LEAD_ID, trigger.context().audience().actorAgentId());
            assertEquals(List.of(WORKER_ID), trigger.context().audience().targetAgentIds());
        }

        @Test
        @DisplayName("без assignee: targets = ростер команды")
        void withoutAssigneeTargetsRoster() {
            modeConnectionExists();
            when(teamCircleService.roster(USER_ID, TEAM_ID)).thenReturn(List.of(lead, worker));

            service.createTask(BOARD_ID, USER_ID, new BoardTaskCreateCommand(
                    BoardTaskType.TASK, "t", null, LEAD_ID, null, null));

            Trigger trigger = routedTrigger();
            assertEquals(List.of(LEAD_ID, WORKER_ID), trigger.context().audience().targetAgentIds());
        }

        @Test
        @DisplayName("нет connection-строки board (никто не привязан) — триггер не эмитится")
        void noConnectionNoTrigger() {
            when(connectionRepository.findByUserIdAndConnectorCodeNotDeleted(USER_ID, "board"))
                    .thenReturn(List.of());

            service.createTask(BOARD_ID, USER_ID, new BoardTaskCreateCommand(
                    BoardTaskType.TASK, "t", null, LEAD_ID, WORKER_ID, null));

            verify(triggerRouterService, never()).routeTrigger(any(), any());
        }
    }

    @Nested
    @DisplayName("createComment")
    class CreateComment {

        @Test
        @DisplayName("task_changed(change=comment): снапшот задачи + комментарий, targets = участники")
        void commentTargetsParticipants() {
            modeConnectionExists();
            BoardTask task = BoardTask.builder()
                    .id(UUID.randomUUID())
                    .boardId(BOARD_ID)
                    .userId(USER_ID)
                    .type(BoardTaskType.TASK)
                    .title("t")
                    .createdByAgentId(LEAD_ID)
                    .assigneeAgentId(WORKER_ID)
                    .build();
            when(boardTaskRepository.findById(task.getId())).thenReturn(Optional.of(task));

            service.createComment(BOARD_ID, task.getId(), USER_ID,
                    new BoardTaskCommentCreateCommand(WORKER_ID, "done"));

            Trigger trigger = routedTrigger();
            assertEquals(CONNECTION_ID.toString(), trigger.connectionId());
            assertEquals("task_changed", trigger.name());
            assertEquals("comment", trigger.data().get("change"));
            assertEquals("t", trigger.data().get("title"));
            assertEquals("done", trigger.data().get("comment"));
            assertEquals(WORKER_ID.toString(), trigger.data().get("actorAgentId"));
            assertEquals(BOARD_ID.toString(), trigger.data().get("boardId"));
            assertEquals(WORKER_ID, trigger.context().audience().actorAgentId());
            // Участники: createdBy + assignee; актор (worker) отфильтруется в TriggerAudience.filter.
            assertTrue(trigger.context().audience().targetAgentIds().containsAll(List.of(LEAD_ID, WORKER_ID)));
        }

        @Test
        @DisplayName("task_changed(comment): участник вне команды не попадает в targets")
        void nonMemberParticipantExcludedFromTargets() {
            modeConnectionExists();
            BoardTask task = BoardTask.builder()
                    .id(UUID.randomUUID())
                    .boardId(BOARD_ID)
                    .userId(USER_ID)
                    .type(BoardTaskType.TASK)
                    .title("t")
                    .createdByAgentId(LEAD_ID)
                    .assigneeAgentId(OUTSIDER_ID)
                    .build();
            when(boardTaskRepository.findById(task.getId())).thenReturn(Optional.of(task));

            service.createComment(BOARD_ID, task.getId(), USER_ID,
                    new BoardTaskCommentCreateCommand(WORKER_ID, "done"));

            Trigger trigger = routedTrigger();
            assertEquals(List.of(LEAD_ID), trigger.context().audience().targetAgentIds());
        }

        @Test
        @DisplayName("task_changed(comment): автор задачи вне команды не попадает в targets")
        void nonMemberCreatorExcludedFromTargets() {
            modeConnectionExists();
            BoardTask task = BoardTask.builder()
                    .id(UUID.randomUUID())
                    .boardId(BOARD_ID)
                    .userId(USER_ID)
                    .type(BoardTaskType.TASK)
                    .title("t")
                    .createdByAgentId(OUTSIDER_ID)
                    .assigneeAgentId(WORKER_ID)
                    .build();
            when(boardTaskRepository.findById(task.getId())).thenReturn(Optional.of(task));

            service.createComment(BOARD_ID, task.getId(), USER_ID,
                    new BoardTaskCommentCreateCommand(WORKER_ID, "done"));

            Trigger trigger = routedTrigger();
            assertEquals(List.of(WORKER_ID), trigger.context().audience().targetAgentIds());
        }

        @Test
        @DisplayName("task_changed(comment): все участники задачи вне команды — триггер не эмитится")
        void allParticipantsNonMembersEmitNothing() {
            lenientModeConnectionExists();
            BoardTask task = BoardTask.builder()
                    .id(UUID.randomUUID())
                    .boardId(BOARD_ID)
                    .userId(USER_ID)
                    .type(BoardTaskType.TASK)
                    .title("t")
                    .createdByAgentId(OUTSIDER_ID)
                    .assigneeAgentId(OUTSIDER_ID)
                    .build();
            when(boardTaskRepository.findById(task.getId())).thenReturn(Optional.of(task));

            service.createComment(BOARD_ID, task.getId(), USER_ID,
                    new BoardTaskCommentCreateCommand(WORKER_ID, "done"));

            verify(triggerRouterService, never()).routeTrigger(any(), any());
        }
    }

    @Nested
    @DisplayName("editTask")
    class EditTask {

        private BoardTask task(UUID assigneeId) {
            BoardTask task = BoardTask.builder()
                    .id(UUID.randomUUID())
                    .boardId(BOARD_ID)
                    .userId(USER_ID)
                    .type(BoardTaskType.TASK)
                    .title("t")
                    .description("d")
                    .createdByAgentId(LEAD_ID)
                    .assigneeAgentId(assigneeId)
                    .build();
            when(boardTaskRepository.findById(task.getId())).thenReturn(Optional.of(task));
            return task;
        }

        @Test
        @DisplayName("правка полей без статуса: change=edited + changedFields")
        void contentEditEmitsEdited() {
            modeConnectionExists();
            BoardTask task = task(WORKER_ID);

            service.editTask(null, task.getId(), USER_ID, new BoardTaskEditCommand(
                    WORKER_ID, "new title", "new description", null, null));

            Trigger trigger = routedTrigger();
            assertEquals("task_changed", trigger.name());
            assertEquals("edited", trigger.data().get("change"));
            assertEquals(List.of("title", "description"), trigger.data().get("changedFields"));
            assertEquals("new title", trigger.data().get("title"));
            assertEquals(WORKER_ID.toString(), trigger.data().get("actorAgentId"));
        }

        @Test
        @DisplayName("статус в правке приоритетен: change=status + previousStatus + changedFields")
        void statusWinsDiscriminator() {
            modeConnectionExists();
            BoardTask task = task(WORKER_ID);

            service.editTask(null, task.getId(), USER_ID, new BoardTaskEditCommand(
                    WORKER_ID, "new title", null, null, BoardTaskStatus.IN_PROGRESS));

            Trigger trigger = routedTrigger();
            assertEquals("status", trigger.data().get("change"));
            assertEquals("BACKLOG", trigger.data().get("previousStatus"));
            assertEquals(List.of("title", "status"), trigger.data().get("changedFields"));
        }

        @Test
        @DisplayName("claim: свободную задачу можно взять на себя (change=edited, assignee)")
        void claimUnassigned() {
            modeConnectionExists();
            BoardTask task = task(null);

            service.editTask(null, task.getId(), USER_ID, new BoardTaskEditCommand(
                    WORKER_ID, null, null, WORKER_ID, null));

            Trigger trigger = routedTrigger();
            assertEquals("edited", trigger.data().get("change"));
            assertEquals(List.of("assignee"), trigger.data().get("changedFields"));
            assertEquals(WORKER_ID.toString(), trigger.data().get("assigneeAgentId"));
        }

        @Test
        @DisplayName("claim: перехват чужой задачи запрещён")
        void claimAssignedToOtherRejected() {
            BoardTask task = task(LEAD_ID);

            assertThrows(BadRequestStatusException.class, () ->
                    service.editTask(null, task.getId(), USER_ID, new BoardTaskEditCommand(
                            WORKER_ID, null, null, WORKER_ID, null)));
        }

        @Test
        @DisplayName("правка задачи: assignee вне команды не попадает в targets")
        void nonMemberAssigneeExcludedFromAudience() {
            modeConnectionExists();
            BoardTask task = task(OUTSIDER_ID);

            service.editTask(null, task.getId(), USER_ID, new BoardTaskEditCommand(
                    WORKER_ID, "new title", null, null, null));

            Trigger trigger = routedTrigger();
            assertEquals(List.of(LEAD_ID), trigger.context().audience().targetAgentIds());
        }

        @Test
        @DisplayName("claim: переназначение с исполнителя, вышедшего из команды, разрешено")
        void reassignFromNonMemberAllowed() {
            modeConnectionExists();
            BoardTask task = task(OUTSIDER_ID);

            service.editTask(null, task.getId(), USER_ID, new BoardTaskEditCommand(
                    WORKER_ID, null, null, WORKER_ID, null));

            Trigger trigger = routedTrigger();
            assertEquals(WORKER_ID.toString(), trigger.data().get("assigneeAgentId"));
        }

        @Test
        @DisplayName("claim: переназначение с удалённого исполнителя разрешено")
        void reassignFromDeletedAssigneeAllowed() {
            modeConnectionExists();
            BoardTask task = task(OUTSIDER_ID);
            when(agentRepository.findById(OUTSIDER_ID)).thenReturn(Optional.empty());

            service.editTask(null, task.getId(), USER_ID, new BoardTaskEditCommand(
                    WORKER_ID, null, null, WORKER_ID, null));

            Trigger trigger = routedTrigger();
            assertEquals(WORKER_ID.toString(), trigger.data().get("assigneeAgentId"));
        }

        @Test
        @DisplayName("правка задачи: все участники вне команды — триггер не эмитится")
        void allParticipantsNonMembersEmitNothing() {
            lenientModeConnectionExists();
            BoardTask task = BoardTask.builder()
                    .id(UUID.randomUUID())
                    .boardId(BOARD_ID)
                    .userId(USER_ID)
                    .type(BoardTaskType.TASK)
                    .title("t")
                    .description("d")
                    .createdByAgentId(OUTSIDER_ID)
                    .assigneeAgentId(OUTSIDER_ID)
                    .build();
            when(boardTaskRepository.findById(task.getId())).thenReturn(Optional.of(task));

            service.editTask(null, task.getId(), USER_ID, new BoardTaskEditCommand(
                    WORKER_ID, "new title", null, null, null));

            verify(triggerRouterService, never()).routeTrigger(any(), any());
        }

        @Test
        @DisplayName("no-op (значения совпали) — триггер не эмитится")
        void noopEmitsNothing() {
            BoardTask task = task(WORKER_ID);

            service.editTask(null, task.getId(), USER_ID, new BoardTaskEditCommand(
                    WORKER_ID, "t", "d", WORKER_ID, BoardTaskStatus.BACKLOG));

            verify(triggerRouterService, never()).routeTrigger(any(), any());
        }
    }

    @Nested
    @DisplayName("changeTaskStatus")
    class ChangeTaskStatus {

        @Test
        @DisplayName("task_changed(change=status): снапшот задачи, previousStatus, актор")
        void statusChangeEmitsTaskChanged() {
            modeConnectionExists();
            BoardTask task = BoardTask.builder()
                    .id(UUID.randomUUID())
                    .boardId(BOARD_ID)
                    .userId(USER_ID)
                    .type(BoardTaskType.TASK)
                    .title("t")
                    .createdByAgentId(LEAD_ID)
                    .assigneeAgentId(WORKER_ID)
                    .build();
            when(boardTaskRepository.findById(task.getId())).thenReturn(Optional.of(task));

            service.changeTaskStatus(null, task.getId(), USER_ID,
                    new BoardTaskStatusChangeCommand(BoardTaskStatus.IN_PROGRESS, WORKER_ID));

            Trigger trigger = routedTrigger();
            assertEquals("task_changed", trigger.name());
            assertEquals("status", trigger.data().get("change"));
            assertEquals("t", trigger.data().get("title"));
            assertEquals("IN_PROGRESS", trigger.data().get("status"));
            assertEquals("BACKLOG", trigger.data().get("previousStatus"));
            assertEquals(WORKER_ID.toString(), trigger.data().get("actorAgentId"));
            assertEquals(WORKER_ID, trigger.context().audience().actorAgentId());
        }
    }
}
