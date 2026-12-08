package com.capstone.fridgerecipe.recommendation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.capstone.fridgerecipe.common.ApiException;

/**
 * 규칙 기반 레시피 추천. 규칙과 상수는 docs/recommendation-design.md를 따른다.
 * 재료 비교는 이름이 아니라 ingredient_id로 한다.
 */
@Service
public class RecommendationService {

	static final int EXPIRING_DAYS = 3;
	static final double W_EXPIRING = 3;
	static final double W_MATCH = 2;
	static final double W_MISSING = 1;
	static final int MISSING_GRACE = 3;
	static final double EXCLUDE_MISSING_RATIO = 0.5;
	static final int MAX_LIMIT = 100;

	private final JdbcTemplate jdbc;
	private final Clock clock;

	public RecommendationService(JdbcTemplate jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public List<Recommendation> recommend(long userId, int limit) {
		if (limit < 1 || limit > MAX_LIMIT) {
			throw ApiException.badRequest("limit은 1~" + MAX_LIMIT + " 사이여야 합니다");
		}
		LocalDate today = LocalDate.now(clock);

		// 1. 보유 재료: 유통기한이 지난 재료(관리 날짜가 오늘 이전)는 보유로 치지 않는다.
		// 같은 재료를 여러 건 가지고 있으면 지나지 않은 것 중 가장 빠른 관리 날짜로 임박 여부를 판단한다.
		Map<Long, LocalDate> owned = new HashMap<>();
		jdbc.query("""
			SELECT ingredient_id, MIN(management_date) AS earliest
			FROM user_ingredients WHERE user_id = ? AND management_date >= ? GROUP BY ingredient_id
			""", rs -> {
			owned.put(rs.getLong("ingredient_id"), rs.getObject("earliest", LocalDate.class));
		}, userId, today);
		if (owned.isEmpty()) {
			return List.of();
		}
		Set<Long> expiring = new HashSet<>();
		owned.forEach((id, date) -> {
			if (ChronoUnit.DAYS.between(today, date) <= EXPIRING_DAYS) {
				expiring.add(id);
			}
		});

		// 레시피별 재료(표시 순서대로)
		Map<Long, RecipeCandidate> recipes = new LinkedHashMap<>();
		jdbc.query("""
			SELECT r.id, r.name, ri.ingredient_id, i.name AS ingredient_name, ri.is_required
			FROM recipes r
			JOIN recipe_ingredients ri ON ri.recipe_id = r.id
			JOIN ingredients i ON i.id = ri.ingredient_id
			ORDER BY r.id, ri.sort_order
			""", rs -> {
			String recipeName = rs.getString("name");
			RecipeCandidate c = recipes.computeIfAbsent(rs.getLong("id"), id -> new RecipeCandidate(id, recipeName));
			c.ingredients.add(new Item(rs.getLong("ingredient_id"), rs.getString("ingredient_name"),
				rs.getBoolean("is_required")));
		});

		List<Ranked> result = new ArrayList<>();
		for (RecipeCandidate recipe : recipes.values()) {
			List<String> ownedNames = new ArrayList<>();
			List<String> missingNames = new ArrayList<>();
			List<String> expiringUsed = new ArrayList<>();
			Map<String, Boolean> ingredientAvailability = new LinkedHashMap<>();
			for (Item item : recipe.ingredients) {
				boolean available = owned.containsKey(item.id);
				ingredientAvailability.put(item.name, available);
				if (item.required) {
					(available ? ownedNames : missingNames).add(item.name);
				}
				// 임박 재료 활용은 필수·선택 재료 전체로 본다.
				if (expiring.contains(item.id)) {
					expiringUsed.add(item.name);
				}
			}
			int total = ownedNames.size() + missingNames.size();
			// 2. 후보 선정: 보유한 필수 재료가 1개 이상
			if (ownedNames.isEmpty()) {
				continue;
			}
			// 3. 제외: 부족한 필수 재료가 50% 이상
			if ((double) missingNames.size() / total >= EXCLUDE_MISSING_RATIO) {
				continue;
			}
			// 4. 점수
			double penalty = Math.max(0, missingNames.size() - MISSING_GRACE);
			double score = W_EXPIRING * expiringUsed.size()
				+ W_MATCH * ownedNames.size() / total
				- W_MISSING * penalty;
			int ownedAll = (int) ingredientAvailability.values().stream().filter(Boolean::booleanValue).count();
			result.add(new Ranked(new Recommendation(new RecipeSummary(recipe.id, recipe.name),
				BigDecimal.valueOf(score).setScale(2, RoundingMode.HALF_UP).doubleValue(),
				ownedNames, missingNames, expiringUsed, ownedNames.size(), total, ingredientAvailability),
				ownedAll, recipe.ingredients.size()));
		}

		// 5. 점수 내림차순. 동점이면 ① 부족한 필수 재료가 적은 순 ② 선택 재료까지 포함해 보유 재료가 많은 순
		//    ③ 전체 재료 수가 적은(간단한) 순 ④ 레시피 id 순
		result.sort(Comparator.comparingDouble((Ranked r) -> r.recommendation().score()).reversed()
			.thenComparingInt(r -> r.recommendation().missingIngredients().size())
			.thenComparing(Comparator.comparingInt(Ranked::ownedAll).reversed())
			.thenComparingInt(Ranked::ingredientCount)
			.thenComparingLong(r -> r.recommendation().recipe().id()));
		return result.stream().limit(limit).map(Ranked::recommendation).toList();
	}

	/** 정렬용. 선택 재료까지 포함한 보유 재료 수와 전체 재료 수는 응답에 넣지 않는다. */
	private record Ranked(Recommendation recommendation, int ownedAll, int ingredientCount) {
	}

	public record Recommendation(
		RecipeSummary recipe,
		double score,
		List<String> ownedIngredients,
		List<String> missingIngredients,
		List<String> expiringIngredientsUsed,
		int matchedCount,
		int totalCount,
		Map<String, Boolean> ingredientAvailability) {
	}

	public record RecipeSummary(long id, String name) {
	}

	private record Item(long id, String name, boolean required) {
	}

	private static final class RecipeCandidate {
		final long id;
		final String name;
		final List<Item> ingredients = new ArrayList<>();

		RecipeCandidate(long id, String name) {
			this.id = id;
			this.name = name;
		}
	}
}
