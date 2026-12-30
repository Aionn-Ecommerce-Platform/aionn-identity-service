package com.aionn.identity.adapter.rest.dto.registration.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record InitiateRegistrationRequest(
                @NotBlank(message = "Phone number is required") @Pattern(regexp = "^(\\d{8,15}|\\+[1-9]\\d{7,14})$", message = "Phone number must be 8 to 15 digits, optionally prefixed with + and a country code") String phoneNumber,

                @NotBlank(message = "Captcha token is required") String captchaToken) {
}


