package ru.itmo.lawfirm.api;

import java.math.BigDecimal;
import java.time.LocalDate;

import jakarta.validation.constraints.*;
import com.fasterxml.jackson.databind.JsonNode;

public final class Requests {
    private Requests() {
    }

    public record PersonInput(@Size(max = 64) String phone, @Email @Size(max = 255) String email, String address,
                              @Size(max = 512) String fullName, LocalDate birthDate, @Size(max = 512) String name,
                              @Size(max = 255) String shortName, @Size(max = 32) String inn,
                              @Size(max = 32) String ogrn,
                              boolean confirmNew) {
    }

    public record RoleInput(@NotBlank String role,
                            @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal commissionDefault) {
    }

    public record CaseInput(@NotNull @Positive Integer clientId, @NotNull @Positive Integer opponentId,
                            @NotBlank String description, boolean confirmNew) {
    }

    public record LeadInput(@NotNull @Positive Integer agentId,
                            @DecimalMin("0") @Digits(integer = 12, fraction = 2) BigDecimal amount,
                            @DecimalMin("0") @Digits(integer = 12, fraction = 2) BigDecimal commission) {
    }

    public record FinanceInput(@NotNull @DecimalMin("0") @Digits(integer = 12, fraction = 2) BigDecimal amount,
                               @NotNull @DecimalMin("0") @Digits(integer = 12, fraction = 2) BigDecimal commission) {
    }

    public record ReviewInput(@NotNull Boolean conflict, @NotBlank String reason) {
    }

    public record RuleInput(@NotBlank @Size(max = 64) String ruleType, @NotBlank @Size(max = 255) String name,
                            @NotNull JsonNode definition, boolean active) {
    }

    public record UserInput(@NotBlank @Email @Size(max = 255) String email,
                            @NotBlank @Size(min = 8, max = 72) String password,
                            @NotBlank @Size(max = 255) String fullName, @NotBlank String role) {
    }

    public record LlmInput(@NotBlank @Size(max = 64) String provider, @NotBlank @Size(max = 512) String baseUrl,
                           @NotBlank @Size(max = 128) String model, @NotBlank String apiToken, boolean active) {
    }
}
