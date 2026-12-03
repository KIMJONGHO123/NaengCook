package com.capstone.fridgerecipe.recognition;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import com.capstone.fridgerecipe.common.ApiException;
import com.capstone.fridgerecipe.recognition.VisionClient.ImageKind;
import com.capstone.fridgerecipe.recognition.VisionClient.RawItem;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** AI 제공자와 무관한 프롬프트, 출력 스키마, 결과 JSON 해석. */
final class VisionSupport {

	static final int MAX_ITEMS = 50;

	private VisionSupport() {
	}

	static String prompt(ImageKind kind, List<String> knownNames) {
		String what = kind == ImageKind.RECEIPT
			? "마트 영수증 사진이다. 구매한 식재료 품목만 읽는다."
			: "장봐온 식재료를 모아 찍은 사진이다. 보이는 식재료를 읽는다.";
		return """
			%s
			각 항목은 요리에 쓰는 식재료여야 한다. 봉투, 세제, 휴지, 과자·음료 같은 비식재료는 제외한다.
			name은 아래 '기준 재료 이름' 중 같은 재료일 때만 그대로 고른다. 표기나 부위만 다른 경우(삼겹살→돼지고기, 특란→계란)는 같은 재료로 본다.
			비슷하지만 다른 재료(트러플오일≠올리브오일)는 억지로 고르지 말고, 일반적인 한국어 재료명(상표·원산지·용량 제외)을 쓴다.
			raw_text에는 영수증 품목명이나 사진에서 읽은 원래 표현을 적는다.
			quantity는 숫자만, unit은 g, kg, ml, L, 개, 모, 단, 봉지, 마리 같은 단위 한 단어만 쓰고 unit에 숫자를 넣지 않는다.
			상품명에 용량이 있으면 구매 수량 × 용량의 총량과 그 단위를 쓴다(삼겹살 500g 1개 → 500, g / 두부 300g 2개 → 600, g).
			용량이 없으면 구매 수량과 단위를 쓴다(대파 1단 → 1, 단 / 특란 30구 → 30, 개 / 양파 3입 → 3, 개).
			이미지에서 분명히 알 수 없으면 null로 둔다. 추측하지 않는다.
			같은 재료가 여러 번 보이면 한 항목으로 합친다.

			기준 재료 이름:
			%s
			""".formatted(what, String.join(", ", knownNames));
	}

	/** 모든 항목 필드를 required로 두고 모르는 값은 null로 받는 JSON 스키마. */
	static Map<String, Object> schema() {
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

	/** AI가 돌려준 결과 JSON 문자열({"items":[...]})을 항목으로 바꾼다. */
	static List<RawItem> parseItems(ObjectMapper json, String text) {
		try {
			List<RawItem> items = new ArrayList<>();
			for (JsonNode n : json.readTree(text).path("items")) {
				String name = n.path("name").asText("").trim();
				if (name.isEmpty() || items.size() >= MAX_ITEMS) {
					continue;
				}
				BigDecimal quantity = n.path("quantity").isNumber() ? n.path("quantity").decimalValue() : null;
				if (quantity != null && quantity.signum() <= 0) {
					quantity = null;
				}
				String unit = n.path("unit").isTextual() ? cleanUnit(n.path("unit").asText()) : null;
				items.add(new RawItem(name, n.path("raw_text").asText("").trim(), quantity, unit));
			}
			return items;
		} catch (Exception e) {
			throw new ApiException(HttpStatus.BAD_GATEWAY, "AI 응답을 읽을 수 없습니다");
		}
	}

	/** AI가 단위에 "500g", "30구"처럼 숫자를 섞어 보내면 믿을 수 없으므로 버린다. 구·입·알은 개로 맞춘다. */
	static String cleanUnit(String raw) {
		String unit = raw == null ? "" : raw.trim();
		if (unit.isEmpty() || unit.length() > 20 || unit.chars().anyMatch(Character::isDigit)) {
			return null;
		}
		return switch (unit) {
			case "구", "입", "알" -> "개";
			default -> unit;
		};
	}

	/** AI 서버가 혼잡할 때(429, 503)는 503으로, 그 밖의 호출 실패는 502로 돌려준다. 원인 메시지에는 키가 있을 수 있어 쓰지 않는다. */
	static ApiException upstreamFailure(RestClientException e) {
		if (e instanceof RestClientResponseException r
			&& (r.getStatusCode().value() == 429 || r.getStatusCode().value() == 503)) {
			return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI 서버가 혼잡합니다. 잠시 후 다시 시도하세요");
		}
		return new ApiException(HttpStatus.BAD_GATEWAY, "AI 서버 호출에 실패했습니다. 잠시 후 다시 시도하세요");
	}
}
