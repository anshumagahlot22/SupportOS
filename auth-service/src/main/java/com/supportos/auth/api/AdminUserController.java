package com.supportos.auth.api;

import com.supportos.auth.api.AuthDtos.CreateStaffRequest;
import com.supportos.auth.api.AuthDtos.UserResponse;
import com.supportos.auth.user.AppUserRepository;
import com.supportos.common.security.Role;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/users")
@PreAuthorize("hasRole('ADMIN')")
public class AdminUserController {

    private final AuthService authService;
    private final AppUserRepository users;

    public AdminUserController(AuthService authService, AppUserRepository users) {
        this.authService = authService;
        this.users = users;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse createStaff(@Valid @RequestBody CreateStaffRequest request) {
        return authService.createStaff(request);
    }

    @GetMapping
    public Page<UserResponse> list(@RequestParam(required = false) Role role,
                                   @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC)
                                   Pageable pageable) {
        Page<com.supportos.auth.user.AppUser> page =
                role == null ? users.findAll(pageable) : users.findByRole(role, pageable);
        return page.map(UserResponse::from);
    }
}
