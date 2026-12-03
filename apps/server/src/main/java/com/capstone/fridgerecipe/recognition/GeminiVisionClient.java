package com.capstone.fridgerecipe.recognition;

import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.capstone.fridgerecipe.common.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Gemini API(POST /v1beta/models/{model}:generateContent)로 이미지를 보내 재료 후보를 JSON으로 받는다.
 * ai.provider=gemini(기본값)일 때 사용한다. API 키와 모델은 서버 환경변수(GEMINI_API_KEY, GEMINI_MODEL)로만 받고 로그에 남기지 않는다.
 */
@Component
@ConditionalOnProperty(name = "ai.provider", havingValue = "gemini", matchIfMissing = true)
public class GeminiVisionClient implements VisionClient {

	private final ObjectMapper json;
	private final String apiKey;
	private final String model;
	private final RestClient http;

	public GeminiVisionClient(ObjectMapper json,
		@Value("${gemini.api-key:}") String apiKey,
		@Value("${gemini.model:}") String model,
		@Value("${gemini.base-url:https://generativelanguage.googleapis.com}") String baseUrl,
		@Value("${gemini.timeout-seconds:60}") int timeoutSeconds) {
		this.json = json;
		this.apiKey = apiKey == null ? "" : apiKey.trim();
		this.model = model == null ? "" : model.trim();
		var factory = new SimpleClientHttpRequestFactory();
		factory.setConnectTimeout(Duration.ofSeconds(10));
		factory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
		this.http = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
	}

	@Override
	public List<RawItem> extract(byte[] image, String mimeType, ImageKind kind, List<String> knownNames) {
		if (apiKey.isEmpty() || model.isEmpty()) {
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
				"AI 재료 인식이 설정되지 않았습니다. 서버의 GEMINI_API_KEY와 GEMINI_MODEL을 확인하세요");
		}
		Map<String, Object> body = Map.of(
			"contents", List.of(Map.of("parts", List.of(
				Map.of("text", VisionSupport.prompt(kind, knownNames)),
				Map.of("inline_data", Map.of(
					"mime_type", mimeType,
					"data", Base64.getEncoder().encodeToString(image)))))),
			"generationConfig", Map.of(
				"responseMimeType", "application/json",
				"responseJsonSchema", VisionSupport.schema()));

		String response;
		try {
			// 키는 URL이 아니라 헤더로 보낸다(URL은 로그와 예외 메시지에 남기 쉽다).
			response = VisionSupport.withRetry(() -> http.post().uri("/v1beta/models/{model}:generateContent", model)
				.header("x-goog-api-key", apiKey)
				.contentType(MediaType.APPLICATION_JSON)
				.body(body)
				.retrieve()
				.body(String.class));
		} catch (RestClientException e) {
			throw VisionSupport.upstreamFailure(e);
		}
		return VisionSupport.parseItems(json, outputText(response));
	}

	private String outputText(String response) {
		try {
			JsonNode root = json.readTree(response);
			if (!root.path("promptFeedback").path("blockReason").asText("").isEmpty()) {
				throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "AI가 이 이미지를 처리하지 못했습니다");
			}
			JsonNode candidate = root.path("candidates").path(0);
			if (candidate.isMissingNode()) {
				throw new ApiException(HttpStatus.BAD_GATEWAY, "AI 응답을 읽을 수 없습니다");
			}
			String finish = candidate.path("finishReason").asText("STOP");
			if ("MAX_TOKENS".equals(finish)) {
				throw new ApiException(HttpStatus.BAD_GATEWAY, "AI 응답이 완성되지 않았습니다. 다시 시도하세요");
			}
			if (!"STOP".equals(finish) && !"FINISH_REASON_UNSPECIFIED".equals(finish)) {
				throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "AI가 이 이미지를 처리하지 못했습니다");
			}
			StringBuilder text = new StringBuilder();
			for (JsonNode part : candidate.path("content").path("parts")) {
				// 모델의 생각 과정(thought) 조각은 결과가 아니다.
				if (part.path("thought").asBoolean(false)) {
					continue;
				}
				text.append(part.path("text").asText(""));
			}
			if (text.isEmpty()) {
				throw new ApiException(HttpStatus.BAD_GATEWAY, "AI 응답을 읽을 수 없습니다");
			}
			return text.toString();
		} catch (ApiException e) {
			throw e;
		} catch (Exception e) {
			throw new ApiException(HttpStatus.BAD_GATEWAY, "AI 응답을 읽을 수 없습니다");
		}
	}
}
