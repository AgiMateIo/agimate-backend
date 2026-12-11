package ru.agimate.userapi.controller.dto.response;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.common.security.UserRole;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * A directory row for the admin area: the user's profile plus the last time their client signed in
 * or refreshed a token. Kept apart from {@link UserResponse} so the field never reaches the user's
 * own profile.
 */
@Schema(description = "Admin user directory row")
public record AdminUserResponse(
        @Schema(description = "User ID", example = "0190a3b7-1234-7abc-8def-0123456789ab")
        UUID id,

        @Schema(description = "User email", example = "user@example.com")
        String email,

        @Schema(description = "User first name", example = "John")
        String firstName,

        @Schema(description = "User last name", example = "Doe")
        String lastName,

        @Schema(description = "User display name", example = "johndoe")
        String displayName,

        @Schema(description = "User role — drives access to admin-only features", example = "USER")
        UserRole role,

        @Schema(description = "Who invited this user; absent for everyone who came on their own")
        UUID referredBy,

        @Schema(description = "Whether this account can be signed into with a password", example = "false")
        boolean hasPassword,

        @Schema(description = "Last sign-in or token refresh; null when the user has no session. "
                + "Client presence, not human activity")
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
        LocalDateTime lastSeenAt,

        @Schema(description = "User creation timestamp")
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
        LocalDateTime createdAt,

        @Schema(description = "User update timestamp")
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
        LocalDateTime updatedAt
) {
}
