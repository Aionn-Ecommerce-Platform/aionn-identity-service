package com.aionn.identity.application.service;

import com.aionn.identity.application.policy.RegistrationPolicy;
import com.aionn.sharedkernel.domain.vo.PhoneNumber;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PhoneIdentityNormalizerTest {

    @Mock
    private RegistrationPolicy registrationPolicy;

    private PhoneIdentityNormalizer normalizer;

    @BeforeEach
    void setUp() {
        normalizer = new PhoneIdentityNormalizer(registrationPolicy);
    }

    @Test
    void normalizesLocalVietnameseNumberToE164() {
        when(registrationPolicy.defaultCountryCallingCode()).thenReturn("VN");

        assertThat(normalizer.toE164("0912345678").value()).isEqualTo("+84912345678");
    }

    @Test
    void normalizesNumberWithCallingCodeButNoPlusToE164() {
        when(registrationPolicy.defaultCountryCallingCode()).thenReturn("VN");

        assertThat(normalizer.toE164("84912345678").value()).isEqualTo("+84912345678");
    }

    @Test
    void keepsAlreadyE164NumberUnchanged() {
        assertThat(normalizer.toE164("+84912345678").value()).isEqualTo("+84912345678");
    }

    @Test
    void normalizesNumberWithSeparators() {
        when(registrationPolicy.defaultCountryCallingCode()).thenReturn("VN");

        assertThat(normalizer.toE164("0912 345-678").value()).isEqualTo("+84912345678");
    }

    @Test
    void treatsDigitsWithoutLeadingZeroAsLocalNumber() {
        when(registrationPolicy.defaultCountryCallingCode()).thenReturn("VN");

        assertThat(normalizer.toE164("912345678").value()).isEqualTo("+84912345678");
    }

    @Test
    void doesNotMisreadShortLocalNumberStartingWithCallingCodeDigits() {
        when(registrationPolicy.defaultCountryCallingCode()).thenReturn("VN");

        assertThat(normalizer.toE164("84123456").value()).isEqualTo("+8484123456");
    }

    @Test
    void plusAndPlusLessShortInternationalFormsNormalizeIdentically() {
        when(registrationPolicy.defaultCountryCallingCode()).thenReturn("VN");

        assertThat(normalizer.toE164("+8484123456").value()).isEqualTo("+8484123456");
        assertThat(normalizer.toE164("8484123456").value()).isEqualTo("+8484123456");
    }

    @Test
    void equivalentStoredFormsCoverLegacyPrefixForms() {
        when(registrationPolicy.defaultCountryCallingCode()).thenReturn("VN");

        assertThat(normalizer.equivalentStoredForms("0912 345-678"))
                .containsExactlyInAnyOrder("+84912345678", "84912345678", "0912345678", "912345678");
        assertThat(normalizer.equivalentStoredForms("+8484123456"))
                .containsExactlyInAnyOrder("+8484123456", "8484123456", "084123456", "84123456");
    }

    @Test
    void normalizeIfPhoneResolvesAllSupportedPhoneFormsToSameValue() {
        when(registrationPolicy.defaultCountryCallingCode()).thenReturn("VN");

        assertThat(normalizer.normalizeIfPhone("0912345678")).contains("+84912345678");
        assertThat(normalizer.normalizeIfPhone("84912345678")).contains("+84912345678");
        assertThat(normalizer.normalizeIfPhone("+84912345678")).contains("+84912345678");
    }

    @Test
    void normalizeIfPhoneReturnsEmptyForNonPhoneIdentities() {
        assertThat(normalizer.normalizeIfPhone("user@example.com")).isEmpty();
        assertThat(normalizer.normalizeIfPhone("alice")).isEmpty();
        assertThat(normalizer.normalizeIfPhone("not-a-phone")).isEmpty();
        assertThat(normalizer.normalizeIfPhone("")).isEmpty();
        assertThat(normalizer.normalizeIfPhone(null)).isEmpty();
    }

    @Test
    void toE164RejectsInvalidPhoneNumbers() {
        assertThatThrownBy(() -> normalizer.toE164("not-a-phone"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> normalizer.toE164("123"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> normalizer.toE164(""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> normalizer.toE164(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void toE164ThrowsWhenDefaultCountryCannotBeResolved() {
        when(registrationPolicy.defaultCountryCallingCode()).thenReturn("ZZ");

        assertThatThrownBy(() -> normalizer.toE164("0912345678"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void toE164AcceptsDefaultCallingCodeWithPlusPrefix() {
        when(registrationPolicy.defaultCountryCallingCode()).thenReturn("+84");

        assertThat(normalizer.toE164("0912345678")).isEqualTo(PhoneNumber.of("+84912345678"));
        assertThat(normalizer.toE164("84912345678")).isEqualTo(PhoneNumber.of("+84912345678"));
    }
}
