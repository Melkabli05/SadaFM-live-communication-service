package com.sadafm.livecommunication.chat.dto.request;

import com.sadafm.livecommunication.chat.domain.CorrectionStatus;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotNull;

/** The corrected person's answer to a suggestion: {@code ACCEPTED} or {@code DISMISSED} ({@code PENDING} is rejected by the service). */
@Serdeable
public record ResolveCorrectionRequest(@NotNull CorrectionStatus status) {
}
