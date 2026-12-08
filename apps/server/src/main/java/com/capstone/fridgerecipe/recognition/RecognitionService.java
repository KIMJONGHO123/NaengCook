package com.capstone.fridgerecipe.recognition;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.capstone.fridgerecipe.common.ApiException;
import com.capstone.fridgerecipe.recognition.VisionClient.ImageKind;
import com.capstone.fridgerecipe.recognition.VisionClient.RawItem;

/**
 * 사진 속 재료 후보를 만든다. 아무것도 저장하지 않는다.
 * AI가 읽은 이름을 기준 재료의 이름·별칭과 정확히 맞춰 보고, 맞지 않으면 matched=false로 돌려준다.
 * 앱은 사용자가 확인한 항목만 POST /ingredients로 등록한다.
 */
@Service
public class RecognitionService {

	static final long MAX_BYTES = 10L * 1024 * 1024;

	private final VisionClient vision;
	private final JdbcTemplate jdbc;

	public RecognitionService(VisionClient vision, JdbcTemplate jdbc) {
		this.vision = vision;
		this.jdbc = jdbc;
	}

	@Transactional(readOnly = true)
	public List<RecognizedItem> recognize(MultipartFile image, String type) {
		ImageKind kind = switch (type == null ? "" : type) {
			case "groceries" -> ImageKind.GROCERIES;
			case "receipt" -> ImageKind.RECEIPT;
			default -> throw ApiException.badRequest("type은 groceries 또는 receipt만 사용할 수 있습니다");
		};
		if (image == null || image.isEmpty()) {
			throw ApiException.badRequest("image 파일을 보내세요");
		}
		if (image.getSize() > MAX_BYTES) {
			throw ApiException.badRequest("이미지는 10MB 이하여야 합니다");
		}
		byte[] bytes;
		try {
			bytes = image.getBytes();
		} catch (IOException e) {
			throw ApiException.badRequest("이미지를 읽을 수 없습니다");
		}
		String mime = sniffMimeType(bytes);
		if (mime == null) {
			throw ApiException.badRequest("JPEG, PNG, WEBP 이미지만 사용할 수 있습니다");
		}

		// 이름과 별칭을 공백 없이 정규화한 키로 찾는다. 이름이 별칭보다 우선한다.
		Map<String, Master> lookup = new HashMap<>();
		Map<Long, Master> byId = new HashMap<>();
		List<String> names = new ArrayList<>();
		jdbc.query("""
			SELECT i.id, i.name, i.category, i.default_unit,
			       COALESCE(i.default_days, c.default_storage_days) AS default_days,
			       c.frozen_storage_days, c.room_storage_days
			FROM ingredients i LEFT JOIN ingredient_categories c ON c.name = i.category
			ORDER BY i.id
			""", rs -> {
			Master m = new Master(rs.getLong("id"), rs.getString("name"), rs.getString("category"),
				rs.getString("default_unit"), (Integer) rs.getObject("default_days", Integer.class),
				(Integer) rs.getObject("frozen_storage_days", Integer.class), (Integer) rs.getObject("room_storage_days", Integer.class));
			lookup.putIfAbsent(normalize(m.name()), m);
			byId.put(m.id(), m);
			names.add(m.name());
		});
		jdbc.query("SELECT alias, ingredient_id FROM ingredient_aliases", rs -> {
			Master m = byId.get(rs.getLong("ingredient_id"));
			if (m != null) {
				lookup.putIfAbsent(normalize(rs.getString("alias")), m);
			}
		});

		List<RecognizedItem> result = new ArrayList<>();
		for (RawItem raw : vision.extract(bytes, mime, kind, names)) {
			// 자동 매칭은 AI가 읽은 이름이 기준 재료의 이름·별칭과 정확히 같을 때만 한다.
			Master m = lookup.get(normalize(raw.name()));
			if (m != null) {
				result.add(new RecognizedItem(m.name(), true, raw.rawText(), raw.quantity(),
					raw.unit() != null ? raw.unit() : m.defaultUnit(), m.category(), m.defaultDays(), m.frozenDays(), m.roomDays(),
					null, raw.unit() == null));
				continue;
			}
			// 그 밖에는 매칭하지 않는다. AI가 같은 재료로 본 후보는 기준 재료에 실제로 있을 때만 제안으로 돌려준다.
			Master suggested = raw.suggestion() == null ? null : lookup.get(normalize(raw.suggestion()));
			result.add(new RecognizedItem(raw.name(), false, raw.rawText(), raw.quantity(), raw.unit(), null, null, null, null,
				suggested == null ? null : suggested.name(), raw.unit() == null));
		}
		return result;
	}

	private static String normalize(String s) {
		return s == null ? "" : s.replaceAll("\\s+", "");
	}

	/** 파일 내용으로 형식을 판단한다. 클라이언트가 보낸 Content-Type은 믿지 않는다. */
	static String sniffMimeType(byte[] b) {
		if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
			return "image/jpeg";
		}
		if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
			return "image/png";
		}
		if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
			&& b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
			return "image/webp";
		}
		return null;
	}

	/**
	 * 인식 후보 하나. matched=true이면 name은 기준 재료 이름이고 category·defaultDays를 채운다.
	 * matched=false이면 name은 AI가 읽은 이름이다. suggestion이 있으면 앱이 "혹시 이 재료인가요?"로 보여 주고,
	 * 사용자가 고르면 그 이름으로, 아니면 "직접 추가" 확인을 받아 등록한다.
	 */
	public record RecognizedItem(String name, boolean matched, String rawText, BigDecimal quantity, String unit,
		String category, Integer defaultDays, Integer frozenDays, Integer roomDays, String suggestion, boolean unitDefaulted) {
	}

	private record Master(long id, String name, String category, String defaultUnit, Integer defaultDays,
		Integer frozenDays, Integer roomDays) {
	}
}
