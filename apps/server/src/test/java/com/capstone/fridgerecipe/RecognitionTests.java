package com.capstone.fridgerecipe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.capstone.fridgerecipe.common.ApiException;
import com.capstone.fridgerecipe.recognition.OpenAiVisionClient;
import com.capstone.fridgerecipe.recognition.VisionClient;
import com.capstone.fridgerecipe.recognition.VisionClient.ImageKind;
import com.capstone.fridgerecipe.recognition.VisionClient.RawItem;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

/** 실제 OpenAI를 호출하지 않는다. 서비스는 가짜 VisionClient로, OpenAI 클라이언트는 로컬 가짜 서버로 검사한다. */
@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
class RecognitionTests extends AccountTestSupport {

	static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16, 'J', 'F', 'I', 'F'};

	@Autowired
	JdbcTemplate jdbc;

	@MockitoBean
	VisionClient vision;

	private org.springframework.test.web.servlet.ResultActions recognize(byte[] bytes, String name, String type)
		throws Exception {
		var file = new MockMultipartFile("image", name, "image/jpeg", bytes);
		var req = multipart("/api/ingredients/recognize").file(file).header("Authorization", authorization);
		if (type != null) {
			req.param("type", type);
		}
		return mvc.perform(req);
	}

	@Test
	void matchesRecognizedNamesToMasterIngredientsAndAliases() throws Exception {
		when(vision.extract(any(), eq("image/jpeg"), eq(ImageKind.RECEIPT), any())).thenReturn(List.of(
			new RawItem("돼지고기", "국내산 삼겹살 500g", new BigDecimal("500"), "g", null),
			new RawItem("달걀", "특란 30구", new BigDecimal("30"), null, null),
			new RawItem("삼겹살", "삼겹살 500g", new BigDecimal("500"), "g", "돼지고기"),
			new RawItem("플레인 요구르트", "플레인 요거트 400g", new BigDecimal("400"), "g", null),
			new RawItem("두유", "검정콩 두유 950ml", new BigDecimal("950"), "ml", "우유"),
			new RawItem("오리고기", "오리고기 600g", new BigDecimal("600"), "g", null),
			new RawItem("트러플오일", "트러플오일 100ml", null, null, "없는기준재료")));

		recognize(JPEG, "receipt.jpg", "receipt")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items.length()").value(7))
			// 기준 재료 이름과 일치: 카테고리와 기본 보관일이 채워진다.
			.andExpect(jsonPath("$.items[0].name").value("돼지고기"))
			.andExpect(jsonPath("$.items[0].matched").value(true))
			.andExpect(jsonPath("$.items[0].category").value("육류"))
			.andExpect(jsonPath("$.items[0].defaultDays").value(3))
			.andExpect(jsonPath("$.items[0].quantity").value(500))
			.andExpect(jsonPath("$.items[0].unitDefaulted").value(false))
			// 별칭: 달걀 → 계란, 단위를 모르면 기준 단위를 쓴다.
			.andExpect(jsonPath("$.items[1].name").value("계란"))
			.andExpect(jsonPath("$.items[1].matched").value(true))
			.andExpect(jsonPath("$.items[1].unit").value("개"))
			.andExpect(jsonPath("$.items[1].unitDefaulted").value(true))
			// V4에서 추가한 별칭: 삼겹살 → 돼지고기는 자동 매칭된다.
			.andExpect(jsonPath("$.items[2].name").value("돼지고기"))
			.andExpect(jsonPath("$.items[2].matched").value(true))
			// 공백 차이는 무시한다: "플레인 요구르트" → "플레인요구르트"
			.andExpect(jsonPath("$.items[3].name").value("플레인요구르트"))
			.andExpect(jsonPath("$.items[3].matched").value(true))
			// 이름이 다르면 AI가 같은 재료라고 제안해도 자동 매칭하지 않는다: 두유는 우유가 아니다.
			.andExpect(jsonPath("$.items[4].name").value("두유"))
			.andExpect(jsonPath("$.items[4].matched").value(false))
			.andExpect(jsonPath("$.items[4].suggestion").value("우유"))
			.andExpect(jsonPath("$.items[4].category").doesNotExist())
			.andExpect(jsonPath("$.items[4].defaultDays").doesNotExist())
			// 제안이 없으면 matched=false, suggestion 없음: 앱이 "직접 추가" 확인을 받아야 한다.
			.andExpect(jsonPath("$.items[5].name").value("오리고기"))
			.andExpect(jsonPath("$.items[5].matched").value(false))
			.andExpect(jsonPath("$.items[5].suggestion").doesNotExist())
			// 기준 재료에 없는 이름을 AI가 제안하면(지어낸 이름) 버린다.
			.andExpect(jsonPath("$.items[6].name").value("트러플오일"))
			.andExpect(jsonPath("$.items[6].matched").value(false))
			.andExpect(jsonPath("$.items[6].suggestion").doesNotExist());
	}

	@Test
	void recognizeDoesNotSaveAnything() throws Exception {
		jdbc.update("DELETE FROM user_ingredients");
		int masterBefore = jdbc.queryForObject("SELECT COUNT(*) FROM ingredients", Integer.class);
		when(vision.extract(any(), any(), any(), any())).thenReturn(List.of(
			new RawItem("돼지고기", "", null, null, null), new RawItem("없는재료abc", "", null, null, null)));

		recognize(JPEG, "a.jpg", "groceries").andExpect(status().isOk());

		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_ingredients", Integer.class)).isZero();
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ingredients", Integer.class)).isEqualTo(masterBefore);
		mvc.perform(get("/api/ingredients").header("Authorization", authorization)).andExpect(jsonPath("$.length()").value(0));
	}

	@Test
	void rejectsBadRequests() throws Exception {
		recognize(JPEG, "a.jpg", "fridge").andExpect(status().isBadRequest());
		recognize(JPEG, "a.jpg", null).andExpect(status().isBadRequest());
		// 이미지가 아닌 내용은 Content-Type이 image/jpeg여도 거절한다.
		recognize("not an image".getBytes(StandardCharsets.UTF_8), "a.jpg", "receipt")
			.andExpect(status().isBadRequest());
		recognize(new byte[0], "a.jpg", "receipt").andExpect(status().isBadRequest());
		mvc.perform(multipart("/api/ingredients/recognize").header("Authorization", authorization).param("type", "receipt"))
			.andExpect(status().isBadRequest());
	}

	@Test
	void passesAiFailureStatusThrough() throws Exception {
		when(vision.extract(any(), any(), any(), any()))
			.thenThrow(new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI 재료 인식이 설정되지 않았습니다"));
		recognize(JPEG, "a.jpg", "receipt")
			.andExpect(status().isServiceUnavailable())
			.andExpect(jsonPath("$.status").value(503));
	}

	// ---- OpenAiVisionClient: 로컬 가짜 서버로 요청 형식과 응답 해석 확인 ----

	@Test
	void clientWithoutKeyOrModelReturns503() {
		var client = new OpenAiVisionClient(json, "", "", "http://localhost:1", 5);
		assertThatThrownBy(() -> client.extract(JPEG, "image/jpeg", ImageKind.RECEIPT, List.of("계란")))
			.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
		var noModel = new OpenAiVisionClient(json, "k", "", "http://localhost:1", 5);
		assertThatThrownBy(() -> noModel.extract(JPEG, "image/jpeg", ImageKind.RECEIPT, List.of()))
			.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
	}

	@Test
	void clientSendsDocumentedRequestShapeAndParsesOutput() throws Exception {
		AtomicReference<String> auth = new AtomicReference<>();
		AtomicReference<String> body = new AtomicReference<>();
		AtomicReference<String> path = new AtomicReference<>();
		String items = "{\"items\":[{\"name\":\"두부\",\"raw_text\":\"국산두부 1모\",\"quantity\":1,\"unit\":\"모\"},"
			+ "{\"name\":\"우유\",\"raw_text\":\"우유\",\"quantity\":null,\"unit\":null}]}";
		String reply = json.writeValueAsString(java.util.Map.of("status", "completed", "output", List.of(
			java.util.Map.of("type", "message", "content", List.of(java.util.Map.of("type", "output_text", "text", items))))));
		HttpServer server = fakeServer(200, reply, auth, body, path);
		try {
			var client = new OpenAiVisionClient(json, "test-key", "test-model",
				"http://localhost:" + server.getAddress().getPort(), 5);
			List<RawItem> got = client.extract(JPEG, "image/jpeg", ImageKind.GROCERIES, List.of("두부", "우유"));

			assertThat(got).extracting(RawItem::name).containsExactly("두부", "우유");
			assertThat(got.get(0).quantity()).isEqualByComparingTo("1");
			assertThat(got.get(0).unit()).isEqualTo("모");
			assertThat(got.get(1).quantity()).isNull();
			assertThat(got.get(1).unit()).isNull();

			assertThat(path.get()).isEqualTo("/v1/responses");
			assertThat(auth.get()).isEqualTo("Bearer test-key");
			JsonNode req = json.readTree(body.get());
			assertThat(req.get("model").asText()).isEqualTo("test-model");
			assertThat(req.get("store").asBoolean()).isFalse();
			JsonNode parts = req.get("input").get(0).get("content");
			assertThat(parts.get(0).get("type").asText()).isEqualTo("input_text");
			assertThat(parts.get(0).get("text").asText()).contains("두부, 우유").contains("장봐온");
			assertThat(parts.get(1).get("type").asText()).isEqualTo("input_image");
			assertThat(parts.get(1).get("image_url").asText()).startsWith("data:image/jpeg;base64,");
			JsonNode format = req.get("text").get("format");
			assertThat(format.get("type").asText()).isEqualTo("json_schema");
			assertThat(format.get("strict").asBoolean()).isTrue();
			assertThat(format.get("schema").get("additionalProperties").asBoolean()).isFalse();
		} finally {
			server.stop(0);
		}
	}

	@Test
	void clientMapsRefusalIncompleteAndUpstreamErrors() throws Exception {
		String refusal = json.writeValueAsString(java.util.Map.of("status", "completed", "output", List.of(
			java.util.Map.of("type", "message", "content", List.of(java.util.Map.of("type", "refusal", "refusal", "no"))))));
		String incomplete = "{\"status\":\"incomplete\",\"output\":[]}";
		assertThat(statusFor(200, refusal)).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
		assertThat(statusFor(200, incomplete)).isEqualTo(HttpStatus.BAD_GATEWAY);
		assertThat(statusFor(200, "not json")).isEqualTo(HttpStatus.BAD_GATEWAY);
		assertThat(statusFor(503, "{}")).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
		assertThat(statusFor(429, "{}")).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
		assertThat(statusFor(401, "{\"error\":\"bad key\"}")).isEqualTo(HttpStatus.BAD_GATEWAY);
		assertThat(statusFor(500, "{}")).isEqualTo(HttpStatus.BAD_GATEWAY);
	}

	private HttpStatus statusFor(int httpStatus, String reply) throws Exception {
		HttpServer server = fakeServer(httpStatus, reply, new AtomicReference<>(), new AtomicReference<>(),
			new AtomicReference<>());
		try {
			var client = new OpenAiVisionClient(json, "k", "m", "http://localhost:" + server.getAddress().getPort(), 5);
			try {
				client.extract(JPEG, "image/jpeg", ImageKind.RECEIPT, List.of());
				return HttpStatus.OK;
			} catch (ApiException e) {
				// 오류 메시지에 키가 새지 않는다.
				assertThat(e.getMessage()).doesNotContain("k").doesNotContain("bad key");
				return e.getStatus();
			}
		} finally {
			server.stop(0);
		}
	}

	private static HttpServer fakeServer(int status, String reply, AtomicReference<String> auth,
		AtomicReference<String> body, AtomicReference<String> path) throws Exception {
		HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
		server.createContext("/", ex -> {
			auth.set(ex.getRequestHeaders().getFirst("Authorization"));
			path.set(ex.getRequestURI().getPath());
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
