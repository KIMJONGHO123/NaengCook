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

	/** 인증 도입 전까지 모든 요청은 V2에서 넣은 기본 사용자(id 1)의 냉장고를 다룬다. */
	public static final long DEFAULT_USER_ID = 1L;

	private static final Map<String, String> SORT_ORDER = Map.of(
		"expiry", "ui.management_date, ui.id",
		"created", "ui.created_at, ui.id");

	private static final String SELECT_OWNED = """
		SELECT ui.id, i.name, ui.quantity, ui.unit, COALESCE(ui.category, i.category) AS category,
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
	public List<IngredientResponse> list(String sort) {
		String orderBy = SORT_ORDER.get(sort);
		if (orderBy == null) {
			throw ApiException.badRequest("sort는 expiry 또는 created만 사용할 수 있습니다");
		}
		LocalDate today = LocalDate.now(clock);
		return jdbc.query(SELECT_OWNED + " ORDER BY " + orderBy,
			(rs, n) -> toResponse(rs, today), DEFAULT_USER_ID);
	}

	@Transactional
	public IngredientResponse create(IngredientRequest request) {
		String category = validCategory(request.category());
		MasterIngredient master = resolveOrCreate(request.name().trim());
		String unit = firstNonBlank(request.unit(), master.defaultUnit());
		if (unit == null) {
			throw ApiException.badRequest("단위(unit)를 입력하세요");
		}
		LocalDate managementDate = request.expirationDate() != null
			? request.expirationDate()
			: defaultManagementDate(master, category);

		var keys = new GeneratedKeyHolder();
		jdbc.update(con -> {
			PreparedStatement ps = con.prepareStatement("""
				INSERT INTO user_ingredients (user_id, ingredient_id, quantity, unit, category, management_date, created_at)
				VALUES (?, ?, ?, ?, ?, ?, ?)
				""", new String[] {"id"});
			ps.setLong(1, DEFAULT_USER_ID);
			ps.setLong(2, master.id());
			ps.setBigDecimal(3, request.quantity());
			ps.setString(4, unit);
			ps.setString(5, category);
			ps.setObject(6, managementDate);
			ps.setTimestamp(7, Timestamp.valueOf(LocalDateTime.now(clock)));
			return ps;
		}, keys);
		return find(keys.getKey().longValue());
	}

	/** 관리 날짜는 expirationDate를 보냈을 때만 바뀐다. 카테고리를 바꿔도 다시 계산하지 않는다. */
	@Transactional
	public IngredientResponse update(long id, IngredientRequest request) {
		IngredientResponse current = find(id);
		String category = validCategory(request.category());
		MasterIngredient master = resolveOrCreate(request.name().trim());
		String unit = firstNonBlank(request.unit(), current.unit());
		LocalDate managementDate = request.expirationDate() != null
			? request.expirationDate()
			: current.expirationDate();

		jdbc.update("""
			UPDATE user_ingredients
			SET ingredient_id = ?, quantity = ?, unit = ?, category = ?, management_date = ?
			WHERE id = ? AND user_id = ?
			""", master.id(), request.quantity(), unit, category, managementDate, id, DEFAULT_USER_ID);
		return find(id);
	}

	@Transactional
	public void delete(long id) {
		int deleted = jdbc.update("DELETE FROM user_ingredients WHERE id = ? AND user_id = ?", id, DEFAULT_USER_ID);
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
			       COALESCE(i.default_days, c.default_storage_days) AS default_days
			FROM ingredients i
			LEFT JOIN ingredient_categories c ON c.name = i.category
			WHERE i.name LIKE ?
			   OR EXISTS (SELECT 1 FROM ingredient_aliases a WHERE a.ingredient_id = i.id AND a.alias LIKE ?)
			ORDER BY CASE WHEN i.name = ? THEN 0 WHEN i.name LIKE ? THEN 1 ELSE 2 END, CHAR_LENGTH(i.name), i.name
			LIMIT 10
			""",
			(rs, n) -> new IngredientMasterResponse(rs.getLong("id"), rs.getString("name"), rs.getString("category"),
				rs.getString("default_unit"), (Integer) rs.getObject("default_days", Integer.class)),
			like, like, q, prefix);
	}

	private IngredientResponse find(long id) {
		LocalDate today = LocalDate.now(clock);
		return jdbc.query(SELECT_OWNED + " AND ui.id = ?", (rs, n) -> toResponse(rs, today), DEFAULT_USER_ID, id)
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
	 * 기본 관리 날짜 = 오늘 + 기본 보관일.
	 * 기본 보관일은 재료별 예외값(ingredients.default_days)이 우선이고, 없으면 카테고리 기본 보관일이다.
	 * 카테고리는 요청 값이 우선이고, 없으면 기준 재료의 카테고리다.
	 */
	private LocalDate defaultManagementDate(MasterIngredient master, String requestCategory) {
		Integer days = master.defaultDays();
		if (days == null) {
			String category = requestCategory != null ? requestCategory : master.category();
			if (category != null) {
				days = jdbc.queryForObject(
					"SELECT default_storage_days FROM ingredient_categories WHERE name = ?", Integer.class, category);
			}
		}
		if (days == null) {
			throw ApiException.badRequest("기본 보관일이 없는 재료입니다. expirationDate를 입력하세요");
		}
		return LocalDate.now(clock).plusDays(days);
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
			rs.getString("category"), date, ChronoUnit.DAYS.between(today, date),
			rs.getTimestamp("created_at").toLocalDateTime().toLocalDate());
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
