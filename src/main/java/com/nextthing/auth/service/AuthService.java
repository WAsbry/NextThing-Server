package com.nextthing.auth.service;

import com.nextthing.auth.dto.AuthDtos.*;
import com.nextthing.auth.entity.RefreshToken;
import com.nextthing.auth.entity.User;
import com.nextthing.auth.repository.RefreshTokenRepository;
import com.nextthing.auth.repository.UserRepository;
import com.nextthing.auth.security.JwtUtils;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtils jwtUtils;

    public AuthService(UserRepository userRepository, RefreshTokenRepository refreshTokenRepository,
                       PasswordEncoder passwordEncoder, JwtUtils jwtUtils) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtUtils = jwtUtils;
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        if (userRepository.existsByUsername(request.username())) {
            throw new BusinessException(1001, "用户名已存在");
        }
        if (userRepository.existsByEmail(request.email())) {
            throw new BusinessException(1002, "邮箱已被注册");
        }

        User user = new User();
        user.setUsername(request.username());
        user.setEmail(request.email());
        user.setPassword(passwordEncoder.encode(request.password()));
        user.setNickname(request.username());
        user = userRepository.save(user);

        return generateAuthResponse(user);
    }

    @Transactional
    public AuthResponse login(LoginRequest request) {
        User user = userRepository.findByUsername(request.username())
            .or(() -> userRepository.findByEmail(request.username()))
            .orElseThrow(() -> new BusinessException(1003, "用户名或密码错误"));

        if (user.getStatus() == 0) {
            throw new BusinessException(1004, "账号已被禁用");
        }

        if (!passwordEncoder.matches(request.password(), user.getPassword())) {
            throw new BusinessException(1003, "用户名或密码错误");
        }

        // Invalidate old refresh tokens
        refreshTokenRepository.deleteByUserId(user.getId());

        return generateAuthResponse(user);
    }

    @Transactional
    public AuthResponse refresh(RefreshRequest request) {
        RefreshToken refreshToken = refreshTokenRepository.findByToken(request.refreshToken())
            .orElseThrow(() -> new BusinessException(1005, "RefreshToken无效"));

        if (refreshToken.getExpiresAt().isBefore(LocalDateTime.now())) {
            refreshTokenRepository.deleteByToken(refreshToken.getToken());
            throw new BusinessException(1006, "RefreshToken已过期，请重新登录");
        }

        User user = userRepository.findById(refreshToken.getUserId())
            .orElseThrow(() -> new BusinessException(1007, "用户不存在"));

        // Rotate: delete old, create new
        refreshTokenRepository.deleteByToken(refreshToken.getToken());

        return generateAuthResponse(user);
    }

    private AuthResponse generateAuthResponse(User user) {
        String accessToken = jwtUtils.generateAccessToken(user.getId(), user.getUsername());
        String refreshTokenValue = jwtUtils.generateRefreshTokenValue();

        RefreshToken refreshToken = new RefreshToken();
        refreshToken.setUserId(user.getId());
        refreshToken.setToken(refreshTokenValue);
        refreshToken.setExpiresAt(LocalDateTime.now().plusDays(30));
        refreshTokenRepository.save(refreshToken);

        return new AuthResponse(
            accessToken,
            refreshTokenValue,
            jwtUtils.getAccessTokenExpiration() / 1000,
            new UserInfo(user.getId(), user.getUsername(), user.getEmail(),
                         user.getNickname(), user.getAvatarUrl())
        );
    }

    public static class BusinessException extends RuntimeException {
        private final int code;

        public BusinessException(int code, String message) {
            super(message);
            this.code = code;
        }

        public int getCode() { return code; }
    }
}
