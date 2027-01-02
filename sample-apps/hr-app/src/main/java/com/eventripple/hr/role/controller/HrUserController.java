package com.eventripple.hr.role.controller;

import com.eventripple.hr.role.dto.HrUserResponse;
import com.eventripple.hr.role.entity.HrRole;
import com.eventripple.hr.role.service.HrRoleService;
import com.eventripple.producer.auth.dto.UserResponse;
import com.eventripple.producer.auth.service.ProducerAuthService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/hr")
public class HrUserController {

    private final ProducerAuthService authService;
    private final HrRoleService roleService;

    public HrUserController(ProducerAuthService authService, HrRoleService roleService) {
        this.authService = authService;
        this.roleService = roleService;
    }

    @GetMapping("/me")
    public HrUserResponse me(Authentication authentication) {
        UserResponse user = authService.getByEmail(authentication.getName());
        HrRole role = roleService.getRole(user.id());
        return new HrUserResponse(user.id(), user.email(), user.displayName(), role);
    }
}
