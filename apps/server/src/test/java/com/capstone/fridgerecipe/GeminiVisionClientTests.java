package com.capstone.fridgerecipe;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.capstone.fridgerecipe.common.ApiException;
import com.capstone.fridgerecipe.recognition.GeminiVisionClient;
import com.capstone.fridgerecipe.recognition.VisionClient.ImageKind;
import com.capstone.fridgerecipe.recognition.VisionClient.RawItem;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

/** 실제 Gemini를 호출하지 않는다. 로컬 가짜 서버로 요청 형식과 응답 해석을 확인한다. */
class GeminiVisionClientTests {

	static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
	final ObjectMapper json = new ObjectMapper();

	@Test
	void withoutKeyOrModelReturns503() {
		assertThat(statusOf(new GeminiVisionClient(json, "", "m", "http://localhost:1", 5))).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
		assertThat(statusOf(new GeminiVisionClient(json, "k", "", "http://localhost:1", 5))).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
	}

	@Test
	void sendsRequestShapeAndParsesAndCleansItems() throws Exception {
		AtomicReference<String> key = new AtomicReference<>();
		AtomicReference<String> path = new AtomicReference<>();
		AtomicReference<String> query = new AtomicReference<>();
		AtomicReference<String> body = new AtomicReference<>();
		// 단위에 숫자가 섞인 값("500g")은 버리고, "구"는 "개"로 맞추고, 0 이하 수량은 버린다. thought 조각은 무시한다.
		String items = "{\"items\":["
			+ "{\"name\":\"삼겹살\",\"raw_text\":\"삼겹살 500g\",\"quantity\":1,\"unit\":\"500g\",\"suggestion\":\"돼지고기\"},"
			+ "{\"name\":\"계란\",\"raw_text\":\"특란 30구\",\"quantity\":30,\"unit\":\"구\"},"
			+ "{\"name\":\"두부\",\"raw_text\":\"두부\",\"quantity\":0,\"unit\":\"모\"},"
			+ "{\"name\":\"대파\",\"raw_text\":\"대파 1단\",\"quantity\":1,\"unit\":\"단\"}]}";
		String reply = json.writeValueAsString(Map.of("candidates", List.of(Map.of("finishReason", "STOP",
			"content", Map.of("parts", List.of(
				Map.of("thought", true, "text", "생각 중..."),
				Map.of("text", items)))))));
		HttpServer server = fakeServer(200, reply, key, path, query, body);
		try {
			var client = new GeminiVisionClient(json, "test-key", "test-model",
				"http://localhost:" + server.getAddress().getPort(), 5);
			List<RawItem> got = client.extract(PNG, "image/png", ImageKind.RECEIPT, List.of("돼지고기", "계란"));

			assertThat(got).extracting(RawItem::name).containsExactly("삼겹살", "계란", "두부", "대파");
			assertThat(got.get(0).suggestion()).isEqualTo("돼지고기");
			assertThat(got.get(1).suggestion()).isNull();
			assertThat(got.get(0).unit()).isNull();
			assertThat(got.get(1).unit()).isEqualTo("개");
			assertThat(got.get(1).quantity()).isEqualByComparingTo("30");
			assertThat(got.get(2).quantity()).isNull();
			assertThat(got.get(3).unit()).isEqualTo("단");

			assertThat(path.get()).isEqualTo("/v1beta/models/test-model:generateContent");
			assertThat(key.get()).isEqualTo("test-key");
			assertThat(query.get()).as("키는 URL에 넣지 않는다").isNull();
			JsonNode req = json.readTree(body.get());
			JsonNode parts = req.get("contents").get(0).get("parts");
			assertThat(parts.get(0).get("text").asText()).contains("영수증").contains("돼지고기, 계란");
			assertThat(parts.get(1).get("inline_data").get("mime_type").asText()).isEqualTo("image/png");
			assertThat(parts.get(1).get("inline_data").get("data").asText()).isNotBlank();
			JsonNode cfg = req.get("generationConfig");
			assertThat(cfg.get("responseMimeType").asText()).isEqualTo("application/json");
			assertThat(cfg.get("responseJsonSchema").get("required").get(0).asText()).isEqualTo("items");
		} finally {
			server.stop(0);
		}
	}

	@Test
	void mapsBlockedTruncatedBusyAndOtherFailures() throws Exception {
		assertThat(statusFor(200, "{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}")).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
		assertThat(statusFor(200, candidate("SAFETY", "{}"))).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
		assertThat(statusFor(200, candidate("MAX_TOKENS", "{\"items\":["))).isEqualTo(HttpStatus.BAD_GATEWAY);
		assertThat(statusFor(200, "{\"candidates\":[]}")).isEqualTo(HttpStatus.BAD_GATEWAY);
		assertThat(statusFor(200, candidate("STOP", "not json"))).isEqualTo(HttpStatus.BAD_GATEWAY);
		// 혼잡(503, 429)은 503으로, 그 밖의 오류(401, 500)는 502로 돌려준다.
		assertThat(statusFor(503, "{\"error\":{\"status\":\"UNAVAILABLE\"}}")).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
		assertThat(statusFor(429, "{}")).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
		assertThat(statusFor(401, "{\"error\":\"bad key\"}")).isEqualTo(HttpStatus.BAD_GATEWAY);
		assertThat(statusFor(500, "{}")).isEqualTo(HttpStatus.BAD_GATEWAY);
	}

	@Test
	void retriesOnceWhenBusyThenSucceeds() throws Exception {
		AtomicInteger calls = new AtomicInteger();
		String ok = candidate("STOP", "{\"items\":[{\"name\":\"두부\",\"raw_text\":\"두부\",\"quantity\":1,\"unit\":\"모\",\"suggestion\":null}]}");
		HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
		server.createContext("/", ex -> {
			ex.getRequestBody().readAllBytes();
			boolean first = calls.incrementAndGet() == 1;
			byte[] out = (first ? "{\"error\":{\"status\":\"UNAVAILABLE\"}}" : ok).getBytes(StandardCharsets.UTF_8);
			ex.getResponseHeaders().add("Content-Type", "application/json");
			ex.sendResponseHeaders(first ? 503 : 200, out.length);
			ex.getResponseBody().write(out);
			ex.close();
		});
		server.start();
		try {
			var client = new GeminiVisionClient(json, "k", "m", "http://localhost:" + server.getAddress().getPort(), 5);
			assertThat(client.extract(PNG, "image/png", ImageKind.RECEIPT, List.of())).extracting(RawItem::name).containsExactly("두부");
			assertThat(calls.get()).as("한 번 실패 후 한 번 재시도").isEqualTo(2);
		} finally {
			server.stop(0);
		}
	}

	@Test
	void doesNotRetryOtherErrors() throws Exception {
		AtomicInteger calls = new AtomicInteger();
		HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
		server.createContext("/", ex -> {
			ex.getRequestBody().readAllBytes();
			calls.incrementAndGet();
			byte[] out = "{}".getBytes(StandardCharsets.UTF_8);
			ex.sendResponseHeaders(401, out.length);
			ex.getResponseBody().write(out);
			ex.close();
		});
		server.start();
		try {
			var client = new GeminiVisionClient(json, "k", "m", "http://localhost:" + server.getAddress().getPort(), 5);
			assertThat(statusOf(client)).isEqualTo(HttpStatus.BAD_GATEWAY);
			assertThat(calls.get()).isEqualTo(1);
		} finally {
			server.stop(0);
		}
	}

	private String candidate(String finishReason, String text) throws Exception {
		return json.writeValueAsString(Map.of("candidates", List.of(Map.of("finishReason", finishReason,
			"content", Map.of("parts", List.of(Map.of("text", text)))))));
	}

	private HttpStatus statusOf(GeminiVisionClient client) {
		try {
			client.extract(PNG, "image/png", ImageKind.RECEIPT, List.of());
			return HttpStatus.OK;
		} catch (ApiException e) {
			return e.getStatus();
		}
	}

	private HttpStatus statusFor(int httpStatus, String reply) throws Exception {
		HttpServer server = fakeServer(httpStatus, reply, new AtomicReference<>(), new AtomicReference<>(),
			new AtomicReference<>(), new AtomicReference<>());
		try {
			var client = new GeminiVisionClient(json, "secret-key", "m", "http://localhost:" + server.getAddress().getPort(), 5);
			try {
				client.extract(PNG, "image/png", ImageKind.RECEIPT, List.of());
				return HttpStatus.OK;
			} catch (ApiException e) {
				// 오류 메시지에 키나 AI 서버의 오류 내용이 새지 않는다.
				assertThat(e.getMessage()).doesNotContain("secret-key").doesNotContain("bad key");
				return e.getStatus();
			}
		} finally {
			server.stop(0);
		}
	}

	private static HttpServer fakeServer(int status, String reply, AtomicReference<String> key,
		AtomicReference<String> path, AtomicReference<String> query, AtomicReference<String> body) throws Exception {
		HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
		server.createContext("/", ex -> {
			key.set(ex.getRequestHeaders().getFirst("x-goog-api-key"));
			path.set(ex.getRequestURI().getPath());
			query.set(ex.getRequestURI().getQuery());
			body.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			byte[] out = reply.getBytes(StandardCharsets.UTF_8);
			ex.getResponseHeaders().add("Content-Type", "application/json");
			ex.sendResponseHeaders(status, out.length);
			ex.getResponseBody().write(out);
			ex.close();
		});
		server.start();
		return server;
	}
}
