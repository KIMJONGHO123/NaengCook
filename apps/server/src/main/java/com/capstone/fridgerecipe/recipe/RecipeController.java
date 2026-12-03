package com.capstone.fridgerecipe.recipe;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/recipes")
public class RecipeController {

	private final RecipeService service;

	public RecipeController(RecipeService service) {
		this.service = service;
	}

	@GetMapping
	public List<RecipeResponse> list() {
		return service.findAll();
	}

	@GetMapping("/{id}")
	public RecipeResponse get(@PathVariable long id) {
		return service.findById(id);
	}

	public record RecipeResponse(
		long id,
		String name,
		String summary,
		String nation,
		String type,
		String cookingTime,
		String calorie,
		String serving,
		String level,
		String mainIngredientType,
		String price,
		List<RecipeIngredient> ingredients,
		List<String> steps) {
	}

	/** amount는 API 원문 용량(예: "1/2모", "약간"), quantity/unit은 그중 숫자로 읽을 수 있는 값이다. */
	public record RecipeIngredient(String name, BigDecimal quantity, String unit, String amount, boolean isRequired) {
	}
}
