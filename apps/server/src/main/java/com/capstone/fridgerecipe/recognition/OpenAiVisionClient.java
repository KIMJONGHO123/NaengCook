package com.capstone.fridgerecipe.recognition;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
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
 * API 키와 모델은 서버 환경변수(OPENAI_API_KEY, OPENAI_MODEL)로만 받고 로그에 남기지 않는다.
 */
@Component
public class OpenAiVisionClient implements VisionClient {

	private static final int MAX_ITEMS = 50;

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
				Map.of("type", "input_text", "text", prompt(kind, knownNames)),
				Map.of("type", "input_image",
					"image_url", "data:" + mimeType + ";base64," + Base64.getEncoder().encodeToString(image),
					"detail", "high")))),
			"text", Map.of("format", Map.of(
				"type", "json_schema",
				"name", "recognized_ingredients",
				"strict", true,
				"schema", schema())));

		String response;
		try {
			response = http.post().uri("/v1/responses")
				.header("Authorization", "Bearer " + apiKey)
				.contentType(MediaType.APPLICATION_JSON)
				.body(body)
				.retrieve()
				.body(String.class);
		} catch (RestClientException e) {
			// 키와 이미지가 로그에 남지 않도록 메시지는 상태 정보만 쓴다.
			throw new ApiException(HttpStatus.BAD_GATEWAY, "AI 서버 호출에 실패했습니다. 잠시 후 다시 시도하세요");
		}
		return parse(response);
	}

	private List<RawItem> parse(String response) {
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
			List<RawItem> items = new ArrayList<>();
			for (JsonNode n : json.readTree(text).path("items")) {
				String name = n.path("name").asText("").trim();
				if (name.isEmpty() || items.size() >= MAX_ITEMS) {
					continue;
				}
				BigDecimal quantity = n.path("quantity").isNumber() ? n.path("quantity").decimalValue() : null;
				String unit = n.path("unit").isTextual() ? n.path("unit").asText().trim() : null;
				items.add(new RawItem(name, n.path("raw_text").asText("").trim(), quantity,
					unit == null || unit.isEmpty() ? null : unit));
			}
			return items;
		} catch (ApiException e) {
			throw e;
		} catch (Exception e) {
			throw new ApiException(HttpStatus.BAD_GATEWAY, "AI 응답을 읽을 수 없습니다");
		}
	}

	private static String prompt(ImageKind kind, List<String> knownNames) {
		String what = kind == ImageKind.RECEIPT
			? "마트 영수증 사진이다. 구매한 식재료 품목만 읽는다."
			: "장봐온 식재료를 모아 찍은 사진이다. 보이는 식재료를 읽는다.";
		return """
			%s
			각 항목은 요리에 쓰는 식재료여야 한다. 봉투, 세제, 휴지, 과자·음료 같은 비식재료는 제외한다.
			name은 아래 '기준 재료 이름' 중 가장 알맞은 것을 그대로 고른다. 알맞은 것이 없을 때만 일반적인 한국어 재료명(상표·원산지·용량 제외)을 쓴다.
			raw_text에는 영수증 품목명이나 사진에서 읽은 원래 표현을 적는다.
			quantity와 unit은 이미지에서 분명히 알 수 있을 때만 쓰고, 모르면 null로 둔다. 추측하지 않는다.
			같은 재료가 여러 번 보이면 한 항목으로 합친다.

			기준 재료 이름:
			%s
			""".formatted(what, String.join(", ", knownNames));
	}

	private static Map<String, Object> schema() {
		Map<String, Object> item = Map.of(
			"type", "object",
			"additionalProperties", false,
			"required", List.of("name", "raw_text", "quantity", "unit"),
			"properties", Map.of(
				"name", Map.of("type", "string"),
				"raw_text", Map.of("type", "string"),
				"quantity", Map.of("type", List.of("number", "null")),
				"unit", Map.of("type", List.of("string", "null"))));
		return Map.of(
			"type", "object",
			"additionalProperties", false,
			"required", List.of("items"),
			"properties", Map.of("items", Map.of("type", "array", "items", item)));
	}
}
