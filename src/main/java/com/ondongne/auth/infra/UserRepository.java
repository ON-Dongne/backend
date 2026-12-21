package com.ondongne.auth.infra;

import java.util.Optional;

import com.ondongne.auth.domain.AuthProvider;
import com.ondongne.auth.domain.User;

import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<User, Long> {

	Optional<User> findByProviderAndProviderUserId(AuthProvider provider, String providerUserId);

}
