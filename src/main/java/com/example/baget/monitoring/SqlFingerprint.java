package com.example.baget.monitoring;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import net.ttddyy.dsproxy.QueryInfo;

/**
 * Produces a one-way identifier for normalized SQL without retaining SQL text.
 */
final class SqlFingerprint {

    private static final Pattern BLOCK_COMMENTS = Pattern.compile("(?s)/\\*.*?\\*/");
    private static final Pattern LINE_COMMENTS = Pattern.compile("(?m)(--|#)[^\\r\\n]*");
    private static final Pattern STRING_LITERALS = Pattern.compile("'(?:''|\\\\.|[^'])*'");
    private static final Pattern NUMERIC_LITERALS =
            Pattern.compile("(?<![A-Za-z0-9_])\\d+(?:\\.\\d+)?(?![A-Za-z0-9_])");
    private static final Pattern OPERATORS = Pattern.compile("\\s*(<=|>=|<>|!=|=|<|>)\\s*");
    private static final Pattern COMMAS = Pattern.compile("\\s*,\\s*");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private SqlFingerprint() {
    }

    static String from(List<QueryInfo> queryInfoList) {
        if (queryInfoList == null || queryInfoList.isEmpty()) {
            return fromSql("");
        }
        String combined = queryInfoList.stream()
                .map(QueryInfo::getQuery)
                .map(SqlFingerprint::normalize)
                .reduce((left, right) -> left + "\u001f" + right)
                .orElse("");
        return hash(combined);
    }

    static String fromSql(String sql) {
        return hash(normalize(sql));
    }

    private static String normalize(String sql) {
        if (sql == null || sql.isBlank()) {
            return "";
        }
        String normalized = STRING_LITERALS.matcher(sql).replaceAll("?");
        normalized = BLOCK_COMMENTS.matcher(normalized).replaceAll(" ");
        normalized = LINE_COMMENTS.matcher(normalized).replaceAll(" ");
        normalized = NUMERIC_LITERALS.matcher(normalized).replaceAll("?");
        normalized = normalized.trim().toLowerCase(Locale.ROOT);
        normalized = OPERATORS.matcher(normalized).replaceAll("$1");
        normalized = COMMAS.matcher(normalized).replaceAll(",");
        return WHITESPACE.matcher(normalized).replaceAll(" ");
    }

    private static String hash(String normalizedSql) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(normalizedSql.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }
}
