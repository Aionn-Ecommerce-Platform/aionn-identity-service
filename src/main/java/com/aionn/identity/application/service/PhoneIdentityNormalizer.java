package com.aionn.identity.application.service;

import com.aionn.identity.application.policy.RegistrationPolicy;
import com.aionn.sharedkernel.domain.vo.PhoneNumber;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Single source of truth for turning a user-typed phone number into the
 * international E.164 form stored on accounts. Registration, login, password
 * reset and phone change all go through here so that {@code 0912345678},
 * {@code 84912345678} and {@code +84912345678} resolve to the same account.
 */
@Component
@RequiredArgsConstructor
public class PhoneIdentityNormalizer {

    /**
     * Shortest national number we accept after a calling code typed without the
     * leading '+'. Shorter digit strings are treated as local numbers instead, so
     * a local number that happens to start with the calling code digits is not
     * misread as international.
     */
    static final int MIN_NATIONAL_NUMBER_LENGTH = 9;

    private final RegistrationPolicy registrationPolicy;

    /**
     * Normalises a phone number to E.164 using the configured default country.
     *
     * @throws IllegalArgumentException when the value is not a phone number or
     *                                  the default country cannot be resolved
     */
    public PhoneNumber toE164(String rawPhone) {
        if (rawPhone == null || rawPhone.isBlank()) {
            throw new IllegalArgumentException("Phone number must not be blank");
        }
        PhoneNumber phoneNumber = PhoneNumber.of(rawPhone);
        if (phoneNumber.isE164()) {
            return phoneNumber;
        }
        String digits = phoneNumber.value();
        String withDefaultCountry = phoneNumber.toE164(registrationPolicy.defaultCountryCallingCode());
        if (!digits.startsWith("0")) {
            // toE164 prepends the calling code verbatim here, so the prefix is that code.
            String callingCodeDigits = withDefaultCountry
                    .substring(1, withDefaultCountry.length() - digits.length());
            if (digits.startsWith(callingCodeDigits)
                    && digits.length() - callingCodeDigits.length() >= MIN_NATIONAL_NUMBER_LENGTH) {
                // The user typed the calling code without '+', e.g. 84912345678.
                return PhoneNumber.of("+" + digits);
            }
        }
        return PhoneNumber.of(withDefaultCountry);
    }

    /**
     * Normalises a login/reset identity when it looks like a phone number.
     * Returns empty for emails, usernames and anything else that is not a phone.
     */
    public Optional<String> normalizeIfPhone(String identity) {
        if (identity == null || identity.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(toE164(identity).value());
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }
}
