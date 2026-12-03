package com.capstone.fridgerecipe.recognition;

import java.math.BigDecimal;
import java.util.List;

/** 이미지에서 재료 후보를 뽑는 AI 클라이언트. 구현은 OpenAI이고, 테스트에서는 가짜로 바꾼다. */
public interface VisionClient {

	/**
	 * @param image 이미지 바이트
	 * @param mimeType image/jpeg, image/png, image/webp 중 하나
	 * @param kind 사진 종류(장본 물건 또는 영수증)
	 * @param knownNames 기준 재료 이름. 가능하면 이 중에서 고르게 하려고 프롬프트에 넣는다.
	 */
	List<RawItem> extract(byte[] image, String mimeType, ImageKind kind, List<String> knownNames);

	/** AI가 읽은 항목 하나. name은 읽은 일반 이름이고, suggestion은 기준 재료 중 같은 재료로 보이는 이름이다. 모르면 quantity, unit, suggestion은 null이다. */
	record RawItem(String name, String rawText, BigDecimal quantity, String unit, String suggestion) {
	}

	enum ImageKind {
		GROCERIES, RECEIPT
	}
}
