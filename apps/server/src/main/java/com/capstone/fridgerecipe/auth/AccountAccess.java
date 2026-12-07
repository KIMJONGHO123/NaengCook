package com.capstone.fridgerecipe.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import com.capstone.fridgerecipe.common.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Component
public class AccountAccess implements HandlerInterceptor, WebMvcConfigurer {
	private final JdbcTemplate jdbc;

	public AccountAccess(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		registry.addInterceptor(this).addPathPatterns("/api/ingredients", "/api/ingredients/**", "/api/recommendations");
	}

	@Override
	public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
		String hash = tokenHash(request.getHeader("Authorization"));
		var users = jdbc.queryForList("SELECT user_id FROM account_sessions WHERE token_hash = ? AND expires_at > CURRENT_TIMESTAMP",
			Long.class, hash);
		if (users.isEmpty()) throw unauthorized();
		request.setAttribute("userId", users.get(0));
		return true;
	}

	static String tokenHash(String header) {
		if (header == null || !header.matches("Bearer [0-9a-f]{64}")) throw unauthorized();
		return hash(header.substring(7));
	}

	static String hash(String token) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	private static ApiException unauthorized() {
		return new ApiException(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다. 다시 로그인해 주세요.");
	}
}
