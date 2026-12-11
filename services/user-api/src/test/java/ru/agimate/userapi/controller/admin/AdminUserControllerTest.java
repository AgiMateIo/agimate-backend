package ru.agimate.userapi.controller.admin;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import ru.agimate.common.security.UserRole;
import ru.agimate.userapi.controller.dto.response.AdminUserResponse;
import ru.agimate.userapi.database.entities.UserEntity;
import ru.agimate.userapi.service.UserService;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AdminUserController: справочник с последней активностью")
class AdminUserControllerTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final LocalDateTime SEEN_AT = LocalDateTime.of(2026, 12, 10, 9, 0);

    @Mock
    private UserService userService;

    private AdminUserController controller;

    @BeforeEach
    void setUp() {
        controller = new AdminUserController(userService);
    }

    private static UserEntity user() {
        UserEntity user = new UserEntity("user@example.com", "User", "Example", "user");
        user.setId(USER_ID);
        user.setRole(UserRole.USER);
        return user;
    }

    @Test
    @DisplayName("в списке отдаёт lastSeenAt из сервиса")
    void listCarriesLastSeen() {
        when(userService.listUsers(null, null, 0, 20))
                .thenReturn(new PageImpl<>(List.of(user())));
        when(userService.lastSeenByUserIds(List.of(USER_ID)))
                .thenReturn(Map.of(USER_ID, SEEN_AT));

        List<AdminUserResponse> content = controller.listUsers(null, null, 0, 20)
                .getResponse().content();

        assertEquals(1, content.size());
        assertEquals(USER_ID, content.get(0).id());
        assertEquals(SEEN_AT, content.get(0).lastSeenAt());
    }

    @Test
    @DisplayName("у пользователя без сессии lastSeenAt пуст")
    void missingSessionGivesNull() {
        when(userService.findById(USER_ID)).thenReturn(Optional.of(user()));
        when(userService.lastSeenByUserIds(List.of(USER_ID))).thenReturn(Map.of());

        AdminUserResponse response = controller.getUser(USER_ID).getResponse();

        assertNull(response.lastSeenAt());
    }
}
