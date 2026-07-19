package com.resume.procurement;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController @RequestMapping("/api/auth")
class AuthController {
    final JdbcTemplate db; final Security security;
    AuthController(JdbcTemplate db, Security security) { this.db = db; this.security = security; }
    record Login(String username, String password) {}

    @PostMapping("/login") Api<?> login(@RequestBody Login input) {
        if (input.username() == null || input.password() == null) throw ApiException.bad("用户名和密码不能为空");
        var users = db.queryForList("select id,password from app_user where username=? and enabled=1", input.username());
        if (users.isEmpty() || !PasswordEncoderFactories.createDelegatingPasswordEncoder().matches(input.password(), String.valueOf(users.get(0).get("password"))))
            throw new ApiException(HttpStatus.UNAUTHORIZED, "用户名或密码错误");
        var roles = db.queryForList("select r.code from role r join user_role ur on r.id=ur.role_id where ur.user_id=?", String.class, users.get(0).get("id"));
        return Api.ok(Map.of("token", security.token(input.username(), roles), "username", input.username(), "roles", roles));
    }

    @PostMapping("/refresh") Api<?> refresh() {
        String username = SecurityContextHolder.getContext().getAuthentication().getName();
        var roles = db.queryForList("select r.code from role r join user_role ur on r.id=ur.role_id join app_user u on u.id=ur.user_id where u.username=?", String.class, username);
        return Api.ok(Map.of("token", security.token(username, roles)));
    }
}
