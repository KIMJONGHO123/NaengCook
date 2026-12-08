package com.capstone.fridgerecipe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.JsonNode;

/** 앱이 하는 순서대로 호출한다: 재료 검색 -> 재료 추가(날짜 자동) -> 목록 -> 추천 -> 수정 -> 삭제. */
@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
class FridgeFlowTests extends AccountTestSupport {

	@Autowired
	JdbcTemplate jdbc;

	final LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));

	@BeforeEach
	void emptyFridge() {
		jdbc.update("DELETE FROM user_ingredients");
	}

	@Test
	void seedDataIsLoaded() {
		assertThat(count("recipes")).isEqualTo(537);
		assertThat(count("ingredient_categories")).isEqualTo(12);
		assertThat(count("users")).isEqualTo(2);
		assertThat(jdbc.queryForObject("SELECT category FROM ingredients WHERE name = '돼지고기'", String.class))
			.isEqualTo("육류");
	}

	@Test
	void autocompleteShowsCategoryDefaultDaysAndAliases() throws Exception {
		mvc.perform(get("/api/ingredient-master").param("query", "돼지고기"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[0].name").value("돼지고기"))
			.andExpect(jsonPath("$[0].category").value("육류"))
			.andExpect(jsonPath("$[0].defaultDays").value(3));
		// 별칭: '달걀'로 검색해도 기준 재료 '계란'이 나온다.
		mvc.perform(get("/api/ingredient-master").param("query", "달걀"))
			.andExpect(jsonPath("$[*].name", hasItem("계란")));
	}

	@Test
	void serverSetsManagementDateFromCategory() throws Exception {
		// 날짜 없이 보내면 서버가 '오늘 + 카테고리 기본 보관일'로 정한다.
		JsonNode pork = add(Map.of("name", "돼지고기", "quantity", 300, "unit", "g"));
		assertThat(pork.get("category").asText()).isEqualTo("육류");
		assertThat(pork.get("expirationDate").asText()).isEqualTo(today.plusDays(3).toString());
		assertThat(pork.get("daysLeft").asInt()).isEqualTo(3);

		assertThat(add(Map.of("name", "콩나물", "quantity", 1, "unit", "봉지")).get("daysLeft").asInt()).isEqualTo(2);
		assertThat(add(Map.of("name", "달걀", "quantity", 10)).get("daysLeft").asInt()).isEqualTo(21);

		// 사용자가 날짜를 직접 보내면 그 날짜를 쓴다.
		JsonNode milk = add(Map.of("name", "우유", "quantity", 1, "unit", "L",
			"expirationDate", today.plusDays(9).toString()));
		assertThat(milk.get("daysLeft").asInt()).isEqualTo(9);
	}

	@Test
	void unknownIngredientUsesRequestCategoryOrNeedsDate() throws Exception {
		JsonNode custom = add(Map.of("name", "테스트채소", "quantity", 1, "unit", "개", "category", "채소류"));
		assertThat(custom.get("daysLeft").asInt()).isEqualTo(5);

		post("/api/ingredients", Map.of("name", "분류없는재료", "quantity", 1, "unit", "개"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.status").value(400));
	}

	@Test
	void recommendsRecipeUsingExpiringIngredients() throws Exception {
		// 나물비빔밥(id 1)의 필수 재료 9개: 쌀, 안심, 콩나물, 청포묵, 미나리, 숙주, 도라지, 고사리, 계란
		add(Map.of("name", "안심", "quantity", 200, "unit", "g", "expirationDate", today.plusDays(2).toString()));
		add(Map.of("name", "콩나물", "quantity", 1, "unit", "봉지", "expirationDate", today.plusDays(1).toString()));
		add(Map.of("name", "계란", "quantity", 10, "unit", "개", "expirationDate", today.plusDays(15).toString()));
		add(Map.of("name", "숙주", "quantity", 1, "unit", "봉지", "expirationDate", today.plusDays(4).toString()));
		add(Map.of("name", "쌀", "quantity", 1, "unit", "kg", "expirationDate", today.plusDays(60).toString()));

		JsonNode list = json.readTree(mvc.perform(get("/api/recommendations").header("Authorization", authorization).param("limit", "100"))
			.andExpect(status().isOk())
			.andReturn().getResponse().getContentAsString());
		assertThat(list.size()).isPositive();

		JsonNode bibimbap = find(list, 1);
		assertThat(bibimbap).as("나물비빔밥이 추천 목록에 있어야 한다").isNotNull();
		assertThat(bibimbap.get("matchedCount").asInt()).isEqualTo(5);
		assertThat(bibimbap.get("totalCount").asInt()).isEqualTo(9);
		assertThat(texts(bibimbap.get("expiringIngredientsUsed"))).containsExactlyInAnyOrder("안심", "콩나물");
		assertThat(texts(bibimbap.get("missingIngredients")))
			.containsExactlyInAnyOrder("청포묵", "미나리", "도라지", "고사리");
		// 3×2(임박) + 2×5/9(일치도) − 1×(4−3)(부족 감점) = 6.11
		assertThat(bibimbap.get("score").asDouble()).isEqualTo(6.11);

		// 모든 결과가 규칙을 지키고 점수 내림차순인지 확인
		double previous = Double.MAX_VALUE;
		for (JsonNode r : list) {
			int matched = r.get("matchedCount").asInt();
			int total = r.get("totalCount").asInt();
			int missing = total - matched;
			assertThat(matched).isPositive();
			assertThat((double) missing / total).isLessThan(0.5);
			double expected = 3 * r.get("expiringIngredientsUsed").size() + 2.0 * matched / total
				- Math.max(0, missing - 3);
			assertThat(r.get("score").asDouble()).isCloseTo(expected, org.assertj.core.data.Offset.offset(0.006));
			assertThat(r.get("score").asDouble()).isLessThanOrEqualTo(previous);
			previous = r.get("score").asDouble();
		}
		// 임박 재료를 쓰는 레시피가 맨 앞에 온다.
		assertThat(list.get(0).get("expiringIngredientsUsed").size()).isPositive();
	}

	@Test
	void expiredIngredientsAreNotUsedForRecommendations() throws Exception {
		// 두부가 지났고 돼지고기는 오늘까지 → 지난 두부는 보유로 치지 않고, 오늘까지인 돼지고기는 임박으로 쓴다.
		add(Map.of("name", "두부", "quantity", 1, "unit", "모", "expirationDate", today.minusDays(1).toString()));
		add(Map.of("name", "돼지고기", "quantity", 300, "unit", "g", "expirationDate", today.toString()));

		JsonNode list = json.readTree(mvc.perform(get("/api/recommendations").header("Authorization", authorization).param("limit", "100"))
			.andExpect(status().isOk())
			.andReturn().getResponse().getContentAsString());
		assertThat(list.size()).isPositive();
		for (JsonNode r : list) {
			assertThat(texts(r.get("ownedIngredients"))).doesNotContain("두부");
			assertThat(texts(r.get("expiringIngredientsUsed"))).doesNotContain("두부");
		}
		assertThat(list.get(0).get("expiringIngredientsUsed").toString()).contains("돼지고기");

		// 같은 재료를 지난 것과 안 지난 것 두 건 가지면 안 지난 건으로 판단한다.
		add(Map.of("name", "두부", "quantity", 1, "unit", "모", "expirationDate", today.plusDays(20).toString()));
		JsonNode withFresh = json.readTree(mvc.perform(get("/api/recommendations").header("Authorization", authorization).param("limit", "100"))
			.andReturn().getResponse().getContentAsString());
		boolean tofuOwned = false;
		for (JsonNode r : withFresh) {
			assertThat(texts(r.get("expiringIngredientsUsed"))).doesNotContain("두부");
			tofuOwned |= texts(r.get("ownedIngredients")).contains("두부");
		}
		assertThat(tofuOwned).isTrue();

		// 전부 지났으면 추천이 없다.
		jdbc.update("DELETE FROM user_ingredients");
		add(Map.of("name", "계란", "quantity", 1, "unit", "개", "expirationDate", today.minusDays(3).toString()));
		mvc.perform(get("/api/recommendations").header("Authorization", authorization)).andExpect(jsonPath("$.length()").value(0));
	}

	@Test
	void emptyFridgeHasNoRecommendations() throws Exception {
		mvc.perform(get("/api/recommendations").header("Authorization", authorization))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(0));
	}

	@Test
	void updateKeepsDateUnlessUserChangesItAndDeleteRemoves() throws Exception {
		JsonNode pork = add(Map.of("name", "돼지고기", "quantity", 300, "unit", "g"));
		long id = pork.get("id").asLong();

		// 카테고리를 바꿔도 날짜는 다시 계산하지 않는다.
		put("/api/ingredients/" + id, Map.of("name", "돼지고기", "quantity", 200, "category", "가공식품"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.category").value("가공식품"))
			.andExpect(jsonPath("$.quantity").value(200))
			.andExpect(jsonPath("$.expirationDate").value(today.plusDays(3).toString()));
		// 날짜를 직접 보내면 바뀐다.
		put("/api/ingredients/" + id, Map.of("name", "돼지고기", "quantity", 200,
			"expirationDate", today.plusDays(1).toString()))
			.andExpect(jsonPath("$.daysLeft").value(1));

		mvc.perform(delete("/api/ingredients/" + id).header("Authorization", authorization)).andExpect(status().isNoContent());
		mvc.perform(delete("/api/ingredients/" + id).header("Authorization", authorization)).andExpect(status().isNotFound());
	}

	@Test
	void listSortsByExpiry() throws Exception {
		add(Map.of("name", "계란", "quantity", 10));
		add(Map.of("name", "돼지고기", "quantity", 300, "unit", "g"));
		mvc.perform(get("/api/ingredients").header("Authorization", authorization))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[0].name").value("돼지고기"))
			.andExpect(jsonPath("$[1].name").value("계란"));
	}

	@Test
	void invalidRequestsReturn400() throws Exception {
		post("/api/ingredients", Map.of("name", "계란", "quantity", 0)).andExpect(status().isBadRequest());
		post("/api/ingredients", Map.of("name", "계란", "quantity", 1, "category", "없는분류"))
			.andExpect(status().isBadRequest());
		post("/api/ingredients", Map.of("name", "계란", "quantity", 1, "expirationDate", "2026/11/30"))
			.andExpect(status().isBadRequest());
		mvc.perform(get("/api/ingredients").header("Authorization", authorization).param("sort", "name")).andExpect(status().isBadRequest());
		mvc.perform(get("/api/ingredient-master").param("query", " ")).andExpect(status().isBadRequest());
		mvc.perform(delete("/api/ingredients/abc").header("Authorization", authorization)).andExpect(status().isBadRequest());
		mvc.perform(get("/api/recipes/99999")).andExpect(status().isNotFound());
	}

	@Test
	void fullRecipeAvailabilityIncludesMissingOptionalIngredients() throws Exception {
		for (String name : List.of("계란", "두부", "우유", "양배추", "청양고추")) {
			add(Map.of("name", name, "quantity", 1, "unit", "개", "expirationDate", today.toString()));
		}
		JsonNode results = json.readTree(mvc.perform(get("/api/recommendations").header("Authorization", authorization).param("limit", "100"))
			.andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
		JsonNode omelet = find(results, 216).required("ingredientAvailability");
		assertThat(omelet.required("청피망").booleanValue()).isFalse();
		assertThat(omelet.required("계란").booleanValue()).isTrue();
		JsonNode tofu = find(results, 353).required("ingredientAvailability");
		assertThat(tofu.required("풋고추").booleanValue()).isFalse();
		assertThat(tofu.required("두부").booleanValue()).isTrue();
	}

	@Test
	void recipeDetailHasApiFields() throws Exception {
		mvc.perform(get("/api/recipes/1"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.name").value("나물비빔밥"))
			.andExpect(jsonPath("$.cookingTime").value("60분"))
			.andExpect(jsonPath("$.level").value("보통"))
			.andExpect(jsonPath("$.ingredients[0].name").value("쌀"))
			.andExpect(jsonPath("$.ingredients[0].isRequired").value(true))
			.andExpect(jsonPath("$.steps.length()").isNumber());
	}

	@Test
	void accountsHaveSeparateFridgesAndRevocableSessions() throws Exception {
		long egg = add(Map.of("name", "계란", "quantity", 1)).required("id").asLong();
		String other = signup("other");
		for (String path : List.of("/api/ingredients", "/api/recommendations")) {
			mvc.perform(get(path)).andExpect(status().isUnauthorized());
			mvc.perform(get(path).header("Authorization", other))
				.andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
		}
		mvc.perform(delete("/api/ingredients/" + egg).header("Authorization", other)).andExpect(status().isNotFound());
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/ingredients/" + egg)
			.header("Authorization", other).contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(Map.of("name", "계란", "quantity", 3)))).andExpect(status().isNotFound());
		post("/api/auth/login", Map.of("id", "testuser", "password", "wrong")).andExpect(status().isUnauthorized());
		String login = post("/api/auth/login", Map.of("id", "testuser", "password", "test-password"))
			.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		String renewed = "Bearer " + json.readTree(login).required("token").asText();
		mvc.perform(get("/api/ingredients").header("Authorization", renewed)).andExpect(jsonPath("$[0].id").value(egg));
		post("/api/auth/logout", Map.of()).andExpect(status().isNoContent());
		mvc.perform(get("/api/ingredients").header("Authorization", authorization)).andExpect(status().isUnauthorized());
	}

	@Test
	void storageTypeIsSavedReturnedAndKeptOnUpdate() throws Exception {
		// 보내지 않으면 냉장이다.
		JsonNode egg = add(Map.of("name", "계란", "quantity", 1));
		assertThat(egg.get("storageType").asText()).isEqualTo("REFRIGERATED");

		JsonNode pork = add(Map.of("name", "돼지고기", "quantity", 300, "unit", "g", "storageType", "FROZEN"));
		assertThat(pork.get("storageType").asText()).isEqualTo("FROZEN");
		JsonNode onion = add(Map.of("name", "양파", "quantity", 2, "storageType", "ROOM_TEMPERATURE"));
		assertThat(onion.get("storageType").asText()).isEqualTo("ROOM_TEMPERATURE");

		// 목록에서도 저장한 값이 그대로 나온다.
		JsonNode list = json.readTree(mvc.perform(get("/api/ingredients").header("Authorization", authorization))
			.andReturn().getResponse().getContentAsString());
		for (JsonNode item : list) {
			String expected = switch (item.get("name").asText()) {
				case "돼지고기" -> "FROZEN";
				case "양파" -> "ROOM_TEMPERATURE";
				default -> "REFRIGERATED";
			};
			assertThat(item.get("storageType").asText()).as(item.get("name").asText()).isEqualTo(expected);
		}

		// 수정할 때 보내지 않으면 기존 값을 유지하고, 보내면 바뀐다.
		long porkId = pork.get("id").asLong();
		put("/api/ingredients/" + porkId, Map.of("name", "돼지고기", "quantity", 200))
			.andExpect(status().isOk()).andExpect(jsonPath("$.storageType").value("FROZEN"));
		put("/api/ingredients/" + porkId, Map.of("name", "돼지고기", "quantity", 200, "storageType", "REFRIGERATED"))
			.andExpect(status().isOk()).andExpect(jsonPath("$.storageType").value("REFRIGERATED"));

		// 정해진 값 외에는 거절한다.
		post("/api/ingredients", Map.of("name", "우유", "quantity", 1, "storageType", "냉동"))
			.andExpect(status().isBadRequest());
	}

	@Test
	void defaultDateDependsOnStorageType() throws Exception {
		// 자동완성은 보관 방법별 기본 보관일을 함께 준다. 육류는 냉장 3일, 냉동 90일, 실온 없음.
		mvc.perform(get("/api/ingredient-master").param("query", "돼지고기"))
			.andExpect(jsonPath("$[0].defaultDays").value(3))
			.andExpect(jsonPath("$[0].frozenDays").value(90))
			.andExpect(jsonPath("$[0].roomDays").doesNotExist());

		assertThat(add(Map.of("name", "돼지고기", "quantity", 300, "unit", "g")).get("daysLeft").asInt()).isEqualTo(3);
		assertThat(add(Map.of("name", "돼지고기", "quantity", 300, "unit", "g", "storageType", "FROZEN"))
			.get("daysLeft").asInt()).isEqualTo(90);
		assertThat(add(Map.of("name", "양파", "quantity", 2, "storageType", "ROOM_TEMPERATURE"))
			.get("daysLeft").asInt()).isEqualTo(3);

		// 기본값이 없는 보관 방법은 날짜를 직접 보내야 한다.
		post("/api/ingredients", Map.of("name", "돼지고기", "quantity", 300, "unit", "g", "storageType", "ROOM_TEMPERATURE"))
			.andExpect(status().isBadRequest());
		post("/api/ingredients", Map.of("name", "계란", "quantity", 10, "storageType", "FROZEN"))
			.andExpect(status().isBadRequest());
		assertThat(add(Map.of("name", "돼지고기", "quantity", 300, "unit", "g", "storageType", "ROOM_TEMPERATURE",
			"expirationDate", today.plusDays(1).toString())).get("daysLeft").asInt()).isEqualTo(1);
	}

	@Test
	void recipesThatHadNoRequiredIngredientAreRecommended() throws Exception {
		assertThat(jdbc.queryForObject("""
			SELECT COUNT(*) FROM recipes r
			WHERE NOT EXISTS (SELECT 1 FROM recipe_ingredients ri WHERE ri.recipe_id = r.id AND ri.is_required = TRUE)
			""", Integer.class)).isZero();

		add(Map.of("name", "다시마", "quantity", 1, "unit", "장", "expirationDate", today.plusDays(30).toString()));
		JsonNode list = recommendations();
		assertThat(find(list, 300)).as("다시마볶음").isNotNull();
		assertThat(find(list, 17)).as("다시마냉국").isNotNull();
	}

	@Test
	void tiesPreferRecipesUsingMoreOwnedIngredients() throws Exception {
		// 필수 재료 계란 하나만 맞는 레시피가 많아 동점이 생긴다. 선택 재료(소금·식용유)를 가진 레시피가 앞서야 한다.
		for (String name : List.of("계란", "소금", "식용유")) {
			add(Map.of("name", name, "quantity", 1, "unit", "개", "expirationDate", today.plusDays(30).toString()));
		}
		JsonNode list = recommendations();
		assertThat(list.size()).isGreaterThan(1);
		for (int i = 1; i < list.size(); i++) {
			JsonNode a = list.get(i - 1), b = list.get(i);
			if (a.get("score").asDouble() != b.get("score").asDouble()) {
				assertThat(a.get("score").asDouble()).isGreaterThan(b.get("score").asDouble());
				continue;
			}
			int missingA = a.get("missingIngredients").size(), missingB = b.get("missingIngredients").size();
			assertThat(missingA).isLessThanOrEqualTo(missingB);
			if (missingA == missingB) {
				assertThat(ownedCount(a)).as(a.get("recipe").get("name") + " vs " + b.get("recipe").get("name"))
					.isGreaterThanOrEqualTo(ownedCount(b));
			}
		}
	}

	private JsonNode recommendations() throws Exception {
		return json.readTree(mvc.perform(get("/api/recommendations").header("Authorization", authorization).param("limit", "100"))
			.andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
	}

	private static long ownedCount(JsonNode recommendation) {
		return java.util.stream.StreamSupport.stream(recommendation.get("ingredientAvailability").spliterator(), false)
			.filter(JsonNode::asBoolean).count();
	}

	@Test
	void deletingAccountRemovesOnlyThatUsersDataAndSessions() throws Exception {
		add(Map.of("name", "계란", "quantity", 1));
		String other = signup("other");
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/ingredients")
			.header("Authorization", other).contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(Map.of("name", "우유", "quantity", 1)))).andExpect(status().isCreated());
		long testUser = jdbc.queryForObject("SELECT id FROM users WHERE login_id = 'testuser'", Long.class);

		mvc.perform(delete("/api/auth/account")).andExpect(status().isUnauthorized());
		mvc.perform(delete("/api/auth/account").header("Authorization", authorization)).andExpect(status().isNoContent());

		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE id = ?", Integer.class, testUser)).isZero();
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_ingredients WHERE user_id = ?", Integer.class, testUser)).isZero();
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM account_sessions WHERE user_id = ?", Integer.class, testUser)).isZero();
		mvc.perform(get("/api/ingredients").header("Authorization", authorization)).andExpect(status().isUnauthorized());
		post("/api/auth/login", Map.of("id", "testuser", "password", "test-password")).andExpect(status().isUnauthorized());
		mvc.perform(delete("/api/auth/account").header("Authorization", authorization)).andExpect(status().isUnauthorized());

		// 다른 계정과 그 냉장고는 그대로다.
		mvc.perform(get("/api/ingredients").header("Authorization", other))
			.andExpect(status().isOk()).andExpect(jsonPath("$[0].name").value("우유"));
		// 같은 아이디로 다시 가입할 수 있다.
		signup("testuser");
	}

	private JsonNode add(Map<String, Object> body) throws Exception {
		String response = post("/api/ingredients", body)
			.andExpect(status().isCreated())
			.andReturn().getResponse().getContentAsString();
		return json.readTree(response);
	}

	private ResultActions post(String url, Map<String, Object> body) throws Exception {
		return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url).header("Authorization", authorization)
			.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
	}

	private ResultActions put(String url, Map<String, Object> body) throws Exception {
		return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(url).header("Authorization", authorization)
			.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
	}

	private int count(String table) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
	}

	private static JsonNode find(JsonNode list, long recipeId) {
		for (JsonNode r : list) {
			if (r.get("recipe").get("id").asLong() == recipeId) {
				return r;
			}
		}
		return null;
	}

	private static List<String> texts(JsonNode array) {
		return java.util.stream.StreamSupport.stream(array.spliterator(), false).map(JsonNode::asText).toList();
	}
}
