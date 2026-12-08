package com.capstone.fridgerecipe.ingredient;

import java.math.BigDecimal;
import java.time.LocalDate;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public final class IngredientDtos {

	private IngredientDtos() {
	}

	/**
	 * 재료 추가/수정 요청.
	 * unit, category, expirationDate, storageType은 생략할 수 있다. 생략하면 서버가 기준 재료와 카테고리 기본값으로 채운다.
	 * storageType은 REFRIGERATED(냉장), FROZEN(냉동), ROOM_TEMPERATURE(실온) 중 하나다.
	 */
	public record IngredientRequest(
		@NotBlank @Size(max = 100) String name,
		@NotNull @Positive BigDecimal quantity,
		@Size(max = 20) String unit,
		String category,
		LocalDate expirationDate,
		@Pattern(regexp = STORAGE_TYPES, message = "storageType은 REFRIGERATED, FROZEN, ROOM_TEMPERATURE 중 하나입니다")
		String storageType) {
	}

	public static final String STORAGE_TYPES = "REFRIGERATED|FROZEN|ROOM_TEMPERATURE";
	public static final String DEFAULT_STORAGE_TYPE = "REFRIGERATED";

	/** storageType이 저장되지 않은 기존 재료는 REFRIGERATED로 내려준다. */
	public record IngredientResponse(
		long id,
		String name,
		BigDecimal quantity,
		String unit,
		String category,
		String storageType,
		LocalDate expirationDate,
		long daysLeft,
		LocalDate createdAt) {
	}

	/**
	 * 자동완성 결과. defaultDays는 냉장 기준으로, 재료별 예외값이 없으면 카테고리 기본 보관일이다.
	 * frozenDays·roomDays는 카테고리의 냉동·실온 기본 보관일이며, null이면 사용자가 날짜를 입력한다.
	 */
	public record IngredientMasterResponse(
		long id,
		String name,
		String category,
		String defaultUnit,
		Integer defaultDays,
		Integer frozenDays,
		Integer roomDays) {
	}
}
