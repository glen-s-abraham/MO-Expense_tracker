package com.mushroom.expense.repository;

import com.mushroom.expense.entity.ApiToken;
import com.mushroom.expense.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ApiTokenRepository extends JpaRepository<ApiToken, Long> {

    Optional<ApiToken> findByTokenHash(String tokenHash);

    List<ApiToken> findByUserOrderByCreatedAtDesc(User user);

    List<ApiToken> findAllByOrderByCreatedAtDesc();
}
