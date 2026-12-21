package com.ondongne.auth.api.dto;

import com.ondongne.auth.domain.UserRole;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record DemoLoginRequest(@NotNull UserRole role, @Min(1) @Max(2) Integer slot) {
}
