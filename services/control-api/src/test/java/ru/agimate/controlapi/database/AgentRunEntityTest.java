package ru.agimate.controlapi.database;

import org.hibernate.annotations.DynamicUpdate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.agimate.controlapi.database.entities.AgentRun;

import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("AgentRun — UPDATE только изменённых колонок")
class AgentRunEntityTest {

    @Test
    @DisplayName("DynamicUpdate: UPDATE не переписывает неизменённые TOAST-колонки (result, error, channels)")
    void isAnnotatedWithDynamicUpdate() {
        assertTrue(AgentRun.class.isAnnotationPresent(DynamicUpdate.class));
    }
}
