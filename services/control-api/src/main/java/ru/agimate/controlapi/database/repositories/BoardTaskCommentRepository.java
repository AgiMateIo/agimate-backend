package ru.agimate.controlapi.database.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.agimate.controlapi.database.entities.BoardTaskComment;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface BoardTaskCommentRepository extends JpaRepository<BoardTaskComment, UUID> {

    List<BoardTaskComment> findByBoardTaskIdOrderByCreatedAtAsc(UUID boardTaskId);

    List<BoardTaskComment> findTop10ByBoardTaskIdOrderByCreatedAtDesc(UUID boardTaskId);

    @Modifying
    @Query("DELETE FROM BoardTaskComment c WHERE c.boardTaskId IN :taskIds")
    void deleteByBoardTaskIds(@Param("taskIds") Collection<UUID> taskIds);
}
