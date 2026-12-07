package com.capstone.fridgerecipe.recognition;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import com.capstone.fridgerecipe.common.ApiException;
import com.capstone.fridgerecipe.recognition.VisionClient.ImageKind;
import com.capstone.fridgerecipe.recognition.VisionClient.RawItem;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** AI 제공자와 무관한 프롬프트, 출력 스키마, 결과 JSON 해석, 재시도. */
final class VisionSupport {

	static final int MAX_ITEMS = 50;
	/** AI 서버가 혼잡할 때(429, 503) 한 번만 다시 시도한다. */
	static final long RETRY_DELAY_MILLIS = 1500;

	private VisionSupport() {
	}

	static String prompt(ImageKind kind, List<String> knownNames) {
		String what = kind == ImageKind.RECEIPT
			? "마트 영수증 사진이다. 구매한 식재료 품목을 읽는다."
			: "장봐온 식재료를 모아 찍은 사진이다. 보이는 식재료를 읽는다.";
		String itemRules = kind == ImageKind.RECEIPT
			? "영수증에 인쇄된 모든 식품 품목 줄을 각각 포함한다. 빵·베이커리·즉석식품도 식품이면 포함한다. 할인·가격·합계·결제 정보와 식품이 아닌 상품만 제외한다."
			: "사진에 실제로 보이는 식재료와 식품을 각각 포함한다. 식품이 아닌 봉투·세제·휴지·일회용품은 제외한다.";
		return """
			%s
			%s

			name에는 읽은 품목의 정체를 유지한다. 영수증 상품명에 들어 있는 조합과 종류를 보존하고, 품목명을 더 흔한 재료나 상위 분류로 바꾸지 않는다. 예: '낙엽소시지브레드'를 '소시지'로 줄이지 않고, 'NEW 아삭햄치즈패스트리'를 '햄'으로 줄이지 않는다.
			raw_text에는 해당 줄의 상품명을 원문대로 적는다. 같은 재료가 들어갔다는 이유만으로 서로 다른 상품을 하나로 합치지 않는다. 영수증에서는 인쇄된 각 식품 품목 줄마다 결과를 하나씩 반환한다. 완전히 같은 상품이 여러 줄에 반복되어도 각각 반환한다.
			영수증에서 읽은 품목 수와 출력 항목 수를 맞춘다. 가격, 합계, 할인, 결제 정보는 품목으로 세지 않는다. 품목을 읽기 어렵더라도 다른 줄과 합치거나 임의로 생략하지 말고 보이는 원문에 가까운 이름을 반환한다.
			영수증에서 수량은 해당 상품 줄에 인쇄된 구매 수량이다. 여러 개를 샀으면 해당 수량과 개/팩/봉지 같은 포장 단위를 기록한다. 상품명에 용량이 보이고 그것이 내용물 무게 또는 부피라면 구매 수량을 곱한 총량과 g, kg, ml, L 단위를 기록한다.
			장본 물건 사진에서는 요리에 쓰는 식재료 품목을 빠뜨리지 않고 모두 포함한다. 소시지, 햄, 빵, 과자, 가공식품, 두유, 치즈, 요거트, 오일, 양념류도 식품이면 포함한다. 식품이 아닌 봉투, 세제, 휴지, 일회용품은 제외한다.

			name은 보이는 상품명을 읽되 'NEW' 같은 판촉 접두어만 제거할 수 있다. 제품을 일반 재료명으로 축약하지 않는다.
			name을 아래 '기준 재료 이름'에 맞추려고 바꾸지 않는다.
			suggestion에는 기준 재료 이름 중 name과 같은 재료이거나 name을 포함하는 상위 재료가 있을 때만 그 이름을 그대로 쓴다(삼겹살 → 돼지고기, 한우 → 쇠고기, 특란 → 계란).
			용도나 종류가 다른 재료는 쓰지 않고 null로 둔다(두유는 우유가 아니다, 오리고기는 닭고기가 아니다, 트러플오일은 올리브오일이 아니다).
			raw_text에는 영수증 품목명이나 사진에서 읽은 원래 표현을 적는다.

			quantity는 숫자만, unit은 g, kg, ml, L, 개, 모, 단, 봉지, 마리 같은 단위 한 단어만 쓰고 unit에 숫자를 넣지 않는다.
			상품명에 용량이 있으면 구매 수량 × 용량의 총량과 그 단위를 쓴다(삼겹살 500g 1개 → 500, g / 두부 300g 2개 → 600, g).
			용량이 없으면 구매 수량과 단위를 쓴다(대파 1단 → 1, 단 / 특란 30구 → 30, 개 / 양파 3입 → 3, 개 / 딸기 한 팩 → 1, 팩 / 버섯 두 팩 → 2, 팩).
			이미지에서 분명히 알 수 없으면 null로 둔다. 추측하지 않는다.
			기준 재료 이름:
			%s
			""".formatted(what, itemRules, String.join(", ", knownNames));
	}

	/** 모든 항목 필드를 required로 두고 모르는 값은 null로 받는 JSON 스키마. */
	static Map<String, Object> schema() {
		Map<String, Object> item = Map.of(
			"type", "object",
			"additionalProperties", false,
			"required", List.of("name", "raw_text", "quantity", "unit", "suggestion"),
			"properties", Map.of(
				"name", Map.of("type", "string"),
				"raw_text", Map.of("type", "string"),
				"quantity", Map.of("type", List.of("number", "null")),
				"unit", Map.of("type", List.of("string", "null")),
				"suggestion", Map.of("type", List.of("string", "null"))));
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
				String suggestion = n.path("suggestion").isTextual() ? n.path("suggestion").asText().trim() : null;
				items.add(new RawItem(name, n.path("raw_text").asText("").trim(), quantity, unit,
					suggestion == null || suggestion.isEmpty() ? null : suggestion));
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

	/** AI 서버가 혼잡하면(429, 503) 잠깐 기다렸다가 한 번 더 시도한다. 그 밖의 오류는 바로 던진다. */
	static String withRetry(Supplier<String> call) {
		try {
			return call.get();
		} catch (RestClientResponseException e) {
			if (!isBusy(e)) {
				throw e;
			}
			try {
				Thread.sleep(RETRY_DELAY_MILLIS);
			} catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
				throw e;
			}
			return call.get();
		}
	}

	private static boolean isBusy(RestClientResponseException e) {
		return e.getStatusCode().value() == 429 || e.getStatusCode().value() == 503;
	}

	/** AI 서버가 혼잡할 때(429, 503)는 503으로, 그 밖의 호출 실패는 502로 돌려준다. 원인 메시지에는 키가 있을 수 있어 쓰지 않는다. */
	static ApiException upstreamFailure(RestClientException e) {
		if (e instanceof RestClientResponseException r && isBusy(r)) {
			return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI 서버가 혼잡합니다. 잠시 후 다시 시도하세요");
		}
		return new ApiException(HttpStatus.BAD_GATEWAY, "AI 서버 호출에 실패했습니다. 잠시 후 다시 시도하세요");
	}
}
