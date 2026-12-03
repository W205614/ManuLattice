package io.manulattice.operations;

import io.manulattice.http.ApiException;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.jdbc.core.JdbcTemplate;

@Component
public class BusinessData {
    private final JdbcTemplate jdbc;

    public BusinessData(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, Object> require(String sql, Object... parameters) {
        return jdbc.queryForList(sql, parameters).stream().findFirst().orElseThrow(ApiException::notFound);
    }

    public static UUID id(Map<String, Object> row, String key) {
        return (UUID) row.get(key);
    }

    public static long number(Map<String, Object> row, String key) {
        return ((Number) row.get(key)).longValue();
    }

    public static void version(Map<String, Object> row, long expected) {
        if (number(row, "version") != expected) {
            throw ApiException.conflict("VERSION_CONFLICT", "单据版本已变化，请刷新后重试。");
        }
    }

    public static void state(Map<String, Object> row, String expected) {
        if (!expected.equals(row.get("state"))) {
            throw ApiException.conflict("STATE_CONFLICT", "当前状态不允许此操作。");
        }
    }

    public static void otherActor(UUID actor, Object submitter) {
        if (actor.equals(submitter)) throw ApiException.conflict("SELF_APPROVAL", "提交者和审批者必须使用不同账号。");
    }

    public static long quantity(String text, boolean allowZero) {
        if (text == null || !text.matches("0|[1-9][0-9]{0,18}")) {
            throw ApiException.invalid("数量必须使用十进制整数字符串。");
        }
        try {
            long value = Long.parseLong(text);
            if (!allowZero && value == 0) throw ApiException.invalid("数量必须大于零。");
            return value;
        } catch (NumberFormatException error) {
            throw ApiException.invalid("数量超出支持范围。");
        }
    }

    public static long add(long left, long right) {
        try {
            return Math.addExact(left, right);
        } catch (ArithmeticException error) {
            throw ApiException.invalid("数量合计超出支持范围。");
        }
    }

    public static BigDecimal price(String text) {
        if (text == null || !text.matches("(0|[1-9][0-9]{0,15})(\\.[0-9]{1,4})?")) {
            throw ApiException.invalid("单价必须为非负十进制字符串，最多四位小数。");
        }
        return new BigDecimal(text).setScale(4);
    }
}
