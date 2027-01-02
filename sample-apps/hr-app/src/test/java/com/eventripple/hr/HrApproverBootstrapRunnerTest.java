package com.eventripple.hr;

import com.eventripple.hr.config.HrApproverBootstrapRunner;
import com.eventripple.hr.config.HrProperties;
import com.eventripple.hr.role.service.HrRoleService;
import com.eventripple.producer.auth.entity.ProducerUser;
import com.eventripple.producer.auth.repository.ProducerUserRepository;
import com.eventripple.producer.auth.service.ProducerPasswordPolicy;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class HrApproverBootstrapRunnerTest {

    @Test
    void skipsWhenNeitherEmailNorPasswordIsSet() {
        ProducerUserRepository userRepo = mock(ProducerUserRepository.class);
        HrRoleService roleService = mock(HrRoleService.class);
        HrProperties props = new HrProperties();
        HrApproverBootstrapRunner runner = new HrApproverBootstrapRunner(
                userRepo,
                roleService,
                new BCryptPasswordEncoder(),
                new ProducerPasswordPolicy(),
                props,
                Clock.fixed(Instant.parse("2026-12-31T12:00:00Z"), ZoneOffset.UTC)
        );

        runner.run(new DefaultApplicationArguments());
        verifyNoInteractions(userRepo, roleService);
    }

    @Test
    void failsFastWhenOnlyEmailOrPasswordIsSet() {
        HrProperties onlyEmail = new HrProperties();
        onlyEmail.getBootstrapApprover().setEmail("hr@example.com");
        HrApproverBootstrapRunner runner1 = new HrApproverBootstrapRunner(
                mock(ProducerUserRepository.class),
                mock(HrRoleService.class),
                new BCryptPasswordEncoder(),
                new ProducerPasswordPolicy(),
                onlyEmail,
                Clock.systemUTC()
        );
        assertThatThrownBy(() -> runner1.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must be set together");

        HrProperties onlyPw = new HrProperties();
        onlyPw.getBootstrapApprover().setPassword("StrongPass123!");
        HrApproverBootstrapRunner runner2 = new HrApproverBootstrapRunner(
                mock(ProducerUserRepository.class),
                mock(HrRoleService.class),
                new BCryptPasswordEncoder(),
                new ProducerPasswordPolicy(),
                onlyPw,
                Clock.systemUTC()
        );
        assertThatThrownBy(() -> runner2.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must be set together");
    }

    @Test
    void grantsApproverRoleToExistingUserWithoutRecreating() {
        ProducerUserRepository userRepo = mock(ProducerUserRepository.class);
        HrRoleService roleService = mock(HrRoleService.class);
        ProducerUser existing = mock(ProducerUser.class);
        when(existing.getId()).thenReturn(7L);
        when(userRepo.findByEmail("hr@example.com")).thenReturn(Optional.of(existing));

        HrProperties props = new HrProperties();
        props.getBootstrapApprover().setEmail("HR@Example.com");
        props.getBootstrapApprover().setPassword("StrongPass123!");
        HrApproverBootstrapRunner runner = new HrApproverBootstrapRunner(
                userRepo,
                roleService,
                new BCryptPasswordEncoder(),
                new ProducerPasswordPolicy(),
                props,
                Clock.systemUTC()
        );

        runner.run(new DefaultApplicationArguments());
        verify(roleService).ensureApproverRole(7L);
    }
}
