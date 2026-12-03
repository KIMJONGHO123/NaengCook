package com.capstone.fridgerecipe.common;

import java.math.BigDecimal;

public final class Numbers {

	private Numbers() {
	}

	/** DECIMAL(10,2) 값을 응답용으로 정리한다. 예: 10.00 -> 10, 1.50 -> 1.5 */
	public static BigDecimal plain(BigDecimal value) {
		if (value == null) {
			return null;
		}
		BigDecimal stripped = value.stripTrailingZeros();
		return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
	}
}
