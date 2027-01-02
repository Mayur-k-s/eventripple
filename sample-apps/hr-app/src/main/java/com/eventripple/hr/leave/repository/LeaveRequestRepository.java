package com.eventripple.hr.leave.repository;

import com.eventripple.hr.leave.entity.LeaveRequest;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface LeaveRequestRepository extends JpaRepository<LeaveRequest, Long> {

    List<LeaveRequest> findTop50ByOrderByIdDesc();

    List<LeaveRequest> findTop50ByRequestedByUserIdOrderByIdDesc(Long requestedByUserId);
}
