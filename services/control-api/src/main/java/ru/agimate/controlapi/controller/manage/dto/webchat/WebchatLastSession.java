package ru.agimate.controlapi.controller.manage.dto.webchat;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.controller.manage.dto.session.SessionLastMessage;

import java.util.UUID;

@Schema(description = "The conversation the last message of a contact came from")
public record WebchatLastSession(
        @Schema(description = "Session id — the one to open on tap")
        UUID sessionId,

        @Schema(description = "Session title; null while there is none, e.g. the first message carried attachments only")
        String title,

        @Schema(description = "Preview of the last visible message")
        SessionLastMessage lastMessage
) {
}
