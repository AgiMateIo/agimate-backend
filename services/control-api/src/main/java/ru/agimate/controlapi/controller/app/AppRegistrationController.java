package ru.agimate.controlapi.controller.app;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.agimate.common.rest.SuccessResponse;
import ru.agimate.common.rest.error.ConflictStatusException;
import ru.agimate.controlapi.controller.app.dto.LinkDeviceRequest;
import ru.agimate.controlapi.security.AppPrincipal;
import ru.agimate.controlapi.service.AppService;

@Slf4j
@RestController
@RequestMapping(AppRegistrationController.PATH)
@RequiredArgsConstructor
@Tag(name = "App API", description = "Connector apps via App Key")
public class AppRegistrationController {

    public static final String PATH = "/app";

    private final AppService appService;

    @Operation(
            summary = "Link device to connector",
            description = "Associates device information with the authenticated connector"
    )
    @PostMapping("/registration/link")
    public SuccessResponse<String> linkDevice(
            @RequestBody @Valid
            LinkDeviceRequest linkDeviceRequest,
            @AuthenticationPrincipal AppPrincipal principal
    ) {
        log.info("Link device - deviceId {}", linkDeviceRequest.deviceId());

        var connector = appService.linkDevice(principal, linkDeviceRequest);

        if (connector == null) {
            throw new ConflictStatusException("Can't link this device. This connector key is probably already in use");
        }

        return SuccessResponse.ok("success");
    }

}
