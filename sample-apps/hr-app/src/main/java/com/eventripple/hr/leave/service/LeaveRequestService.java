package com.eventripple.hr.leave.service;

import com.eventripple.hr.common.HrConflictException;
import com.eventripple.hr.common.HrForbiddenException;
import com.eventripple.hr.common.HrNotFoundException;
import com.eventripple.hr.leave.dto.CreateLeaveRequestDto;
import com.eventripple.hr.leave.dto.LeaveDecisionRequestDto;
import com.eventripple.hr.leave.dto.LeaveRequestResponse;
import com.eventripple.hr.leave.entity.LeaveRequest;
import com.eventripple.hr.leave.entity.LeaveStatus;
import com.eventripple.hr.leave.repository.LeaveRequestRepository;
import com.eventripple.hr.role.service.HrRoleService;
import com.eventripple.producer.auth.dto.UserResponse;
import com.eventripple.producer.outbox.entity.ProducerOutboxEntry;
import com.eventripple.producer.outbox.repository.ProducerOutboxRepository;
import com.eventripple.producer.record.dto.CreateRecordRequest;
import com.eventripple.producer.record.service.RecordService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class LeaveRequestService {

    private static final String SOURCE = "hr";
    private static final String EVENT_LEAVE_REQUESTED = "leave.requested";
    private static final String EVENT_LEAVE_APPROVED = "leave.approved";
    private static final String EVENT_LEAVE_REJECTED = "leave.rejected";

    private final LeaveRequestRepository leaveRequestRepository;
    private final ProducerOutboxRepository outboxRepository;
    private final RecordService recordService;
    private final HrRoleService roleService;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public LeaveRequestService(
            LeaveRequestRepository leaveRequestRepository,
            ProducerOutboxRepository outboxRepository,
            RecordService recordService,
            HrRoleService roleService,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.leaveRequestRepository = leaveRequestRepository;
        this.outboxRepository = outboxRepository;
        this.recordService = recordService;
        this.roleService = roleService;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Transactional
    public LeaveRequestResponse create(CreateLeaveRequestDto dto, UserResponse currentUser) {
        String employeeName = dto.employeeName().trim();
        if (employeeName.isEmpty()) {
            throw new IllegalArgumentException("Employee name is required.");
        }
        Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
        String requestEventId = SOURCE + "-" + UUID.randomUUID();

        LeaveRequest saved = leaveRequestRepository.saveAndFlush(new LeaveRequest(
                employeeName,
                dto.days(),
                dto.leaveType(),
                currentUser.id(),
                currentUser.displayName(),
                currentUser.email(),
                now,
                requestEventId
        ));

        ObjectNode data = objectMapper.createObjectNode();
        data.put("requestId", saved.getId());
        data.put("days", saved.getDays());
        data.put("leaveType", saved.getLeaveType().name());
        data.put("status", saved.getStatus().name());

        recordService.createWithEventId(
                new CreateRecordRequest(
                        EVENT_LEAVE_REQUESTED,
                        saved.getEmployeeName(),
                        currentUser.displayName(),
                        String.valueOf(currentUser.id()),
                        now.toString(),
                        data
                ),
                requestEventId
        );

        return toResponse(saved, loadOutboxMap(List.of(saved)));
    }

    @Transactional(readOnly = true)
    public List<LeaveRequestResponse> listFor(UserResponse currentUser) {
        List<LeaveRequest> requests = roleService.isApprover(currentUser.id())
                ? leaveRequestRepository.findTop50ByOrderByIdDesc()
                : leaveRequestRepository.findTop50ByRequestedByUserIdOrderByIdDesc(currentUser.id());
        Map<String, ProducerOutboxEntry> outboxByEventId = loadOutboxMap(requests);
        return requests.stream()
                .map(req -> toResponse(req, outboxByEventId))
                .toList();
    }

    @Transactional
    public LeaveRequestResponse approve(Long id, LeaveDecisionRequestDto dto, UserResponse currentUser) {
        return decide(id, LeaveStatus.APPROVED, EVENT_LEAVE_APPROVED, dto, currentUser);
    }

    @Transactional
    public LeaveRequestResponse reject(Long id, LeaveDecisionRequestDto dto, UserResponse currentUser) {
        return decide(id, LeaveStatus.REJECTED, EVENT_LEAVE_REJECTED, dto, currentUser);
    }

    private LeaveRequestResponse decide(
            Long id,
            LeaveStatus targetStatus,
            String eventType,
            LeaveDecisionRequestDto dto,
            UserResponse currentUser
    ) {
        roleService.requireApprover(currentUser.id());

        LeaveRequest request = leaveRequestRepository.findById(id)
                .orElseThrow(() -> new HrNotFoundException("Leave request #" + id + " was not found."));

        if (request.getRequestedByUserId().equals(currentUser.id())) {
            throw new HrForbiddenException("You cannot approve or reject your own leave request.");
        }

        if (request.getStatus() != LeaveStatus.PENDING) {
            throw new HrConflictException(
                    "Leave request #" + id + " is already " + request.getStatus().name() + "."
            );
        }

        String note = normalizeNote(dto);
        Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
        String decisionEventId = SOURCE + "-" + UUID.randomUUID();

        request.decide(
                targetStatus,
                currentUser.id(),
                currentUser.displayName(),
                currentUser.email(),
                note,
                decisionEventId,
                now
        );
        LeaveRequest updated = leaveRequestRepository.saveAndFlush(request);

        ObjectNode data = objectMapper.createObjectNode();
        data.put("requestId", updated.getId());
        data.put("days", updated.getDays());
        data.put("leaveType", updated.getLeaveType().name());
        data.put("requestedBy", updated.getRequestedByName());
        data.put("status", updated.getStatus().name());
        if (note != null) {
            data.put("decisionNote", note);
        }

        recordService.createWithEventId(
                new CreateRecordRequest(
                        eventType,
                        updated.getEmployeeName(),
                        currentUser.displayName(),
                        String.valueOf(currentUser.id()),
                        now.toString(),
                        data
                ),
                decisionEventId
        );

        return toResponse(updated, loadOutboxMap(List.of(updated)));
    }

    private String normalizeNote(LeaveDecisionRequestDto dto) {
        if (dto == null || dto.note() == null) {
            return null;
        }
        String trimmed = dto.note().trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private Map<String, ProducerOutboxEntry> loadOutboxMap(List<LeaveRequest> requests) {
        Set<String> eventIds = new HashSet<>();
        for (LeaveRequest req : requests) {
            if (req.getRequestEventId() != null) {
                eventIds.add(req.getRequestEventId());
            }
            if (req.getDecisionEventId() != null) {
                eventIds.add(req.getDecisionEventId());
            }
        }
        if (eventIds.isEmpty()) {
            return Map.of();
        }
        Map<String, ProducerOutboxEntry> result = new HashMap<>();
        for (ProducerOutboxEntry entry : outboxRepository.findByEventIdIn(eventIds)) {
            result.put(entry.getEventId(), entry);
        }
        return result;
    }

    private LeaveRequestResponse toResponse(
            LeaveRequest req,
            Map<String, ProducerOutboxEntry> outboxByEventId
    ) {
        ProducerOutboxEntry reqOutbox = outboxByEventId.get(req.getRequestEventId());
        ProducerOutboxEntry decOutbox = req.getDecisionEventId() == null
                ? null
                : outboxByEventId.get(req.getDecisionEventId());
        return new LeaveRequestResponse(
                req.getId(),
                req.getEmployeeName(),
                req.getDays(),
                req.getLeaveType(),
                req.getStatus(),
                req.getRequestedByUserId(),
                req.getRequestedByName(),
                req.getRequestedByEmail(),
                req.getRequestedAt(),
                req.getDecidedByName(),
                req.getDecidedAt(),
                req.getDecisionNote(),
                req.getRequestEventId(),
                reqOutbox == null ? "PENDING" : reqOutbox.getStatus().name(),
                reqOutbox == null ? null : reqOutbox.getLastError(),
                req.getDecisionEventId(),
                decOutbox == null ? null : decOutbox.getStatus().name(),
                decOutbox == null ? null : decOutbox.getLastError()
        );
    }
}
