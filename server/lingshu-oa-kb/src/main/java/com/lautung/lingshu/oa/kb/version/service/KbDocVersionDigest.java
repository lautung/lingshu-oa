package com.lautung.lingshu.oa.kb.version.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.TreeSet;

/**
 * 版本内容摘要（#648，ADR 0110）：「标题/正文/图片引用/附件引用是否变化」的唯一判定输入。
 *
 * <p>规范形与 V4 / V160 迁移的回填 SQL 逐字一致（{@code PostgresKbVersionDbIntegration} 钉住两侧相等）：
 * <pre>
 * sha256( title \n content \n imageIdsJson \n attachmentIdsJson )，UTF-8，小写 hex
 * imageIdsJson / attachmentIdsJson = 升序去重的紧凑 JSON 数组（[1,2,3] / []）
 * </pre>
 * content 为 null 时按空串；任一输入变化摘要即变化，是「内容未变不增版」的比较基线。
 * 不依赖 JSON 库：数组里只有 long，手写编解码避免不同 JSON 实现的空格/顺序漂移。
 */
public final class KbDocVersionDigest {

    private KbDocVersionDigest() {
    }

    /** 规范形摘要（64 位小写 hex）。 */
    public static String of(String title, String content, Collection<Long> imageIds,
                            Collection<Long> attachmentIds) {
        String canonical = (title == null ? "" : title)
                + "\n" + (content == null ? "" : content)
                + "\n" + jsonIds(imageIds)
                + "\n" + jsonIds(attachmentIds);
        return sha256Hex(canonical.getBytes(StandardCharsets.UTF_8));
    }

    /** 升序去重的紧凑 JSON 数组；空集合与 null 都是 {@code []}。 */
    public static String jsonIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return "[]";
        }
        TreeSet<Long> sorted = new TreeSet<>();
        for (Long id : ids) {
            if (id != null) {
                sorted.add(id);
            }
        }
        if (sorted.isEmpty()) {
            return "[]";
        }
        StringBuilder text = new StringBuilder("[");
        boolean first = true;
        for (Long id : sorted) {
            if (!first) {
                text.append(',');
            }
            text.append(id);
            first = false;
        }
        return text.append(']').toString();
    }

    /** 解析 {@link #jsonIds} 产出的数组；null/空串/畸形片段按空或跳过，不抛异常（历史行只读展示）。 */
    public static List<Long> parseIds(String json) {
        List<Long> ids = new ArrayList<>();
        if (json == null) {
            return ids;
        }
        String body = json.trim();
        if (body.startsWith("[")) {
            body = body.substring(1);
        }
        if (body.endsWith("]")) {
            body = body.substring(0, body.length() - 1);
        }
        for (String part : body.split(",")) {
            String piece = part.trim();
            if (piece.isEmpty()) {
                continue;
            }
            try {
                ids.add(Long.parseLong(piece));
            } catch (NumberFormatException ignored) {
                // 历史行畸形片段：跳过而不是让整条版本读面 500
            }
        }
        return ids;
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 不可用", exception);
        }
    }
}
