package com.capstone.fridgerecipe.ingredient;

import java.math.BigDecimal;
import java.time.LocalDate;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public final class IngredientDtos {

	private IngredientDtos() {
	}

	/**
	 * 재료 추가/수정 요청.
	 * unit, category, expirationDate는 생략할 수 있다. 생략하면 서버가 기준 재료와 카테고리 기본값으로 채운다.
	 */
	public record IngredientRequest(
		@NotBlank @Size(max = 100) String name,
		@NotNull @Positive BigDecimal quantity,
		@Size(max = 20) String unit,
		String category,
		LocalDate expirationDate) {
	}

	public record IngredientResponse(
		long id,
		String name,
		BigDecimal quantity,
		String unit,
		String category,
		LocalDate expirationDate,
		long daysLeft,
		LocalDate createdAt) {
	}

	/** 자동완성 결과. defaultDays는 재료별 예외값이 없으면 카테고리 기본 보관일이다. */
	public record IngredientMasterResponse(
		long id,
		String name,
		String category,
		String defaultUnit,
		Integer defaultDays) {
	}
}
