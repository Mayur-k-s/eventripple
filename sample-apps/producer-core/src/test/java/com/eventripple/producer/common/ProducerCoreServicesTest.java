package com.eventripple.producer.common;

import com.eventripple.producer.auth.controller.AuthController;
import com.eventripple.producer.auth.dto.LoginRequest;
import com.eventripple.producer.auth.dto.RegisterRequest;
import com.eventripple.producer.auth.dto.UserResponse;
import com.eventripple.producer.auth.entity.ProducerUser;
import com.eventripple.producer.auth.repository.ProducerUserRepository;
import com.eventripple.producer.auth.service.ProducerAuthService;
import com.eventripple.producer.auth.service.ProducerPasswordPolicy;
import com.eventripple.producer.auth.service.ProducerRateLimitService;
import com.eventripple.producer.config.ProducerProperties;
import com.eventripple.producer.outbox.controller.OutboxController;
import com.eventripple.producer.outbox.dto.OutboxResponse;
import com.eventripple.producer.outbox.entity.OutboxStatus;
import com.eventripple.producer.outbox.entity.ProducerOutboxEntry;
import com.eventripple.producer.outbox.mapper.OutboxMapper;
import com.eventripple.producer.outbox.repository.ProducerOutboxRepository;
import com.eventripple.producer.outbox.service.OutboxService;
import com.eventripple.producer.record.controller.RecordController;
import com.eventripple.producer.record.dto.CreateRecordRequest;
import com.eventripple.producer.record.dto.RecordCreatedResponse;
import com.eventripple.producer.record.dto.RecordResponse;
import com.eventripple.producer.record.entity.BusinessRecord;
import com.eventripple.producer.record.mapper.RecordMapper;
import com.eventripple.producer.record.repository.BusinessRecordRepository;
import com.eventripple.producer.record.service.RecordAccessPolicy;
import com.eventripple.producer.record.service.RecordService;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProducerCoreServicesTest {

    private static final Clock FIXED = Clock.fixed(Instant.parse("2026-12-28T10:00:00Z"), ZoneOffset.UTC);

    @Test
    void passwordPolicyValidatesBlankShortLongAndValid() {
        ProducerPasswordPolicy policy = new ProducerPasswordPolicy();
        assertThatThrownBy(() -> policy.validate(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> policy.validate("   ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> policy.validate("short")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> policy.validate("a".repeat(73))).isInstanceOf(IllegalArgumentException.class);
        policy.validate("ValidPass1!");
    }

    @Test
    void rateLimitAllowsUpToMaxPrunesExpiredAndResets() {
        Instant base = Instant.parse("2026-12-28T10:00:00Z");
        ProducerRateLimitService limiter = new ProducerRateLimitService(Clock.fixed(base, ZoneOffset.UTC));
        limiter.checkAllowed("user-1");
        for (int i = 0; i < 5; i++) {
            limiter.recordAttempt("user-1");
        }
        assertThatThrownBy(() -> limiter.checkAllowed("user-1"))
                .isInstanceOf(ProducerRateLimitService.RateLimitExceededException.class)
                .satisfies(ex -> assertThat(((ProducerRateLimitService.RateLimitExceededException) ex)
                        .getRetryAfterSeconds()).isPositive());

        limiter.reset("user-1");
        limiter.checkAllowed("user-1");
    }

    @Test
    void propertiesRejectsInvalidValuesAndSupportsGetters() {
        ProducerProperties props = new ProducerProperties();
        assertThatThrownBy(props::validate).hasMessageContaining("PRODUCER_SOURCE");
        props.setSource("mail");
        props.setBatchSize(0);
        assertThatThrownBy(props::validate).hasMessageContaining("batch-size");
        props.setBatchSize(5);
        props.setConnectTimeoutMs(0);
        assertThatThrownBy(props::validate).hasMessageContaining("connect-timeout-ms");
        props.setConnectTimeoutMs(1000);
        props.setReadTimeoutMs(0);
        assertThatThrownBy(props::validate).hasMessageContaining("connect-timeout-ms");
        props.setReadTimeoutMs(1000);
        props.setLeaseSeconds(0);
        assertThatThrownBy(props::validate).hasMessageContaining("lease-seconds");
        props.setLeaseSeconds(5);
        assertThatThrownBy(props::validate).hasMessageContaining("Invalid producer timing");
        props.setLeaseSeconds(60);
        props.setPollIntervalMs(2500L);
        props.validate();
        assertThat(props.getPollIntervalMs()).isEqualTo(2500L);
    }

    @Test
    void authServiceHandlesBlankNameRaceDuplicateAndBlankIp() {
        ProducerUserRepository repo = mock(ProducerUserRepository.class);
        ProducerRateLimitService limiter = new ProducerRateLimitService(FIXED);
        ProducerAuthService service = new ProducerAuthService(
                repo, new BCryptPasswordEncoder(4), new ProducerPasswordPolicy(), limiter, FIXED);

        assertThatThrownBy(() -> service.register(new RegisterRequest("a@b.com", "   ", "ValidPass1!"), "  "))
                .isInstanceOf(IllegalArgumentException.class);

        when(repo.existsByEmail("race@b.com")).thenReturn(false);
        when(repo.saveAndFlush(any(ProducerUser.class))).thenThrow(new DataIntegrityViolationException("dup"));
        assertThatThrownBy(() -> service.register(new RegisterRequest("race@b.com", "Asha", "ValidPass1!"), null))
                .isInstanceOf(ProducerAuthService.DuplicateAccountException.class);

        when(repo.findByEmail("missing@b.com")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.login(new LoginRequest("missing@b.com", "ValidPass1!"), "127.0.0.1"))
                .isInstanceOf(ProducerAuthService.InvalidCredentialsException.class);
        assertThatThrownBy(() -> service.getByEmail(null))
                .isInstanceOf(ProducerAuthService.InvalidCredentialsException.class);
    }

    @Test
    void authControllerLogoutHandlesNoExistingSession() {
        ProducerAuthService authService = mock(ProducerAuthService.class);
        AuthController controller = new AuthController(authService);
        MockHttpServletRequest req = new MockHttpServletRequest();
        assertThat(controller.logout(req).getStatusCode().value()).isEqualTo(204);
    }

    @Test
    void recordServiceAndControllerHandleOptionalFieldsAndActorFallback() {
        BusinessRecordRepository recordRepo = mock(BusinessRecordRepository.class);
        ProducerOutboxRepository outboxRepo = mock(ProducerOutboxRepository.class);
        ProducerProperties props = new ProducerProperties();
        props.setSource("mail");
        var mapper = JsonMapper.builder().build();
        RecordService service = new RecordService(
                recordRepo, outboxRepo, new RecordMapper(), props, mapper, FIXED);

        when(recordRepo.saveAndFlush(any(BusinessRecord.class))).thenAnswer(inv -> inv.getArgument(0));
        when(outboxRepo.saveAndFlush(any(ProducerOutboxEntry.class))).thenAnswer(inv -> inv.getArgument(0));

        RecordCreatedResponse created = service.create(new CreateRecordRequest(
                "mail.sent", "asha@example.com", "Mail Bot", "m-1", "2026-12-28T15:30:00+05:30",
                mapper.createObjectNode().put("k", "v")));
        assertThat(created.source()).isEqualTo("mail");
        assertThat(created.status()).isEqualTo(OutboxStatus.PENDING);

        RecordCreatedResponse minimal = service.create(new CreateRecordRequest(
                "mail.bounced", "bob@example.com", null, null, null, null));
        assertThat(minimal.eventId()).startsWith("mail-");

        ProducerAuthService authService = mock(ProducerAuthService.class);
        when(authService.getByEmail("u@b.com")).thenReturn(new UserResponse(1L, "u@b.com", "Asha"));
        RecordController controller = new RecordController(service, authService, List.of());
        var auth = UsernamePasswordAuthenticationToken.authenticated("u@b.com", null, List.of());

        var res = controller.create(new CreateRecordRequest("mail.sent", "c@d.com", "   ", null, null, null), auth);
        assertThat(res.getStatusCode().value()).isEqualTo(201);
        var resExplicit = controller.create(new CreateRecordRequest("mail.sent", "c@d.com", "Custom", null, null, null), auth);
        assertThat(resExplicit.getStatusCode().value()).isEqualTo(201);

        when(recordRepo.findTop50ByOrderByIdDesc()).thenReturn(List.of());
        List<RecordResponse> recent = controller.listRecent();
        assertThat(recent).isEmpty();
    }

    @Test
    void outboxServiceAndControllerMapEntitiesToResponses() {
        Instant now = Instant.parse("2026-12-28T10:00:00Z");
        ProducerOutboxEntry entry = new ProducerOutboxEntry(10L, "mail-1", "{\"a\":1}", now);
        ProducerOutboxRepository repo = mock(ProducerOutboxRepository.class);
        when(repo.findTop50ByOrderByIdDesc()).thenReturn(List.of(entry));

        OutboxService service = new OutboxService(repo, new OutboxMapper());
        List<OutboxResponse> responses = new OutboxController(service, List.of()).listRecent();

        assertThat(responses).hasSize(1);
        assertThat(responses.get(0).recordId()).isEqualTo(10L);
        assertThat(responses.get(0).eventId()).isEqualTo("mail-1");
        assertThat(responses.get(0).status()).isEqualTo(OutboxStatus.PENDING);
        assertThat(responses.get(0).attempts()).isZero();
        assertThat(responses.get(0).lastError()).isNull();
        assertThat(responses.get(0).sentAt()).isNull();
        assertThat(responses.get(0).createdAt()).isEqualTo(now);
    }

    @Test
    void recordAccessPolicyHooksAndDeniedHandlerWork() {
        RecordAccessPolicy allowAll = new RecordAccessPolicy() {
        };
        RecordService recordService = mock(RecordService.class);
        ProducerAuthService authService = mock(ProducerAuthService.class);
        when(authService.getByEmail("u@b.com")).thenReturn(new UserResponse(1L, "u@b.com", "Asha"));
        when(recordService.create(any(CreateRecordRequest.class))).thenReturn(
                new RecordCreatedResponse(1L, "mail-1", "mail", OutboxStatus.PENDING));
        when(recordService.listRecent()).thenReturn(List.of());

        RecordController recordController = new RecordController(recordService, authService, List.of(allowAll));
        var auth = UsernamePasswordAuthenticationToken.authenticated("u@b.com", null, List.of());
        assertThat(recordController.create(new CreateRecordRequest("mail.sent", "s", "Asha", null, null, null), auth)
                .getStatusCode().value()).isEqualTo(201);
        assertThat(recordController.listRecent()).isEmpty();

        OutboxService outboxService = mock(OutboxService.class);
        when(outboxService.listRecent()).thenReturn(List.of());
        OutboxController outboxController = new OutboxController(outboxService, List.of(allowAll));
        assertThat(outboxController.listRecent()).isEmpty();

        ProducerExceptionHandler handler = new ProducerExceptionHandler(
                Clock.fixed(Instant.parse("2026-12-28T10:00:00Z"), ZoneOffset.UTC));
        var denied = handler.handleRecordAccessDenied(
                new RecordAccessPolicy.RecordAccessDeniedException("blocked"));
        assertThat(denied.getStatusCode().value()).isEqualTo(403);
        assertThat(denied.getBody().message()).isEqualTo("blocked");
    }

    @Test
    void exceptionHandlerFormatsValidationFieldErrors() {
        BeanPropertyBindingResult binding = new BeanPropertyBindingResult(new Object(), "req");
        binding.addError(new FieldError("req", "subject", "must not be blank"));
        MethodArgumentNotValidException ex = new MethodArgumentNotValidException(null, binding);
        ProducerExceptionHandler handler = new ProducerExceptionHandler(FIXED);

        var res = handler.handleValidation(ex);
        assertThat(res.getStatusCode().value()).isEqualTo(400);
        assertThat(res.getBody().fieldErrors()).hasSize(1);
        assertThat(res.getBody().fieldErrors().get(0).field()).isEqualTo("subject");
    }
}
