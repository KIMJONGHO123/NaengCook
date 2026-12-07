package com.capstone.fridgerecipe.ingredient;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.capstone.fridgerecipe.ingredient.IngredientDtos.IngredientMasterResponse;
import com.capstone.fridgerecipe.ingredient.IngredientDtos.IngredientRequest;
import com.capstone.fridgerecipe.ingredient.IngredientDtos.IngredientResponse;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api")
public class IngredientController {

	private final IngredientService service;

	public IngredientController(IngredientService service) {
		this.service = service;
	}

	@GetMapping("/ingredients")
	public List<IngredientResponse> list(@RequestAttribute("userId") long userId, @RequestParam(defaultValue = "expiry") String sort) {
		return service.list(userId, sort);
	}

	@PostMapping("/ingredients")
	@ResponseStatus(HttpStatus.CREATED)
	public IngredientResponse create(@RequestAttribute("userId") long userId, @Valid @RequestBody IngredientRequest request) {
		return service.create(userId, request);
	}

	@PutMapping("/ingredients/{id}")
	public IngredientResponse update(@RequestAttribute("userId") long userId, @PathVariable long id, @Valid @RequestBody IngredientRequest request) {
		return service.update(userId, id, request);
	}

	@DeleteMapping("/ingredients/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void delete(@RequestAttribute("userId") long userId, @PathVariable long id) {
		service.delete(userId, id);
	}

	@GetMapping("/ingredient-master")
	public List<IngredientMasterResponse> search(@RequestParam String query) {
		return service.search(query);
	}
}
