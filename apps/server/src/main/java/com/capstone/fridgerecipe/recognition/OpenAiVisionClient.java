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
 * OpenAI Responses API(POST /v1/responses)로 이미지를 보내 재료 후보를 JSON으로 받는다.
 * ai.provider=openai일 때 사용한다. API 키와 모델은 서버 환경변수(OPENAI_API_KEY, OPENAI_MODEL)로만 받고 로그에 남기지 않는다.
 */
@Component
@ConditionalOnProperty(name = "ai.provider", havingValue = "openai")
public class OpenAiVisionClient implements VisionClient {

	private final ObjectMapper json;
	private final String apiKey;
	private final String model;
	private final RestClient http;

	public OpenAiVisionClient(ObjectMapper json,
		@Value("${openai.api-key:}") String apiKey,
		@Value("${openai.model:}") String model,
		@Value("${openai.base-url:https://api.openai.com}") String baseUrl,
		@Value("${openai.timeout-seconds:60}") int timeoutSeconds) {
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
				"AI 재료 인식이 설정되지 않았습니다. 서버의 OPENAI_API_KEY와 OPENAI_MODEL을 확인하세요");
		}
		Map<String, Object> body = Map.of(
			"model", model,
			"store", false,
			"input", List.of(Map.of("role", "user", "content", List.of(
				Map.of("type", "input_text", "text", VisionSupport.prompt(kind, knownNames)),
				Map.of("type", "input_image",
					"image_url", "data:" + mimeType + ";base64," + Base64.getEncoder().encodeToString(image),
					"detail", "high")))),
			"text", Map.of("format", Map.of(
				"type", "json_schema",
				"name", "recognized_ingredients",
				"strict", true,
				"schema", VisionSupport.schema())));

		String response;
		try {
			response = VisionSupport.withRetry(() -> http.post().uri("/v1/responses")
				.header("Authorization", "Bearer " + apiKey)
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
			if ("incomplete".equals(root.path("status").asText())) {
				throw new ApiException(HttpStatus.BAD_GATEWAY, "AI 응답이 완성되지 않았습니다. 다시 시도하세요");
			}
			String text = null;
			for (JsonNode item : root.path("output")) {
				if (!"message".equals(item.path("type").asText())) {
					continue;
				}
				for (JsonNode part : item.path("content")) {
					if ("refusal".equals(part.path("type").asText())) {
						throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "AI가 이 이미지를 처리하지 못했습니다");
					}
					if ("output_text".equals(part.path("type").asText())) {
						text = part.path("text").asText();
					}
				}
			}
			if (text == null) {
				throw new ApiException(HttpStatus.BAD_GATEWAY, "AI 응답을 읽을 수 없습니다");
			}
			return text;
		} catch (ApiException e) {
			throw e;
		} catch (Exception e) {
			throw new ApiException(HttpStatus.BAD_GATEWAY, "AI 응답을 읽을 수 없습니다");
		}
	}
}
