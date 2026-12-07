package com.capstone.fridgerecipe.recommendation;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.capstone.fridgerecipe.recommendation.RecommendationService.Recommendation;

@RestController
public class RecommendationController {

	private final RecommendationService service;

	public RecommendationController(RecommendationService service) {
		this.service = service;
	}

	@GetMapping("/api/recommendations")
	public List<Recommendation> recommend(@RequestAttribute("userId") long userId, @RequestParam(defaultValue = "20") int limit) {
		return service.recommend(userId, limit);
	}
}
