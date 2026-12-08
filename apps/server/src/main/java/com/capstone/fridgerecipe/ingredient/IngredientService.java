package com.capstone.fridgerecipe.ingredient;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.capstone.fridgerecipe.common.ApiException;
import com.capstone.fridgerecipe.common.Numbers;
import com.capstone.fridgerecipe.ingredient.IngredientDtos.IngredientMasterResponse;
import com.capstone.fridgerecipe.ingredient.IngredientDtos.IngredientRequest;
import com.capstone.fridgerecipe.ingredient.IngredientDtos.IngredientResponse;

@Service
public class IngredientService {

	private static final Map<String, String> SORT_ORDER = Map.of(
		"expiry", "ui.management_date, ui.id",
		"created", "ui.created_at, ui.id");

	private static final String SELECT_OWNED = """
		SELECT ui.id, i.name, ui.quantity, ui.unit, COALESCE(ui.category, i.category) AS category,
		       COALESCE(ui.storage_type, 'REFRIGERATED') AS storage_type,
		       ui.management_date, ui.created_at
		FROM user_ingredients ui
		JOIN ingredients i ON i.id = ui.ingredient_id
		WHERE ui.user_id = ?
		""";

	private final JdbcTemplate jdbc;
	private final Clock clock;

	public IngredientService(JdbcTemplate jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public List<IngredientResponse> list(long userId, String sort) {
		String orderBy = SORT_ORDER.get(sort);
		if (orderBy == null) {
			throw ApiException.badRequest("sort는 expiry 또는 created만 사용할 수 있습니다");
		}
		LocalDate today = LocalDate.now(clock);
		return jdbc.query(SELECT_OWNED + " ORDER BY " + orderBy,
			(rs, n) -> toResponse(rs, today), userId);
	}

	@Transactional
	public IngredientResponse create(long userId, IngredientRequest request) {
		String category = validCategory(request.category());
		MasterIngredient master = resolveOrCreate(request.name().trim());
		String unit = firstNonBlank(request.unit(), master.defaultUnit());
		if (unit == null) {
			throw ApiException.badRequest("단위(unit)를 입력하세요");
		}
		String storageType = storageType(request.storageType(), IngredientDtos.DEFAULT_STORAGE_TYPE);
		LocalDate managementDate = request.expirationDate() != null
			? request.expirationDate()
			: defaultManagementDate(master, category, storageType);

		var keys = new GeneratedKeyHolder();
		jdbc.update(con -> {
			PreparedStatement ps = con.prepareStatement("""
				INSERT INTO user_ingredients (user_id, ingredient_id, quantity, unit, category, storage_type, management_date, created_at)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?)
				""", new String[] {"id"});
			ps.setLong(1, userId);
			ps.setLong(2, master.id());
			ps.setBigDecimal(3, request.quantity());
			ps.setString(4, unit);
			ps.setString(5, category);
			ps.setString(6, storageType);
			ps.setObject(7, managementDate);
			ps.setTimestamp(8, Timestamp.valueOf(LocalDateTime.now(clock)));
			return ps;
		}, keys);
		return find(userId, keys.getKey().longValue());
	}

	/** 관리 날짜는 expirationDate를 보냈을 때만 바뀐다. 카테고리를 바꿔도 다시 계산하지 않는다. */
	@Transactional
	public IngredientResponse update(long userId, long id, IngredientRequest request) {
		IngredientResponse current = find(userId, id);
		String category = validCategory(request.category());
		MasterIngredient master = resolveOrCreate(request.name().trim());
		String unit = firstNonBlank(request.unit(), current.unit());
		LocalDate managementDate = request.expirationDate() != null
			? request.expirationDate()
			: current.expirationDate();

		jdbc.update("""
			UPDATE user_ingredients
			SET ingredient_id = ?, quantity = ?, unit = ?, category = ?, storage_type = ?, management_date = ?
			WHERE id = ? AND user_id = ?
			""", master.id(), request.quantity(), unit, category,
			storageType(request.storageType(), current.storageType()), managementDate, id, userId);
		return find(userId, id);
	}

	@Transactional
	public void delete(long userId, long id) {
		int deleted = jdbc.update("DELETE FROM user_ingredients WHERE id = ? AND user_id = ?", id, userId);
		if (deleted == 0) {
			throw ApiException.notFound("재료를 찾을 수 없습니다");
		}
	}

	@Transactional(readOnly = true)
	public List<IngredientMasterResponse> search(String query) {
		String q = query == null ? "" : query.trim();
		if (q.isEmpty()) {
			throw ApiException.badRequest("query를 입력하세요");
		}
		String like = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
		String prefix = like.substring(1);
		return jdbc.query("""
			SELECT i.id, i.name, i.category, i.default_unit,
			       COALESCE(i.default_days, c.default_storage_days) AS default_days,
			       c.frozen_storage_days, c.room_storage_days
			FROM ingredients i
			LEFT JOIN ingredient_categories c ON c.name = i.category
			WHERE i.name LIKE ?
			   OR EXISTS (SELECT 1 FROM ingredient_aliases a WHERE a.ingredient_id = i.id AND a.alias LIKE ?)
			ORDER BY CASE WHEN i.name = ? THEN 0 WHEN i.name LIKE ? THEN 1 ELSE 2 END, CHAR_LENGTH(i.name), i.name
			LIMIT 10
			""",
			(rs, n) -> new IngredientMasterResponse(rs.getLong("id"), rs.getString("name"), rs.getString("category"),
				rs.getString("default_unit"), (Integer) rs.getObject("default_days", Integer.class),
				(Integer) rs.getObject("frozen_storage_days", Integer.class),
				(Integer) rs.getObject("room_storage_days", Integer.class)),
			like, like, q, prefix);
	}

	private IngredientResponse find(long userId, long id) {
		LocalDate today = LocalDate.now(clock);
		return jdbc.query(SELECT_OWNED + " AND ui.id = ?", (rs, n) -> toResponse(rs, today), userId, id)
			.stream()
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("재료를 찾을 수 없습니다"));
	}

	/** 이름 -> 기준 재료. 별칭도 찾고, 둘 다 없으면 이름만 있는 기준 재료를 만든다("직접 추가"). */
	private MasterIngredient resolveOrCreate(String name) {
		String select = """
			SELECT i.id, i.category, i.default_days, i.default_unit FROM ingredients i
			""";
		List<MasterIngredient> found = jdbc.query(select + " WHERE i.name = ?", this::toMaster, name);
		if (found.isEmpty()) {
			found = jdbc.query(select + " JOIN ingredient_aliases a ON a.ingredient_id = i.id WHERE a.alias = ?",
				this::toMaster, name);
		}
		if (!found.isEmpty()) {
			return found.get(0);
		}
		var keys = new GeneratedKeyHolder();
		jdbc.update(con -> {
			PreparedStatement ps = con.prepareStatement("INSERT INTO ingredients (name) VALUES (?)",
				new String[] {"id"});
			ps.setString(1, name);
			return ps;
		}, keys);
		return new MasterIngredient(keys.getKey().longValue(), null, null, null);
	}

	/**
	 * 기본 관리 날짜 = 오늘 + 보관 방법별 기본 보관일.
	 * 냉장: 재료별 예외값(ingredients.default_days)이 우선이고, 없으면 카테고리 냉장 기본 보관일이다.
	 * 냉동·실온: 카테고리의 냉동·실온 기본 보관일이다. 재료별 예외값은 냉장 기준이라 쓰지 않는다.
	 * 카테고리는 요청 값이 우선이고, 없으면 기준 재료의 카테고리다.
	 */
	private LocalDate defaultManagementDate(MasterIngredient master, String requestCategory, String storageType) {
		String category = requestCategory != null ? requestCategory : master.category();
		Integer days = switch (storageType) {
			case "FROZEN" -> categoryDays(category, "frozen_storage_days");
			case "ROOM_TEMPERATURE" -> categoryDays(category, "room_storage_days");
			default -> master.defaultDays() != null ? master.defaultDays() : categoryDays(category, "default_storage_days");
		};
		if (days == null) {
			throw ApiException.badRequest("이 보관 방법의 기본 보관일이 없는 재료입니다. expirationDate를 입력하세요");
		}
		return LocalDate.now(clock).plusDays(days);
	}

	/** column은 이 클래스의 상수만 넘긴다(사용자 입력 아님). */
	private Integer categoryDays(String category, String column) {
		if (category == null) {
			return null;
		}
		return jdbc.queryForObject("SELECT " + column + " FROM ingredient_categories WHERE name = ?", Integer.class, category);
	}

	private String validCategory(String category) {
		if (category == null || category.isBlank()) {
			return null;
		}
		Integer count = jdbc.queryForObject(
			"SELECT COUNT(*) FROM ingredient_categories WHERE name = ?", Integer.class, category);
		if (count == null || count == 0) {
			throw ApiException.badRequest("category가 목록에 없습니다: " + category);
		}
		return category;
	}

	private MasterIngredient toMaster(ResultSet rs, int n) throws SQLException {
		return new MasterIngredient(rs.getLong("id"), rs.getString("category"),
			rs.getObject("default_days", Integer.class), rs.getString("default_unit"));
	}

	private IngredientResponse toResponse(ResultSet rs, LocalDate today) throws SQLException {
		LocalDate date = rs.getObject("management_date", LocalDate.class);
		BigDecimal quantity = Numbers.plain(rs.getBigDecimal("quantity"));
		return new IngredientResponse(rs.getLong("id"), rs.getString("name"), quantity, rs.getString("unit"),
			rs.getString("category"), rs.getString("storage_type"), date, ChronoUnit.DAYS.between(today, date),
			rs.getTimestamp("created_at").toLocalDateTime().toLocalDate());
	}

	/** 요청에 보관 방법이 없으면 fallback(추가: 냉장, 수정: 기존 값)을 쓴다. 값 검증은 DTO의 @Pattern이 한다. */
	private static String storageType(String requested, String fallback) {
		return requested != null && !requested.isBlank() ? requested : fallback;
	}

	private static String firstNonBlank(String first, String second) {
		if (first != null && !first.isBlank()) {
			return first.trim();
		}
		return second;
	}

	private record MasterIngredient(long id, String category, Integer defaultDays, String defaultUnit) {
	}
}
