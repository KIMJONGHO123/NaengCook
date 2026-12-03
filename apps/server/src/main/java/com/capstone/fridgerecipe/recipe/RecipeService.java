package com.capstone.fridgerecipe.recipe;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.capstone.fridgerecipe.common.ApiException;
import com.capstone.fridgerecipe.common.Numbers;
import com.capstone.fridgerecipe.recipe.RecipeController.RecipeIngredient;
import com.capstone.fridgerecipe.recipe.RecipeController.RecipeResponse;

@Service
public class RecipeService {

	private static final String SELECT_RECIPE = """
		SELECT id, name, instructions, summary, nation_name, type_name, cooking_time, calorie, serving,
		       level_name, main_ingredient_type, price
		FROM recipes
		""";

	private static final String SELECT_INGREDIENTS = """
		SELECT ri.recipe_id, i.name, ri.quantity, ri.unit, ri.amount, ri.is_required
		FROM recipe_ingredients ri
		JOIN ingredients i ON i.id = ri.ingredient_id
		""";

	private final JdbcTemplate jdbc;

	public RecipeService(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	@Transactional(readOnly = true)
	public List<RecipeResponse> findAll() {
		Map<Long, List<RecipeIngredient>> ingredients = new HashMap<>();
		jdbc.query(SELECT_INGREDIENTS + " ORDER BY ri.recipe_id, ri.sort_order", rs -> {
			ingredients.computeIfAbsent(rs.getLong("recipe_id"), k -> new ArrayList<>()).add(toIngredient(rs));
		});
		return jdbc.query(SELECT_RECIPE + " ORDER BY id",
			(rs, n) -> toRecipe(rs, ingredients.getOrDefault(rs.getLong("id"), List.of())));
	}

	@Transactional(readOnly = true)
	public RecipeResponse findById(long id) {
		List<RecipeIngredient> ingredients = jdbc.query(
			SELECT_INGREDIENTS + " WHERE ri.recipe_id = ? ORDER BY ri.sort_order", (rs, n) -> toIngredient(rs), id);
		return jdbc.query(SELECT_RECIPE + " WHERE id = ?", (rs, n) -> toRecipe(rs, ingredients), id)
			.stream()
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("레시피를 찾을 수 없습니다"));
	}

	private RecipeIngredient toIngredient(ResultSet rs) throws SQLException {
		return new RecipeIngredient(rs.getString("name"), Numbers.plain(rs.getBigDecimal("quantity")),
			rs.getString("unit"), rs.getString("amount"), rs.getBoolean("is_required"));
	}

	private RecipeResponse toRecipe(ResultSet rs, List<RecipeIngredient> ingredients) throws SQLException {
		String instructions = rs.getString("instructions");
		List<String> steps = instructions == null || instructions.isBlank()
			? List.of()
			: Arrays.stream(instructions.split("\n")).map(String::trim).filter(s -> !s.isEmpty()).toList();
		return new RecipeResponse(rs.getLong("id"), rs.getString("name"), rs.getString("summary"),
			rs.getString("nation_name"), rs.getString("type_name"), rs.getString("cooking_time"),
			rs.getString("calorie"), rs.getString("serving"), rs.getString("level_name"),
			rs.getString("main_ingredient_type"), rs.getString("price"), ingredients, steps);
	}
}
