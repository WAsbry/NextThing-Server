package com.nextthing.auth.dto;

import jakarta.validation.constraints.*;

public class AuthDtos {

    public record RegisterRequest(
        @NotBlank @Size(min = 3, max = 20, message = "用户名长度3-20字符")
        String username,

        @NotBlank @Email(message = "邮箱格式不正确")
        String email,

        @NotBlank @Size(min = 8, max = 50, message = "密码长度8-50字符")
        String password
    ) {}

    public record LoginRequest(
        @NotBlank String username,
        @NotBlank String password
    ) {}

    public record RefreshRequest(
        @NotBlank String refreshToken
    ) {}

    public record AuthResponse(
        String accessToken,
        String refreshToken,
        Long expiresIn,
        UserInfo user
    ) {}

    public record UserInfo(
        Long id,
        String username,
        String email,
        String nickname,
        String avatarUrl
    ) {}

    public record ApiResponse<T>(
        int code,
        String message,
        T data
    ) {
        public static <T> ApiResponse<T> success(T data) {
            return new ApiResponse<>(0, "success", data);
        }

        public static <T> ApiResponse<T> error(int code, String message) {
            return new ApiResponse<>(code, message, null);
        }
    }
}
