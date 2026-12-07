package com.capstone.fridgerecipe.auth;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import com.capstone.fridgerecipe.common.ApiException;

@RestController
@RequestMapping("/api/auth")
public class AccountController {
	private final JdbcTemplate jdbc;
	private final Pbkdf2PasswordEncoder passwords = Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
	private final SecureRandom random = new SecureRandom();
	private final RestClient http;
	private final String kakaoAppId;

	public AccountController(JdbcTemplate jdbc, RestClient.Builder restClientBuilder,
		@Value("${kakao.app-id:}") String kakaoAppId) {
		this.jdbc = jdbc;
		this.http = restClientBuilder.build();
		this.kakaoAppId = kakaoAppId.trim();
	}

	public record Signup(@NotNull @Pattern(regexp = "[a-zA-Z0-9_]{3,20}") String id,
		@NotBlank @Size(min = 4, max = 128) String password, @NotBlank @Size(max = 50) String name) {}
	public record Login(@NotBlank @Size(max = 20) String id, @NotBlank @Size(max = 128) String password) {}
	public record KakaoNativeLogin(@NotBlank @Size(max = 8192) String accessToken) {}
	public record Session(String id, String name, String token) {}
	private record Account(long key, String id, String name, String passwordHash) {}

	@PostMapping("/signup")
	@ResponseStatus(HttpStatus.CREATED)
	@Transactional
	public Session signup(@Valid @RequestBody Signup input) {
		String id = input.id().toLowerCase(Locale.ROOT);
		String name = input.name().trim();
		try {
			jdbc.update("INSERT INTO users (login_id, nickname, password_hash) VALUES (?, ?, ?)",
				id, name, passwords.encode(input.password()));
		} catch (DuplicateKeyException e) {
			throw new ApiException(HttpStatus.CONFLICT, "이미 사용 중인 아이디입니다.");
		}
		long key = jdbc.queryForObject("SELECT id FROM users WHERE login_id = ?", Long.class, id);
		return session(key, id, name);
	}

	@PostMapping("/login")
	@Transactional
	public Session login(@Valid @RequestBody Login input) {
		var accounts = jdbc.query("SELECT id, login_id, nickname, password_hash FROM users WHERE login_id = ?",
			(rs, n) -> new Account(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)),
			input.id().toLowerCase(Locale.ROOT));
		if (accounts.isEmpty() || !passwords.matches(input.password(), accounts.get(0).passwordHash())) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, "아이디 또는 비밀번호를 확인하세요.");
		}
		Account account = accounts.get(0);
		return session(account.key(), account.id(), account.name());
	}

	/** 앱의 카카오 SDK가 받은 액세스 토큰을 검증하고 자체 세션을 발급한다. */
	@PostMapping("/kakao/native")
	@Transactional
	public Session kakaoNativeLogin(@Valid @RequestBody KakaoNativeLogin input) {
		if (kakaoAppId.isBlank()) {
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "카카오 로그인이 아직 설정되지 않았습니다.");
		}
		String bearer = "Bearer " + input.accessToken();
		try {
			// 다른 카카오 앱에서 발급된 토큰으로 로그인하지 못하도록 토큰의 앱 ID를 확인한다.
			Map<?, ?> tokenInfo = http.get().uri("https://kapi.kakao.com/v1/user/access_token_info")
				.header(HttpHeaders.AUTHORIZATION, bearer).retrieve().body(Map.class);
			if (tokenInfo == null || !kakaoAppId.equals(String.valueOf(tokenInfo.get("app_id")))) {
				throw new ApiException(HttpStatus.UNAUTHORIZED, "이 앱에서 발급된 카카오 토큰이 아닙니다. 다시 로그인해 주세요.");
			}
			Map<?, ?> profile = http.get().uri("https://kapi.kakao.com/v2/user/me")
				.header(HttpHeaders.AUTHORIZATION, bearer).retrieve().body(Map.class);
			if (profile == null || !String.valueOf(tokenInfo.get("id")).equals(String.valueOf(profile.get("id")))) {
				throw new ApiException(HttpStatus.UNAUTHORIZED, "카카오 사용자 정보를 확인하지 못했습니다.");
			}
			return completeKakaoLogin(profile);
		} catch (HttpClientErrorException e) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, "카카오 토큰을 확인하지 못했습니다. 다시 로그인해 주세요.");
		} catch (RestClientException e) {
			throw new ApiException(HttpStatus.BAD_GATEWAY, "카카오 인증 서버에 연결하지 못했습니다. 잠시 후 다시 시도해 주세요.");
		}
	}

	private Session completeKakaoLogin(Map<?, ?> profile) {
		if (profile.get("id") == null) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, "카카오 사용자 정보를 확인하지 못했습니다.");
		}
		String kakaoId = String.valueOf(profile.get("id"));
		Map<?, ?> kakaoAccount = profile.get("kakao_account") instanceof Map<?, ?> m ? m : Map.of();
		Map<?, ?> kakaoProfile = kakaoAccount.get("profile") instanceof Map<?, ?> m ? m : Map.of();
		String nickname = kakaoProfile.get("nickname") instanceof String n && !n.isBlank() ? n : "카카오 사용자";
		var existing = jdbc.query("SELECT id FROM users WHERE kakao_user_id = ?",
			(rs, n) -> rs.getLong(1), kakaoId);
		long userId;
		if (existing.isEmpty()) {
			try {
				jdbc.update("INSERT INTO users (login_id, nickname, password_hash, kakao_user_id) VALUES (NULL, ?, NULL, ?)", nickname, kakaoId);
			} catch (DuplicateKeyException e) {
				throw new ApiException(HttpStatus.CONFLICT, "이 카카오 계정을 등록하지 못했습니다. 다시 로그인해 주세요.");
			}
			userId = jdbc.queryForObject("SELECT id FROM users WHERE kakao_user_id = ?", Long.class, kakaoId);
		} else {
			userId = existing.get(0);
			jdbc.update("UPDATE users SET nickname = ? WHERE id = ?", nickname, userId);
		}
		return session(userId, "kakao:" + kakaoId, nickname);
	}

	/** 회원 탈퇴: 로그인한 계정을 삭제한다. 세션과 냉장고 재료는 외래키 CASCADE로 함께 삭제된다. */
	@DeleteMapping("/account")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Transactional
	public void deleteAccount(@RequestHeader(value = "Authorization", required = false) String authorization) {
		String tokenHash = AccountAccess.tokenHash(authorization);
		var userIds = jdbc.query("SELECT user_id FROM account_sessions WHERE token_hash = ? AND expires_at > CURRENT_TIMESTAMP",
			(rs, n) -> rs.getLong(1), tokenHash);
		if (userIds.isEmpty()) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다. 다시 로그인해 주세요.");
		}
		jdbc.update("DELETE FROM users WHERE id = ?", userIds.get(0));
	}

	private Session session(long key, String id, String name) {
		byte[] bytes = new byte[32];
		random.nextBytes(bytes);
		String token = HexFormat.of().formatHex(bytes);
		jdbc.update("DELETE FROM account_sessions WHERE user_id = ? AND expires_at <= CURRENT_TIMESTAMP", key);
		jdbc.update("INSERT INTO account_sessions (token_hash, user_id, expires_at) VALUES (?, ?, ?)",
			AccountAccess.hash(token), key, LocalDateTime.now().plusDays(7));
		return new Session(id, name, token);
	}

	@PostMapping("/logout")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void logout(@RequestHeader(value = "Authorization", required = false) String authorization) {
		jdbc.update("DELETE FROM account_sessions WHERE token_hash = ?", AccountAccess.tokenHash(authorization));
	}
}
