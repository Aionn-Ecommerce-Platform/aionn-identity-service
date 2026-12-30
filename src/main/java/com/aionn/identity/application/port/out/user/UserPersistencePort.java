package com.aionn.identity.application.port.out.user;

import com.aionn.identity.domain.model.IdentityUser;

import java.util.Collection;
import java.util.Optional;

public interface UserPersistencePort {

    IdentityUser save(IdentityUser user);

    Optional<IdentityUser> findById(String userId);

    Optional<IdentityUser> findByIdentity(String identity);

    boolean existsByPhone(String phone);

    boolean existsByPhoneEquivalent(Collection<String> phoneForms);

    boolean existsByPhoneEquivalentExcludingUser(Collection<String> phoneForms, String excludedUserId);

    boolean existsByUsername(String username);

    boolean existsById(String userId);
}
