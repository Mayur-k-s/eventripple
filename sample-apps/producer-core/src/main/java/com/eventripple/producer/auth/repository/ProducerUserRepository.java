package com.eventripple.producer.auth.repository;

import com.eventripple.producer.auth.entity.ProducerUser;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ProducerUserRepository extends JpaRepository<ProducerUser, Long> {

    Optional<ProducerUser> findByEmail(String email);

    boolean existsByEmail(String email);
}
