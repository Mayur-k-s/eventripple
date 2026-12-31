package com.eventripple.hr.role.repository;

import com.eventripple.hr.role.entity.HrUserRole;
import org.springframework.data.jpa.repository.JpaRepository;

public interface HrUserRoleRepository extends JpaRepository<HrUserRole, Long> {
}
