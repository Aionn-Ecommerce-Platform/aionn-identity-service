package com.aionn.identity.application.service;

import com.aionn.identity.application.policy.RegistrationPolicy;
import com.aionn.sharedkernel.domain.vo.PhoneNumber;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;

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
     * misread as international. Eight digits keeps a plus-less E.164 number such
     * as {@code 8484123456} equivalent to {@code +8484123456}, while the shorter
     * local number {@code 84123456} still resolves to {@code +8484123456}.
     */
    static final int MIN_NATIONAL_NUMBER_LENGTH = 8;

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

    /**
     * Returns every digit spelling that normalizes to the same phone identity as
     * {@code rawPhone}. Used to find rows saved before normalization existed and
     * stored verbatim, e.g. {@code 0912345678} for an incoming
     * {@code +84912345678}. Formatting characters are removed by the persistence
     * lookup; this method covers the identity-equivalent prefix forms.
     */
    public Set<String> equivalentStoredForms(String rawPhone) {
        String e164 = toE164(rawPhone).value();
        Set<String> forms = new LinkedHashSet<>();
        forms.add(e164);
        String callingCode = "+" + defaultCallingCodeDigits();
        if (e164.startsWith(callingCode)) {
            String nationalNumber = e164.substring(callingCode.length());
            forms.add(e164.substring(1));
            forms.add(nationalNumber);
            forms.add("0" + nationalNumber);
        }
        return forms;
    }

    private String defaultCallingCodeDigits() {
        String nationalProbe = "123456789";
        String withDefaultCountry = PhoneNumber.of("0" + nationalProbe)
                .toE164(registrationPolicy.defaultCountryCallingCode());
        return withDefaultCountry.substring(1, withDefaultCountry.length() - nationalProbe.length());
    }
}
