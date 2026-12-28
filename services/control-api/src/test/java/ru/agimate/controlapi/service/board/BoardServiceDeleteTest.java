package ru.agimate.controlapi.service.board;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.common.rest.error.ForbiddenStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.database.entities.AgenticTeam;
import ru.agimate.controlapi.database.entities.Board;
import ru.agimate.controlapi.database.entities.BoardTask;
import ru.agimate.controlapi.database.repositories.AgentRepository;
import ru.agimate.controlapi.database.repositories.AgenticTeamRepository;
import ru.agimate.controlapi.database.repositories.BoardRepository;
import ru.agimate.controlapi.database.repositories.BoardTaskCommentRepository;
import ru.agimate.controlapi.database.repositories.BoardTaskRepository;
import ru.agimate.controlapi.database.repositories.ConnectionRepository;
import ru.agimate.controlapi.realtime.RealtimePublisher;
import ru.agimate.controlapi.service.team.TeamCircleService;
import ru.agimate.controlapi.service.trigger.TriggerRouterService;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("BoardService.delete — удаление доски со всеми задачами")
class BoardServiceDeleteTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID BOARD_ID = UUID.randomUUID();
    private static final UUID TEAM_ID = UUID.randomUUID();
    private static final UUID OTHER_USER_ID = UUID.randomUUID();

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

    private Board board() {
        AgenticTeam team = AgenticTeam.builder().id(TEAM_ID).userId(USER_ID).name("Team").build();
        return Board.builder().id(BOARD_ID).userId(USER_ID).agenticTeam(team).name("Board").build();
    }

    private static BoardTask task(UUID id) {
        return BoardTask.builder().id(id).boardId(BOARD_ID).userId(USER_ID).title("t").build();
    }

    @Test
    @DisplayName("своя доска с задачами: комментарии → задачи (со сбросом parent) → доска")
    void deletesCommentsTasksAndBoardInOrder() {
        Board board = board();
        UUID taskId = UUID.randomUUID();
        UUID subtaskId = UUID.randomUUID();
        when(boardRepository.findById(BOARD_ID)).thenReturn(Optional.of(board));
        when(boardTaskRepository.findByBoardIdFiltered(BOARD_ID, null, null))
                .thenReturn(List.of(task(taskId), task(subtaskId)));

        service.delete(BOARD_ID, USER_ID);

        InOrder order = inOrder(boardTaskCommentRepository, boardTaskRepository, boardRepository);
        order.verify(boardTaskCommentRepository).deleteByBoardTaskIds(List.of(taskId, subtaskId));
        order.verify(boardTaskRepository).clearParentLinks(eq(BOARD_ID), any(LocalDateTime.class));
        order.verify(boardTaskRepository).deleteByBoardId(BOARD_ID);
        order.verify(boardRepository).delete(board);
    }

    @Test
    @DisplayName("доска без задач: удаляется только доска, задачи и комментарии не трогаем")
    void deletesBoardWithoutTasks() {
        Board board = board();
        when(boardRepository.findById(BOARD_ID)).thenReturn(Optional.of(board));
        when(boardTaskRepository.findByBoardIdFiltered(BOARD_ID, null, null)).thenReturn(List.of());

        service.delete(BOARD_ID, USER_ID);

        verify(boardRepository).delete(board);
        verify(boardTaskCommentRepository, never()).deleteByBoardTaskIds(any());
        verify(boardTaskRepository, never()).clearParentLinks(any(), any());
        verify(boardTaskRepository, never()).deleteByBoardId(any());
    }

    @Test
    @DisplayName("чужая доска — 403, ничего не удалено")
    void foreignBoardRejected() {
        AgenticTeam team = AgenticTeam.builder().id(TEAM_ID).userId(OTHER_USER_ID).name("Team").build();
        Board board = Board.builder().id(BOARD_ID).userId(OTHER_USER_ID).agenticTeam(team).name("Board").build();
        when(boardRepository.findById(BOARD_ID)).thenReturn(Optional.of(board));

        assertThrows(ForbiddenStatusException.class, () -> service.delete(BOARD_ID, USER_ID));

        verify(boardRepository, never()).delete(any());
        verifyNoInteractions(boardTaskRepository, boardTaskCommentRepository);
    }

    @Test
    @DisplayName("несуществующая доска — 404, ничего не удалено")
    void missingBoardRejected() {
        when(boardRepository.findById(BOARD_ID)).thenReturn(Optional.empty());

        assertThrows(NotFoundStatusException.class, () -> service.delete(BOARD_ID, USER_ID));

        verify(boardRepository, never()).delete(any());
        verifyNoInteractions(boardTaskRepository, boardTaskCommentRepository);
    }
}
