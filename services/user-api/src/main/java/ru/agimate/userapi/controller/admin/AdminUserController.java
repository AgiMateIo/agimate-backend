package ru.agimate.userapi.controller.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.agimate.common.rest.PageResponse;
import ru.agimate.common.rest.SuccessResponse;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.common.security.UserRole;
import ru.agimate.common.security.jwt.AgimateUserPrincipal;
import ru.agimate.userapi.controller.dto.request.UpdateUserRoleRequest;
import ru.agimate.userapi.controller.dto.response.AdminUserResponse;
import ru.agimate.userapi.database.entities.UserEntity;
import ru.agimate.userapi.mappers.UserMapper;
import ru.agimate.userapi.service.UserService;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping(AdminUserController.PATH)
@RequiredArgsConstructor
@Tag(name = "Admin: Users", description = "The user directory and their roles (admins only)")
public class AdminUserController {

    public static final String PATH = AdminPaths.PREFIX + "/users";

    private final UserService userService;

    @Operation(summary = "List users", description = "Newest first; optionally filtered by role and by a "
            + "case-insensitive substring of email or display name. Each row carries lastSeenAt — the "
            + "last sign-in or token refresh, client presence rather than human activity")
    @GetMapping("/")
    public SuccessResponse<PageResponse<AdminUserResponse>> listUsers(
            @Parameter(description = "Substring of email or display name")
            @RequestParam(required = false) String search,
            @RequestParam(required = false) UserRole role,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        Page<UserEntity> users = userService.listUsers(search, role, page, size);
        Map<UUID, LocalDateTime> lastSeen = userService.lastSeenByUserIds(
                users.getContent().stream().map(UserEntity::getId).toList());
        return SuccessResponse.ok(PageResponse.from(users.map(
                user -> UserMapper.getAdminUserResponse(user, lastSeen.get(user.getId())))));
    }

    @Operation(summary = "Get a user",
            description = "The directory row for one user; 404 when no such user exists")
    @GetMapping("/{id}")
    public SuccessResponse<AdminUserResponse> getUser(
            @Parameter(description = "ID of the user", required = true)
            @PathVariable("id") UUID id
    ) {
        UserEntity user = userService.findById(id)
                .orElseThrow(() -> new NotFoundStatusException("User not found"));
        return SuccessResponse.ok(UserMapper.getAdminUserResponse(user,
                userService.lastSeenByUserIds(List.of(id)).get(id)));
    }

    @Operation(summary = "Change a user's role",
            description = "Changing your own role is rejected. Note that control-api reads the role from "
                    + "the access token, so a demotion reaches it only after the token is refreshed")
    @PatchMapping("/{id}/role")
    public SuccessResponse<AdminUserResponse> changeRole(
            @AuthenticationPrincipal AgimateUserPrincipal principal,
            @Parameter(description = "ID of the user whose role is changed", required = true)
            @PathVariable("id") UUID id,
            @Valid @RequestBody UpdateUserRoleRequest request
    ) {
        UUID actorId = UUID.fromString(principal.id());
        UserEntity user = userService.changeRole(actorId, id, request.role());
        return SuccessResponse.ok(UserMapper.getAdminUserResponse(user,
                userService.lastSeenByUserIds(List.of(id)).get(id)));
    }
}
